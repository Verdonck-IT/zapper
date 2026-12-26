package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.Episode
import be.verdonckit.zapper.api.LiveProgram
import be.verdonckit.zapper.api.Season
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class MyListStatusTest {

    private val day = 24 * 3600_000L
    private val now = 20_000 * day

    private fun entry(id: String, index: Int = 0) =
        MyListEntity("play:$id", "play", id, "SERIES", id, null, null, null, null, null, index, now - index)

    private fun status(id: String, newestDaysAgo: Int? = null, finished: Boolean = false, firstSeen: Long = 0) =
        "play:$id" to ListStatusEntity("play:$id", firstSeen, newestDaysAgo?.let { now - it * day }, finished = finished, checkedAt = now)

    private fun ep(n: Int, daysAgo: Int? = null, number: Int? = n) =
        Episode(id = "e$n", title = "A$n", playableId = "p$n", episodeNumber = number, publishedAtMillis = daysAgo?.let { now - it * day })

    private val watched = WatchState(100, 100, true)

    private fun order(vararg s: Pair<String, ListStatusEntity>, ids: List<String>, watchedAt: Map<String, Long> = emptyMap()) =
        MyListStatus.order(ids.mapIndexed { i, id -> entry(id, i) }, mapOf(*s), watchedAt, now).map { it.entry.itemId }

    @Test
    fun `uitgekeken achteraan, lang afgelopen na recent`() {
        assertEquals(
            listOf("Expeditie", "Onbekend", "Feta", "Slimste"),
            order(
                status("Slimste", 5, finished = true), status("Feta", 1600), status("Expeditie", 20), status("Onbekend"),
                ids = listOf("Slimste", "Feta", "Onbekend", "Expeditie"),
            ),
        )
    }

    @Test
    fun `oude reeks die je pas toevoegde of nu aan het kijken bent staat vooraan`() {
        val s = arrayOf(status("Recent", 10), status("Oud", 1600, firstSeen = now - day), status("Bezig", 2000))
        assertEquals(listOf("Oud", "Bezig", "Recent"), order(*s, ids = listOf("Recent", "Oud", "Bezig"), watchedAt = mapOf("play:Bezig" to now - 2 * day)))
    }

    @Test
    fun `nog niets nagekeken - volgorde van het platform`() {
        assertEquals(listOf("A", "B", "C"), order(ids = listOf("A", "B", "C")))
    }

    @Test
    fun `uitgekeken tot er een nieuwe aflevering is`() {
        val row = ListStatusEntity("play:x", 0)
        val done = MyListStatus.update(row, listOf(ep(1, 20), ep(2, 10)), mapOf("p1" to watched, "p2" to watched), now)
        assertTrue(done.finished)
        assertEquals(now - 10 * day, done.newestEpisodeAt)
        val more = MyListStatus.update(done, listOf(ep(1, 20), ep(2, 10), ep(3, 0)), mapOf("p1" to watched, "p2" to watched), now)
        assertFalse(more.finished)
        assertEquals(now, more.newestEpisodeAt)
        assertFalse(MyListStatus.update(row, listOf(ep(1)), emptyMap(), now).finished)
        assertFalse(MyListStatus.update(row, emptyList(), emptyMap(), now).finished)
    }

    @Test
    fun `zonder datums telt een andere laatste aflevering als nieuw, maar niet de eerste keer`() {
        val first = MyListStatus.update(ListStatusEntity("vtmgo:x", 0), listOf(ep(1)), emptyMap(), now - day)
        assertEquals(null, first.newestEpisodeAt)
        assertEquals(now, MyListStatus.update(first, listOf(ep(1), ep(2)), emptyMap(), now).newestEpisodeAt)
    }

    @Test
    fun `trailers tellen niet, dagelijks programma op datum`() {
        assertEquals(listOf("Afleveringen"), MyListStatus.relevantSeasons(listOf(Season("a", "Afleveringen"), Season("t", "Trailer"))).map { it.title })
        val seasons = listOf("Vandaag in Thuis", "Seizoen 4", "Seizoen 3", "Seizoen 2", "Seizoen 1").map { Season(it, it) }
        assertEquals(listOf("Seizoen 2", "Seizoen 3", "Seizoen 4"), MyListStatus.relevantSeasons(seasons).map { it.title })
        val daily = listOf(ep(3, 1, null), ep(2, 2, null), ep(1, 3, null))
        assertEquals(listOf("p1", "p2", "p3"), MyListStatus.watchOrder(daily).map { it.playableId })
    }

    @Test
    fun `enkel primetime van gisteren tot morgen`() {
        fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        val programs = listOf("2026-12-26T14:00:00+01:00", "2026-12-26T20:40:00+01:00", "2026-12-28T20:40:00+01:00").map { LiveProgram("c", it, startMillis = at(it)) }
        assertEquals(listOf("2026-12-26T20:40:00+01:00"), AiredLog.primetime(programs, at("2026-12-26T13:00:00+01:00")).map { it.title })
    }
}
