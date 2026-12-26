package be.verdonckit.zapper.data

import android.util.Log
import be.verdonckit.zapper.api.LiveProgram
import be.verdonckit.zapper.plugin.PluginManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Tv-gids van alle zenders ([be.verdonckit.zapper.api.StreamingProvider.tvGuide]), enkel in het geheugen.
 * Sleutel = [ItemEntity.key] van de zender. Lukt een platform niet, dan blijft het vorige antwoord staan;
 * zenders zonder gids ontbreken gewoon.
 */
class LiveGuide(private val plugins: PluginManager) {

    private val _schedule = MutableStateFlow<Map<String, List<LiveProgram>>>(emptyMap())

    /** Per zender op beginuur, incl. enkele voorbije programma's; zie [currentAndNext]. */
    val schedule: StateFlow<Map<String, List<LiveProgram>>> = _schedule.asStateFlow()

    private val mutex = Mutex()
    private var lastRefresh = 0L

    suspend fun refresh(maxAgeMs: Long = REFRESH_MS) = mutex.withLock {
        val startedAt = System.currentTimeMillis()
        val loaded = plugins.plugins.value.values
        if (loaded.isEmpty() || startedAt - lastRefresh < maxAgeMs) return@withLock
        lastRefresh = startedAt
        val fresh = coroutineScope {
            loaded.map { plugin ->
                async {
                    try {
                        plugin.provider.tvGuide().groupBy { "${plugin.id}:${it.channelItemId}" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "${plugin.id}: tv-gids ophalen mislukt: ${e.message}")
                        emptyMap()
                    }
                }
            }.awaitAll()
        }
        _schedule.update { old -> fresh.fold(old) { acc, guide -> acc + guide.mapValues { (key, new) -> merge(acc[key].orEmpty(), new) } } }
    }

    /** Het programma dat op [at] speelde (bij uitgesteld kijken ligt dat vóór nu). */
    fun programAt(channelKey: String, at: Long): LiveProgram? = _schedule.value[channelKey]?.let { programAt(it, at) }

    companion object {
        private const val TAG = "LiveGuide"
        const val REFRESH_MS = 2 * 60_000L
        private const val KEEP_PAST = 4

        /** Uitzendingen lopen vaak iets uit; zonder nieuwer antwoord nog even laten staan. */
        private const val OVERRUN_MS = 3 * 60_000L

        fun programAt(programs: List<LiveProgram>, at: Long): LiveProgram? =
            programs.lastOrNull { (it.startMillis ?: Long.MIN_VALUE) <= at }
                ?.takeIf { p -> p.endMillis?.let { at < it + OVERRUN_MS } ?: true }

        /** Lopend programma (null = onbekend) en wat erna komt. */
        fun currentAndNext(programs: List<LiveProgram>, at: Long): Pair<LiveProgram?, List<LiveProgram>> =
            programAt(programs, at) to programs.filter { (it.startMillis ?: 0) > at }

        /** Nieuwe gids wint; enkel wat al voorbij was vóór die begint, blijft staan (voor uitgesteld kijken). */
        internal fun merge(old: List<LiveProgram>, new: List<LiveProgram>): List<LiveProgram> {
            val from = new.firstOrNull()?.startMillis ?: return new.ifEmpty { old }
            return old.filter { (it.startMillis ?: Long.MAX_VALUE) < from }.takeLast(KEEP_PAST) + new
        }
    }
}
