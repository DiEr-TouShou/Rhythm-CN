// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

import android.content.Context
import android.util.Log
import androidx.media3.common.Player
import chromahub.rhythm.app.BuildConfig
import chromahub.rhythm.app.shared.presentation.components.lyrics.SyncLine
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.isDisconnected
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Media3 reads stay on the service main dispatcher. Send the timeline only on changes.
internal suspend fun relayLyrics(
    context: Context, player: () -> Player?, readOffset: () -> Int, linesFor: (String) -> List<SyncLine>
) {
    val provider = runCatching { LyriconFactory.createProvider(context) }.getOrNull() ?: return
    try {
        var sentId: String? = null
        var sentLines: List<SyncLine>? = null
        var sentOffset = 0
        var nextRegistration = 0L
        var playing = false
        while (true) {
            val current = player()
            val item = current?.currentMediaItem
            if (current == null || item == null || !current.isPlaying) {
                if (playing) provider.player.setPlaybackState(false)
                playing = false
                sentId = null
                delay(500)
                continue
            }
            if (provider.service.connectionStatus.isDisconnected()) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now >= nextRegistration) {
                    provider.register()
                    nextRegistration = now + 30_000
                }
                sentId = null
                playing = false
                delay(500)
                continue
            }
            if (!provider.service.isActive) {
                delay(500)
                continue
            }
            nextRegistration = 0L
            val offset = readOffset()
            val id = item.mediaId
            val lines = linesFor(id)
            if (!playing) playing = provider.player.setPlaybackState(true)
            if (sentId != id || sentLines !== lines || sentOffset != offset) {
                val duration = current.duration.coerceAtLeast(0)
                val ok = withContext(Dispatchers.IO) {
                    val lyrics = lines.map {
                        val begin = (it.startMs - offset).coerceAtLeast(0)
                        val end = (it.effectiveEndMs - offset).coerceAtLeast(begin + 1)
                        RichLyricLine(begin = begin, end = end, duration = end - begin,
                            text = it.text, translation = it.translation)
                    }
                    provider.player.setSong(Song(id = id, name = item.mediaMetadata.title?.toString(),
                        artist = item.mediaMetadata.artist?.toString(), duration = duration, lyrics = lyrics))
                }
                if (BuildConfig.DEBUG) Log.d("RhythmLyricon", "sent=$ok lines=${lines.size}")
                if (ok) {
                    sentOffset = offset
                    sentId = id
                    sentLines = lines
                }
            }
            provider.player.setPosition(current.currentPosition.coerceAtLeast(0))
            delay(500)
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        Log.w("RhythmLyricon", "Lyric relay stopped", error)
    } finally {
        // Disconnect alone leaves the last timeline cached in Lyricon subscribers.
        if (provider.service.isActive) {
            runCatching { provider.player.sendText("") }
                .onFailure { Log.w("RhythmLyricon", "Could not clear lyrics", it) }
        }
        runCatching { provider.destroy() }.onFailure { Log.w("RhythmLyricon", "Disconnect failed", it) }
    }
}
