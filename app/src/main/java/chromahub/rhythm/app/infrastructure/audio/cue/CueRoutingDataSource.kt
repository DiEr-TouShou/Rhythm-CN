package chromahub.rhythm.app.infrastructure.audio.cue

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Routes `rhythm-cue://` requests to [CueWavDataSource] (a seekable virtual WAV stream over
 * raw CDDA bytes) and every other scheme to the regular Media3 [DataSource] chain
 * (file/content/asset/http/cache, including `streaming://` URLs already resolved upstream).
 *
 * One instance is used per DataSource.Factory.createDataSource() call; Media3 reuses a
 * DataSource across loads, so both delegates are kept alive and listeners are forwarded
 * lazily.
 */
@OptIn(UnstableApi::class)
class CueRoutingDataSource(
    context: Context,
    private val baseFactory: DataSource.Factory
) : DataSource {

    private val appContext = context.applicationContext
    private var cueSource: CueWavDataSource? = null
    private var baseSource: DataSource? = null
    private var activeSource: DataSource? = null
    private val transferListeners = ArrayList<TransferListener>(4)

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners.add(transferListener)
        cueSource?.addTransferListener(transferListener)
        baseSource?.addTransferListener(transferListener)
    }

    private fun cueDataSource(): CueWavDataSource {
        return cueSource ?: CueWavDataSource(appContext).also { source ->
            transferListeners.forEach { source.addTransferListener(it) }
            cueSource = source
        }
    }

    private fun baseDataSource(): DataSource {
        return baseSource ?: baseFactory.createDataSource().also { source ->
            transferListeners.forEach { source.addTransferListener(it) }
            baseSource = source
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (CueLibraryRegistry.isCueUri(dataSpec.uri.toString())) {
            cueDataSource()
        } else {
            baseDataSource()
        }
        activeSource = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return activeSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = activeSource?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeSource?.responseHeaders ?: emptyMap()

    override fun close() {
        val current = activeSource
        activeSource = null
        current?.close()
    }
}
