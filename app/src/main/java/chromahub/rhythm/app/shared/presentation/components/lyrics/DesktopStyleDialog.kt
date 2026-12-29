// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.shared.presentation.components.lyrics

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chromahub.rhythm.app.R
import chromahub.rhythm.app.infrastructure.service.DesktopLyrics
import chromahub.rhythm.app.infrastructure.service.OverlayTarget
import chromahub.rhythm.app.infrastructure.service.OverlayTextStyle
import chromahub.rhythm.app.infrastructure.service.OverlayLine
import kotlin.math.abs
import kotlin.math.roundToInt

private val colors = listOf(
    DesktopLyrics.SUNG, DesktopLyrics.WAITING, DesktopLyrics.SECONDARY,
    0xFFFFDA58.toInt(), 0xFFFF9162.toInt(), 0xFFFF6799.toInt(),
    0xFFD0A2FF.toInt(), 0xFF61BCFF.toInt(), 0xFF91F274.toInt(), 0xFF20232E.toInt()
)

@Composable
internal fun DesktopStyleDialog(
    prefs: SharedPreferences,
    active: Boolean,
    locked: Boolean,
    toggle: (Boolean) -> Unit,
    close: () -> Unit
) {
    var size by remember { mutableIntStateOf(prefs.getInt("size", 20)) }
    var sung by remember { mutableIntStateOf(prefs.getInt("sung", DesktopLyrics.SUNG)) }
    var waiting by remember { mutableIntStateOf(prefs.getInt("waiting", DesktopLyrics.WAITING)) }
    var secondary by remember { mutableIntStateOf(prefs.getInt("secondary", DesktopLyrics.SECONDARY)) }
    var offset by remember { mutableIntStateOf(prefs.getInt("offset", 0)) }
    var effects by remember { mutableStateOf(OverlayTarget.DESKTOP.load(prefs)) }
    fun save() {
        OverlayTarget.DESKTOP.saveTo(prefs.edit(), effects).putInt("size", size).putInt("sung", sung).putInt("waiting", waiting)
            .putInt("secondary", secondary).putInt("offset", offset).apply()
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.desktop_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(active, onCheckedChange = toggle)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (active && locked) {
                        TextButton({ prefs.edit().putBoolean("locked", false).apply() }) {
                            Text(stringResource(R.string.desktop_unlock))
                        }
                    }
                    Column(Modifier.fillMaxWidth().background(Color(0xFF384053), MaterialTheme.shapes.large)
                        .padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val first = stringResource(R.string.desktop_sample_a)
                        val rest = stringResource(R.string.desktop_sample_b)
                        val second = stringResource(R.string.desktop_sample_c)
                        key(size, sung, waiting, secondary, effects, first, rest, second) {
                            AndroidView(factory = { context ->
                                OverlayLine(context, size, waiting, effects, sung).apply {
                                    contentDescription = first + rest
                                    show(first + rest, 0f, first.length.toFloat())
                                }
                            }, modifier = Modifier.fillMaxWidth())
                            AndroidView(factory = { context ->
                                OverlayLine(context, size - 4, secondary, effects).apply {
                                    contentDescription = second
                                    show(second, 0f)
                                }
                            }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.desktop_font) + "  " + size)
                    Slider(size.toFloat(), { size = it.roundToInt() }, valueRange = 14f..36f, steps = 21,
                        onValueChangeFinished = { save() })
                    StyleSwitches(effects) { effects = it; save() }
                    Palette(R.string.desktop_sung, sung) { sung = it; save() }
                    Palette(R.string.desktop_waiting, waiting) { waiting = it; save() }
                    Palette(R.string.desktop_next, secondary) { secondary = it; save() }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.desktop_timing), style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ offset += 50; save() }, enabled = offset < 3000) {
                            Text(stringResource(R.string.desktop_advance))
                        }
                        val direction = when {
                            offset > 0 -> stringResource(R.string.desktop_advance)
                            offset < 0 -> stringResource(R.string.desktop_delay)
                            else -> ""
                        }
                        Text("$direction ${abs(offset)} ms")
                        TextButton({ offset -= 50; save() }, enabled = offset > -3000) {
                            Text(stringResource(R.string.desktop_delay))
                        }
                    }
                    Text(stringResource(R.string.desktop_timing_hint), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({
                        effects = OverlayTarget.DESKTOP.defaults
                        size = 20
                        sung = DesktopLyrics.SUNG
                        waiting = DesktopLyrics.WAITING
                        secondary = DesktopLyrics.SECONDARY
                        offset = 0
                        save()
                    }) { Text(stringResource(R.string.desktop_defaults)) }
                    Button(close) { Text(stringResource(android.R.string.ok)) }
                }
            }
        }
    }
}

@Composable
internal fun StyleSwitches(effects: OverlayTextStyle, update: (OverlayTextStyle) -> Unit) {
    StyleSwitch(R.string.desktop_bold, effects.bold) { update(effects.copy(bold = it)) }
    StyleSwitch(R.string.desktop_outline, effects.outline) { update(effects.copy(outline = it)) }
    StyleSwitch(R.string.desktop_shadow, effects.shadow) { update(effects.copy(shadow = it)) }
}

@Composable
private fun StyleSwitch(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun Palette(label: Int, value: Int, select: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    if (custom) RgbDialog(label, value, { select(it); custom = false }, { custom = false })
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = { custom = true }) {
            Box(Modifier.size(16.dp).clip(CircleShape).background(Color(value))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.overlay_rgb))
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        colors.forEachIndexed { index, color ->
            val description = stringResource(R.string.desktop_palette, index + 1)
            Box(Modifier.weight(1f).height(38.dp).clickable { select(color) }.semantics {
                contentDescription = description
                selected = color == value
            }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(Color(color))
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape), contentAlignment = Alignment.Center) {
                    if (color == value) Text("✓", color = if (Color(color).luminance() > .45f) Color.Black else Color.White,
                        fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun RgbDialog(label: Int, value: Int, accept: (Int) -> Unit, dismiss: () -> Unit) {
    var rgb by remember { mutableIntStateOf(value) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val color = Color(rgb)
                Box(Modifier.fillMaxWidth().height(64.dp).background(color, MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center) {
                    Text("#%06X".format(rgb and 0xFFFFFF), fontWeight = FontWeight.Bold,
                        color = if (color.luminance() > .3f) Color.Black else Color.White)
                }
                listOf("R", "G", "B").forEachIndexed { index, name ->
                    val shift = 16 - index * 8
                    val channel = (rgb ushr shift) and 255
                    val tint = listOf(Color(0xFFE25050), Color(0xFF299B56), Color(0xFF4989F5))[index]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.width(24.dp), fontWeight = FontWeight.Bold)
                        Slider(channel.toFloat(), {
                            rgb = (rgb and (255 shl shift).inv()) or (it.roundToInt() shl shift)
                        }, Modifier.weight(1f).semantics { contentDescription = name },
                            valueRange = 0f..255f,
                            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint))
                        Spacer(Modifier.width(8.dp))
                        Text(channel.toString(), Modifier.width(34.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton({ accept(rgb) }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}
