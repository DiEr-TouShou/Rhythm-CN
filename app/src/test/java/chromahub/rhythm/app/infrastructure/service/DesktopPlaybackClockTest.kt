package chromahub.rhythm.app.infrastructure.service

import org.junit.Assert.*
import org.junit.Test

class DesktopPlaybackClockTest {
    private val clock = DesktopPlaybackClock()
    private fun at(ms: Long, sample: Long, speed: Float = 1f, id: String = "a") =
        clock.position(id, sample, ms * 1_000_000L, speed)

    @Test fun interpolatesOncePerSecondSamplesAtDisplayRate() {
        for (frame in 0..360) {
            val now = frame * 1000L / 120
            assertEquals(5000 + now, at(now, 5000 + now / 1000 * 1000))
        }
    }

    @Test fun followsSpeedSeekAndTrackChanges() {
        assertEquals(1000L, at(0, 1000))
        assertEquals(1750L, at(500, 1000, 1.5f))
        clock.reset()
        assertEquals(1650L, at(510, 1650))
        assertEquals(12000L, at(520, 12000))
        assertEquals(0L, at(530, 0, id = "b"))
    }

    @Test fun ignoresSmallJitterAndBoundsStalls() {
        at(0, 1000)
        val a = at(100, 1100)
        assertTrue(at(116, 1098) > a)
        val stopped = at(1700, 1098)
        assertEquals(stopped, at(2300, 1098))
        assertEquals(3400L, at(2400, 3400))
    }
}
