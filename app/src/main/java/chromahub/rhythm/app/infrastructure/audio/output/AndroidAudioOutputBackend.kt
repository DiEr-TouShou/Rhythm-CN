/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Android 14+ adapter for [AudioOutputCoordinator]. It is the only class that calls
 * `setPreferredMixerAttributes` / `clearPreferredMixerAttributes` for Rhythm's USB mixer profile.
 *
 * Android documents these APIs as a request for a mixer behavior; acceptance reports the system's
 * selected profile, not proof that every sample reaches the DAC bit-identically. V1 therefore never
 * labels acceptance as end-to-end verification and never manipulates system volume to imply it.
 */
class AndroidAudioOutputBackend(context: Context) : AudioOutputBackend {
    private val appContext = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val knownDevices = ConcurrentHashMap<Int, AudioDeviceInfo>()
    private val mediaAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    override suspend fun offeredProfiles(deviceId: Int): List<AudioMixerProfile> = withContext(Dispatchers.IO) {
        if (!supportsMixerApi()) return@withContext emptyList()
        val manager = audioManager ?: return@withContext emptyList()
        val device = resolveDevice(deviceId) ?: return@withContext emptyList()
        return@withContext runCatching {
            manager.getSupportedMixerAttributes(device).mapNotNull { it.toProfile() }
        }.onFailure { Log.w(TAG, "Unable to read supported USB mixer profiles", it) }
            .getOrDefault(emptyList())
    }

    override suspend fun setPreferredProfile(deviceId: Int, profile: AudioMixerProfile): Boolean = withContext(Dispatchers.IO) {
        if (!supportsMixerApi() || !profile.bitPerfect) return@withContext false
        val manager = audioManager ?: return@withContext false
        val device = resolveDevice(deviceId) ?: return@withContext false
        return@withContext try {
            val attributes = profile.toPlatformMixerAttributes()
            val accepted = manager.setPreferredMixerAttributes(mediaAttributes, device, attributes)
            if (accepted) knownDevices[deviceId] = device
            Log.i(TAG, "USB mixer request on ${device.productName}: ${profile.sampleRateHz} Hz / " +
                "${profile.channelCount}ch / ${profile.encoding} -> accepted=$accepted")
            accepted
        } catch (e: Exception) {
            Log.w(TAG, "USB mixer request failed", e)
            false
        }
    }

    override suspend fun clearPreferredProfile(deviceId: Int) {
        if (!supportsMixerApi()) return
        withContext(Dispatchers.IO) {
            val manager = audioManager ?: return@withContext
            val device = resolveDevice(deviceId) ?: knownDevices[deviceId] ?: return@withContext
            try {
                manager.clearPreferredMixerAttributes(mediaAttributes, device)
                knownDevices.remove(deviceId)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to clear preferred USB mixer profile", e)
                throw e
            }
        }
    }

    override suspend fun clearAllPreferredProfiles() {
        if (!supportsMixerApi()) return
        withContext(Dispatchers.IO) {
            val manager = audioManager ?: return@withContext
            val devices = LinkedHashMap<Int, AudioDeviceInfo>()
            try {
                manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { devices[it.id] = it }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to enumerate outputs while clearing preferred mixer profiles", e)
            }
            devices.putAll(knownDevices)
            var firstFailure: Exception? = null
            devices.values.filter { isUsbOutput(it.type) }.forEach { device ->
                try {
                    manager.clearPreferredMixerAttributes(mediaAttributes, device)
                    knownDevices.remove(device.id)
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to clear preferred USB mixer profile", e)
                    if (firstFailure == null) firstFailure = e
                }
            }
            firstFailure?.let { throw it }
        }
    }

    private fun supportsMixerApi(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    private fun resolveDevice(deviceId: Int): AudioDeviceInfo? {
        if (!supportsMixerApi()) return null
        val manager = audioManager ?: return null
        return runCatching {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == deviceId }
        }.getOrNull()?.also { knownDevices[deviceId] = it } ?: knownDevices[deviceId]
    }

    private fun isUsbOutput(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun AudioMixerAttributes.toProfile(): AudioMixerProfile? {
        val encoding = AudioEncoding.fromMedia3Encoding(format.encoding)
        if (encoding == AudioEncoding.UNKNOWN || format.sampleRate <= 0 || format.channelCount <= 0) return null
        return AudioMixerProfile(
            sampleRateHz = format.sampleRate,
            channelCount = format.channelCount,
            encoding = encoding,
            bitPerfect = mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun AudioMixerProfile.toPlatformMixerAttributes(): AudioMixerAttributes {
        val channelMask = if (channelCount == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_DEFAULT
        val format = AudioFormat.Builder()
            .setEncoding(encoding.media3Encoding)
            .setSampleRate(sampleRateHz)
            .setChannelMask(channelMask)
            .build()
        return AudioMixerAttributes.Builder(format)
            .setMixerBehavior(AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)
            .build()
    }

    private companion object {
        const val TAG = "AndroidAudioOutputBackend"
    }
}
