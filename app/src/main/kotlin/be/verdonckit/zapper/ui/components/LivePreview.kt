package be.verdonckit.zapper.ui.components

import android.content.Context
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import be.verdonckit.zapper.graph
import be.verdonckit.zapper.player.StreamPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Live-zender waarvan het beeld op de kaart mag bewegen. */
data class PreviewSource(val providerId: String, val playableId: String)

/** Instelling "Livebeeld op kaarten". */
object LivePreviewSetting {
    private fun prefs(context: Context) = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("livePreview", true)
    fun set(context: Context, on: Boolean) = prefs(context).edit().putBoolean("livePreview", on).apply()
}

/**
 * Bewegend livebeeld op de kaart met de focus: na even stilstaan, zonder geluid, in lage kwaliteit en hooguit
 * [MAX_MS]. Er speelt er dus nooit meer dan één. Lukt de stream niet, dan blijft gewoon de foto ([poster]) staan.
 * Telt nergens als kijken. Een SurfaceView en geen TextureView: beveiligde (Widevine L1) streams kunnen niet anders.
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePreview(source: PreviewSource, poster: @Composable () -> Unit) {
    val context = LocalContext.current
    // Weg van dit scherm (bv. de speler opent): meteen loslaten, zodat de speler de decoder en de stream krijgt.
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    if (!resumed) return
    var player by remember(source) { mutableStateOf<ExoPlayer?>(null) }
    var showing by remember(source) { mutableStateOf(false) }

    LaunchedEffect(source) {
        delay(START_DELAY_MS)
        val provider = context.graph.plugins.get(source.providerId)?.provider ?: return@LaunchedEffect
        val stream = try {
            provider.resolveStream(source.playableId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "${source.providerId}: geen livebeeld: ${e.message}")
            return@LaunchedEffect
        }
        val exo = StreamPlayback.playerBuilder(context, context.graph.okHttp, provider, stream).build()
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setMaxVideoSize(MAX_WIDTH, MAX_HEIGHT)
            .build()
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { showing = true }
            override fun onPlayerError(error: PlaybackException) {
                Log.i(TAG, "${source.providerId}: livebeeld gestopt: ${error.errorCodeName}")
                showing = false
                player = null
            }
        })
        exo.setMediaItem(StreamPlayback.mediaItem(stream))
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        delay(MAX_MS)
        showing = false
        player = null
    }

    val current = player ?: return
    DisposableEffect(current) { onDispose { current.release() } }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { SurfaceView(it).apply { isFocusable = false; current.setVideoSurfaceView(this) } },
            modifier = Modifier.fillMaxSize(),
        )
        // Tot het eerste beeld er is, zou de SurfaceView zwart zijn.
        if (!showing) poster()
    }
}

private const val TAG = "LivePreview"
private const val START_DELAY_MS = 1_000L
private const val MAX_MS = 2 * 60_000L
private const val MAX_WIDTH = 960
private const val MAX_HEIGHT = 540
