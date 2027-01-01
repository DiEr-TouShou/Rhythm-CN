/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

/**
 * Classifies the selected track (not the decoder output) for the professional output path.
 * Unknown codecs are never assumed lossless: eligibility fails closed to standard output.
 */
object AudioSourceClassifier {
    private val losslessTokens = setOf(
        "flac", "alac", "wav", "wave", "pcm", "lpcm", "aiff", "aif", "aifc", "ape",
        "wavpack", "wv", "tta", "tak", "true-hd", "truehd", "mlp", "dsd", "dsf", "dff"
    )

    private val lossyTokens = setOf(
        "mpeg", "mp3", "mp4a", "aac", "vorbis", "opus", "amr", "3gpp", "gsm",
        "wma", "ac3", "eac3", "dts", "pcm-mulaw", "pcm-alaw"
    )

    private fun normalize(value: String?): String =
        value?.trim()?.lowercase()?.substringAfterLast('/')?.removePrefix("x-")?.removePrefix(".").orEmpty()

    private fun extensionOf(filePath: String?): String =
        filePath?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()

    fun isDsd(mimeType: String?, codecName: String?, filePath: String?): Boolean {
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        if (mime.startsWith("audio/dsd") || mime.startsWith("audio/x-dsd") ||
            mime.startsWith("audio/dsf") || mime.startsWith("audio/dff") ||
            mime.startsWith("audio/x-dsf") || mime.startsWith("audio/x-dff")
        ) return true
        val codec = normalize(codecName)
        if (codec in setOf("dsd", "dsf", "dff") || codec.startsWith("dsd_") || codec.startsWith("dsd-")) return true
        return extensionOf(filePath) in setOf("dsd", "dsf", "dff")
    }

    fun isLossless(mimeType: String?, codecName: String?, filePath: String?): Boolean {
        if (isDsd(mimeType, codecName, filePath)) return true
        val codec = normalize(codecName)
        if (codec in lossyTokens) return false
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        val mimeToken = normalize(mime)
        if (mimeToken in lossyTokens || mimeToken.startsWith("pcm-")) return false
        if (mimeToken in losslessTokens) return true
        if (codec in losslessTokens) return true
        if (mime == "audio/raw") {
            // `audio/raw` is also the decoder output MIME. Only accept it as a source when the
            // file/codec metadata proves an uncompressed or lossless container.
            return extensionOf(filePath) in setOf(
                "wav", "wave", "aif", "aiff", "aifc", "pcm", "lpcm", "caf", "flac", "ape", "wv", "tta", "tak"
            )
        }
        return false
    }

    fun summarize(
        mimeType: String?,
        codecName: String?,
        filePath: String?,
        sampleRateHz: Int,
        channelCount: Int,
        encoding: AudioEncoding
    ): AudioFormatSummary? {
        if (sampleRateHz <= 0 || channelCount <= 0 || encoding == AudioEncoding.UNKNOWN) return null
        val dsd = isDsd(mimeType, codecName, filePath)
        val label = codecName?.takeIf { it.isNotBlank() }
            ?: mimeType?.substringAfterLast('/')?.uppercase()
            ?: filePath?.substringAfterLast('.', "")?.uppercase()?.takeIf { it.isNotBlank() }
            ?: if (dsd) "DSD" else "PCM"
        return AudioFormatSummary(
            codec = label,
            sampleRateHz = sampleRateHz,
            bitDepth = if (dsd) 1 else encoding.bitDepth,
            channelCount = channelCount,
            encoding = encoding,
            isDsd = dsd,
            isLossless = isLossless(mimeType, codecName, filePath)
        )
    }

    /**
     * Builds the source description from the actual container header rather than from the
     * decoder's PCM output. This matters for strict output: a hardware decoder may truncate a
     * 24-bit FLAC to 16-bit PCM, and trusting that decoded format would falsely claim bit-perfect.
     */
    fun fromInspectedHeader(
        mimeType: String?,
        codecName: String?,
        filePath: String?,
        headerCodec: String,
        headerIsLossless: Boolean,
        sampleRateHz: Int,
        bitDepth: Int,
        channelCount: Int,
        headerIsFloat: Boolean = false
    ): AudioFormatSummary? {
        if (sampleRateHz <= 0 || bitDepth <= 0 || channelCount <= 0) return null
        val dsd = isDsd(mimeType, codecName, filePath) || headerCodec.equals("DSD", ignoreCase = true)
        val encoding = if (dsd) {
            AudioEncoding.UNKNOWN
        } else if (headerIsFloat) {
            AudioEncoding.FLOAT
        } else {
            when (bitDepth) {
                8 -> AudioEncoding.PCM_8BIT
                16 -> AudioEncoding.PCM_16BIT
                24 -> AudioEncoding.PCM_24BIT
                32 -> AudioEncoding.PCM_32BIT
                else -> AudioEncoding.UNKNOWN
            }
        }
        val label = codecName?.trim()?.takeIf { it.isNotBlank() }
            ?: headerCodec.takeIf { it.isNotBlank() }
            ?: if (dsd) "DSD" else "PCM"
        return AudioFormatSummary(
            codec = label,
            sampleRateHz = sampleRateHz,
            bitDepth = if (dsd) 1 else bitDepth,
            channelCount = channelCount,
            encoding = encoding,
            isDsd = dsd,
            isLossless = dsd || headerIsLossless || isLossless(mimeType, codecName, filePath)
        )
    }

    /**
     * Conservative fallback when no local container header is available. The lossless/lossy
     * classification is preserved, but the bit depth stays unknown so strict output cannot claim
     * a precision it has not verified.
     */
    fun summarizeUnverifiedPcm(
        mimeType: String?,
        codecName: String?,
        filePath: String?,
        sampleRateHz: Int,
        channelCount: Int
    ): AudioFormatSummary? {
        if (sampleRateHz <= 0 || channelCount <= 0) return null
        val dsd = isDsd(mimeType, codecName, filePath)
        val label = codecName?.takeIf { it.isNotBlank() }
            ?: mimeType?.substringAfterLast('/')?.uppercase()
            ?: filePath?.substringAfterLast('.', "")?.uppercase()?.takeIf { it.isNotBlank() }
            ?: if (dsd) "DSD" else "PCM"
        return AudioFormatSummary(
            codec = label,
            sampleRateHz = sampleRateHz,
            bitDepth = if (dsd) 1 else 0,
            channelCount = channelCount,
            encoding = AudioEncoding.UNKNOWN,
            isDsd = dsd,
            isLossless = isLossless(mimeType, codecName, filePath)
        )
    }
}
