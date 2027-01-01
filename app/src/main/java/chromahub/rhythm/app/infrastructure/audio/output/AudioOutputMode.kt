/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

/**
 * Persisted audio output strategy. Storage values are stable and intentionally separate from
 * removed legacy values (`default`, `system`, `app`); [fromStored] migrates those in memory.
 */
enum class AudioOutputMode(val storageValue: String) {
    SYSTEM_DEFAULT("system_default"),
    SYSTEM_FORCED("system_forced"),
    /** Request Android's system-provided bit-perfect mixer profile for a USB output. */
    USB_BIT_PERFECT("usb_bit_perfect");

    companion object {
        const val LEGACY_DEFAULT = "default"
        const val LEGACY_SYSTEM = "system"
        const val LEGACY_APP = "app"

        fun fromStored(raw: String?): AudioOutputMode = when (raw?.trim()?.lowercase()) {
            null, "", LEGACY_DEFAULT, SYSTEM_DEFAULT.storageValue -> SYSTEM_DEFAULT
            LEGACY_SYSTEM, SYSTEM_FORCED.storageValue -> SYSTEM_FORCED
            LEGACY_APP, USB_BIT_PERFECT.storageValue -> USB_BIT_PERFECT
            // Unknown values fail safe to system routing and never enable a professional request.
            else -> SYSTEM_DEFAULT
        }

        fun isKnown(raw: String?): Boolean {
            val value = raw?.trim()?.lowercase() ?: return false
            return value in setOf(
                LEGACY_DEFAULT, LEGACY_SYSTEM, LEGACY_APP,
                SYSTEM_DEFAULT.storageValue, SYSTEM_FORCED.storageValue, USB_BIT_PERFECT.storageValue
            )
        }
    }
}
