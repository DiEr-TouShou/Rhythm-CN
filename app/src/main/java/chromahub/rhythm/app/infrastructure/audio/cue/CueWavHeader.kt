package chromahub.rhythm.app.infrastructure.audio.cue

/**
 * Builds the canonical 44-byte RIFF/WAVE header that wraps a raw CDDA track slice
 * into a virtual PCM WAV stream (PCM 16-bit little-endian stereo, 44.1 kHz).
 * Pure Kotlin, no Android dependencies.
 */
object CueWavHeader {
    const val HEADER_SIZE = 44
    private const val PCM_CHANNELS = CueFrames.CHANNELS
    private const val PCM_SAMPLE_RATE = CueFrames.SAMPLE_RATE
    private const val PCM_BITS_PER_SAMPLE = CueFrames.BITS_PER_SAMPLE
    private const val PCM_BLOCK_ALIGN = PCM_CHANNELS * (PCM_BITS_PER_SAMPLE / 8)
    private const val PCM_BYTE_RATE = PCM_SAMPLE_RATE * PCM_BLOCK_ALIGN
    private const val MAX_UINT32 = 0xFFFFFFFFL

    /**
     * @param pcmByteLength number of raw PCM bytes that follow the header. Values are
     * clamped to the unsigned 32-bit RIFF field range; CD images larger than 4 GiB are
     * outside the scope of this implementation.
     */
    fun build(pcmByteLength: Long): ByteArray {
        val header = ByteArray(HEADER_SIZE)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        val dataSize = pcmByteLength.coerceIn(0L, MAX_UINT32)
        val riffSize = (36L + dataSize).coerceAtMost(MAX_UINT32)
        putLe32(header, 4, riffSize)
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        putLe32(header, 16, 16L) // PCM fmt chunk size
        putLe16(header, 20, 1) // WAVE_FORMAT_PCM
        putLe16(header, 22, PCM_CHANNELS)
        putLe32(header, 24, PCM_SAMPLE_RATE.toLong())
        putLe32(header, 28, PCM_BYTE_RATE.toLong())
        putLe16(header, 32, PCM_BLOCK_ALIGN)
        putLe16(header, 34, PCM_BITS_PER_SAMPLE)
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        putLe32(header, 40, dataSize)
        return header
    }

    fun putLe16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    fun putLe32(target: ByteArray, offset: Int, value: Long) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        target[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
