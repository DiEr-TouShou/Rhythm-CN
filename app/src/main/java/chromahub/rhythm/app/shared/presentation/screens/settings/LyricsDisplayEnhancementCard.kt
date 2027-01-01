// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.shared.presentation.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.util.JapaneseReading
import chromahub.rhythm.app.util.JapaneseReadingMode
import chromahub.rhythm.app.util.LyricsDisplaySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Inline, collapsible settings card for lyrics display enhancement. Embedded directly inside
 * LyricsSettingsScreen (no new route) and backed by the dedicated [LyricsDisplaySettings] store.
 * Only affects display; source lyrics files/database/edit-save are never modified.
 */
@Composable
fun LyricsDisplayEnhancementCard() {
    val context = LocalContext.current
    val settings = remember(context) { LyricsDisplaySettings.getInstance(context.applicationContext) }
    val rules by settings.rules.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }

    var keywordsText by remember { mutableStateOf(settings.keywordsRaw) }
    var regexText by remember { mutableStateOf(settings.regexRaw) }
    var extraTermsText by remember { mutableStateOf(settings.extraTermsRaw) }
    val scope = rememberCoroutineScope()

    // Warm the offline Japanese tokenizer off the main thread as soon as a reading mode is active.
    LaunchedEffect(rules.japaneseReadingMode) {
        if (rules.japaneseReadingMode != JapaneseReadingMode.OFF) {
            scope.launch(Dispatchers.Default) { JapaneseReading.isTokenizerAvailable() }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "歌词显示增强",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "过滤/遮盖歌词与离线日语注音（仅影响显示，不改动源歌词或编辑保存内容）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = keywordsText,
                        onValueChange = {
                            keywordsText = it
                            settings.setKeywords(it)
                        },
                        label = { Text("关键词过滤（每行一个）") },
                        placeholder = { Text("包含任一关键词的歌词行将被隐藏，不区分大小写") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = regexText,
                        onValueChange = {
                            regexText = it
                            settings.setRegexPatterns(it)
                        },
                        label = { Text("正则过滤（每行一个，Java/Kotlin Regex）") },
                        placeholder = { Text("匹配到的整行会被隐藏；非法正则会自动忽略") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingsSwitchRow(
                        title = "启用正则过滤",
                        description = "忽略大小写；关闭后保留上面的正则内容但不生效",
                        checked = rules.regexEnabled,
                        onCheckedChange = { settings.setRegexEnabled(it) }
                    )
                    SettingsSwitchRow(
                        title = "粗俗词遮盖",
                        description = "把常见中文/英文粗口替换为等长的 *；英文按词边界匹配，减少误伤",
                        checked = rules.maskProfanity,
                        onCheckedChange = { settings.setMaskProfanity(it) }
                    )

                    if (rules.maskProfanity) {
                        OutlinedTextField(
                            value = extraTermsText,
                            onValueChange = {
                                extraTermsText = it
                                settings.setExtraProfanityTerms(it)
                            },
                            label = { Text("自定义粗俗词（可选，每行一个）") },
                            placeholder = { Text("追加到内置默认词表；英文单词按词边界匹配") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    SettingsSwitchRow(
                        title = "隐藏纯伴奏/前奏/间奏等标记行",
                        description = "如“纯音乐”“instrumental”“前奏”“间奏”等整行标记",
                        checked = rules.hideInstrumental,
                        onCheckedChange = { settings.setHideInstrumental(it) }
                    )
                    SettingsSwitchRow(
                        title = "隐藏制作信息",
                        description = "如“作词：…”“作曲：…”“编曲：…”等署名行",
                        checked = rules.hideProductionInfo,
                        onCheckedChange = { settings.setHideProductionInfo(it) }
                    )
                    SettingsSwitchRow(
                        title = "隐藏空行",
                        description = "仅隐藏空白行，不影响“啊”“哦”等短句",
                        checked = rules.hideEmptyLines,
                        onCheckedChange = { settings.setHideEmptyLines(it) }
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "日语注音（离线）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        JapaneseReadingMode.values().forEach { mode ->
                            FilterChip(
                                selected = rules.japaneseReadingMode == mode,
                                onClick = {
                                    settings.setJapaneseReadingMode(mode)
                                    if (mode != JapaneseReadingMode.OFF) {
                                        scope.launch(Dispatchers.Default) { JapaneseReading.isTokenizerAvailable() }
                                    }
                                },
                                label = {
                                    Text(
                                        when (mode) {
                                            JapaneseReadingMode.OFF -> "关闭"
                                            JapaneseReadingMode.HIRAGANA -> "平假名"
                                            JapaneseReadingMode.ROMAJI -> "罗马字"
                                        }
                                    )
                                }
                            )
                        }
                    }
                    Text(
                        text = "使用内置离线 Kuromoji 词典为日文歌词行生成读音并显示在行下（无需开启原罗马音开关）；仅对含假名或日文特有汉字的行生效，中文/英文行不受影响。若词典不可用，仅转换纯假名行，不对汉字行猜测读音。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
