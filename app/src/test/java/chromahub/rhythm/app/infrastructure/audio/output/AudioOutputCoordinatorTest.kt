/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOutputCoordinatorTest {

    private class FakeBackend : AudioOutputBackend {
        val calls = mutableListOf<String>()
        var offered = listOf<AudioMixerProfile>()
        var acceptSet = true
        var acceptedSetCalls = 0
        var firstSetGate: CompletableDeferred<Unit>? = null
        var clearFailure: Exception? = null

        override suspend fun offeredProfiles(deviceId: Int): List<AudioMixerProfile> {
            calls += "offered:$deviceId"
            return offered
        }

        override suspend fun setPreferredProfile(deviceId: Int, profile: AudioMixerProfile): Boolean {
            acceptedSetCalls++
            calls += "set:$deviceId:${profile.sampleRateHz}:${profile.encoding.name}"
            if (acceptedSetCalls == 1) firstSetGate?.await()
            return acceptSet
        }

        override suspend fun clearPreferredProfile(deviceId: Int) {
            calls += "clear:$deviceId"
            clearFailure?.let { throw it }
        }

        override suspend fun clearAllPreferredProfiles() {
            calls += "clearAll"
        }
    }

    private val usb = AudioDeviceSummary(id = 7, name = "USB DAC", type = 0)
    private val usbOther = AudioDeviceSummary(id = 3, name = "USB DAC 2", type = 0)

    private fun source(
        rate: Int = 44_100,
        depth: Int = 16,
        encoding: AudioEncoding = AudioEncoding.PCM_16BIT,
        channels: Int = 2,
        lossless: Boolean = true,
        dsd: Boolean = false
    ) = AudioFormatSummary("FLAC", rate, depth, channels, encoding, dsd, lossless)

    private fun profile(
        rate: Int = 44_100,
        encoding: AudioEncoding = AudioEncoding.PCM_24BIT
    ) = AudioMixerProfile(rate, 2, encoding, true)

    private fun request(
        source: AudioFormatSummary? = source(),
        mode: AudioOutputMode = AudioOutputMode.USB_BIT_PERFECT,
        sdkInt: Int = 34,
        devices: List<AudioDeviceSummary> = listOf(usb),
        preferred: Int? = null,
        dsd: Boolean = source?.isDsd == true,
        forceSinkRetry: Boolean = false
    ) = AudioOutputRequest(
        mode = mode,
        sdkInt = sdkInt,
        usbDevices = devices,
        preferredUsbDeviceId = preferred,
        sourceFormat = source,
        dsdConvertedToPcm = dsd,
        forceSinkRetry = forceSinkRetry
    )

    private fun coordinator(backend: FakeBackend, debounceMillis: Long = 0L): AudioOutputCoordinator =
        AudioOutputCoordinator(
            backend = backend,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            debounceMillis = debounceMillis
        )

    private suspend fun AudioOutputCoordinator.await(
        predicate: (AudioOutputState) -> Boolean
    ): AudioOutputState = withTimeout(2_000) { state.first(predicate) }

    @Test
    fun strictRequestWidensLosslesslyAndReportsSystemAcceptance() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile(encoding = AudioEncoding.PCM_24BIT)) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(source = source(rate = 44_100, depth = 16)))
            val state = coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            assertEquals(AudioOutputMode.USB_BIT_PERFECT, state.mode)
            assertEquals(FallbackReason.NONE, state.fallbackReason)
            assertEquals(AudioEncoding.PCM_24BIT, state.acceptedProfile?.encoding)
            assertEquals(state.acceptedProfile, state.requestedProfile)
            assertEquals(1, state.profileRequestAttempts)
            assertEquals(0, state.profileRequestFailures)
            assertTrue(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(state))
            assertEquals(
                listOf("offered:7", "clear:7", "set:7:44100:PCM_24BIT"),
                backend.calls
            )
            assertTrue(state.activeBypasses.containsAll(DspFeature.entries))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun acceptedProfileIsNotEffectiveUntilTheSinkProviderReportsRealOutput() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            val state = coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            assertNull(state.effectiveOutput)

            val accepted = state.acceptedProfile!!
            coordinator.reportSinkConfigured(accepted.copy(sampleRateHz = 96_000))
            assertNull(coordinator.currentState().effectiveOutput)

            coordinator.reportSinkConfigured(accepted)
            assertEquals(accepted, coordinator.currentState().effectiveOutput)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun sinkTelemetryIsPublishedWithoutReplacingTheRoutingState() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            val telemetry = AudioSinkTelemetry(
                inputEncoding = AudioEncoding.FLOAT,
                outputEncoding = AudioEncoding.PCM_16BIT,
                sampleRateHz = 48_000,
                channelCount = 2,
                floatOutputEnabled = false,
                fallbackActive = true
            )
            coordinator.reportSinkTelemetry(telemetry)
            val state = coordinator.currentState()
            assertEquals(telemetry, state.sinkTelemetry)
            assertEquals(BitPerfectReadiness.PROFILE_REQUESTED, state.readiness)
            assertEquals(AudioEncoding.PCM_24BIT, state.acceptedProfile?.encoding)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun routingUpdateKeepsLastObservedSinkTelemetry() = runBlocking {
        val backend = FakeBackend().apply {
            offered = listOf(profile(), profile(rate = 96_000))
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            val telemetry = AudioSinkTelemetry(
                inputEncoding = AudioEncoding.PCM_16BIT,
                outputEncoding = AudioEncoding.PCM_16BIT,
                sampleRateHz = 44_100,
                channelCount = 2,
                floatOutputEnabled = false,
                fallbackActive = false
            )
            coordinator.reportSinkTelemetry(telemetry)

            coordinator.submit(request(source = source(rate = 96_000, depth = 24)))
            val updated = coordinator.await { it.sourceFormat?.sampleRateHz == 96_000 }

            assertEquals(telemetry, updated.sinkTelemetry)
            assertEquals(BitPerfectReadiness.PROFILE_REQUESTED, updated.readiness)
            assertEquals(96_000, updated.acceptedProfile?.sampleRateHz)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun applyNowReconcilesSynchronouslyBeforeADebouncedSubmissionCouldRun() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend, debounceMillis = 60_000)
        try {
            val state = coordinator.applyNow(request())
            assertEquals(BitPerfectReadiness.PROFILE_REQUESTED, state.readiness)
            assertEquals(AudioEncoding.PCM_24BIT, state.acceptedProfile?.encoding)
            assertTrue(backend.calls.contains("set:7:44100:PCM_24BIT"))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun strictRequestFallsBackWhenNoProfileMatchesOfferedCapabilities() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile(rate = 44_100, encoding = AudioEncoding.PCM_16BIT)) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(source = source(rate = 48_000, depth = 16)))
            val state = coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(FallbackReason.SAMPLE_RATE_NOT_SUPPORTED, state.fallbackReason)
            assertNull(state.acceptedProfile)
            assertNull(state.requestedProfile)
            assertEquals(0, state.profileRequestAttempts)
            assertTrue(ProfessionalAudioPolicy.isStrictMode(state.mode))
            assertTrue(backend.calls.none { it.startsWith("set:") })
            assertTrue(backend.calls.none { it.startsWith("clear:") })
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun strictRequestFailsClosedForDsdAndNeverRequestsPcmProfile() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile(rate = 2_822_400)) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(source = source(depth = 1, encoding = AudioEncoding.UNKNOWN, dsd = true)))
            val state = coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(FallbackReason.DSD_TO_PCM, state.fallbackReason)
            assertTrue(state.dsdConvertedToPcm)
            assertNull(state.acceptedProfile)
            assertFalse(ProfessionalAudioPolicy.isBitPerfectClaimAllowed(state))
            assertTrue(backend.calls.none { it.startsWith("set:") })
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun preAndroid14ReportsUnsupportedAndDoesNotTouchPlatform() = runBlocking {
        val backend = FakeBackend()
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(sdkInt = 33))
            val state = coordinator.await { it.readiness == BitPerfectReadiness.UNSUPPORTED }
            assertEquals(FallbackReason.ANDROID_TOO_OLD, state.fallbackReason)
            assertTrue(backend.calls.isEmpty())
            assertTrue(ProfessionalAudioPolicy.isStrictMode(state.mode))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun noUsbAndDisconnectHaveDistinctReasonsAndStayInStrictBypass() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(devices = emptyList()))
            val waiting = coordinator.await { it.readiness == BitPerfectReadiness.WAITING_FOR_USB }
            assertEquals(FallbackReason.NO_USB_OUTPUT, waiting.fallbackReason)
            assertTrue(ProfessionalAudioPolicy.isStrictMode(waiting.mode))
            assertTrue(backend.calls.isEmpty())

            coordinator.submit(request(devices = listOf(usb)))
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            coordinator.submit(request(devices = emptyList()))
            val disconnected = coordinator.await {
                it.readiness == BitPerfectReadiness.WAITING_FOR_USB && it.usbDevice == null
            }
            assertEquals(FallbackReason.DEVICE_DISCONNECTED, disconnected.fallbackReason)
            assertTrue(backend.calls.any { it == "clear:7" })
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun preferredUsbSelectionUsesLowestIdOnlyWhenNoPreferredIsRouted() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(devices = listOf(usb, usbOther), preferred = null))
            val fallbackSelection = coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            assertEquals(usbOther.id, fallbackSelection.usbDevice?.id)
            coordinator.submit(request(devices = listOf(usb, usbOther), preferred = usb.id))
            val routed = coordinator.await {
                it.readiness == BitPerfectReadiness.PROFILE_REQUESTED && it.usbDevice?.id == usb.id
            }
            assertEquals(7, routed.usbDevice?.id)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun rejectedOrThrowingSetCountsFailureAndLeavesStrictFallback() = runBlocking {
        val backend = FakeBackend().apply {
            offered = listOf(profile())
            acceptSet = false
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            val state = coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(FallbackReason.SINK_CONFIGURATION_FAILED, state.fallbackReason)
            assertEquals(1, state.profileRequestAttempts)
            assertEquals(1, state.profileRequestFailures)
            assertNull(state.acceptedProfile)
            assertNull(state.effectiveOutput)
            assertTrue(state.activeBypasses.contains(DspFeature.EQUALIZER))
            assertFalse(ProfessionalAudioPolicy.isBitPerfectClaimAllowed(state))
            assertTrue(backend.calls.contains("clear:7"))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun clearFailureFallsBackToClearAllAndRemovesOwnedProfile() = runBlocking {
        val backend = FakeBackend().apply {
            offered = listOf(profile())
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            backend.clearFailure = IllegalStateException("stale")
            coordinator.submit(request(mode = AudioOutputMode.SYSTEM_DEFAULT, source = source()))
            val state = coordinator.await { it.mode == AudioOutputMode.SYSTEM_DEFAULT }
            assertEquals(BitPerfectReadiness.UNKNOWN, state.readiness)
            assertTrue(state.activeBypasses.isEmpty())
            assertTrue(backend.calls.contains("clearAll"))
            assertEquals(1, state.profileClearFailures)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun rapidRequestsSerializeAndStaleRequestNeverPublishesItsState() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply {
            offered = listOf(profile(rate = 44_100), profile(rate = 96_000))
            firstSetGate = gate
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request(source = source(rate = 44_100, depth = 16)))
            assertTrue(backend.calls.contains("set:7:44100:PCM_24BIT"))
            coordinator.submit(request(source = source(rate = 96_000, depth = 24)))
            assertEquals(1, backend.acceptedSetCalls)
            gate.complete(Unit)
            val state = coordinator.await {
                it.readiness == BitPerfectReadiness.PROFILE_REQUESTED && it.sourceFormat?.sampleRateHz == 96_000
            }
            assertEquals(96_000, state.acceptedProfile?.sampleRateHz)
            assertEquals(2, state.profileRequestAttempts)
            assertEquals(2, backend.acceptedSetCalls)
            assertTrue(backend.calls.contains("set:7:96000:PCM_24BIT"))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun sinkConfigurationFailureKeepsStrictBypassAndClearsOwnership() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            coordinator.reportSinkConfigurationFailed("HAL rejected integer sink")
            val state = coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(FallbackReason.SINK_CONFIGURATION_FAILED, state.fallbackReason)
            assertEquals("HAL rejected integer sink", state.lastError)
            assertEquals(1, state.sinkConfigurationFailures)
            assertNull(state.acceptedProfile)
            assertNull(state.effectiveOutput)
            assertTrue(state.activeBypasses.contains(DspFeature.REPLAY_GAIN))
            assertFalse(ProfessionalAudioPolicy.isBitPerfectClaimAllowed(state))
            assertEquals(2, backend.calls.count { it == "clear:7" })
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun sinkFailureBeforeFastFollowUpRequestDoesNotSilentlyRetrySameProfile() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply {
            offered = listOf(profile())
            firstSetGate = gate
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            assertTrue(backend.calls.contains("set:7:44100:PCM_24BIT"))

            // Both calls happen while the first backend.setPreferredProfile is still suspended and
            // owning the coordinator lock. The failure must survive the queued follow-up request.
            coordinator.reportSinkConfigurationFailed("HAL rejected integer widening")
            coordinator.submit(request())
            assertEquals(1, backend.acceptedSetCalls)
            gate.complete(Unit)

            val state = coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(FallbackReason.SINK_CONFIGURATION_FAILED, state.fallbackReason)
            assertEquals("HAL rejected integer widening", state.lastError)
            assertEquals(1, state.sinkConfigurationFailures)
            assertEquals(1, backend.acceptedSetCalls)
            assertNull(state.acceptedProfile)
            assertNull(state.effectiveOutput)
            assertTrue(state.activeBypasses.contains(DspFeature.EQUALIZER))
            assertFalse(ProfessionalAudioPolicy.isBitPerfectClaimAllowed(state))
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun sinkFailureRemainsFallbackForSameFormatButAllowsRetryAfterFormatChange() = runBlocking {
        val backend = FakeBackend().apply {
            offered = listOf(profile(), profile(rate = 96_000))
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            coordinator.reportSinkConfigurationFailed("HAL rejected integer sink")
            coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }

            coordinator.submit(request())
            assertEquals(1, backend.acceptedSetCalls)
            assertEquals(BitPerfectReadiness.FALLBACK, coordinator.currentState().readiness)
            assertEquals(1, coordinator.currentState().sinkConfigurationFailures)

            coordinator.submit(request(source = source(rate = 96_000, depth = 24)))
            val retried = coordinator.await {
                it.readiness == BitPerfectReadiness.PROFILE_REQUESTED &&
                    it.sourceFormat?.sampleRateHz == 96_000
            }
            assertEquals(96_000, retried.acceptedProfile?.sampleRateHz)
            assertEquals(2, backend.acceptedSetCalls)
            assertEquals(FallbackReason.NONE, retried.fallbackReason)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun explicitSinkRetryRetriesSameFormatAfterUserRefresh() = runBlocking {
        val backend = FakeBackend().apply {
            offered = listOf(profile())
        }
        val coordinator = coordinator(backend)
        try {
            coordinator.submit(request())
            coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            backend.acceptSet = false
            coordinator.reportSinkConfigurationFailed("transient HAL failure")
            coordinator.await { it.readiness == BitPerfectReadiness.FALLBACK }
            assertEquals(1, backend.acceptedSetCalls)

            backend.acceptSet = true
            coordinator.submit(request(forceSinkRetry = true))
            val retried = coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
            assertEquals(FallbackReason.NONE, retried.fallbackReason)
            assertNull(retried.lastError)
            assertEquals(2, backend.acceptedSetCalls)
            assertEquals(1, retried.sinkConfigurationFailures)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun closeReleasesOwnedProfileAndIgnoresLaterRequests() = runBlocking {
        val backend = FakeBackend().apply { offered = listOf(profile()) }
        val coordinator = coordinator(backend)
        coordinator.submit(request())
        coordinator.await { it.readiness == BitPerfectReadiness.PROFILE_REQUESTED }
        coordinator.close()
        assertTrue(backend.calls.contains("clear:7"))
        val callCountAfterClose = backend.calls.size
        coordinator.submit(request(mode = AudioOutputMode.SYSTEM_DEFAULT))
        Thread.sleep(50)
        assertEquals(callCountAfterClose, backend.calls.size)
    }
}
