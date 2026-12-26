package be.verdonckit.zapper.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.verdonckit.zapper.AppGraph
import be.verdonckit.zapper.api.LiveProgram
import be.verdonckit.zapper.data.AiredLog
import be.verdonckit.zapper.data.Candidate
import be.verdonckit.zapper.data.CategoryMapper
import be.verdonckit.zapper.data.ItemEntity
import be.verdonckit.zapper.data.LiveGuide
import be.verdonckit.zapper.data.LiveHistory
import be.verdonckit.zapper.data.LiveMatcher
import be.verdonckit.zapper.data.LiveWatchEntity
import be.verdonckit.zapper.data.ProgressEntity
import be.verdonckit.zapper.data.ProgressSync
import be.verdonckit.zapper.data.Recommender
import be.verdonckit.zapper.data.RemoteContinueEntity
import be.verdonckit.zapper.data.TasteSignal
import be.verdonckit.zapper.data.WatchState
import be.verdonckit.zapper.ui.live.clock
import be.verdonckit.zapper.ui.live.liveProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Wat er afgespeeld wordt als je een kaart uit "Verder kijken" kiest. */
data class PlayTarget(
    val providerId: String,
    val playableId: String,
    val title: String,
    val itemKey: String?,
    val imageUrl: String?,
)

data class Tile(
    val id: String,
    val title: String,
    /** Beelden in volgorde van voorkeur; de kaart valt per niveau terug op het volgende. */
    val imageUrls: List<String?>,
    val backdropUrls: List<String?>,
    val logoUrl: String?,
    val description: String?,
    val providerId: String,
    val progress: Float? = null,
    val item: ItemEntity? = null,
    val play: PlayTarget? = null,
    /** Kan uit "Verder kijken" verwijderd worden (OK ingedrukt houden). */
    val removable: Boolean = false,
    /** Waarom dit hier staat; in het hoofdbeeld, boven de omschrijving. */
    val reason: String? = null,
    /** Label op de kaart i.p.v. de naam van het platform (bv. de zender). */
    val label: String? = null,
    /** Live-zender: badge en bewegend beeld bij focus; OK speelt meteen af. */
    val live: Boolean = false,
    /** Rij in de live-geschiedenis ([LiveWatchEntity.id]) waar deze kaart uit komt. */
    val liveWatchId: String? = null,
)

data class HomeRow(val id: String, val title: String, val tiles: List<Tile>)

data class HomeState(
    val rows: List<HomeRow> = emptyList(),
    /** Het beste voorstel, met knoppen boven de rijen. */
    val spotlight: Tile? = null,
    val providerNames: Map<String, String> = emptyMap(),
    val providerColors: Map<String, Long> = emptyMap(),
    val loading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val graph: AppGraph) : ViewModel() {

    private val dao = graph.dao
    private val categories = graph.categoryMapper.categories

    // ---------- Smaak: wat je live en on demand keek ----------

    private class CatalogIndex(val items: List<ItemEntity>, val categories: Map<String, Set<String>>) {
        val byKey = items.associateBy { it.key }
        val matcher = LiveMatcher(items)
        val candidates = items.map { Candidate(it, categories[it.key].orEmpty()) }
    }

    private val index = combine(dao.allItems(), dao.allItemCategories()) { items, cats ->
        CatalogIndex(items, cats.groupBy({ it.itemKey }, { it.category }).mapValues { it.value.toSet() })
    }.flowOn(Dispatchers.Default).shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val liveWatches = dao.liveWatches(LiveHistory.MIN_WATCH_MS)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val taste = combine(index, dao.watchedItems(), liveWatches, dao.remoteContinue()) { index, watched, live, remote ->
        val now = System.currentTimeMillis()
        fun signal(item: ItemEntity, at: Long, weight: Double = 1.0) = TasteSignal(
            item.dedupKey, item.title, index.categories[item.key].orEmpty(), "${item.title} ${item.description.orEmpty()}", item.providerId, at, weight,
        )
        val local = watched.mapNotNull { w -> index.byKey[w.itemKey]?.let { signal(it, w.updatedAt) } }
        val onAir = live.mapNotNull { w -> w.itemKey?.let(index.byKey::get)?.let { signal(it, w.updatedAt) } }
        // De platformen geven geen datum, wel een volgorde: per plaats ongeveer een dag ouder.
        val platforms = remote.mapNotNull { r ->
            r.itemKey?.let(index.byKey::get)?.let { signal(it, now - r.sortOrder * DAY_MS, 0.8) }
        }
        local + onAir + platforms
    }.flowOn(Dispatchers.Default).shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** Moet je nu zien + de drie categorieën die je het meest kijkt; al de rest staat in Zoeken. */
    private val categoryRows = combine(taste, dao.categoriesWithContent()) { signals, present ->
        val ordered = categories.map { it.id }.filter { it in present }
        listOf(POPULAR).filter { it in present } + Recommender.topCategories(signals, ordered, System.currentTimeMillis())
    }.distinctUntilChanged().flatMapLatest { ids ->
        val names = categories.associate { it.id to it.name }
        if (ids.isEmpty()) flowOf(emptyList())
        else combine(ids.map { id -> dao.rowFor(id).map { items -> HomeRow(id, names.getValue(id), items.map(::tile)) } }) { it.toList() }
    }.onStart { emit(emptyList()) }

    private val forYouRow = combine(index, taste, dao.myList(), dao.airedSince(System.currentTimeMillis() - AiredLog.KEEP_MS)) { index, signals, myList, aired ->
        val now = System.currentTimeMillis()
        val airedAt = aired.mapNotNull { a -> index.byKey[a.itemKey]?.takeIf { NEWS !in index.categories[it.key].orEmpty() }?.let { it.dedupKey to a.at } }.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
        val inList = myList.map { CategoryMapper.titleKey(it.title) }.toSet()
        val picks = Recommender.recommend(index.candidates, signals, now, exclude = inList, airedAt = airedAt)
        HomeRow(FOR_YOU_ROW, "Voor jou", picks.map { r -> tile(r.item).copy(id = "foryou:${r.item.key}", reason = "Omdat je ${r.because} keek" + if (now - (airedAt[r.item.dedupKey] ?: 0) < 7 * DAY_MS) " · onlangs op tv" else "") })
    }.flowOn(Dispatchers.Default).onStart { emit(HomeRow(FOR_YOU_ROW, "Voor jou", emptyList())) }

    // ---------- Nu live ----------

    /** Tikt zolang het startscherm in beeld is: voortgangsbalken en programmawissels. */
    private val ticker = flow { while (true) { emit(System.currentTimeMillis()); delay(30_000) } }

    private data class LiveInput(val channels: List<ItemEntity>, val index: CatalogIndex, val followed: Set<String>, val channelMs: Map<String, Long>)

    private val liveInput = combine(dao.liveChannels(), index, taste, dao.myList(), liveWatches) { channels, index, signals, myList, watches ->
        // De lijst van VRT gaat jaren terug: enkel wat je onlangs keek geldt als "je volgt dit".
        val recent = System.currentTimeMillis() - FOLLOWED_MS
        val followed = signals.filter { it.at > recent }.map { it.dedupKey } + myList.map { CategoryMapper.titleKey(it.title) } + watches.map { CategoryMapper.titleKey(it.title) }
        LiveInput(channels, index, followed.toSet(), watches.groupBy { it.channelKey }.mapValues { (_, w) -> w.sumOf { it.watchedMs } })
    }

    private val liveRow = combine(liveInput, graph.liveGuide.schedule, ticker) { input, schedule, now ->
        val onAir = input.channels.mapNotNull { ch -> LiveGuide.programAt(schedule[ch.key].orEmpty(), now)?.let { ch to it } }.toMap()
        val followed = onAir.filterValues { CategoryMapper.titleKey(it.title) in input.followed }.keys.map { it.key }.toSet()
        // Zonder gids (offline): gewoon de zenders.
        val channels = onAir.keys.toList().ifEmpty { input.channels }
        val ranked = Recommender.rankLive(channels, followed, input.channelMs) { graph.categoryMapper.liveRank(it.title) }
        HomeRow(LIVE_ROW, "Nu live voor jou", ranked.take(12).map { ch -> liveTile(ch, onAir[ch], input.index, ch.key in followed, now) })
    }.flowOn(Dispatchers.Default).onStart { emit(HomeRow(LIVE_ROW, "Nu live voor jou", emptyList())) }

    private fun liveTile(ch: ItemEntity, program: LiveProgram?, index: CatalogIndex, followed: Boolean, now: Long): Tile {
        val match = program?.let { index.matcher.match(it, ch.providerId) }
        val episode = program?.let { p ->
            when {
                p.episodeTitle != null -> episodeLabel(p.seasonNumber, p.episodeNumber, p.episodeTitle!!)
                else -> episodeCode(p.seasonNumber, p.episodeNumber)
            }
        }
        val minutesLeft = program?.endMillis?.let { ((it - now) / 60_000).coerceAtLeast(0) }
        return Tile(
            id = "live:${ch.key}",
            title = program?.title ?: ch.title,
            imageUrls = listOf(program?.imageUrl, match?.backdropUrl, ch.backdropUrl),
            backdropUrls = listOf(match?.backdropUrl, program?.imageUrl, ch.backdropUrl),
            logoUrl = if (program == null) ch.logoUrl else match?.logoUrl,
            description = listOfNotNull(episode, program?.endMillis?.let { "tot ${clock(it)}" }, minutesLeft?.let { "nog $it min" }).joinToString(" · "),
            providerId = ch.providerId,
            progress = program?.let { liveProgress(it, now) },
            play = ch.playableId?.let { PlayTarget(ch.providerId, it, ch.title, ch.key, ch.logoUrl) },
            reason = "Nu live op ${ch.title}" + if (followed) " · je volgt dit" else "",
            label = ch.title,
            live = true,
        )
    }

    // ---------- Verder kijken ----------

    private val continueRow = combine(
        dao.remoteContinue(),
        dao.continueWatching(),
        dao.recentProgress(System.currentTimeMillis() - ProgressSync.LOCAL_WINS_MS),
        combine(graph.plugins.plugins, dao.liveWatches(LiveHistory.MIN_WATCH_MS), dao.watchedItems(), ::Triple),
    ) { remote, localInProgress, localRecent, (plugins, live, watched) ->
        // Ook uit de tabel zelf: zo is de rij al juist voordat de plugins geladen zijn (geen verspringende focus).
        val syncing = plugins.values.filter { it.provider.info.syncsProgress }.map { it.id }.toSet() + remote.map { it.providerId }
        HomeRow("continue", "Verder kijken", continueTiles(remote, localInProgress, localRecent, syncing, live, watched.associate { it.itemKey to it.updatedAt }))
    }

    /**
     * Vooraan wat je net in Zapper keek (en het platform misschien nog niet weet), meest
     * recent eerst; daarna de lijst van het platform in de eigen volgorde; daarna lokale
     * voortgang van platformen zonder eigen lijst. Uitgekeken afleveringen verdwijnen.
     * Wat je live keek, staat ertussen met de aflevering die on demand klaarstaat.
     */
    private suspend fun continueTiles(
        remote: List<RemoteContinueEntity>,
        localInProgress: List<ProgressEntity>,
        localRecent: List<ProgressEntity>,
        syncing: Set<String>,
        live: List<LiveWatchEntity>,
        watchedAt: Map<String, Long>,
    ): List<Tile> {
        val recentByKey = localRecent.associateBy { it.playableKey }
        val now = System.currentTimeMillis()
        // Enkel echt kijken telt (≥ 30 s of uitgekeken), niet per ongeluk even starten.
        fun fresh(p: ProgressEntity?) = p != null && now - p.updatedAt < ProgressSync.LOCAL_WINS_MS &&
            (p.positionMs >= 30_000 || WatchState.isWatched(p.positionMs, p.durationMs))
        // Sorteersleutel: (laag, tijd) — laag 0 = net hier bekeken, 1 = platform, 2 = oudere lokale voortgang.
        val candidates = mutableListOf<Pair<Pair<Int, Long>, Tile>>()
        val seen = HashSet<String>()

        for (r in remote) {
            val local = recentByKey[r.playableKey]?.takeIf(::fresh)
            val pos = local?.positionMs ?: r.positionMs
            val dur = local?.durationMs?.takeIf { it > 0 } ?: r.durationMs
            if (WatchState.isWatched(pos, dur)) continue
            seen += r.playableKey
            val sortKey = if (local != null) 0 to local.updatedAt else 1 to -r.sortOrder.toLong()
            val item = r.itemKey?.let { dao.item(it) }
            candidates += sortKey to Tile(
                id = "resume:${r.playableKey}",
                title = r.itemTitle,
                imageUrls = listOf(r.imageUrl, item?.backdropUrl, item?.posterUrl),
                backdropUrls = listOf(item?.backdropUrl, r.imageUrl, item?.posterUrl),
                logoUrl = item?.logoUrl,
                description = episodeLine(r.seasonNumber, r.episodeNumber, r.episodeTitle, pos, dur),
                providerId = r.providerId,
                progress = if (dur > 0 && pos > 0) pos.toFloat() / dur else null,
                item = item,
                play = PlayTarget(r.providerId, r.playableId, be.verdonckit.zapper.ui.detail.playTitle(r.itemTitle, r.episodeTitle), r.itemKey, r.imageUrl ?: item?.backdropUrl),
                removable = graph.progressSync.canRemove(r.providerId),
            )
        }

        for (p in localInProgress) {
            if (p.playableKey in seen) continue
            // Bij een platform met eigen lijst enkel wat net hier bekeken werd.
            if (p.providerId in syncing && p.playableKey !in recentByKey) continue
            val item = p.itemKey?.let { dao.item(it) }
            val episodeTitle = item?.let { p.title.removePrefix("${it.title} – ") }?.takeIf { it != item.title && it != p.title }
            candidates += (if (fresh(p)) 0 else 2) to p.updatedAt to Tile(
                id = "resume:${p.playableKey}",
                title = item?.title ?: p.title,
                imageUrls = listOf(p.imageUrl, item?.backdropUrl, item?.posterUrl),
                backdropUrls = listOf(item?.backdropUrl, p.imageUrl, item?.posterUrl),
                logoUrl = item?.logoUrl,
                description = listOfNotNull(episodeTitle, remaining(p.positionMs, p.durationMs)).joinToString(" · "),
                providerId = p.providerId,
                progress = if (p.durationMs > 0) p.positionMs.toFloat() / p.durationMs else null,
                item = item,
                play = PlayTarget(p.providerId, p.playableId, p.title, p.itemKey, p.imageUrl),
                removable = graph.progressSync.canRemove(p.providerId),
            )
        }

        for (w in live.distinctBy { it.itemKey ?: it.id }) {
            val key = w.itemKey ?: continue
            if (w.dismissed || w.followState == null || w.followState == LiveHistory.FOLLOW_NONE) continue
            if (now - w.updatedAt > LiveHistory.FOLLOW_UP_MS) continue
            // Intussen on demand verder gekeken: dan is dat de stand van zaken.
            if ((watchedAt[key] ?: 0) > w.updatedAt) continue
            val recent = now - w.updatedAt < RECENT_LIVE_MS
            val existing = candidates.filter { it.second.play?.itemKey == key }
            if (existing.isNotEmpty() && (!recent || existing.any { it.first.first == 0 })) continue
            val item = dao.item(key) ?: continue
            // Het journaal van gisteren hoeft niemand verder te kijken.
            if (NEWS in dao.categoriesOf(key)) continue
            candidates -= existing.toSet()
            candidates += (if (recent) 0 else 2) to w.updatedAt to liveFollowUpTile(w, item)
        }

        return candidates
            .sortedWith(compareBy<Pair<Pair<Int, Long>, Tile>> { it.first.first }.thenByDescending { it.first.second })
            .map { it.second }
            .take(30)
    }

    private fun liveFollowUpTile(w: LiveWatchEntity, item: ItemEntity): Tile {
        val playable = w.followPlayableId
        val episode = playable?.let { episodeLabel(w.followSeason, w.followEpisode, w.followTitle.orEmpty()) }?.takeIf { it.isNotBlank() }
        return Tile(
            id = "afterlive:${item.key}",
            title = item.title,
            imageUrls = listOf(w.followImageUrl, item.backdropUrl, item.posterUrl),
            backdropUrls = listOf(item.backdropUrl, w.followImageUrl, item.posterUrl),
            logoUrl = item.logoUrl,
            description = episode ?: item.description,
            providerId = item.providerId,
            item = item,
            play = (playable ?: item.playableId)?.let {
                PlayTarget(item.providerId, it, be.verdonckit.zapper.ui.detail.playTitle(item.title, w.followTitle ?: item.title), item.key, w.followImageUrl ?: item.backdropUrl)
            },
            removable = true,
            reason = "Je keek dit live op ${w.channelTitle} · " + when {
                playable == null -> "bekijk on demand"
                w.finished -> "volgende aflevering klaar"
                else -> "kijk deze aflevering verder"
            },
            liveWatchId = w.id,
        )
    }

    /** "Mijn lijst" van alle platformen samen, zonder wat uitgekeken is (dat staat achteraan op de eigen pagina). */
    private val myListRow = graph.myListStatus.titles().map { list ->
        HomeRow(MY_LIST_ROW, "Mijn lijst", list.filterNot { it.finished }.map { tile(it.entry.toItem()) })
    }

    /** Eén keer per bezoek gekozen, zodat het voorstel niet wisselt net als je op OK drukt. */
    private var spotlightId: String? = null
    private var spotlightUntil = 0L

    private fun spotlight(cont: HomeRow, live: HomeRow, forYou: HomeRow, now: Long): Tile? {
        val all = cont.tiles + live.tiles + forYou.tiles
        if (now > spotlightUntil) all.firstOrNull { it.id == spotlightId }?.let { return it }
        val best = live.tiles.firstOrNull { it.reason?.endsWith("je volgt dit") == true && (it.progress ?: 1f) < 0.7f }
            ?: cont.tiles.firstOrNull { it.liveWatchId != null && it.play != null && cont.tiles.indexOf(it) < 3 }
            ?: cont.tiles.firstOrNull()
            ?: forYou.tiles.firstOrNull()
        spotlightId = best?.id
        return best
    }

    private val rows = combine(continueRow, liveRow, forYouRow, myListRow, categoryRows) { cont, live, forYou, myList, categories ->
        spotlight(cont, live, forYou, System.currentTimeMillis()) to
            (listOf(cont, live, forYou, myList) + categories).filter { it.tiles.isNotEmpty() }
    }

    val state: StateFlow<HomeState> = combine(rows, graph.plugins.plugins) { (spotlight, rows), plugins ->
        HomeState(
            rows = rows,
            spotlight = spotlight,
            providerNames = plugins.mapValues { it.value.name },
            providerColors = plugins.mapValues { it.value.provider.info.brandColor },
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    private val _message = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun removeFromContinue(tile: Tile) {
        tile.liveWatchId?.let { id -> viewModelScope.launch { graph.liveHistory.dismiss(id) }; return }
        val play = tile.play ?: return
        viewModelScope.launch { _message.value = graph.progressSync.remove(play.providerId, play.playableId) }
    }

    /** Zolang het startscherm in beeld is. */
    suspend fun keepGuideFresh() {
        while (true) {
            graph.liveGuide.refresh()
            graph.airedLog.record()
            delay(30_000)
        }
    }

    fun clearMessage() { _message.value = null }

    /** Bij terugkeer naar het startscherm: "Verder kijken" opnieuw bij de platformen ophalen. */
    fun refreshContinue(force: Boolean = false) {
        spotlightUntil = System.currentTimeMillis() + SPOTLIGHT_SETTLE_MS
        viewModelScope.launch { graph.liveHistory.refreshFollowUps() }
        viewModelScope.launch { graph.progressSync.refresh(force) }
        viewModelScope.launch { graph.myListSync.refresh(force); graph.myListStatus.refresh() }
    }

    private fun tile(e: ItemEntity) = Tile(
        id = e.key,
        title = e.title,
        // Kaart (16:9): liggend beeld → staand beeld (gecropt); daarna in de kaart zelf
        // titel-art op merkkleur → gegenereerde titelkaart.
        imageUrls = listOf(e.backdropUrl, e.posterUrl),
        backdropUrls = listOf(e.backdropUrl, e.posterUrl),
        logoUrl = e.logoUrl,
        description = e.description,
        providerId = e.providerId,
        item = e,
    )

    companion object {
        private const val POPULAR = "popular"
        private const val NEWS = "news"
        const val LIVE_ROW = "livenow"
        const val FOR_YOU_ROW = "foryou"
        private const val DAY_MS = 24 * 3600_000L

        private const val FOLLOWED_MS = 14 * DAY_MS

        /** Zo lang gaat een live bekeken programma voor op de lijst van het platform. */
        private const val RECENT_LIVE_MS = 3 * DAY_MS

        /** Na het openen komen gids en voorstellen nog binnen; daarna blijft het uitgelichte voorstel staan. */
        private const val SPOTLIGHT_SETTLE_MS = 5_000L
        const val MY_LIST_ROW = "mylist"

        fun episodeCode(season: Int?, episode: Int?): String? = when {
            season != null && episode != null -> "S$season A$episode"
            episode != null -> "Aflevering $episode"
            else -> null
        }

        /** Titel die enkel het nummer herhaalt ("S24-A14", "Aflevering 14") valt weg naast de code. */
        private val CODE_ONLY_TITLE = Regex("""(?i)^\s*(?:s\d+\s*[-–.]?\s*)?(?:a|afl\.?|aflevering|e|ep)\s*(\d+)\s*$""")

        fun isCodeOnly(title: String, episode: Int?): Boolean =
            episode != null && CODE_ONLY_TITLE.find(title)?.groupValues?.get(1)?.toIntOrNull() == episode

        /** "S24 A14 – Titel", zonder de titel als die enkel de code herhaalt. */
        fun episodeLabel(season: Int?, episode: Int?, title: String): String =
            listOfNotNull(episodeCode(season, episode), title.takeUnless { isCodeOnly(it, episode) }).joinToString(" – ")

        private fun episodeLine(season: Int?, episode: Int?, title: String, pos: Long, dur: Long): String =
            listOfNotNull(
                episodeLabel(season, episode, title),
                if (pos > 0) remaining(pos, dur) else "Volgende aflevering",
            ).joinToString(" · ")

        fun remaining(pos: Long, dur: Long): String? {
            if (dur <= 0) return null
            val min = ((dur - pos).coerceAtLeast(0) / 60_000).toInt()
            return if (min < 1) "minder dan 1 min over" else "nog $min min"
        }
    }
}
