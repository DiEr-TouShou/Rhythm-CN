/*
 * SPDX-FileCopyrightText: 2026 Rhythm CN contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.shared.presentation.components.player

import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.R
import chromahub.rhythm.app.features.local.presentation.viewmodel.MusicViewModel

@Composable
fun ABRepeatOverlay(
    musicViewModel: MusicViewModel,
    modifier: Modifier = Modifier
) {
    val state by musicViewModel.abLoopState.collectAsState()
    val context = LocalContext.current

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.height(40.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when {
                state.startMs == null -> {
                    TextButton(
                        onClick = {
                            musicViewModel.setABLoopStart()
                            Toast.makeText(
                                context,
                                context.getString(R.string.ab_repeat_start_set),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) {
                        Text(
                            text = "A-B",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                !state.isActive -> {
                    Text(
                        text = "A ${formatLoopTime(state.startMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = {
                            val ok = musicViewModel.setABLoopEnd()
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.ab_repeat_end_set else R.string.ab_repeat_end_too_close
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) {
                        Text("B", fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { musicViewModel.clearABLoop() }) { Text("×") }
                }

                else -> {
                    Text(
                        text = "A ${formatLoopTime(state.startMs)} · B ${formatLoopTime(state.endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { musicViewModel.clearABLoop() }) { Text("×") }
                }
            }
        }
    }
}

private fun formatLoopTime(ms: Long?): String {
    val totalSeconds = ((ms ?: 0L) / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
