package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.LiveProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Onthoudt uit de tv-gids wat onlangs of vanavond in primetime op tv is; dat krijgt een duwtje in "Voor jou". */
class AiredLog(private val dao: CatalogDao, private val guide: LiveGuide) {

    private val mutex = Mutex()
    private var lastRecord = 0L

    suspend fun record() = mutex.withLock {
        val now = System.currentTimeMillis()
        val schedule = guide.schedule.value
        if (schedule.isEmpty() || now - lastRecord < INTERVAL_MS) return@withLock
        lastRecord = now
        withContext(Dispatchers.Default) {
            val matcher = LiveMatcher(dao.allItems().first())
            val rows = schedule.flatMap { (channel, programs) ->
                primetime(programs, now).mapNotNull { p -> matcher.match(p, channel.substringBefore(':'))?.let { AiredEntity(it.key, minOf(p.startMillis!!, now)) } }
            }.groupBy { it.itemKey }.map { (_, same) -> same.maxBy { it.at } }
            dao.saveAired(rows)
            dao.pruneAired(now - KEEP_MS)
        }
    }

    companion object {
        private const val INTERVAL_MS = 30 * 60_000L
        private const val DAY_MS = 24 * 3600_000L
        const val KEEP_MS = 30 * DAY_MS
        private val BRUSSELS = ZoneId.of("Europe/Brussels")

        /** Overdag zijn het vaak herhalingen van oude reeksen: enkel wat tussen 18 en 23 u begint. */
        internal fun primetime(programs: List<LiveProgram>, now: Long): List<LiveProgram> = programs.filter { p ->
            val start = p.startMillis ?: return@filter false
            start in now - DAY_MS..now + DAY_MS && Instant.ofEpochMilli(start).atZone(BRUSSELS).hour in 18..22
        }
    }
}
