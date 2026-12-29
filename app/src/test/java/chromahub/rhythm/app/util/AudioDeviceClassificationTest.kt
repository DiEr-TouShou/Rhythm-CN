/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.util

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AudioDeviceClassificationTest {

    @Test
    fun recognizesBluetoothMediaOutputsWithoutMisclassifyingLocalDevices() {
        assertTrue(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertTrue(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertTrue(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_HEARING_AID))
        assertFalse(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertFalse(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertFalse(AudioDeviceManager.isBluetoothOutput(AudioDeviceInfo.TYPE_USB_HEADSET))
    }

    @Test
    fun classifyDeviceType_handlesUsbBluetoothWiredAndSpeaker() {
        assertEquals("Speaker", AudioDeviceManager.classifyDeviceType(AudioDeviceManager.DEVICE_SPEAKER))
        assertEquals("Wired Headset", AudioDeviceManager.classifyDeviceType(AudioDeviceManager.DEVICE_WIRED_HEADSET))
        assertEquals("Bluetooth", AudioDeviceManager.classifyDeviceType("${AudioDeviceManager.DEVICE_BLUETOOTH_PREFIX}sony_wh1000xm5"))
        assertEquals("USB Audio", AudioDeviceManager.classifyDeviceType("${AudioDeviceManager.DEVICE_USB_PREFIX}fiio_ka13"))
        assertEquals("Unknown", AudioDeviceManager.classifyDeviceType("other_output"))
    }
}
