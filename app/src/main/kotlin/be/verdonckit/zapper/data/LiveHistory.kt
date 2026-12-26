package be.verdonckit.zapper.data

import android.util.Log
import be.verdonckit.zapper.api.Episode
import be.verdonckit.zapper.api.LiveProgram
import be.verdonckit.zapper.api.Page
import be.verdonckit.zapper.api.StreamingProvider
import be.verdonckit.zapper.plugin.PluginManager
import be.verdonckit.zapper.ui.detail.DetailViewModel
import be.verdonckit.zapper.ui.detail.inEpisodeOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Wat er on demand klaarstaat na een live bekeken programma. */
sealed interface FollowUp {
    /** De volgende aflevering, of dezelfde als je vroeger stopte. */
    data class Play(val episode: Episode) : FollowUp

    /** Alles gezien; er is nog geen nieuwe aflevering. */
    data object UpToDate : FollowUp

    /** We weten niet welke aflevering het was: open het programma. */
    data object Unknown : FollowUp
}

/** [order] = afleveringen in kijkvolgorde. */
fun findFollowUp(
    order: List<Episode>,
    season: Int?,
    episode: Int?,
    episodeTitle: String?,
    finished: Boolean,
    watched: Set<String>,
): FollowUp {
    val index = airedIndex(order, season, episode, episodeTitle)
    if (index != null) {
        if (!finished) return order[index].takeIf { it.available }?.let { FollowUp.Play(it) } ?: FollowUp.Unknown
        val next = order.drop(index + 1).firstOrNull { it.available && it.playableId !in watched }
        return if (next != null) FollowUp.Play(next) else FollowUp.UpToDate
    }
    // De uitgezonden aflevering staat (nog) niet online: de eerstvolgende van dat seizoen.
    if (finished && season != null && episode != null) {
        order.firstOrNull { it.available && it.seasonNumber == season && (it.episodeNumber ?: 0) > episode && it.playableId !in watched }
            ?.let { return FollowUp.Play(it) }
    }
    return FollowUp.Unknown
}

/** Plaats van de uitgezonden aflevering: op nummer, anders op titel; enkel als er precies één past. */
fun airedIndex(order: List<Episode>, season: Int?, episode: Int?, episodeTitle: String?): Int? {
    if (episode != null) {
        order.indices.filter { i -> order[i].episodeNumber == episode && (season == null || order[i].seasonNumber == season) }
            .singleOrNull()?.let { return it }
        if (season != null) return null
    }
    val title = episodeTitle?.let(CategoryMapper::normalize)?.takeIf { it.isNotEmpty() } ?: return null
    return order.indices.filter { CategoryMapper.normalize(order[it].title) == title }.singleOrNull()
}

/** Alle pagina's van een seizoen (begrensd). */
internal suspend fun allEpisodes(provider: StreamingProvider, seasonId: String, maxPages: Int = 6): List<Episode> {
    val all = mutableListOf<Episode>()
    var cursor: String? = null
    var pages = 0
    do {
        val page: Page<Episode> = provider.episodes(seasonId, cursor)
        all += page.items
        cursor = page.nextCursor
    } while (cursor != null && ++pages < maxPages)
    return all
}

/**
 * Live kijken onthouden (enkel op dit toestel) en er on demand bij zoeken. Een programma telt mee vanaf
 * [MIN_WATCH_MS], over zapbeurten heen opgeteld; korter kijken wordt na een dag vergeten.
 */
class LiveHistory(private val dao: CatalogDao, private val plugins: PluginManager) {

    private val recordMutex = Mutex()
    private val followMutex = Mutex()

    /** [elapsedMs] echt gekeken naar [program] op zender [channelKey]. */
    suspend fun record(channelKey: String, channelTitle: String, program: LiveProgram, elapsedMs: Long, at: Long) = recordMutex.withLock {
        val id = historyId(channelKey, program, at)
        val old = dao.liveWatch(id)
        val watchedMs = (old?.watchedMs ?: 0) + elapsedMs
        val finished = isFinished(program.startMillis, program.endMillis, at, watchedMs)
        val row = old ?: LiveWatchEntity(
            id = id,
            channelKey = channelKey,
            channelTitle = channelTitle,
            providerId = channelKey.substringBefore(':'),
            title = program.title,
            episodeTitle = program.episodeTitle,
            seasonNumber = program.seasonNumber,
            episodeNumber = program.episodeNumber,
            imageUrl = program.imageUrl,
            platformItemId = program.itemId,
        )
        dao.saveLiveWatch(
            row.copy(
                watchedMs = watchedMs,
                updatedAt = at,
                finished = finished,
                // Van "vroeg gestopt" naar "uitgekeken": opnieuw zoeken.
                followCheckedAt = if (old != null && old.finished != finished) 0 else row.followCheckedAt,
            ),
        )
    }

    /** Zoekt voor recent live bekeken programma's wat er on demand klaarstaat. */
    suspend fun refreshFollowUps() = followMutex.withLock {
        val now = System.currentTimeMillis()
        dao.pruneLiveWatches(MIN_WATCH_MS, now - DAY_MS, now - KEEP_MS)
        val rows = dao.liveWatchesSince(MIN_WATCH_MS, now - FOLLOW_UP_MS)
        if (rows.isEmpty()) return@withLock
        var matcher: LiveMatcher? = null
        for (row in rows) {
            val watchedSince = row.followPlayableId?.let { dao.progress("${row.itemKey?.substringBefore(':')}:$it") }
                ?.let { WatchState.isWatched(it.positionMs, it.durationMs) } == true
            if (!watchedSince && now - row.followCheckedAt < RECHECK_MS) continue
            try {
                val m = matcher ?: LiveMatcher(dao.allItems().first()).also { matcher = it }
                val item = m.match(row.toProgram(), row.providerId)
                dao.updateFollowUp(row.id, resolve(row, item, now))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${row.title}: volgende aflevering zoeken mislukt: ${e.message}")
            }
        }
    }

    private suspend fun resolve(row: LiveWatchEntity, item: ItemEntity?, now: Long): LiveWatchEntity {
        val base = row.copy(
            itemKey = item?.key, followCheckedAt = now, followState = FOLLOW_PROGRAM,
            followPlayableId = null, followTitle = null, followSeason = null, followEpisode = null, followImageUrl = null,
        )
        if (item == null) return base
        if (item.playableId != null) return base.copy(followState = if (row.finished) FOLLOW_NONE else FOLLOW_PROGRAM)
        // Plugin nog niet geladen of niet ingelogd: de koppeling klopt al, de aflevering volgt later.
        val provider = plugins.get(item.providerId)?.provider ?: return base.copy(followCheckedAt = 0)
        val order = episodesInOrder(provider, item.itemId, row.seasonNumber)
        if (row.finished) airedIndex(order, row.seasonNumber, row.episodeNumber, row.episodeTitle)?.let { markWatched(item, order[it], row) }
        val watched = dao.progressForItem(item.key).filter { WatchState.isWatched(it.positionMs, it.durationMs) }.map { it.playableId }.toSet() +
            order.filter { it.progress?.completed == true }.map { it.playableId }
        return when (val f = findFollowUp(order, row.seasonNumber, row.episodeNumber, row.episodeTitle, row.finished, watched)) {
            FollowUp.Unknown -> base
            FollowUp.UpToDate -> base.copy(followState = FOLLOW_NONE)
            is FollowUp.Play -> base.copy(
                followState = FOLLOW_EPISODE,
                followPlayableId = f.episode.playableId,
                followTitle = f.episode.title,
                followSeason = f.episode.seasonNumber,
                followEpisode = f.episode.episodeNumber,
                followImageUrl = f.episode.imageUrl,
            )
        }
    }

    /** Live uitgekeken = bekeken, zodat de programmapagina meteen de volgende klaarzet. Enkel lokaal, nooit bij het platform. */
    private suspend fun markWatched(item: ItemEntity, episode: Episode, row: LiveWatchEntity) {
        val key = "${item.providerId}:${episode.playableId}"
        if (dao.progress(key) != null) return
        val duration = (episode.durationSeconds ?: DEFAULT_DURATION_S) * 1000L
        dao.saveProgress(
            ProgressEntity(key, item.providerId, episode.playableId, item.key, "${item.title} – ${episode.title}", episode.imageUrl, duration, duration, row.updatedAt),
        )
    }

    /** Het uitgezonden seizoen en alles erna; zonder seizoen (of met onleesbare titels) alles, begrensd. */
    private suspend fun episodesInOrder(provider: StreamingProvider, itemId: String, season: Int?): List<Episode> {
        val seasons = provider.details(itemId).seasons.map { it to DetailViewModel.seasonNumber(it.title) }
        val sorted = if (seasons.all { it.second != null }) seasons.sortedBy { it.second } else seasons
        val relevant = if (season != null && sorted.any { it.second == season }) sorted.filter { (it.second ?: 0) in season..season + 1 } else sorted.take(MAX_SEASONS)
        return relevant.flatMap { (s, number) ->
            inEpisodeOrder(allEpisodes(provider, s.id)).map { if (it.seasonNumber == null && number != null) it.copy(seasonNumber = number) else it }
        }
    }

    suspend fun dismiss(id: String) = dao.dismissLiveWatch(id)

    /** Alles wat dit toestel over kijken bijhoudt; de lijsten van de platformen zelf blijven. */
    suspend fun clear() {
        dao.clearLiveWatches()
        dao.clearProgress()
        dao.recheckListStatus()
    }

    companion object {
        private const val TAG = "LiveHistory"
        const val MIN_WATCH_MS = 5 * 60_000L
        private const val DAY_MS = 24 * 3600_000L
        const val FOLLOW_UP_MS = 14 * DAY_MS
        private const val KEEP_MS = 180 * DAY_MS
        private const val RECHECK_MS = 3 * 3600_000L
        private const val MAX_SEASONS = 10
        private const val DEFAULT_DURATION_S = 45 * 60

        const val FOLLOW_EPISODE = "EPISODE"
        const val FOLLOW_PROGRAM = "PROGRAM"
        const val FOLLOW_NONE = "NONE"

        /** Eén uitzending; zonder beginuur telt de dag. */
        fun historyId(channelKey: String, program: LiveProgram, at: Long): String =
            "$channelKey|${CategoryMapper.normalize(program.title)}|${program.startMillis ?: "d${at / DAY_MS}"}"

        /** Gestopt in de laatste 10 % (of erna) én minstens de helft gezien. */
        fun isFinished(start: Long?, end: Long?, stoppedAt: Long, watchedMs: Long): Boolean {
            if (start == null || end == null || end <= start) return false
            val duration = end - start
            return stoppedAt >= end - duration / 10 && watchedMs >= duration / 2
        }
    }
}

private fun LiveWatchEntity.toProgram() = LiveProgram(
    channelItemId = channelKey.substringAfter(':'), title = title, itemId = platformItemId, episodeTitle = episodeTitle,
    seasonNumber = seasonNumber, episodeNumber = episodeNumber,
)
