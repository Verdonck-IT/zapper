package be.verdonckit.zapper.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecommenderTest {

    private val day = 24 * 3600_000L
    private val now = 1000 * day
    private val defaults = listOf("popular", "live", "drama", "crime", "comedy", "docu", "kids", "other")

    private fun signal(title: String, cats: Set<String>, daysAgo: Int = 0, text: String = title, weight: Double = 1.0) =
        TasteSignal(CategoryMapper.titleKey(title), title, cats, text, "play", now - daysAgo * day, weight)

    private fun candidate(title: String, vararg cats: String, description: String = "", provider: String = "play", rank: Int = 0) =
        Candidate(testItem(provider, title, title, description = description, rank = rank), cats.toSet())

    @Test
    fun `lege geschiedenis - standaardcategorieen en geen voorstellen`() {
        assertEquals(listOf("drama", "crime", "comedy"), Recommender.topCategories(emptyList(), defaults, now))
        assertTrue(Recommender.recommend(listOf(candidate("A", "drama")), emptyList(), now).isEmpty())
    }

    @Test
    fun `meest bekeken categorieen, recent weegt zwaarder`() {
        val signals = listOf(signal("a", setOf("docu")), signal("b", setOf("docu")), signal("c", setOf("comedy")), signal("d", setOf("crime"), daysAgo = 200))
        assertEquals(listOf("docu", "comedy", "crime"), Recommender.topCategories(signals, defaults, now))
    }

    @Test
    fun `popular, live en other zijn geen smaak`() {
        val top = Recommender.topCategories(listOf(signal("a", setOf("popular", "live", "other", "docu"))), defaults, now)
        assertEquals("docu", top.first())
        assertTrue(top.none { it in setOf("popular", "live", "other") })
    }

    @Test
    fun `voorstel lijkt op wat je keek, met de reden`() {
        val signals = listOf(signal("Witse", setOf("crime"), text = "Witse commissaris lost moorden op in Halle"))
        val recs = Recommender.recommend(
            listOf(
                candidate("Bakken", "lifestyle", description = "taarten en gebak"),
                candidate("Flikken", "crime", description = "politie in Gent"),
                candidate("Aspe", "crime", description = "commissaris Van In lost moorden op in Brugge"),
            ),
            signals, now,
        )
        assertEquals(listOf("Aspe", "Flikken"), recs.map { it.item.title })
        assertEquals("Witse", recs.first().because)
    }

    @Test
    fun `bekeken programma's en kids vallen weg, tenzij je kids kijkt`() {
        val candidates = listOf(candidate("Witse", "crime"), candidate("Aspe", "crime"), candidate("Bumba", "kids"))
        val crime = signal("Witse", setOf("crime"))
        assertEquals(listOf("Aspe"), Recommender.recommend(candidates, listOf(crime), now).map { it.item.title })
        val withKids = Recommender.recommend(candidates, listOf(crime, signal("Tik Tak", setOf("kids"))), now)
        assertTrue(withKids.any { it.item.title == "Bumba" })
    }

    @Test
    fun `onlangs op tv geeft een duwtje, maar enkel binnen je smaak`() {
        val candidates = listOf(candidate("Oud", "crime"), candidate("Nieuw", "crime"), candidate("Voetbal", "sport"))
        val aired = mapOf(CategoryMapper.titleKey("Nieuw") to now - day, CategoryMapper.titleKey("Voetbal") to now)
        val recs = Recommender.recommend(candidates, listOf(signal("Witse", setOf("crime"))), now, airedAt = aired)
        assertEquals(listOf("Nieuw", "Oud"), recs.map { it.item.title })
    }

    @Test
    fun `niet allemaal uit dezelfde categorie`() {
        val signals = listOf(signal("x", setOf("crime")), signal("y", setOf("crime")), signal("z", setOf("comedy")))
        val candidates = (1..20).map { candidate("Crime $it", "crime") } + (1..5).map { candidate("Lachen $it", "comedy") }
        val first = Recommender.recommend(candidates, signals, now, limit = 10)
        assertTrue(first.take(6).any { "comedy" in it.categories })
    }
}

class LiveRankingTest {

    private fun ch(id: String, title: String) = testItem("vtmgo", id, title, kind = "LIVE")

    @Test
    fun `eerst wat je volgt, dan je zenders, dan de populairste`() {
        val channels = listOf(ch("1", "VTM"), ch("2", "VTM 2"), ch("3", "VTM 3"), ch("4", "VTM 4"))
        val ranked = Recommender.rankLive(
            channels,
            followed = setOf("vtmgo:4"),
            channelMs = mapOf("vtmgo:3" to 3_600_000L),
            popularity = { channels.indexOf(it) },
        )
        assertEquals(listOf("VTM 4", "VTM 3", "VTM", "VTM 2"), ranked.map { it.title })
    }

    @Test
    fun `zonder gids of geschiedenis blijft de vaste volgorde`() {
        val channels = listOf(ch("2", "VTM 2"), ch("1", "VTM"))
        val ranked = Recommender.rankLive(channels, emptySet(), emptyMap()) { if (it.title == "VTM") 0 else 1 }
        assertEquals(listOf("VTM", "VTM 2"), ranked.map { it.title })
    }
}
