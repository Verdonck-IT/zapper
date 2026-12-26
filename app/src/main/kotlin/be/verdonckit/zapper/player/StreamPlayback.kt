package be.verdonckit.zapper.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import be.verdonckit.zapper.api.StreamFormat
import be.verdonckit.zapper.api.StreamInfo
import be.verdonckit.zapper.api.StreamingProvider
import be.verdonckit.zapper.core.OkHttpHostHttp
import okhttp3.OkHttpClient

/** Media3-opbouw voor een [StreamInfo] (headers, Widevine, ondertitels), gedeeld door de speler en het livebeeld op kaarten. */
@OptIn(UnstableApi::class)
object StreamPlayback {

    fun playerBuilder(context: Context, okHttp: OkHttpClient, provider: StreamingProvider, stream: StreamInfo): ExoPlayer.Builder {
        val dataSourceFactory = OkHttpDataSource.Factory(okHttp)
            .setUserAgent(OkHttpHostHttp.USER_AGENT)
            .setDefaultRequestProperties(stream.requestHeaders)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        if (stream.drm != null) {
            val drmManager = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .setMultiSession(stream.isLive)
                .build(ProviderDrmCallback(provider, stream, okHttp, dataSourceFactory))
            mediaSourceFactory.setDrmSessionManagerProvider { drmManager }
        }
        return ExoPlayer.Builder(context).setMediaSourceFactory(mediaSourceFactory)
    }

    fun mediaItem(stream: StreamInfo): MediaItem = MediaItem.Builder()
        .setUri(stream.manifestUrl)
        .setMimeType(
            when (stream.format) {
                StreamFormat.DASH -> MimeTypes.APPLICATION_MPD
                StreamFormat.HLS -> MimeTypes.APPLICATION_M3U8
                StreamFormat.PROGRESSIVE -> null
            },
        )
        .apply { if (stream.drm != null) setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).build()) }
        .setSubtitleConfigurations(
            stream.subtitles.map {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.url)).setLanguage(it.language).setMimeType(it.mimeType).build()
            },
        )
        .build()
}
