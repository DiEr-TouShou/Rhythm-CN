/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class AudioOutputRequest(
    val mode: AudioOutputMode = AudioOutputMode.SYSTEM_DEFAULT,
    val sdkInt: Int,
    val usbDevices: List<AudioDeviceSummary> = emptyList(),
    val preferredUsbDeviceId: Int? = null,
    val sourceFormat: AudioFormatSummary? = null,
    val dsdConvertedToPcm: Boolean = false,
    val trackTitle: String? = null,
    /** Explicit user retry (re-detect) may retry a sink failure for the same source/device. */
    val forceSinkRetry: Boolean = false
)

/**
 * Platform writes required by the coordinator. Implementations must only report/perform the
 * requested operation and must not maintain a second active bit-perfect status.
 */
interface AudioOutputBackend {
    suspend fun offeredProfiles(deviceId: Int): List<AudioMixerProfile>
    suspend fun setPreferredProfile(deviceId: Int, profile: AudioMixerProfile): Boolean
    suspend fun clearPreferredProfile(deviceId: Int)
    suspend fun clearAllPreferredProfiles()
}

/**
 * The only component allowed to request/clear Android's USB mixer profile.
 *
 * All operations are serialized and tagged with a monotonically increasing generation. A request
 * that becomes stale while suspended may finish its current platform call, but it can never
 * publish state or start another write; the newer request runs after it and reconciles the
 * platform. This prevents an old track/device from overwriting a newer selection.
 */
class AudioOutputCoordinator(
    private val backend: AudioOutputBackend,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val debounceMillis: Long = 24L
) {
    private val mutex = Mutex()
    private val generation = AtomicLong(0L)
    private val _state = MutableStateFlow(AudioOutputState())
    val state: StateFlow<AudioOutputState> = _state.asStateFlow()

    private var ownedDeviceId: Int? = null
    private var ownedProfile: AudioMixerProfile? = null
    private val pendingSinkFailure = AtomicReference<String?>(null)
    @Volatile
    private var latestRequest: AudioOutputRequest? = null
    private var released = false
    private var profileRequestAttempts = 0
    private var profileRequestFailures = 0
    private var profileClearFailures = 0
    private var sinkConfigurationFailures = 0

    fun currentState(): AudioOutputState = _state.value

    /** Coalesces rapid mode/format/hotplug notifications; only the latest generation writes. */
    fun submit(request: AudioOutputRequest) {
        if (released) return
        latestRequest = request
        val token = generation.incrementAndGet()
        scope.launch {
            mutex.withLock {
                if (token != generation.get()) return@withLock
                if (debounceMillis > 0) delay(debounceMillis)
                if (token != generation.get()) return@withLock
                applyRequest(request, token)
            }
        }
    }

    /**
     * Reconciles the platform immediately for a sink that is about to open and waits for the
     * transaction to settle. The audio sink provider calls this off the main thread so the exact
     * profile decision is ready before Media3 chooses its output configuration. It is still the
     * coordinator that serializes and owns every platform write.
     */
    fun applyNow(request: AudioOutputRequest): AudioOutputState {
        if (released) return _state.value
        latestRequest = request
        val token = generation.incrementAndGet()
        runBlocking {
            mutex.withLock {
                if (token == generation.get()) applyRequest(request, token)
            }
        }
        return _state.value
    }

    /** Records the output that the sink provider actually applied for an accepted profile. */
    fun reportSinkConfigured(effective: AudioFormatSummary) {
        if (released) return
        _state.update { current ->
            val accepted = current.acceptedProfile
            if (current.mode == AudioOutputMode.USB_BIT_PERFECT &&
                current.readiness == BitPerfectReadiness.PROFILE_REQUESTED &&
                accepted != null &&
                accepted.sampleRateHz == effective.sampleRateHz &&
                accepted.channelCount == effective.channelCount &&
                accepted.encoding == effective.encoding
            ) {
                current.copy(effectiveOutput = effective)
            } else {
                current
            }
        }
    }

    /** Reports the last real Media3 sink observation for diagnostics in every output mode. */
    fun reportSinkTelemetry(telemetry: AudioSinkTelemetry) {
        if (released) return
        _state.update { current -> current.copy(sinkTelemetry = telemetry) }
    }

    /** Reports a real sink/provider failure. Strict DSP bypass remains active in fallback. */
    fun reportSinkConfigurationFailed(detail: String) {
        if (released) return
        pendingSinkFailure.set(detail.ifBlank { "Audio sink configuration failed" })
        val token = generation.incrementAndGet()
        scope.launch {
            mutex.withLock {
                if (token != generation.get()) return@withLock
                applyPendingSinkFailure(token)
            }
        }
    }

    private suspend fun applyPendingSinkFailure(
        token: Long,
        fallbackRequest: AudioOutputRequest? = latestRequest
    ): Boolean {
        val detail = pendingSinkFailure.getAndSet(null) ?: return false
        val request = fallbackRequest ?: return false
        if (!ProfessionalAudioPolicy.isStrictMode(request.mode)) return false
        clearOwnedProfile()
        if (token != generation.get()) return false
        sinkConfigurationFailures++
        publish(
            strictState(
                request = request,
                usbDevice = selectUsb(request),
                readiness = BitPerfectReadiness.FALLBACK,
                fallbackReason = FallbackReason.SINK_CONFIGURATION_FAILED,
                dsd = request.dsdConvertedToPcm || request.sourceFormat?.isDsd == true,
                lastError = detail
            )
        )
        return true
    }

    private suspend fun applyRequest(request: AudioOutputRequest, token: Long) {
        val mode = request.mode
        val strict = ProfessionalAudioPolicy.isStrictMode(mode)
        val previous = _state.value
        val selectedUsb = selectUsb(request)
        // A sink failure reported immediately before this request must invalidate the old
        // ownership before the request can reuse the same accepted mixer profile. Otherwise a
        // fast follow-up notification could hide the failure and keep reporting PROFILE_REQUESTED.
        if (pendingSinkFailure.get() != null) {
            val failureApplied = applyPendingSinkFailure(token)
            if (token != generation.get()) return
            val failureState = _state.value
            if (failureApplied &&
                selectedUsb?.id == failureState.usbDevice?.id &&
                request.sourceFormat == failureState.sourceFormat &&
                !request.forceSinkRetry
            ) {
                // Do not immediately retry the exact same source/device that just failed in the
                // sink. A genuinely different format/device may still attempt a fresh profile.
                return
            }
        }
        if (strict &&
            previous.mode == AudioOutputMode.USB_BIT_PERFECT &&
            previous.fallbackReason == FallbackReason.SINK_CONFIGURATION_FAILED &&
            selectedUsb?.id == previous.usbDevice?.id &&
            request.sourceFormat == previous.sourceFormat &&
            !request.forceSinkRetry
        ) {
            // A sink failure already settled for this exact source/device remains sticky until
            // the format, device, or routing mode changes (or the user explicitly switches mode).
            return
        }

        if (!strict) {
            clearOwnedProfile()
            if (token != generation.get()) return
            publish(
                AudioOutputState(
                    mode = mode,
                    readiness = BitPerfectReadiness.UNKNOWN,
                    usbDevice = selectedUsb,
                    sourceFormat = request.sourceFormat,
                    trackTitle = request.trackTitle,
                    activeBypasses = emptySet(),
                    dsdConvertedToPcm = request.dsdConvertedToPcm
                )
            )
            return
        }

        if (!ProfessionalAudioPolicy.supportsBitPerfectMixer(request.sdkInt)) {
            clearOwnedProfile()
            if (token != generation.get()) return
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.UNSUPPORTED,
                    fallbackReason = if (request.sourceFormat?.isDsd == true) FallbackReason.DSD_TO_PCM else FallbackReason.ANDROID_TOO_OLD,
                    dsd = request.dsdConvertedToPcm || request.sourceFormat?.isDsd == true
                )
            )
            return
        }

        if (selectedUsb == null) {
            clearOwnedProfile()
            if (token != generation.get()) return
            val disconnected = previous.mode == AudioOutputMode.USB_BIT_PERFECT && previous.usbDevice != null
            publish(
                strictState(
                    request = request,
                    usbDevice = null,
                    readiness = BitPerfectReadiness.WAITING_FOR_USB,
                    fallbackReason = if (disconnected) FallbackReason.DEVICE_DISCONNECTED else FallbackReason.NO_USB_OUTPUT,
                    dsd = request.dsdConvertedToPcm || request.sourceFormat?.isDsd == true
                )
            )
            return
        }

        val source = request.sourceFormat
        if (source == null) {
            // No decoded format has been reported yet. Never guess 48 kHz or request an arbitrary profile.
            clearOwnedProfile()
            if (token != generation.get()) return
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.UNKNOWN,
                    fallbackReason = FallbackReason.NONE
                )
            )
            return
        }

        val dsd = request.dsdConvertedToPcm || source.isDsd
        if (!source.isEligibleForBitPerfectPcm()) {
            clearOwnedProfile()
            if (token != generation.get()) return
            val reason = when {
                dsd || source.isDsd -> FallbackReason.DSD_TO_PCM
                source.channelCount != 2 -> FallbackReason.CHANNELS_NOT_SUPPORTED
                !source.isLossless || !source.encoding.isInteger -> FallbackReason.ENCODING_NOT_SUPPORTED
                source.sampleRateHz <= 0 -> FallbackReason.SAMPLE_RATE_NOT_SUPPORTED
                else -> FallbackReason.ENCODING_NOT_SUPPORTED
            }
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.FALLBACK,
                    fallbackReason = reason,
                    dsd = dsd
                )
            )
            return
        }

        val existing = ownedProfile
        if (existing != null && ownedDeviceId == selectedUsb.id && existing.sampleRateHz == source.sampleRateHz &&
            existing.channelCount == source.channelCount &&
            ProfessionalAudioPolicy.isLosslessEncodingMatch(source.encoding, existing.encoding)
        ) {
            // The accepted profile still fits; avoid unnecessary platform churn.
            val accepted = existing.toFormatSummary()
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.PROFILE_REQUESTED,
                    fallbackReason = FallbackReason.NONE,
                    acceptedProfile = accepted,
                    requestedProfile = accepted
                )
            )
            return
        }

        var offered: List<AudioMixerProfile>
        try {
            offered = backend.offeredProfiles(selectedUsb.id)
        } catch (e: Exception) {
            clearOwnedProfile()
            if (token != generation.get()) return
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.FALLBACK,
                    fallbackReason = FallbackReason.NO_MATCHING_MIXER_PROFILE,
                    dsd = dsd,
                    lastError = e.message ?: e.javaClass.simpleName
                )
            )
            return
        }
        if (token != generation.get()) return

        val selected = ProfessionalAudioPolicy.selectMatchingProfile(source, offered)
        if (selected == null) {
            clearOwnedProfile()
            if (token != generation.get()) return
            publish(
                strictState(
                    request = request,
                    usbDevice = selectedUsb,
                    readiness = BitPerfectReadiness.FALLBACK,
                    fallbackReason = if (dsd) FallbackReason.DSD_TO_PCM else ProfessionalAudioPolicy.diagnoseNoMatch(source, offered),
                    dsd = dsd,
                    effectiveOutput = null
                )
            )
            return
        }

        val requested = selected.toFormatSummary()
        val sameAcceptedOnDevice = ownedProfile == selected && ownedDeviceId == selectedUsb.id
        if (!sameAcceptedOnDevice) {
            // Clear any old request first, including the target's stale profile, then set.
            clearOwnedProfile()
            if (token != generation.get()) return
            try {
                backend.clearPreferredProfile(selectedUsb.id)
            } catch (_: Exception) {
                // A missing/stale profile is already the desired pre-state; proceed to set.
                profileClearFailures++
            }
            if (token != generation.get()) return
            // Record ownership before the platform call: if a newer generation supersedes us
            // after the call succeeds, that newer transaction must be able to clear this profile.
            ownedDeviceId = selectedUsb.id
            ownedProfile = selected
            profileRequestAttempts++
            val accepted = try {
                backend.setPreferredProfile(selectedUsb.id, selected)
            } catch (e: Exception) {
                clearOwnedProfile()
                profileRequestFailures++
                if (token != generation.get()) return
                publish(
                    strictState(
                        request = request,
                        usbDevice = selectedUsb,
                        readiness = BitPerfectReadiness.FALLBACK,
                        fallbackReason = FallbackReason.SINK_CONFIGURATION_FAILED,
                        dsd = dsd,
                        lastError = e.message ?: e.javaClass.simpleName
                    )
                )
                return
            }
            if (!accepted) {
                clearOwnedProfile()
                profileRequestFailures++
                if (token != generation.get()) return
                publish(
                    strictState(
                        request = request,
                        usbDevice = selectedUsb,
                        readiness = BitPerfectReadiness.FALLBACK,
                        fallbackReason = FallbackReason.SINK_CONFIGURATION_FAILED,
                        dsd = dsd,
                        lastError = "System rejected the preferred USB mixer profile"
                    )
                )
                return
            }
            if (token != generation.get()) return
        }

        if (token != generation.get()) return
        publish(
            strictState(
                request = request,
                usbDevice = selectedUsb,
                readiness = BitPerfectReadiness.PROFILE_REQUESTED,
                fallbackReason = FallbackReason.NONE,
                acceptedProfile = requested,
                requestedProfile = requested,
                dsd = false
            )
        )
    }

    private fun selectUsb(request: AudioOutputRequest): AudioDeviceSummary? {
        val routedId = request.preferredUsbDeviceId
        if (routedId != null) {
            request.usbDevices.firstOrNull { it.id == routedId }?.let { return it }
        }
        // V1 supports one active USB DAC; choose the lowest stable device id.
        return request.usbDevices.minByOrNull { it.id }
    }

    private fun strictState(
        request: AudioOutputRequest,
        usbDevice: AudioDeviceSummary?,
        readiness: BitPerfectReadiness,
        fallbackReason: FallbackReason,
        acceptedProfile: AudioFormatSummary? = null,
        requestedProfile: AudioFormatSummary? = null,
        effectiveOutput: AudioFormatSummary? = null,
        dsd: Boolean = false,
        lastError: String? = null
    ): AudioOutputState = AudioOutputState(
        mode = request.mode,
        readiness = readiness,
        usbDevice = usbDevice,
        sourceFormat = request.sourceFormat,
        trackTitle = request.trackTitle,
        requestedProfile = requestedProfile,
        acceptedProfile = acceptedProfile,
        effectiveOutput = effectiveOutput,
        fallbackReason = fallbackReason,
        activeBypasses = ProfessionalAudioPolicy.activeBypasses(request.mode),
        dsdConvertedToPcm = dsd,
        lastError = lastError
    )

    private suspend fun clearOwnedProfile() {
        val profile = ownedProfile
        val deviceId = ownedDeviceId
        if (profile == null || deviceId == null) return
        try {
            backend.clearPreferredProfile(deviceId)
            ownedProfile = null
            ownedDeviceId = null
        } catch (_: Exception) {
            profileClearFailures++
            try {
                backend.clearAllPreferredProfiles()
                ownedProfile = null
                ownedDeviceId = null
            } catch (_: Exception) {
            }
        }
    }

    private fun publish(state: AudioOutputState) {
        // A routing update creates a new state object but is not a new sink observation.
        // Keep the last real Media3 telemetry until the sink reports a fresh configuration;
        // otherwise every mode/device/format notification erases the diagnostic evidence.
        val lastTelemetry = state.sinkTelemetry ?: _state.value.sinkTelemetry
        _state.value = state.copy(
            sinkTelemetry = lastTelemetry,
            profileRequestAttempts = profileRequestAttempts,
            profileRequestFailures = profileRequestFailures,
            profileClearFailures = profileClearFailures,
            sinkConfigurationFailures = sinkConfigurationFailures
        )
    }

    /**
     * Stops accepting requests, waits for any in-flight transaction, clears the owned profile and
     * cancels the coordinator scope. User settings are never modified here.
     */
    suspend fun close() {
        if (released) return
        released = true
        generation.incrementAndGet()
        mutex.withLock {
            clearOwnedProfile()
        }
        scope.cancel()
    }

    /** Fire-and-forget lifecycle shutdown for Android's main thread (eligible for onDestroy). */
    fun release() {
        if (released) return
        released = true
        generation.incrementAndGet()
        val cleanupScope = scope
        cleanupScope.launch {
            mutex.withLock {
                clearOwnedProfile()
            }
            cleanupScope.cancel()
        }
    }
}
