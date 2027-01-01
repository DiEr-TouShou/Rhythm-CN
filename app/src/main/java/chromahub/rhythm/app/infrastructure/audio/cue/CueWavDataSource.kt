package chromahub.rhythm.app.infrastructure.audio.cue

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Media3 [androidx.media3.datasource.DataSource] for `rhythm-cue://track/<songId>` URIs.
 *
 * Presents one track of a raw CDDA (2352-byte sector) BIN image as a "virtual WAV":
 * a synthesized 44-byte RIFF/WAVE/fmt/data header (PCM, 16-bit LE, stereo, 44.1 kHz,
 * no LIST chunk) followed by the PCM bytes of that track's frame range read straight
 * from the image (SAF `content://` or `file://`). Supports arbitrary random access
 * (seek by DataSpec position = header + offset) and respects DataSpec.length.
 *
 * The mapping from virtual track id to image location is read from the persisted
 * [CueLibraryRegistry], so playback resumed from a notification after process death
 * resolves without needing the scanner to have run again.
 */
@UnstableApi
class CueWavDataSource(context: Context) : BaseDataSource(false) {
    private val appContext: Context = context.applicationContext

    private var base: SourceHandle? = null
    private var header: ByteArray = ByteArray(CueWavHeader.HEADER_SIZE)
    private var pcmLength: Long = 0L
    private var streamLength: Long = 0L
    private var streamPosition: Long = 0L
    private var remaining: Long = 0L
    private var pcmStartByte: Long = 0L
    private var channelImagePosition: Long = -1L
    private var isOpen: Boolean = false
    private var contentUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        val requestUri = dataSpec.uri
        transferInitializing(dataSpec)
        val record = CueLibraryRegistry.getTrackByUri(appContext, requestUri.toString())
            ?: throw IOException("Unknown CUE track: $requestUri")
        val imageSize = record.binSize.coerceAtLeast(0L)
        val pcmStart = record.startByte
        if (pcmStart < 0L || pcmStart > imageSize) {
            throw IOException("CUE track offset is outside the image for $requestUri")
        }
        val pcmEnd = minOf(record.endByte, imageSize)
        val rawPcmLength = (pcmEnd - pcmStart).coerceAtLeast(0L)
        // A WAV data chunk for 16-bit stereo PCM should be a multiple of 4 bytes.
        val frameAlign = (CueFrames.CHANNELS * (CueFrames.BITS_PER_SAMPLE / 8)).toLong()
        val dataLength = rawPcmLength - (rawPcmLength % frameAlign)
        val newHeader = CueWavHeader.build(dataLength)
        val newStreamLength = newHeader.size.toLong() + dataLength
        val position = dataSpec.position
        if (position < 0L || position > newStreamLength) {
            throw DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE)
        }
        val requestedLength = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            newStreamLength - position
        } else {
            dataSpec.length
        }
        if (requestedLength < 0L) {
            throw DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE)
        }
        val newRemaining = minOf(requestedLength, newStreamLength - position)
        val handle = try {
            openImage(Uri.parse(record.binUri), pcmStart)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Failed to open CUE image for $requestUri", e)
        }
        try {
            base?.close()
        } catch (_: Exception) {
        }
        base = handle
        channelImagePosition = pcmStart
        header = newHeader
        pcmLength = dataLength
        streamLength = newStreamLength
        streamPosition = position
        pcmStartByte = pcmStart
        remaining = newRemaining
        contentUri = requestUri
        isOpen = true
        transferStarted(dataSpec)
        return newRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val handle = base ?: return C.RESULT_END_OF_INPUT
        val headerSize = CueWavHeader.HEADER_SIZE.toLong()
        val maxToRead = minOf(length.toLong(), remaining).toInt()
        var totalRead = 0

        if (streamPosition < headerSize) {
            val headerRemaining = headerSize - streamPosition
            val headerBytesCount = minOf(maxToRead.toLong(), headerRemaining).toInt()
            System.arraycopy(header, streamPosition.toInt(), buffer, offset, headerBytesCount)
            totalRead += headerBytesCount
            streamPosition += headerBytesCount
            remaining -= headerBytesCount
        }

        if (totalRead < maxToRead) {
            val wantedPcm = maxToRead - totalRead
            val pcmPosition = streamPosition - headerSize
            if (pcmPosition < 0L || pcmPosition >= pcmLength) {
                remaining = 0L
            } else {
                val pcmToRead = minOf(wantedPcm.toLong(), pcmLength - pcmPosition).toInt()
                val imagePosition = pcmStartByte + pcmPosition
                try {
                    if (channelImagePosition != imagePosition) {
                        handle.channel.position(imagePosition)
                    }
                    val byteBuffer = ByteBuffer.wrap(buffer, offset + totalRead, pcmToRead)
                    var readCount = 0
                    while (byteBuffer.hasRemaining()) {
                        val count = handle.channel.read(byteBuffer)
                        if (count <= 0) break
                        readCount += count
                    }
                    if (readCount > 0) {
                        totalRead += readCount
                        streamPosition += readCount
                        remaining -= readCount
                        channelImagePosition = imagePosition + readCount
                    } else {
                        // The image is shorter than the registry recorded: treat as EOF.
                        remaining = 0L
                    }
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    throw IOException("Failed to read CUE image data", e)
                }
            }
        }

        if (totalRead > 0) {
            bytesTransferred(totalRead)
            return totalRead
        }
        return C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = contentUri

    override fun close() {
        val handle = base
        base = null
        try {
            handle?.close()
        } finally {
            channelImagePosition = -1L
            remaining = 0L
            if (isOpen) {
                isOpen = false
                transferEnded()
            }
        }
    }

    private fun openImage(uri: Uri, startByte: Long): SourceHandle {
        return if (uri.scheme.equals("content", ignoreCase = true)) {
            val pfd = try {
                appContext.contentResolver.openFileDescriptor(uri, "r")
            } catch (e: SecurityException) {
                throw IOException("No permission to read CUE image $uri", e)
            } ?: throw IOException("Unable to open CUE image $uri")
            var channel: FileChannel? = null
            try {
                channel = FileInputStream(pfd.fileDescriptor).channel
                channel.position(startByte)
                SourceHandle(pfd, channel)
            } catch (e: Exception) {
                try {
                    channel?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd.close()
                } catch (_: Exception) {
                }
                if (e is IOException) throw e
                throw IOException("Unable to seek in CUE image $uri", e)
            }
        } else {
            val filePath = if (uri.scheme.equals("file", ignoreCase = true)) uri.path else uri.toString()
            if (filePath.isNullOrEmpty()) throw IOException("Unsupported CUE image location: $uri")
            val file = File(filePath)
            var channel: FileChannel? = null
            try {
                channel = FileInputStream(file).channel
                channel.position(startByte)
                SourceHandle(null, channel)
            } catch (e: Exception) {
                try {
                    channel?.close()
                } catch (_: Exception) {
                }
                if (e is IOException) throw e
                throw IOException("Unable to seek in CUE image $file", e)
            }
        }
    }

    private class SourceHandle(
        private val pfd: ParcelFileDescriptor?,
        val channel: FileChannel
    ) {
        fun close() {
            try {
                channel.close()
            } catch (_: Exception) {
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }
    }
}
