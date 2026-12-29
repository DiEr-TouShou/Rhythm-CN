// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.shared.presentation.components.lyrics

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chromahub.rhythm.app.R
import chromahub.rhythm.app.infrastructure.service.DesktopLyrics
import chromahub.rhythm.app.infrastructure.service.OverlayLine
import chromahub.rhythm.app.infrastructure.service.OverlayTarget
import kotlin.math.roundToInt

@Composable
internal fun StatusLyricsDialog(
    prefs: SharedPreferences, active: Boolean, toggle: (Boolean) -> Unit, close: () -> Unit
) {
    val screen = LocalConfiguration.current
    val limit = (screen.screenWidthDp / 2 - 12).coerceAtLeast(1)
    val bottom = (screen.screenHeightDp - 40).coerceAtLeast(42)
    var x by remember { mutableIntStateOf(prefs.getInt("status_x", 0)) }
    var y by remember { mutableIntStateOf(prefs.getInt("status_y", 42)) }
    var size by remember { mutableIntStateOf(prefs.getInt("status_size", 15)) }
    var color by remember { mutableIntStateOf(prefs.getInt("status_color", DesktopLyrics.WAITING)) }
    var effects by remember { mutableStateOf(OverlayTarget.STATUS.load(prefs)) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.status_lyrics), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(active, onCheckedChange = toggle)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.status_position_hint), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(16.dp))
                    PositionControl(R.string.status_horizontal, x.coerceIn(-limit, limit), -limit, limit) {
                        x = it
                        prefs.edit().putInt("status_x", it).apply()
                    }
                    PositionControl(R.string.status_vertical, y.coerceIn(0, bottom), 0, bottom) {
                        y = it
                        prefs.edit().putInt("status_y", it).apply()
                    }
                    Text(stringResource(R.string.desktop_font) + "  " + size)
                    Slider(size.toFloat(), { size = it.roundToInt() }, valueRange = 10f..24f, steps = 13,
                        onValueChangeFinished = { prefs.edit().putInt("status_size", size).apply() })
                    val sample = stringResource(R.string.desktop_sample_a) + stringResource(R.string.desktop_sample_b)
                    key(size, color, effects, sample) {
                        AndroidView(factory = { context ->
                            OverlayLine(context, size, color, effects).apply { show(sample, 0f) }
                        }, modifier = Modifier.fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Color(0xFF384053), MaterialTheme.shapes.large)
                            .padding(vertical = 10.dp))
                    }
                    StyleSwitches(effects) {
                        effects = it
                        OverlayTarget.STATUS.saveTo(prefs.edit(), it).apply()
                    }
                    Palette(R.string.status_color, color) {
                        color = it
                        prefs.edit().putInt("status_color", it).apply()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({
                        x = 0
                        y = 42
                        size = 15
                        color = DesktopLyrics.WAITING
                        effects = OverlayTarget.STATUS.defaults
                        OverlayTarget.STATUS.saveTo(prefs.edit(), effects)
                            .putInt("status_x", x).putInt("status_y", y)
                            .putInt("status_size", size).putInt("status_color", color).apply()
                    }) { Text(stringResource(R.string.desktop_defaults)) }
                    Button(close) { Text(stringResource(android.R.string.ok)) }
                }
            }
        }
    }
}

@Composable
private fun PositionControl(label: Int, value: Int, low: Int, high: Int, update: (Int) -> Unit) {
    val name = stringResource(label)
    Text("$name  $value dp")
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ update(value - 1) }, enabled = value > low, modifier = Modifier.width(46.dp),
            contentPadding = PaddingValues(0.dp)) { Text("−") }
        Slider(value.toFloat(), { update(it.roundToInt()) }, Modifier.weight(1f),
            valueRange = low.toFloat()..high.toFloat())
        TextButton({ update(value + 1) }, enabled = value < high, modifier = Modifier.width(46.dp),
            contentPadding = PaddingValues(0.dp)) { Text("+") }
    }
}
