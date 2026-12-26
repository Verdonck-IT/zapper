package be.verdonckit.zapper.data

import android.util.Log
import be.verdonckit.zapper.api.Episode
import be.verdonckit.zapper.api.Season
import be.verdonckit.zapper.plugin.PluginManager
import be.verdonckit.zapper.ui.detail.DetailViewModel
import be.verdonckit.zapper.ui.detail.NextUpKind
import be.verdonckit.zapper.ui.detail.pickNextUp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class MyListTitle(val entry: MyListEntity, val finished: Boolean)

/**
 * Volgorde van "Mijn lijst": waar onlangs iets mee gebeurde vooraan (nieuwe aflevering, pas toegevoegd, pas bekeken),
 * lang afgelopen reeksen verder naar achter, uitgekeken helemaal achteraan. Een nieuwe aflevering haalt een
 * uitgekeken programma vanzelf terug naar voren.
 */
class MyListStatus(private val dao: CatalogDao, private val plugins: PluginManager) {

    private val mutex = Mutex()

    fun titles(): Flow<List<MyListTitle>> = combine(dao.myList(), dao.listStatus(), dao.watchedItems()) { list, status, watched ->
        order(list, status.associateBy { it.key }, watched.associate { it.itemKey to it.updatedAt }, System.currentTimeMillis())
    }

    /** Kijkt per titel na of er iets nieuws is en of alles bekeken is; elke titel hoogstens om de [RECHECK_MS]. */
    suspend fun refresh() = mutex.withLock {
        val now = System.currentTimeMillis()
        dao.pruneListStatus()
        val list = dao.myList().first()
        val old = dao.listStatus().first().associateBy { it.key }
        val knownProviders = old.keys.map { it.substringBefore(':') }.toSet()
        val watchedAt = dao.watchedItems().first().associate { it.itemKey to it.updatedAt }
        val gate = Semaphore(PARALLELISM)
        val changed = coroutineScope {
            list.map { entry ->
                async {
                    val row = old[entry.key] ?: ListStatusEntity(entry.key, firstSeenAt = if (entry.providerId in knownProviders) now else 0)
                    val due = now - row.checkedAt > RECHECK_MS || (watchedAt[entry.key] ?: 0) > row.checkedAt
                    val checked = if (due) gate.withPermit { check(entry, row, now) } else row
                    checked.takeIf { it != old[entry.key] }
                }
            }.awaitAll().filterNotNull()
        }
        // In één keer wegschrijven: de lijst herschikt zich hoogstens één keer.
        if (changed.isNotEmpty()) dao.saveListStatus(changed)
    }

    private suspend fun check(entry: MyListEntity, row: ListStatusEntity, now: Long): ListStatusEntity {
        val local = dao.progressForItem(entry.key).associateBy { it.playableId }
        if (entry.playableId != null) {
            return row.copy(finished = local.values.any { WatchState.isWatched(it.positionMs, it.durationMs) }, checkedAt = now)
        }
        // Plugin nog niet geladen: volgende keer opnieuw.
        val provider = plugins.get(entry.providerId)?.provider ?: return row
        return try {
            val episodes = relevantSeasons(provider.details(entry.itemId).seasons).flatMap { watchOrder(allEpisodes(provider, it.id)) }
            val watch = episodes.mapNotNull { ep -> WatchState.of(ep, local[ep.playableId])?.let { ep.playableId to it } }.toMap()
            update(row, episodes, watch, now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${entry.key}: nakijken mislukt: ${e.message}")
            row.copy(checkedAt = now - RECHECK_MS + RETRY_MS)
        }
    }

    companion object {
        private const val TAG = "MyListStatus"
        private const val DAY_MS = 24 * 3600_000L
        private const val RECHECK_MS = 6 * 3600_000L
        private const val RETRY_MS = 3600_000L
        private const val PARALLELISM = 3

        /** Geen datum gekend (VTM GO geeft er geen): tussen recent en lang afgelopen. */
        private const val UNKNOWN_AGE_MS = 180 * DAY_MS

        private val EXTRAS = Regex("""(?i)trailer|teaser|extra|fragment|preview|vooruitblik|achter de schermen""")

        fun order(list: List<MyListEntity>, status: Map<String, ListStatusEntity>, watchedAt: Map<String, Long>, now: Long): List<MyListTitle> {
            fun freshness(e: MyListEntity): Long {
                val s = status[e.key] ?: return e.addedAt
                return maxOf(s.newestEpisodeAt ?: 0, s.firstSeenAt, watchedAt[e.key] ?: 0).takeIf { it > 0 } ?: (now - UNKNOWN_AGE_MS)
            }
            return list.map { MyListTitle(it, status[it.key]?.finished == true) }
                .sortedWith(compareBy<MyListTitle> { it.finished }.thenByDescending { freshness(it.entry) })
        }

        /** Trailers en extra's tellen niet mee; bij genummerde seizoenen volstaan de laatste drie. */
        internal fun relevantSeasons(seasons: List<Season>): List<Season> {
            val numbered = seasons.mapNotNull { s -> DetailViewModel.seasonNumber(s.title)?.let { it to s } }
            if (numbered.isNotEmpty()) return numbered.sortedBy { it.first }.takeLast(3).map { it.second }
            return seasons.filterNot { EXTRAS.containsMatchIn(it.title) }.ifEmpty { seasons }.take(10)
        }

        /** Op nummer, anders op datum (dagelijkse programma's staan bij VRT met de nieuwste eerst). */
        internal fun watchOrder(episodes: List<Episode>): List<Episode> = when {
            episodes.all { it.episodeNumber != null } -> episodes.sortedBy { it.episodeNumber }
            episodes.all { it.publishedAtMillis != null } -> episodes.sortedBy { it.publishedAtMillis }
            else -> episodes
        }

        internal fun update(row: ListStatusEntity, episodes: List<Episode>, watch: Map<String, WatchState>, now: Long): ListStatusEntity {
            val last = episodes.lastOrNull { it.available }?.playableId
            val published = episodes.filter { it.available }.mapNotNull { it.publishedAtMillis }.maxOrNull()?.coerceAtMost(now)
            return row.copy(
                // Zonder datum: een andere laatste aflevering dan vorige keer = nu nieuw.
                newestEpisodeAt = published
                    ?: if (row.lastEpisodeId != null && last != null && last != row.lastEpisodeId) now else row.newestEpisodeAt,
                lastEpisodeId = last ?: row.lastEpisodeId,
                finished = pickNextUp(episodes.map { 0 to it }, watch)?.kind == NextUpKind.FINISHED,
                checkedAt = now,
            )
        }
    }
}
