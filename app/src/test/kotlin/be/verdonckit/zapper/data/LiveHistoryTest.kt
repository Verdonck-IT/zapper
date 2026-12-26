package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.Episode
import be.verdonckit.zapper.api.LiveProgram
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveHistoryTest {

    private val min = 60_000L
    private fun ep(season: Int?, n: Int?, title: String = "Aflevering $n", available: Boolean = true) =
        Episode(id = "s$season-e$n", title = title, playableId = "s${season}e$n", seasonNumber = season, episodeNumber = n, available = available)

    private val order = listOf(ep(1, 1), ep(1, 2), ep(2, 1), ep(2, 2, "De Bruiloft"), ep(2, 4))

    private fun find(season: Int?, episode: Int?, title: String? = null, finished: Boolean, watched: Set<String> = emptySet()) =
        findFollowUp(order, season, episode, title, finished, watched)

    @Test
    fun `uitgekeken - de volgende, ook over seizoenen heen`() {
        assertEquals("s2e1", (find(1, 2, finished = true) as FollowUp.Play).episode.playableId)
        assertEquals("s2e2", (find(2, 1, finished = true) as FollowUp.Play).episode.playableId)
    }

    @Test
    fun `vroeg gestopt - dezelfde aflevering`() {
        assertEquals("s2e1", (find(2, 1, finished = false) as FollowUp.Play).episode.playableId)
    }

    @Test
    fun `al bekeken afleveringen overslaan`() {
        assertEquals("s2e4", (find(2, 1, finished = true, watched = setOf("s2e2")) as FollowUp.Play).episode.playableId)
    }

    @Test
    fun `nog geen volgende aflevering - niets`() {
        assertEquals(FollowUp.UpToDate, find(2, 4, finished = true))
    }

    @Test
    fun `uitgezonden aflevering niet on demand - de eerstvolgende erna, anders het programma`() {
        assertEquals("s2e4", (find(2, 3, finished = true) as FollowUp.Play).episode.playableId)
        assertEquals(FollowUp.Unknown, find(2, 3, finished = false))
        assertEquals(FollowUp.Unknown, find(3, 1, finished = true))
    }

    @Test
    fun `zonder seizoen enkel als het nummer uniek is, anders op titel`() {
        assertEquals("s2e4", (find(null, 4, finished = false) as FollowUp.Play).episode.playableId)
        assertEquals(FollowUp.Unknown, find(null, 1, finished = false))
        assertEquals("s2e2", (find(null, null, "de bruiloft", finished = false) as FollowUp.Play).episode.playableId)
        assertEquals(FollowUp.Unknown, find(null, null, null, finished = true))
    }

    @Test
    fun `uitgekeken = gestopt op het einde en minstens de helft gezien`() {
        assertTrue(LiveHistory.isFinished(0, 60 * min, stoppedAt = 55 * min, watchedMs = 50 * min))
        assertFalse(LiveHistory.isFinished(0, 60 * min, stoppedAt = 40 * min, watchedMs = 40 * min))
        // Enkel de laatste 6 minuten gezien.
        assertFalse(LiveHistory.isFinished(0, 60 * min, stoppedAt = 60 * min, watchedMs = 6 * min))
        assertFalse(LiveHistory.isFinished(null, null, stoppedAt = 60 * min, watchedMs = 60 * min))
    }

    @Test
    fun `zelfde uitzending telt samen na zappen, een andere niet`() {
        val a = LiveProgram("live-1", "Familie", startMillis = 1000)
        assertEquals(LiveHistory.historyId("vtmgo:live-1", a, 5), LiveHistory.historyId("vtmgo:live-1", a, 9_000_000))
        assertNotEquals(LiveHistory.historyId("vtmgo:live-1", a, 5), LiveHistory.historyId("vtmgo:live-1", a.copy(title = "Nieuws"), 5))
        assertNotEquals(LiveHistory.historyId("vtmgo:live-1", a, 5), LiveHistory.historyId("vtmgo:live-1", a.copy(startMillis = 2000), 5))
    }
}
