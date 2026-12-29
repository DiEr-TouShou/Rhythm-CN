// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

internal object OverlayMotion {
    // Hold both ends briefly. Deriving travel from playback time makes seeking
    // and resuming deterministic, including when the next line is identical.
    fun progress(time: Long, start: Long, end: Long): Float {
        if (end <= start) return 0f
        val hold = minOf(400L, (end - start) / 8)
        return ((time - start - hold).toFloat() / (end - start - 2 * hold)).coerceIn(0f, 1f)
    }

    fun origin(viewport: Float, content: Float, progress: Float, rtl: Boolean): Float {
        val space = viewport - content
        return if (space >= 0f) space / 2f else space * (if (rtl) 1f - progress else progress)
    }

    fun stripWidth(screen: Int, maximum: Int, offset: Int): Int =
        minOf(maximum, screen - 2 * kotlin.math.abs(offset)).coerceAtLeast(1)

    fun horizontalOffset(screen: Int, width: Int, desired: Int): Int {
        val limit = ((screen - width) / 2).coerceAtLeast(0)
        return desired.coerceIn(-limit, limit)
    }
}
