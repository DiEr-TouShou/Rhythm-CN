// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import androidx.media3.common.Player
import chromahub.rhythm.app.shared.data.model.LyricsData
import chromahub.rhythm.app.shared.presentation.components.lyrics.LyricsSyncEngine
import chromahub.rhythm.app.shared.presentation.components.lyrics.SyncLine
import chromahub.rhythm.app.util.LyricsDisplayPipeline
import chromahub.rhythm.app.util.LyricsDisplayRules
import chromahub.rhythm.app.util.LyricsDisplaySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import chromahub.rhythm.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

// APlayer DesktopLyricOverlay interaction model, hosted by Rhythm's playback service.
internal class DesktopLyrics(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: () -> Player?,
    private val showTranslation: () -> Boolean
) : SharedPreferences.OnSharedPreferenceChangeListener {
    companion object {
        const val SUNG = 0xFF78FFE2.toInt()
        const val WAITING = 0xFFFFFFFF.toInt()
        const val SECONDARY = 0xFFE3EDF9.toInt()
        fun prefs(context: Context) = context.getSharedPreferences("desktop_lyrics", Context.MODE_PRIVATE)
    }

    private val prefs = prefs(context)
    private var relay: Job? = null
    private fun relayOn() = prefs.getBoolean("lyricon", false)
    private fun overlayOn() = (desktopOn() || statusOn()) && Settings.canDrawOverlays(context)

    private val power = context.getSystemService(android.os.PowerManager::class.java)
    private val manager = context.getSystemService(WindowManager::class.java)
    private val density get() = context.resources.displayMetrics.density
    private fun dp(n: Int) = (density * n).toInt()
    private val clock = DesktopPlaybackClock()
    fun resetClock() = clock.reset()
    private var job: Job? = null
    private var panel: View? = null
    private var strip: View? = null
    private fun desktopOn() = prefs.getBoolean("enabled", false)
    private fun statusOn() = prefs.getBoolean("status_enabled", false)

    private fun placeStrip(view: View, params: WindowManager.LayoutParams) {
        val screen = context.resources.displayMetrics
        val maxWidth = minOf(dp(520), (screen.widthPixels * .84f).toInt())
        // Keep the window bounds independent of the lyric, even for very short lines.
        params.x = OverlayMotion.horizontalOffset(screen.widthPixels, minOf(maxWidth, dp(48)), dp(prefs.getInt("status_x", 0)))
        params.width = OverlayMotion.stripWidth(screen.widthPixels, maxWidth, params.x)
        params.y = dp(prefs.getInt("status_y", 42)).coerceIn(0,
            (screen.heightPixels - maxOf(view.height, dp(36))).coerceAtLeast(0))
        if (view.isAttachedToWindow) manager.updateViewLayout(view, params)
    }

    private fun detach() {
        panel?.let { runCatching { manager.removeViewImmediate(it) } }
        strip?.let { runCatching { manager.removeViewImmediate(it) } }
        panel = null
        strip = null
    }

    private var songId: String? = null
    private var source: LyricsData? = null
    private var lines = emptyList<SyncLine>()
    private var parsing: Job? = null
    private var rulesJob: Job? = null
    private val displaySettings = LyricsDisplaySettings.getInstance(context.applicationContext)
    private var displayRules: LyricsDisplayRules = displaySettings.rules.value

    fun submit(id: String, data: LyricsData?) {
        if (songId == id && source == data) return
        songId = id
        source = data
        lines = emptyList()
        parseSource()
    }

    private fun parseSource() {
        parsing?.cancel()
        val data = source ?: return
        if (!relayOn() && !overlayOn()) return
        parsing = scope.launch {
            lines = withContext(Dispatchers.Default) {
                runCatching { DesktopTimeline.parse(data, displayRules) }.getOrDefault(emptyList())
            }
        }
    }

    fun start() {
        prefs.registerOnSharedPreferenceChangeListener(this)
        // Reparse the overlay/status-bar lyrics whenever the display rules change.
        rulesJob = scope.launch {
            displaySettings.rules.collect { rules ->
                displayRules = rules
                if (source != null) {
                    lines = emptyList()
                    parseSource()
                }
            }
        }
        refresh()
    }

    fun stop() {
        parsing?.cancel()
        rulesJob?.cancel()
        rulesJob = null
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        relay?.cancel()
        relay = null
        remove()
    }

    private fun remove() {
        job?.cancel()
        resetClock()
        detach()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        when (key) {
            "y" -> Unit
            "status_x", "status_y" -> strip?.let {
                runCatching { placeStrip(it, it.layoutParams as WindowManager.LayoutParams) }
            }
            else -> refresh()
        }
    }

    fun refresh() {
        remove()
        if (!relayOn()) {
            relay?.cancel()
            relay = null
            if (!overlayOn()) return
        }
        if (lines.isEmpty() && parsing?.isActive != true) parseSource()
        if (relayOn() && relay?.isActive != true) relay = scope.launch {
            relayLyrics(context.applicationContext, player, { prefs.getInt("offset", 0) }) { id ->
                if (songId == id) lines else emptyList()
            }
        }
        if (!overlayOn()) return
        val locked = prefs.getBoolean("locked", false)
        val size = prefs.getInt("size", 20)
        val height = context.resources.displayMetrics.heightPixels
        val params = WindowManager.LayoutParams(
            minOf(dp(480), context.resources.displayMetrics.widthPixels - dp(24)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                (if (locked) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (height * prefs.getFloat("y", .22f)).toInt()
            if (locked) alpha = .78f
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.TRANSPARENT)
        }
        val effects = OverlayTarget.DESKTOP.load(prefs)
        val current = OverlayLine(context, size, prefs.getInt("waiting", WAITING), effects, prefs.getInt("sung", SUNG))
        val next = OverlayLine(context, size - 4, prefs.getInt("secondary", SECONDARY), effects)
        for (label in listOf(current, next)) {
            box.addView(label, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val showDesktop = desktopOn()
        val showStatus = statusOn()
        val status = OverlayLine(context, prefs.getInt("status_size", 15),
            prefs.getInt("status_color", WAITING), OverlayTarget.STATUS.load(prefs))
        val topParams = WindowManager.LayoutParams(
            dp(24), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            alpha = .78f
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        val offset = prefs.getInt("offset", 0)
        if (showDesktop && !locked) {
            val tools = LinearLayout(context).apply { gravity = Gravity.CENTER }
            box.addView(tools)
            fun button(label: String, action: () -> Unit) {
                tools.addView(TextView(context).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setShadowLayer(2f * density, 0f, density, Color.BLACK)
                    textSize = 14f
                    gravity = Gravity.CENTER
                    minWidth = dp(54)
                    minHeight = dp(38)
                    setOnClickListener { action() }
                })
            }
            button("A−") { prefs.edit().putInt("size", (size - 2).coerceAtLeast(14)).apply() }
            button("A+") { prefs.edit().putInt("size", (size + 2).coerceAtMost(36)).apply() }
            button(context.getString(R.string.desktop_lock)) {
                prefs.edit().putBoolean("locked", true).apply()
                android.widget.Toast.makeText(context, R.string.desktop_unlock_tip, android.widget.Toast.LENGTH_LONG).show()
            }
            button(context.getString(R.string.desktop_close)) { prefs.edit().putBoolean("enabled", false).apply() }
            val hide = Runnable { tools.visibility = View.GONE }
            fun showTools() {
                tools.removeCallbacks(hide)
                tools.visibility = View.VISIBLE
                tools.postDelayed(hide, 3500)
            }
            showTools()
            var start = 0f
            box.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { showTools(); start = event.rawY - params.y }
                    MotionEvent.ACTION_MOVE -> {
                        params.y = (event.rawY - start).toInt().coerceIn(0, (height - box.height - dp(48)).coerceAtLeast(0))
                        runCatching { manager.updateViewLayout(box, params) }
                    }
                    MotionEvent.ACTION_UP -> prefs.edit().putFloat("y", params.y.toFloat() / height).apply()
                }
                true
            }
        }
        job = scope.launch {
            var permissionCheck = 0L
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now >= permissionCheck) {
                    if (!Settings.canDrawOverlays(context)) break
                    permissionCheck = now + 1500
                }
                val playback = player()
                val foreground = chromahub.rhythm.app.RhythmApplication.isUiForeground.value
                val desktopVisible = showDesktop && !foreground
                if ((!desktopVisible && !showStatus) || !power.isInteractive ||
                    playback == null || !playback.isPlaying) {
                    resetClock()
                    detach()
                    delay(if (power.isInteractive) 150L else 1000L)
                    continue
                }
                if (!desktopVisible && panel != null) {
                    runCatching { manager.removeViewImmediate(box) }
                    panel = null
                }
                val frameNs = if (desktopVisible) awaitFrame() else System.nanoTime()
                val item = playback.currentMediaItem
                val matched = item?.mediaId == songId
                val timeline = if (matched) lines else emptyList()
                val time = clock.position(
                    item?.mediaId, playback.currentPosition, frameNs, playback.playbackParameters.speed
                ) + offset
                val index = LyricsSyncEngine.resolveLineIndex(timeline, time)
                val line = timeline.getOrNull(index)
                val following = timeline.getOrNull(index + 1)
                val title = item?.mediaMetadata?.title?.toString().orEmpty()
                val text = line?.text ?: title
                val progress = if (line != null) OverlayMotion.progress(time, line.startMs,
                    following?.startMs ?: line.effectiveEndMs) else 0f
                if (desktopVisible) {
                    val cursor = line?.let { DesktopTimeline.cursor(it, time) } ?: 0f
                    val travel = if (line != null && !line.autoAligned && line.words.size > 1)
                        (cursor / text.length.coerceAtLeast(1)).coerceIn(0f, 1f) else progress
                    current.show(text, travel, cursor)
                    val secondary = line?.translation?.takeIf { showTranslation() && it.isNotBlank() }
                        ?: following?.text
                        ?: if (matched && timeline.isEmpty()) {
                            LyricsDisplayPipeline.filterPlainText(source?.plainLyrics.orEmpty(), displayRules)
                                .lineSequence()
                                .firstOrNull { it.isNotBlank() }
                                .orEmpty()
                        } else ""
                    next.show(secondary, progress)
                    next.visibility = if (secondary.isBlank()) View.GONE else View.VISIBLE
                    if (panel == null) {
                        if (runCatching { manager.addView(box, params) }.isFailure) {
                            prefs.edit().putBoolean("enabled", false).apply()
                            return@launch
                        }
                        panel = box
                    }
                }
                if (showStatus) {
                    status.show(text, progress)
                    if (strip == null) {
                        if (runCatching {
                            placeStrip(status, topParams)
                            manager.addView(status, topParams)
                        }.isFailure) {
                            prefs.edit().putBoolean("status_enabled", false).apply()
                            return@launch
                        }
                        strip = status
                    }
                }
                if (!desktopVisible) {
                    if (showStatus && status.isOverflowing) awaitFrame() else delay(60)
                }
            }
            remove()
        }
    }
}
