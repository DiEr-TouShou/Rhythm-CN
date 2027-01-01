package chromahub.rhythm.app.infrastructure.audio.cue

import java.io.InputStream

/**
 * Minimal RIFF/WAVE probe for single-file WAVE CUE images.
 *
 * Rhythm's virtual CUE data source always exposes 16-bit, stereo, 44.1 kHz PCM.
 * WAVE images in that exact format need no resampling: one CD frame (1/75 s) is
 * 588 PCM samples, i.e. 2352 bytes, so the existing frame arithmetic maps directly
 * to PCM byte offsets once the real `data` chunk offset is known.
 */
data class CueWaveInfo(
    val dataOffset: Long,
    val dataLength: Long,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int
) {
    val totalFrames: Long get() = dataLength.coerceAtLeast(0L) / CueFrames.BYTES_PER_FRAME
}

object CueWaveHeader {
    fun probe(input: InputStream, fileSize: Long = -1L): CueWaveInfo? {
        val riff = ByteArray(12)
        if (!readFully(input, riff, 0, riff.size)) return null
        if (!riff.ascii(0, 4).equals("RIFF", ignoreCase = true)) return null
        if (!riff.ascii(8, 4).equals("WAVE", ignoreCase = true)) return null

        var position = 12L
        var formatTag = -1
        var channels = -1
        var sampleRate = -1
        var blockAlign = -1
        var bitsPerSample = -1
        val chunkHeader = ByteArray(8)

        while (true) {
            if (!readFully(input, chunkHeader, 0, chunkHeader.size)) return null
            val chunkId = chunkHeader.ascii(0, 4)
            val chunkSize = chunkHeader.le32(4)
            val payloadStart = position + 8L
            when (chunkId.uppercase()) {
                "FMT " -> {
                    val wanted = minOf(chunkSize, 40L).toInt()
                    val payload = ByteArray(wanted)
                    if (!readFully(input, payload, 0, wanted)) return null
                    if (wanted < 16) return null
                    formatTag = payload.le16(0)
                    channels = payload.le16(2)
                    sampleRate = payload.le32(4).toInt()
                    blockAlign = payload.le16(12)
                    bitsPerSample = payload.le16(14)
                    if (formatTag == 0xFFFE && wanted >= 40) {
                        // WAVE_FORMAT_EXTENSIBLE: SubFormat GUID starts with the
                        // classic WAVE_FORMAT_PCM tag (1) in little-endian order.
                        formatTag = payload.le16(24)
                    }
                    val consumed = wanted.toLong()
                    val remaining = chunkSize - consumed
                    if (remaining > 0L) skipFully(input, remaining + (chunkSize and 1L))
                }
                "DATA" -> {
                    if (formatTag != 1 || channels != 2 || sampleRate != 44_100 ||
                        bitsPerSample != 16 || blockAlign != 4 || chunkSize <= 0L
                    ) {
                        return null
                    }
                    val available = if (fileSize > payloadStart) {
                        minOf(chunkSize, fileSize - payloadStart)
                    } else {
                        chunkSize
                    }
                    val aligned = available - (available % CueFrames.BYTES_PER_FRAME)
                    if (aligned <= 0L) return null
                    return CueWaveInfo(
                        dataOffset = payloadStart,
                        dataLength = aligned,
                        sampleRate = sampleRate,
                        channels = channels,
                        bitsPerSample = bitsPerSample
                    )
                }
                else -> {
                    if (!skipFully(input, chunkSize + (chunkSize and 1L))) return null
                }
            }
            position = payloadStart + chunkSize + (chunkSize and 1L)
        }
    }

    private fun readFully(input: InputStream, target: ByteArray, offset: Int, length: Int): Boolean {
        var total = 0
        while (total < length) {
            val read = input.read(target, offset + total, length - total)
            if (read < 0) return false
            total += read
        }
        return true
    }

    private fun skipFully(input: InputStream, count: Long): Boolean {
        var remaining = count
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (read < 0) return false
            remaining -= read
        }
        return true
    }

    private fun ByteArray.le16(offset: Int): Int =
        (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.le32(offset: Int): Long =
        (this[offset].toLong() and 0xFF) or
            ((this[offset + 1].toLong() and 0xFF) shl 8) or
            ((this[offset + 2].toLong() and 0xFF) shl 16) or
            ((this[offset + 3].toLong() and 0xFF) shl 24)

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        String(this, offset, length, Charsets.US_ASCII)
}
