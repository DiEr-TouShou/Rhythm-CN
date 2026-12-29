/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.shared.presentation.components.lyrics

import android.util.Log
import androidx.compose.runtime.*
import chromahub.rhythm.app.BuildConfig
import chromahub.rhythm.app.infrastructure.service.DesktopPlaybackClock
import chromahub.rhythm.app.infrastructure.service.MediaPlaybackService
import kotlinx.coroutines.delay

@Stable
internal class LyricsPlaybackClock(
    private val timeMs: LongState,
    private val offsetMs: State<Long>
) {
    val value: Long get() = timeMs.longValue + offsetMs.value
}

/** Use the desktop interpolator, allowing for stale MediaController readings on fallback. */
internal class LyricsClockCore(initialMs: Long) {
    private val clock = DesktopPlaybackClock(snapThresholdMs = 2000L, stallTimeoutNs = 2_000_000_000L)
    private var last = initialMs
    private var pausedAt: Long? = null

    fun onFrame(
        targetMs: Long,
        frameNs: Long,
        playing: Boolean,
        speed: Float = 1f,
        discontinuity: Boolean = false
    ): Long {
        val target = targetMs.coerceAtLeast(0L)
        if (discontinuity) {
            clock.reset()
            last = target
            pausedAt = null
        }
        if (playing) {
            pausedAt = null
            last = clock.position(null, target, frameNs, speed)
        } else {
            clock.reset()
            // Ignore the first coarse pause snapshot. A seek event still takes effect immediately.
            val since = pausedAt ?: frameNs.also { pausedAt = it }
            if (target >= last || frameNs - since >= 300_000_000L) last = target
        }
        return last
    }
}

private class ClockOwner(initial: Long) {
    val time = mutableLongStateOf(initial)
    var readers by mutableIntStateOf(0)
}

private val LocalLyricsClock = staticCompositionLocalOf<ClockOwner?> { null }

/** Both the underlying panel and the full-screen overlay observe one unadjusted position. */
@Composable
internal fun ProvideLyricsClock(
    songId: String?,
    playing: Boolean,
    position: () -> Long,
    content: @Composable () -> Unit
) {
    val owner = remember(songId) { ClockOwner(position()) }
    RunLyricsClock(owner, songId, playing, position)
    CompositionLocalProvider(LocalLyricsClock provides owner, content = content)
}

@Composable
private fun RunLyricsClock(owner: ClockOwner, songId: String?, playing: Boolean, position: () -> Long) {
    val latestPosition by rememberUpdatedState(position)
    if (owner.readers == 0) return
    val core = remember(owner) { LyricsClockCore(owner.time.longValue) }
    LaunchedEffect(owner, playing) {
        var generation = MediaPlaybackService.instanceForWidgetAndLyricsOnly?.lyricDiscontinuity
        var lastReport = 0L
        var frames = 0
        var maxStep = 0L
        var held = 0
        var previous = owner.time.longValue
        while (true) {
            val now = if (playing) withFrameNanos { it } else System.nanoTime()
            val service = MediaPlaybackService.instanceForWidgetAndLyricsOnly
            val sample = service?.lyricPositionMs(songId)
            val changed = generation != service?.lyricDiscontinuity
            generation = service?.lyricDiscontinuity
            val next = core.onFrame(sample ?: latestPosition(), now, playing,
                service?.lyricSpeed ?: 1f, changed)
            owner.time.longValue = next
            if (BuildConfig.DEBUG && playing) {
                if (!changed && frames > 0) {
                    maxStep = maxOf(maxStep, kotlin.math.abs(next - previous))
                    if (next == previous) held++
                }
                previous = next
                frames++
                if (now - lastReport >= 1_000_000_000L) {
                    Log.d("LyricsClock", "readers=${owner.readers} frames=$frames held=$held maxStep=$maxStep direct=${sample != null}")
                    frames = 0
                    held = 0
                    maxStep = 0L
                    lastReport = now
                }
            }
            if (!playing) delay(80)
        }
    }
}

@Composable
internal fun rememberLyricsPlaybackClock(
    positionMs: Long,
    isPlaying: Boolean,
    syncOffsetMs: Long = 0L,
    resetKey: Any? = null,
    positionProvider: (() -> Long)? = null,
): LyricsPlaybackClock {
    val owner = LocalLyricsClock.current ?: run {
        val standalone = remember(resetKey) { ClockOwner(positionMs) }
        RunLyricsClock(standalone, null, isPlaying) { positionProvider?.invoke() ?: positionMs }
        standalone
    }
    DisposableEffect(owner) {
        owner.readers++
        onDispose { owner.readers-- }
    }
    val offset = rememberUpdatedState(syncOffsetMs)
    return remember(owner) { LyricsPlaybackClock(owner.time, offset) }
}
