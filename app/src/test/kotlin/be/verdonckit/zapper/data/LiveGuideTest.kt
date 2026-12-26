package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.LiveProgram
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LiveGuideTest {

    private val min = 60_000L
    private fun p(title: String, start: Long, end: Long?) = LiveProgram("live-1", title, startMillis = start * min, endMillis = end?.let { it * min })
    private val day = listOf(p("A", 0, 30), p("B", 30, 60), p("C", 60, 90))

    @Test
    fun `nu en straks`() {
        val (now, next) = LiveGuide.currentAndNext(day, 35 * min)
        assertEquals("B", now?.title)
        assertEquals(listOf("C"), next.map { it.title })
    }

    @Test
    fun `gat of verouderde gids - geen lopend programma, wel wat komt`() {
        assertNull(LiveGuide.programAt(day, 120 * min))
        val (now, next) = LiveGuide.currentAndNext(listOf(p("A", 0, 10), p("B", 30, 60)), 20 * min)
        assertNull(now)
        assertEquals("B", next.single().title)
        assertEquals("C", LiveGuide.programAt(day, 91 * min)?.title)
    }

    @Test
    fun `verversen bewaart wat voorbij is en volgt een gewijzigd uur`() {
        val merged = LiveGuide.merge(day, listOf(p("B", 35, 65), p("C", 65, 95)))
        assertEquals(listOf("A" to 0L, "B" to 30L, "B" to 35L, "C" to 65L), merged.map { it.title to it.startMillis!! / min })
        assertEquals(day, LiveGuide.merge(day, emptyList()))
    }
}
