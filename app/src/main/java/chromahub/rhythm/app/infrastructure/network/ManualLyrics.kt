// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.network

import android.content.Context
import chromahub.rhythm.app.util.RhythmLyricsParser
import android.util.AtomicFile
import chromahub.rhythm.app.shared.data.model.LyricsData
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal data class LyricMatch(
    val id: String, val title: String, val artist: String, val durationMs: Long,
    val album: String = "", val key: String = "", val data: LyricsData? = null,
    val detail: String = ""
) {
    val synced get() = data?.hasSyncedLyrics() ?: true
    fun score(track: String, singer: String, duration: Long): Int {
        val delta = abs(durationMs - duration)
        return (if (title.equals(track, true)) 40 else 0) +
            (if (singer.isNotBlank() && artist.equals(singer, true)) 25 else 0) +
            (if (durationMs > 0 && duration > 0 && delta <= 4000) 25 else 0) +
            (if (synced) 10 else 0)
    }
}

// Adapted from APlayer KuGouClient.searchEslLyricCandidates and SearchScorer.
// Preserve embedded word timestamps whenever an enhanced LRC is returned.
internal object ManualLyrics {
    fun kugouKeyword(title: String, artist: String): String {
        val singers = artist.trim().replace(Regex("\\s*[,，;；、&＆/]+\\s*"), "、")
        return "$singers - ${title.trim()}"
    }

    fun simplified(value: String): String {
        if (android.os.Build.VERSION.SDK_INT < 29 || value.none { it in '一'..'鿿' }) return value
        return runCatching {
            android.icu.text.Transliterator.getInstance("Traditional-Simplified").transliterate(value)
        }.getOrDefault(value)
    }

    private val client by lazy {
        OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).followSslRedirects(false).build()
    }

    private fun request(path: String, vararg params: Pair<String, String>): JSONObject {
        val url = "https://lyrics.kugou.com/$path".toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1").addQueryParameter("client", "pc")
        params.forEach { (name, value) -> url.addQueryParameter(name, value) }
        return client.newCall(Request.Builder().url(url.build()).build()).execute().use {
            check(it.isSuccessful)
            val body = requireNotNull(it.body)
            check(body.contentLength() <= 2_000_000)
            val source = body.source()
            check(!source.request(2_000_001))
            JSONObject(source.readUtf8()).also { obj -> check(obj.optInt("err_code", obj.optInt("errcode")) in listOf(0, 200)) }
        }
    }

    suspend fun search(kugou: Boolean, title: String, artist: String, duration: Long): List<LyricMatch> =
        withContext(Dispatchers.IO) {
            val target = if (kugou) simplified(kugouKeyword(title, artist)) else ""
            val matches = if (kugou) {
                require(artist.isNotBlank())
                fun candidates(keyword: String) = request("search", "man" to "yes", "keyword" to keyword,
                    "duration" to duration.coerceAtLeast(0).toString(), "hash" to "").getJSONArray("candidates")
                val keyword = target
                var items = candidates(keyword)
                if (items.length() == 0) {
                    val capitalized = keyword.split(" ").joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
                    if (capitalized != keyword) items = candidates(capitalized)
                }
                buildList {
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i)
                        val id = item.optString("id")
                        val key = item.optString("accesskey")
                        if (id.isBlank() || key.isBlank()) continue
                        add(LyricMatch(id, item.optString("song"), item.optString("singer"),
                            item.optLong("duration"), key = key,
                            detail = listOf(item.optString("product_from"), item.optString("language"), "#$id")
                                .filter { it.isNotBlank() && it != "null" }.joinToString(" · ")))
                    }
                }
            } else {
                check(NetworkClient.isLrcLibApiEnabled())
                requireNotNull(NetworkClient.lrclibApiService).searchLyrics(
                    trackName = title, artistName = artist.takeIf { it.isNotBlank() }
                ).filter { it.hasLyrics() }.map {
                    LyricMatch(it.id.toString(), it.trackName ?: it.name ?: title, it.artistName.orEmpty(),
                        ((it.duration ?: 0.0) * 1000).toLong(), it.albumName.orEmpty(),
                        data = LyricsData(it.getPlainLyricsOrNull(), it.getSyncedLyricsOrNull(), source = "LRCLIB"))
                }
            }
            val track = if (kugou) target.substringAfter(" - ") else title
            val singer = if (kugou) target.substringBefore(" - ") else artist
            matches.distinctBy { it.id }.sortedByDescending { it.score(track, singer, duration) }.take(40)
        }

    suspend fun preview(match: LyricMatch): LyricsData = withContext(Dispatchers.IO) {
        match.data ?: run {
            var krcError: Exception? = null
            val krc = try {
                decodeKugou(download(match, "krc"))
            } catch (e: Exception) {
                krcError = e
                null
            }
            if (krc != null && !krc.wordByWordLyrics.isNullOrBlank()) return@run krc

            val lrc = try {
                decodeKugou(download(match, "lrc"))
            } catch (e: Exception) {
                null
            }
            lrc ?: krc ?: throw krcError ?: IllegalStateException("Kugou lyrics unavailable")
        }
    }

    private fun download(match: LyricMatch, format: String): ByteArray {
        val result = request("download", "id" to match.id, "accesskey" to match.key,
            "fmt" to format, "charset" to "utf8")
        return Base64.getMimeDecoder().decode(result.getString("content"))
    }

    /**
     * KRC carries per-character timings; the plain LRC format is retained as a fallback for
     * candidates that only expose line-level timing.
     */
    private fun decodeKugou(content: ByteArray): LyricsData? {
        if (KugouKrc.isKrc(content)) return KugouKrc.decodeToLyrics(content)
        val text = content.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        if (Regex("""(?m)^\[\d+,\d+\]""").containsMatchIn(text)) {
            val parsed = KugouKrc.parse(text)
            if (parsed.isNotEmpty() && RhythmLyricsParser.hasWordTiming(parsed)) {
                return KugouKrc.toLyricsData(parsed)
            }
        }
        require(text.contains(Regex("\\[\\d+:\\d{2}")))
        val words = if ('<' in text) {
            RhythmLyricsParser.parseEnhancedLRCtoWordByWord(text)
                .takeIf { RhythmLyricsParser.hasWordTiming(it) }
                ?.let { RhythmLyricsParser.toWordByWordJson(it) }
        } else null
        return LyricsData(null, text, words, source = "Kugou")
    }
}

// A manual choice is separate from the disposable network cache and the audio file.
internal object PickedLyrics {
    private fun file(context: Context, songId: String): AtomicFile {
        val key = UUID.nameUUIDFromBytes(songId.toByteArray())
        return AtomicFile(File(context.filesDir, "picked-lyrics/$key.json"))
    }

    @Synchronized
    fun get(context: Context, songId: String): LyricsData? {
        val file = file(context, songId)
        if (!file.baseFile.exists()) return null
        return runCatching { Gson().fromJson(String(file.readFully()), LyricsData::class.java) }.getOrNull()
    }

    @Synchronized
    fun set(context: Context, songId: String, value: LyricsData?) {
        val file = file(context, songId)
        if (value == null) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        val stream = file.startWrite()
        try {
            stream.write(Gson().toJson(value).toByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
