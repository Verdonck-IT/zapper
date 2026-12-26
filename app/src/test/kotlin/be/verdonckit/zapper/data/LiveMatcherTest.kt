package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.LiveProgram
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LiveMatcherTest {

    private fun live(title: String, itemId: String? = null, episode: Int? = null) =
        LiveProgram(channelItemId = "live-1", title = title, itemId = itemId, episodeNumber = episode)

    private val matcher = LiveMatcher(
        listOf(
            testItem("vtmgo", "1", "Familie"),
            testItem("play", "2", "De Slimste Mens ter Wereld"),
            testItem("play", "3", "NCIS: Origins"),
            testItem("vtmgo", "4", "NCIS: Origins"),
            testItem("vtmgo", "5", "Fargo"),
            testItem("vtmgo", "6", "Fargo", kind = "MOVIE"),
            testItem("vtmgo", "7", "Titanic", kind = "MOVIE"),
            testItem("vtmgo", "8", "VTM", kind = "LIVE"),
        ),
    )

    @Test
    fun `op titel bij de eigen zender, zonder lidwoord en hoofdletters`() {
        assertEquals("play:2", matcher.match(live("Slimste mens ter wereld"), "play")?.key)
        assertEquals("vtmgo:4", matcher.match(live("NCIS: Origins"), "vtmgo")?.key)
    }

    @Test
    fun `id van het platform gaat voor op de titel`() {
        assertEquals("play:3", matcher.match(live("Iets anders", itemId = "3"), "play")?.key)
        assertEquals("play:2", matcher.match(live("De Slimste Mens ter Wereld", itemId = "weg"), "play")?.key)
    }

    @Test
    fun `andere zender enkel voor een reeks`() {
        assertEquals("vtmgo:1", matcher.match(live("Familie"), "play")?.key)
        assertNull(matcher.match(live("Titanic"), "play"))
        assertEquals("vtmgo:7", matcher.match(live("Titanic"), "vtmgo")?.key)
    }

    @Test
    fun `film en reeks met dezelfde titel - enkel met afleveringsnummer`() {
        assertNull(matcher.match(live("Fargo"), "vtmgo"))
        assertEquals("vtmgo:5", matcher.match(live("Fargo", episode = 2), "vtmgo")?.key)
    }

    @Test
    fun `geen gelijkenis of een zender - niets`() {
        assertNull(matcher.match(live("Familieraad"), "vtmgo"))
        assertNull(matcher.match(live("VTM"), "vtmgo"))
        assertNull(matcher.match(live("!!!"), "vtmgo"))
    }
}

internal fun testItem(provider: String, id: String, title: String, kind: String = "SERIES", description: String? = null, rank: Int = 0) =
    ItemEntity(
        key = "$provider:$id", providerId = provider, itemId = id, kind = kind, title = title, description = description,
        posterUrl = null, backdropUrl = "b", logoUrl = null, playableId = null, year = null,
        dedupKey = CategoryMapper.titleKey(title), rank = rank, syncedAt = 0,
    )
