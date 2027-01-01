/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.service.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.wav.WavExtractor
import chromahub.rhythm.app.BuildConfig
import chromahub.rhythm.app.features.streaming.data.provider.UserTrustManager
import chromahub.rhythm.app.features.streaming.di.StreamingMusicModule
import chromahub.rhythm.app.infrastructure.audio.codec.AiffMedia3Extractor
import chromahub.rhythm.app.infrastructure.audio.cue.CueLibraryRegistry
import chromahub.rhythm.app.infrastructure.audio.cue.CueRoutingDataSource
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/**
 * Shared Media3 data/media-source builder used by both [RhythmPlayerEngine] and
 * [PreloadController] so streaming playback and preloading honor user-trusted TLS
 * certificates, resolve `streaming://` URIs consistently, and share [AudioCacheManager].
 */
@OptIn(UnstableApi::class)
object RhythmMediaDataSourceFactory {

    /**
     * Creates a [DataSource.Factory] backed by [UserTrustManager]-aware OkHttp,
     * [AudioCacheManager], and a `streaming://` URL resolver.
     */
    fun createResolvingDataSourceFactory(context: Context): DataSource.Factory {
        val appContext = context.applicationContext
        val okHttpClient = UserTrustManager.buildUserTrustingHttpClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        val upstreamFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent("Rhythm/${BuildConfig.VERSION_NAME} (Android)")
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(AudioCacheManager.getCache(appContext))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appContext, upstreamFactory))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val baseDataSourceFactory = DefaultDataSource.Factory(appContext, cacheDataSourceFactory)
        // rhythm-cue:// virtual tracks are served by CueWavDataSource (a synthetic WAV stream
        // over raw CDDA PCM bytes); every other scheme keeps the regular Media3 chain.
        val routedDataSourceFactory = object : DataSource.Factory {
            override fun createDataSource(): DataSource =
                CueRoutingDataSource(appContext, baseDataSourceFactory)
        }

        return ResolvingDataSource.Factory(
            routedDataSourceFactory,
            object : ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                    if (dataSpec.uri.scheme == "streaming") {
                        val trackId = dataSpec.uri.lastPathSegment
                        if (!trackId.isNullOrBlank()) {
                            val repository = StreamingMusicModule.provideStreamingMusicRepository(appContext)
                            val freshUrl = runBlocking { repository.getStreamingUrl(trackId) }
                            if (!freshUrl.isNullOrBlank()) {
                                return dataSpec.buildUpon()
                                    .setUri(freshUrl.toUri())
                                    .setKey("streaming_$trackId")
                                    .build()
                            }
                        }
                    }
                    return dataSpec
                }
            }
        )
    }

    /**
     * Creates a [DefaultMediaSourceFactory] configured with [createResolvingDataSourceFactory]
     * and extended extractor support (including uncompressed AIFF/AIFC PCM playback).
     */
    fun createMediaSourceFactory(context: Context): DefaultMediaSourceFactory {
        val baseExtractors = DefaultExtractorsFactory()
        val extractorsFactory = object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> =
                baseExtractors.createExtractors() +
                    AiffMedia3Extractor() +
                    chromahub.rhythm.app.infrastructure.audio.codec.DsdMedia3Extractor()

            override fun createExtractors(
                uri: android.net.Uri,
                responseHeaders: Map<String, List<String>>
            ): Array<Extractor> {
                if (CueLibraryRegistry.isCueUri(uri.toString())) {
                    // Virtual WAV stream: make sure Media3's WavExtractor sniffs it first,
                    // ahead of every default extractor attempting to identify the stream.
                    return arrayOf<Extractor>(WavExtractor()) +
                        baseExtractors.createExtractors(uri, responseHeaders) +
                        AiffMedia3Extractor() +
                        chromahub.rhythm.app.infrastructure.audio.codec.DsdMedia3Extractor()
                }
                return baseExtractors.createExtractors(uri, responseHeaders) +
                    AiffMedia3Extractor() +
                    chromahub.rhythm.app.infrastructure.audio.codec.DsdMedia3Extractor()
            }
        }
        return DefaultMediaSourceFactory(context.applicationContext, extractorsFactory)
            .setDataSourceFactory(createResolvingDataSourceFactory(context))
    }
}
