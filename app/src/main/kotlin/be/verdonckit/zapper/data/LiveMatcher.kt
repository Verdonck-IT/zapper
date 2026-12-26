package be.verdonckit.zapper.data

import be.verdonckit.zapper.api.LiveProgram

/**
 * Koppelt een live-uitzending aan een programma in de catalogus: op het id van het platform, anders op exact
 * dezelfde (genormaliseerde) titel. Bij twijfel geen koppeling: liever niets dan het verkeerde programma.
 */
class LiveMatcher(items: List<ItemEntity>) {

    private val byKey = items.filter { it.kind != "LIVE" }.associateBy { it.key }
    private val byTitle = byKey.values.groupBy { CategoryMapper.titleKey(it.title) }

    fun match(program: LiveProgram, providerId: String): ItemEntity? {
        program.itemId?.let { byKey["$providerId:$it"] }?.let { return it }
        val candidates = byTitle[CategoryMapper.titleKey(program.title).ifEmpty { return null }].orEmpty()
        val own = candidates.filter { it.providerId == providerId }
        if (own.isNotEmpty()) {
            return own.singleOrNull()
                ?: own.singleOrNull { it.kind == "SERIES" }.takeIf { program.episodeNumber != null }
        }
        // Andere zender: een film met dezelfde titel is vaak een andere film.
        val series = candidates.filter { it.kind == "SERIES" }
        return series.firstOrNull()?.takeIf { candidates.size == series.size && series.distinctBy { it.providerId }.size == series.size }
    }
}
