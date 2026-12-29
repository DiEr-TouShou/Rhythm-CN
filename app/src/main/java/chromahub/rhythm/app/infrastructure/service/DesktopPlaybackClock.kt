// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

/**
 * The audio renderer may report the same position for many display frames.
 * Advance with monotonic frame time and correct the phase only on a fresh sample.
 * Explicit discontinuities (including short seeks) reset the clock in the player listener.
 */
internal class DesktopPlaybackClock(
    private val snapThresholdMs: Long = 250L,
    private val stallTimeoutNs: Long = 1_500_000_000L
) {
    private var lastFrameNs = Long.MIN_VALUE
    private var lastSampleNs = 0L
    private var lastSampleMs = 0L
    private var positionMs = 0.0
    private var correctionMs = 0.0
    private var track: String? = null

    fun reset() {
        lastFrameNs = Long.MIN_VALUE
    }

    fun position(id: String?, sampleMs: Long, frameNs: Long, speed: Float): Long {
        if (lastFrameNs == Long.MIN_VALUE || id != track || frameNs < lastFrameNs) {
            track = id
            lastSampleMs = sampleMs
            lastSampleNs = frameNs
            lastFrameNs = frameNs
            positionMs = sampleMs.toDouble()
            correctionMs = 0.0
            return sampleMs
        }

        val elapsed = (frameNs - lastFrameNs) / 1_000_000.0 * speed
        lastFrameNs = frameNs
        // Do not run indefinitely if a player stalls without announcing buffering.
        if (sampleMs == lastSampleMs && frameNs - lastSampleNs > stallTimeoutNs) {
            return positionMs.toLong()
        }
        val predicted = positionMs + elapsed
        if (sampleMs != lastSampleMs) {
            val error = sampleMs - predicted
            correctionMs = error
            lastSampleMs = sampleMs
            lastSampleNs = frameNs
            if (kotlin.math.abs(error) > snapThresholdMs) {
                positionMs = sampleMs.toDouble()
                correctionMs = 0.0
                return sampleMs
            }
        }
        // A late audio sample must not make the highlighted text move backwards.
        val step = correctionMs.coerceIn(-elapsed * .1, elapsed * .1)
        positionMs = predicted + step
        correctionMs -= step
        return positionMs.toLong()
    }
}
