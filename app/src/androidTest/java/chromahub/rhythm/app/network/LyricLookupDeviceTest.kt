package chromahub.rhythm.app.network

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LyricLookupDeviceTest {
    @Test fun queryAndRestore() {
        val args = InstrumentationRegistry.getArguments()
        val title = args.getString("track")
        val artist = args.getString("singer")
        assumeTrue("Supply track and singer for an opt-in live lookup", title != null && artist != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "test-" + java.util.UUID.randomUUID()
        runBlocking {
            val hits = ManualLyrics.search(true, title!!, artist!!, 250000)
            assertTrue("No matches", hits.isNotEmpty())
            val best = hits.first()
            assertEquals(ManualLyrics.simplified(title), best.title)
            val lyrics = ManualLyrics.preview(best)
            assertTrue("Missing timestamps", lyrics.hasSyncedLyrics())
            try {
                PickedLyrics.set(context, id, lyrics)
                assertEquals(lyrics, PickedLyrics.get(context, id))
            } finally {
                PickedLyrics.set(context, id, null)
            }
            assertNull(PickedLyrics.get(context, id))
            android.util.Log.i("RhythmLookupTest", "matches=" + hits.size + " duration=" + best.durationMs +
                " timed lines=" + lyrics.syncedLyrics.orEmpty().lineSequence().count { it.startsWith("[0") })
        }
    }
}
