package chromahub.rhythm.app.infrastructure.service

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayMotionTest {
    @Test fun holdsEndsOfLongCreditsAndTracksSeeks() {
        val samples = listOf(0L, 1000L, 1400L, 3000L, 4600L, 5000L, 5800L, 3000L)
        assertEquals(listOf(0f, 0f, 0f, .5f, 1f, 1f, 1f, .5f),
            samples.map { OverlayMotion.progress(it, 1000L, 5000L) })
    }

    @Test fun invalidOrVeryShortIntervalDoesNotDivideByZero() {
        assertEquals(0f, OverlayMotion.progress(50, 50, 50), 0f)
        assertEquals(1f, OverlayMotion.progress(51, 50, 51), 0f)
    }

    @Test fun longLinesTravelFromFirstEdgeToLast() {
        assertEquals(-300f, OverlayMotion.origin(100f, 400f, 1f, false), 0f)
        assertEquals(-150f, OverlayMotion.origin(100f, 400f, .5f, false), 0f)
        assertEquals(-300f, OverlayMotion.origin(100f, 400f, 0f, true), 0f)
        assertEquals(0f, OverlayMotion.origin(100f, 400f, 1f, true), 0f)
        assertEquals(25f, OverlayMotion.origin(100f, 50f, .7f, false), 0f)
    }

    @Test fun stripIsSymmetricAroundTheChosenCenter() {
        assertEquals(84, OverlayMotion.stripWidth(100, 84, 0))
        assertEquals(84, OverlayMotion.stripWidth(100, 84, 5))
        assertEquals(60, OverlayMotion.stripWidth(100, 84, -20))
        assertEquals(60, OverlayMotion.stripWidth(100, 84, 20))
    }

    @Test fun statusLineRemainsInsideScreen() {
        assertEquals(8, OverlayMotion.horizontalOffset(100, 84, 60))
        assertEquals(-8, OverlayMotion.horizontalOffset(100, 84, -50))
        assertEquals(4, OverlayMotion.horizontalOffset(100, 12, 4))
    }
}
