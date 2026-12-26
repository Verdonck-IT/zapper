package be.verdonckit.zapper.plugins.vrtmax

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

/** Tegels zoals de programmagids van VRT MAX ze gaf op 26/12/2026. */
class VrtOnAirTest {

    private fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private fun tile(description: String, times: String) = JSONObject(
        """{"title":"Mush Mush & de Zwammetjes","description":"$description",
           "image":{"templateUrl":"https://screenshots.vrt.be/orig/vrtnu-static/screenshots/ketnet_auto.jpg"},
           "statusMeta":[{"type":"default","value":"$times"}],
           "progress":{"durationInSeconds":678,"progressInSeconds":538}}""",
    )

    @Test
    fun `programma met uren en afleveringsnummer`() {
        val p = VrtMaxProvider.onAir("vualto_ketnet_geo", tile("Aflevering 17", "12:06 tot 12:18"), at("2026-12-26T12:15:00+01:00"))!!
        assertEquals("live-vualto_ketnet_geo", p.channelItemId)
        assertEquals("Mush Mush & de Zwammetjes", p.title)
        assertEquals(17, p.episodeNumber)
        assertEquals(at("2026-12-26T12:06:00+01:00"), p.startMillis)
        assertEquals(at("2026-12-26T12:18:00+01:00"), p.endMillis)
    }

    @Test
    fun `over middernacht`() {
        val tile = tile("Iets", "23:40 tot 00:30")
        for (now in listOf("2026-12-26T23:50:00+01:00", "2026-12-27T00:10:00+01:00")) {
            val p = VrtMaxProvider.onAir("x", tile, at(now))!!
            assertEquals(at("2026-12-26T23:40:00+01:00"), p.startMillis)
            assertEquals(at("2026-12-27T00:30:00+01:00"), p.endMillis)
        }
    }

    @Test
    fun `zonder uren - uit de voortgang`() {
        val now = at("2026-12-26T12:15:00+01:00")
        val p = VrtMaxProvider.onAir("x", tile("", "live"), now)!!
        assertEquals(now - 538_000, p.startMillis)
        assertEquals(now + 140_000, p.endMillis)
        assertEquals(null, p.episodeNumber)
    }

    @Test
    fun `later vandaag, ook na middernacht`() {
        fun tile(title: String, time: String, link: String) = JSONObject(
            """{"title":"$title","description":"Aflevering 6853","indexMeta":[{"value":"$time"}],"statusMeta":[{"value":"29 min"}],
               "action":{"link":"$link"}}""",
        )
        val next = VrtMaxProvider.upcoming(
            "x",
            // Overlapt drie minuten met het lopende programma.
            listOf(tile("Blokken", "23:27u", "/vrtmax/a-z/blokken/"), tile("Het weer", "00:05u", "/vrtmax/event/abc/")),
            at("2026-12-26T23:30:00+01:00"),
        )
        assertEquals(listOf("blokken", null), next.map { it.itemId })
        assertEquals(at("2026-12-26T23:27:00+01:00"), next[0].startMillis)
        assertEquals(at("2026-12-26T23:56:00+01:00"), next[0].endMillis)
        assertEquals(at("2026-12-27T00:05:00+01:00"), next[1].startMillis)
        assertEquals(6853, next[0].episodeNumber)
    }

    @Test
    fun `datum van een aflevering uit het artikel-id`() {
        fun node(id: String) = JSONObject().put("trackingData", JSONObject().put("data", """{"${'$'}leti":"Kamp Waes","${'$'}tapi":"$id"}"""))
        assertEquals(1575565582845L, VrtMaxProvider.publishedAt(node("1575565582845")))
        assertEquals(null, VrtMaxProvider.publishedAt(node("abc")))
        assertEquals(null, VrtMaxProvider.publishedAt(JSONObject()))
    }
}
