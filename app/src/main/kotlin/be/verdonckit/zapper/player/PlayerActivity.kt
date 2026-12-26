package be.verdonckit.zapper.player

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import be.verdonckit.zapper.api.ErrorKind
import be.verdonckit.zapper.api.ProviderException
import be.verdonckit.zapper.api.StreamInfo
import be.verdonckit.zapper.data.ItemEntity
import be.verdonckit.zapper.data.ProgressEntity
import be.verdonckit.zapper.data.ProgressSync
import be.verdonckit.zapper.data.WatchState
import be.verdonckit.zapper.graph
import be.verdonckit.zapper.plugin.LoadedPlugin
import be.verdonckit.zapper.ui.components.hasTouchUi
import be.verdonckit.zapper.ui.theme.ZapperTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.media3.ui.R as Media3R

/**
 * Afspelen met afstandsbediening:
 * - ◀ / ▶ spoelen 10 s; ingedrukt houden versnelt naar 30 s en 60 s per stap.
 * - OK pauzeert / speelt verder.
 * - ▼ toont de balk met de ondertitelknop (CC); ▲ gaat terug.
 * - Live: ▲ opent de tv-gids over het beeld (▼ in de balk en dan ▲ gaat eerst terug naar het beeld).
 * - De CC-toets op de afstandsbediening zet ondertitels aan/uit. De keuze wordt onthouden.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var message: TextView
    private lateinit var seekLabel: TextView
    /** Live: "● LIVE" aan de rand, of de knop "Naar live" als je achterloopt. */
    private lateinit var liveButton: TextView
    /** Afstand tot de live-rand bij normaal live kijken (elke stream heeft een eigen vertraging). */
    private var liveBaseline: Long? = null
    private val updateLive = object : Runnable {
        override fun run() {
            refreshLiveButton()
            liveButton.postDelayed(this, 1_000)
        }
    }
    private var progressJob: Job? = null
    private var plugin: LoadedPlugin? = null
    private var stream: StreamInfo? = null

    private val providerId by lazy { intent.getStringExtra(EXTRA_PROVIDER)!! }
    private val playableId by lazy { intent.getStringExtra(EXTRA_PLAYABLE)!! }
    private val title by lazy { intent.getStringExtra(EXTRA_TITLE).orEmpty() }
    private val itemKey by lazy { intent.getStringExtra(EXTRA_ITEM_KEY) }
    private val imageUrl by lazy { intent.getStringExtra(EXTRA_IMAGE) }
    private val fromStart by lazy { intent.getBooleanExtra(EXTRA_FROM_START, false) }
    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }
    private var isLive = false
    private var guideOpen by mutableStateOf(false)
    /** Tablet: knop "Gids" bovenaan, enkel bij live. */
    private var guideButton: View? = null

    private val idle by lazy {
        be.verdonckit.zapper.core.IdleController(
            this,
            screensaverAfterMs = {
                if (player != null) be.verdonckit.zapper.core.IdleController.PAUSED_SCREENSAVER_MS
                else be.verdonckit.zapper.core.IdleController.NAVIGATION_SCREENSAVER_MS
            },
            // Speelt (of buffert om te spelen): nooit screensaver.
            blocksIdle = {
                val p = player
                p != null && p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
            },
            caption = { if (player != null) "Gepauzeerd · $title" else null },
        )
    }

    override fun onResume() {
        super.onResume()
        idle.start()
        enterImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Na een dialoog, meldingenpaneel of app-wissel komen de systeembalken terug: opnieuw verbergen.
        if (hasFocus) enterImmersive()
    }

    /**
     * Volledig scherm zoals Netflix: geen statusbalk, navigatieknoppen of (Samsung-)taakbalk over de video.
     * Een veeg vanaf de rand toont ze even; daarna verdwijnen ze vanzelf. Op TV is er niets te verbergen.
     */
    private fun enterImmersive() {
        // Edge-to-edge staat aan (enableEdgeToEdge in onCreate); hier enkel de balken verbergen.
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        idle.stop()
        super.onPause()
    }

    // Spoelen
    private var seekKeyDownAt = 0L
    private var lastSeekAt = 0L
    private var seekStartPosition = 0L
    private val hideSeekLabel = Runnable { seekLabel.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        playerView = PlayerView(this).apply {
            // Scherm aan/uit regelt IdleController: aan tijdens afspelen, gepauzeerd na een tijd screensaver en slaap.
            // Geen +/- knoppen: spoelen gebeurt met ◀ / ▶ op de afstandsbediening.
            // Tablet: ⟲10 / 10⟳ naast pauze zoals Netflix (de stap staat op de ExoPlayer: 10 s).
            setShowRewindButton(isTouch)
            setShowFastForwardButton(isTouch)
            setShowPreviousButton(false)
            setShowNextButton(false)
            setShowSubtitleButton(true)
            controllerShowTimeoutMs = 4000
        }
        // De tijdbalk zelf mag geen focus nemen, anders vangt die ◀ / ▶ op met rare stappen.
        playerView.findViewById<View>(Media3R.id.exo_progress)?.isFocusable = false

        message = TextView(this).apply {
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(96, 0, 96, 0)
        }
        seekLabel = TextView(this).apply {
            textSize = 26f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(36, 16, 36, 16)
            background = GradientDrawable().apply { cornerRadius = 16f; setColor(0xB3000000.toInt()) }
            visibility = View.GONE
        }
        val dp = resources.displayMetrics.density
        liveButton = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
            visibility = View.GONE
            isFocusable = false
            setOnClickListener { jumpToLive() }
            setOnFocusChangeListener { _, _ -> refreshLiveButton() }
        }
        // In de bedieningsbalk, links van de ondertitelknop: ▼ naar CC, dan ◀ naar "Naar live".
        playerView.findViewById<ViewGroup>(Media3R.id.exo_basic_controls)?.addView(
            liveButton,
            0,
            android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = (8 * dp).toInt()
            },
        )
        val topBar = if (isTouch) touchTopBar(dp) else null
        if (isTouch) {
            // Grotere knoppen in het midden, makkelijk te raken met de duim.
            playerView.findViewById<View>(Media3R.id.exo_center_controls)?.apply { scaleX = 1.6f; scaleY = 1.6f }
            playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> topBar?.visibility = v })
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            // Bediening nooit onder een camera-uitsparing (gsm); de balken zelf zijn verborgen.
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val cut = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                v.setPadding(cut.left, cut.top, cut.right, cut.bottom)
                insets
            }
            addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            topBar?.let { addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)) }
            addView(message, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(
                seekLabel,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
            addView(guideView(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        })
        message.text = "Laden: $title"
        start()
    }

    private val isTouch by lazy { hasTouchUi() }

    /** Tablet: balk bovenaan met ← (terug) en de titel, zichtbaar samen met de bediening (zoals Netflix). */
    private fun touchTopBar(dp: Float): View = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding((12 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (28 * dp).toInt())
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xB3000000.toInt(), 0x00000000))
        visibility = View.GONE
        addView(TextView(context).apply {
            text = "←"
            textSize = 30f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            contentDescription = "Terug"
            isFocusable = false
            val size = (56 * dp).toInt()
            minWidth = size
            minHeight = size
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) },
            )
            setOnClickListener { finish() }
        })
        addView(TextView(context).apply {
            text = title
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((12 * dp).toInt(), 0, 0, 0)
        }, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = "Gids"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            isFocusable = false
            visibility = View.GONE
            minHeight = (48 * dp).toInt()
            setPadding((20 * dp).toInt(), 0, (20 * dp).toInt(), 0)
            background = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(0x33FFFFFF) }
            setOnClickListener { openGuide() }
            guideButton = this
        })
    }

    private fun start() = lifecycleScope.launch {
        val plugin = graph.plugins.get(providerId)
            ?: return@launch showError("Plugin $providerId is niet geladen.")
        val stream = try {
            plugin.provider.resolveStream(playableId)
        } catch (e: ProviderException) {
            return@launch showError(friendly(e))
        } catch (e: Exception) {
            return@launch showError("Kon de stream niet ophalen: ${e.message}")
        }
        this@PlayerActivity.plugin = plugin
        this@PlayerActivity.stream = stream
        isLive = stream.isLive
        guideButton?.visibility = if (isLive) View.VISIBLE else View.GONE
        play(plugin, stream, resumePosition(plugin, stream))
    }

    /**
     * Platform met eigen voortgang: dat is de bron, behalve als je hier net (< 6 u) nog keek.
     * Uitgekeken = opnieuw van het begin.
     */
    private suspend fun resumePosition(plugin: LoadedPlugin, stream: StreamInfo): Long {
        if (stream.isLive || fromStart) return 0
        val local = graph.dao.progress(progressKey())
        val remote = stream.resumePositionSeconds?.let { it * 1000L }
        val syncs = plugin.provider.info.syncsProgress
        val localFresh = local != null && System.currentTimeMillis() - local.updatedAt < ProgressSync.LOCAL_WINS_MS
        val pos = when {
            local != null && (localFresh || !syncs) ->
                if (WatchState.isWatched(local.positionMs, local.durationMs)) 0 else local.positionMs
            remote != null -> remote
            else -> 0
        }
        return if (pos > 30_000) pos else 0
    }

    private fun play(plugin: LoadedPlugin, stream: StreamInfo, resumeAt: Long) {
        val exo = StreamPlayback.playerBuilder(this, graph.okHttp, plugin.provider, stream)
            .setSeekBackIncrementMs(SEEK_STEP_MS)
            .setSeekForwardIncrementMs(SEEK_STEP_MS)
            .build()
        applySubtitlePreference(exo, prefs.getBoolean(PREF_SUBS, false))
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) message.text = ""
                // Eerste keer klaar (of net naar live gesprongen): dit is "live" voor deze stream.
                if (state == Player.STATE_READY && isLive && liveBaseline == null) liveBaseline = behindLiveMs()
                if (state == Player.STATE_ENDED) finish()
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Keuze via de CC-knop onthouden voor de volgende aflevering.
                val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                if (text.isEmpty()) return
                val selected = text.firstOrNull { it.isSelected }
                val editor = prefs.edit().putBoolean(PREF_SUBS, selected != null)
                selected?.mediaTrackGroup?.getFormat(0)?.language?.let { editor.putString(PREF_SUBS_LANG, it) }
                editor.apply()
            }

            override fun onPlayerError(error: PlaybackException) {
                val drmHint = if (error.errorCode in PlaybackException.ERROR_CODE_DRM_UNSPECIFIED..PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED) {
                    "\n(DRM-fout: controleer of dit toestel Widevine ondersteunt)"
                } else ""
                showError("Afspelen mislukt: ${error.errorCodeName}$drmHint")
            }
        })
        playerView.player = exo
        // Live op de live-rand starten: positie 0 is het begin van de terugkijkbuffer (VRT 15 min, Play 90 min geleden).
        exo.setMediaItem(StreamPlayback.mediaItem(stream), if (stream.isLive) C.TIME_UNSET else resumeAt)
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        liveBaseline = null
        if (stream.isLive) {
            liveButton.removeCallbacks(updateLive)
            liveButton.post(updateLive)
        }

        progressJob = lifecycleScope.launch {
            var ticks = 0
            while (isActive) {
                delay(TICK_MS)
                if (isLive) recordLive()
                saveProgress()
                // Elke 30 s ook naar het platform, zodat de eigen app/website mee is.
                if (++ticks % 3 == 0) reportProgress()
            }
        }
    }

    // ---------- Ondertitels ----------

    private fun applySubtitlePreference(p: Player, enabled: Boolean) {
        val builder = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        p.trackSelectionParameters = if (enabled) {
            builder
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguage(prefs.getString(PREF_SUBS_LANG, null) ?: "nl")
                .setIgnoredTextSelectionFlags(0)
                .build()
        } else {
            // Zoals "Uit" in het CC-menu: enkel geforceerde ondertitels (vertaling van anderstalige stukken).
            builder
                .setPreferredTextLanguage(null)
                .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
                .build()
        }
    }

    private fun toggleSubtitles() {
        val p = player ?: return
        val hasText = p.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
        if (!hasText) return flash("Geen ondertitels beschikbaar")
        val on = p.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        applySubtitlePreference(p, !on)
        flash(if (on) "Ondertitels uit" else "Ondertitels aan")
    }

    // Aanraking (tablet): telt als activiteit; tik tijdens de screensaver sluit die enkel.
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
        idle.handleTouch(event) || super.dispatchTouchEvent(event)

    // ---------- Afstandsbediening ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Screensaver open: de toets sluit die enkel.
        if (idle.handleKey(event)) return true
        // Tv-gids open: de toetsen zijn voor de gids (terug sluit die).
        if (guideOpen) return super.dispatchKeyEvent(event)
        val p = player ?: return super.dispatchKeyEvent(event)
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // In de onderste balk (CC, instellingen) blijven ◀ / ▶ gewoon navigeren.
                if (focusInBottomBar()) return super.dispatchKeyEvent(event)
                if (down) seekStep(p, event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, event)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) seekStep(p, event.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, event)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (focusInBottomBar()) return super.dispatchKeyEvent(event)
                if (down && event.repeatCount == 0) {
                    if (p.isPlaying) p.pause() else p.play()
                    playerView.showController()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (focusInBottomBar()) return super.dispatchKeyEvent(event)
                if (down) focusSubtitleButton()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (focusInBottomBar()) {
                    if (down) {
                        playerView.findViewById<View>(Media3R.id.exo_play_pause)?.requestFocus()
                        playerView.showController()
                    }
                    return true
                }
                if (down && isLive) openGuide() else if (down) playerView.showController()
                return true
            }
            KeyEvent.KEYCODE_CAPTIONS -> {
                if (down && event.repeatCount == 0) toggleSubtitles()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Eén druk = 10 s. Ingedrukt houden: na 1,5 s stappen van 30 s, na 4 s van 60 s,
     * maximaal ~7 stappen per seconde zodat je kan volgen waar je zit.
     */
    private fun seekStep(p: Player, forward: Boolean, event: KeyEvent) {
        if (!p.isCurrentMediaItemSeekable) return
        val now = event.eventTime
        if (event.repeatCount == 0) {
            seekKeyDownAt = now
            seekStartPosition = p.currentPosition
        } else if (now - lastSeekAt < 140) {
            return
        }
        lastSeekAt = now
        val held = now - seekKeyDownAt
        val step = when {
            held < 1_500 -> 10_000L
            held < 4_000 -> 30_000L
            else -> 60_000L
        }
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val max = duration?.let { (it - 2_000).coerceAtLeast(0) } ?: Long.MAX_VALUE
        val target = (p.currentPosition + if (forward) step else -step).coerceIn(0, max)
        p.seekTo(target)
        playerView.showController()

        val delta = target - seekStartPosition
        val sign = if (delta >= 0) "+" else "−"
        seekLabel.text = "${if (forward) "»" else "«"}  $sign${format(kotlin.math.abs(delta))}   ${format(target)}" +
            (duration?.let { " / ${format(it)}" } ?: "")
        seekLabel.visibility = View.VISIBLE
        seekLabel.removeCallbacks(hideSeekLabel)
        seekLabel.postDelayed(hideSeekLabel, 1_200)
    }

    private fun focusSubtitleButton() {
        playerView.showController()
        val subs = playerView.findViewById<View>(Media3R.id.exo_subtitle)
        val target = subs?.takeIf { it.visibility == View.VISIBLE && it.isEnabled }
            ?: playerView.findViewById<View>(Media3R.id.exo_settings)
        target?.requestFocus()
    }

    private fun focusInBottomBar(): Boolean {
        if (!playerView.isControllerFullyVisible) return false
        var v: View? = currentFocus
        while (v != null) {
            if (v.id == Media3R.id.exo_bottom_bar) return true
            v = v.parent as? View
        }
        return false
    }

    // ---------- Tv-gids ----------

    private fun guideView() = ComposeView(this).apply {
        setContent {
            if (!guideOpen) return@setContent
            val channels by remember {
                graph.dao.liveChannels().map { list -> list.sortedBy { graph.categoryMapper.liveRank(it.title) } }
            }.collectAsStateWithLifecycle(emptyList())
            val schedule by graph.liveGuide.schedule.collectAsStateWithLifecycle()
            ZapperTheme { LiveGuideOverlay(channels, schedule, itemKey, onZap = ::zapTo, onClose = ::closeGuide) }
        }
    }

    private fun openGuide() {
        graph.scope.launch { graph.liveGuide.refresh() }
        playerView.hideController()
        // Anders blijft de focus in de speler en krijgt de gids de toetsen niet.
        playerView.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        guideOpen = true
    }

    private fun closeGuide() {
        guideOpen = false
        playerView.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        playerView.requestFocus()
    }

    private fun zapTo(channel: ItemEntity) {
        val playable = channel.playableId ?: return
        startActivity(intent(this, channel.providerId, playable, channel.title, channel.key, channel.logoUrl))
        finish()
    }

    // ---------- Live ----------

    /** Hoe ver achter de live-rand (ms); null als de stream dat niet meldt. */
    private fun behindLiveMs(): Long? {
        val p = player ?: return null
        if (!p.isCurrentMediaItemLive) return null
        p.currentLiveOffset.takeIf { it != C.TIME_UNSET }?.let { return it }
        // Geen programmatijd in de stream: afstand tot het einde van het live-venster.
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: return null
        return (dur - p.currentPosition).coerceAtLeast(0)
    }

    private fun lag(): Long? {
        val behind = behindLiveMs() ?: return null
        return (behind - (liveBaseline ?: behind)).coerceAtLeast(0)
    }

    private fun isBehindLive(): Boolean = (lag() ?: 0) > BEHIND_LIVE_MS

    private fun refreshLiveButton() {
        if (!isLive || player == null) {
            liveButton.visibility = View.GONE
            return
        }
        val behind = isBehindLive()
        liveButton.isFocusable = behind
        // Weer live: focus naar de ondertitelknop ernaast, zodat ◀/▶ niet op een dode knop blijven.
        if (!behind && liveButton.hasFocus()) focusSubtitleButton()
        liveButton.text = if (behind) "⏭  Naar live  (−${format(lag() ?: 0)})" else "●  LIVE"
        val focused = liveButton.hasFocus()
        liveButton.setTextColor(if (focused) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        liveButton.background = GradientDrawable().apply {
            cornerRadius = 40f
            setColor(
                when {
                    focused -> 0xFFFFFFFF.toInt()
                    behind -> 0xCC202020.toInt()
                    else -> 0xCCE50914.toInt()
                },
            )
        }
        liveButton.visibility = View.VISIBLE
    }

    private fun jumpToLive() {
        val p = player ?: return
        p.seekToDefaultPosition()
        p.play()
        flash("Live")
        refreshLiveButton()
    }

    private fun flash(text: String) {
        seekLabel.text = text
        seekLabel.visibility = View.VISIBLE
        seekLabel.removeCallbacks(hideSeekLabel)
        seekLabel.postDelayed(hideSeekLabel, 1_500)
    }

    private fun format(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    // ---------- Voortgang ----------

    /** Live kijken onthouden: enkel terwijl het beeld loopt, en bij uitgesteld kijken voor het programma dat je dan ziet. */
    private suspend fun recordLive() {
        val channel = itemKey ?: return
        if (player?.isPlaying != true) return
        graph.scope.launch { graph.liveGuide.refresh() }
        val at = System.currentTimeMillis() - (lag() ?: 0)
        val program = graph.liveGuide.programAt(channel, at) ?: return
        graph.liveHistory.record(channel, title, program, TICK_MS, at)
    }

    private suspend fun saveProgress(position: Long? = null, duration: Long? = null) {
        val p = player
        val pos = position ?: p?.currentPosition ?: return
        val dur = duration ?: p?.duration?.coerceAtLeast(0) ?: 0
        if (isLive || pos <= 0) return
        graph.dao.saveProgress(
            ProgressEntity(
                playableKey = progressKey(),
                providerId = providerId,
                playableId = playableId,
                itemKey = itemKey,
                title = title,
                imageUrl = imageUrl,
                positionMs = pos,
                durationMs = dur,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun reportProgress(position: Long? = null, duration: Long? = null) {
        val plugin = plugin ?: return
        val stream = stream ?: return
        val p = player
        val pos = position ?: p?.currentPosition ?: return
        val dur = duration ?: p?.duration?.takeIf { it != C.TIME_UNSET } ?: return
        graph.progressSync.report(plugin, stream, playableId, pos, dur)
    }

    private fun progressKey() = "$providerId:$playableId"

    private fun showError(text: String) {
        message.text = "$text\n\nDruk op terug om te sluiten."
    }

    private fun friendly(e: ProviderException) = when (e.kind) {
        ErrorKind.NOT_LOGGED_IN -> "Je bent niet (meer) ingelogd bij deze zender. Log opnieuw in via Instellingen."
        ErrorKind.GEO_BLOCKED -> "Deze inhoud is enkel beschikbaar in België."
        ErrorKind.NOT_AVAILABLE -> "Deze aflevering is niet (meer) beschikbaar."
        ErrorKind.AGE_RESTRICTED -> "Je account heeft geen toegang tot deze inhoud (leeftijdsgrens)."
        ErrorKind.API_CHANGED -> "Het platform is gewijzigd. De plugin wordt automatisch bijgewerkt zodra er een fix is.\n(${e.message})"
        ErrorKind.NETWORK -> "Netwerkfout: ${e.message}"
        ErrorKind.UNKNOWN -> "Fout: ${e.message}"
    }

    override fun onStop() {
        super.onStop()
        liveButton.removeCallbacks(updateLive)
        progressJob?.cancel()
        val p = player ?: return
        val ended = p.playbackState == Player.STATE_ENDED
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val position = if (ended && duration > 0) duration else p.currentPosition
        p.release()
        player = null
        // App-scope: de activity mag intussen weg zijn, dit moet nog weggeschreven en gemeld worden.
        graph.scope.launch {
            saveProgress(position, duration)
            reportProgress(position, duration)
            graph.progressSync.refresh(force = true)
            if (isLive) graph.liveHistory.refreshFollowUps()
        }
    }

    override fun onStart() {
        super.onStart()
        if (player == null && message.text.isNullOrEmpty()) start()
    }

    companion object {
        private const val EXTRA_PROVIDER = "provider"
        private const val EXTRA_PLAYABLE = "playable"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_ITEM_KEY = "itemKey"
        private const val EXTRA_IMAGE = "image"
        private const val EXTRA_FROM_START = "fromStart"
        /** Zo vaak bewaren we wat je kijkt. */
        private const val TICK_MS = 10_000L
        /** Meer dan dit achter de live-rand: knop "Naar live". */
        private const val BEHIND_LIVE_MS = 10_000L
        /** ⟲10 / 10⟳ op de tablet. */
        private const val SEEK_STEP_MS = 10_000L
        private const val PREF_SUBS = "subtitles.enabled"
        private const val PREF_SUBS_LANG = "subtitles.language"

        fun intent(
            context: Context,
            providerId: String,
            playableId: String,
            title: String,
            itemKey: String?,
            imageUrl: String?,
            fromStart: Boolean = false,
        ) =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_FROM_START, fromStart)
                .putExtra(EXTRA_PROVIDER, providerId)
                .putExtra(EXTRA_PLAYABLE, playableId)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_ITEM_KEY, itemKey)
                .putExtra(EXTRA_IMAGE, imageUrl)
    }
}
