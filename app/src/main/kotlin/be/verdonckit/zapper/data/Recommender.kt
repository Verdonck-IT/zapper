package be.verdonckit.zapper.data

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Iets wat je keek (live of on demand); [at] bepaalt hoe zwaar het nog weegt. */
data class TasteSignal(
    val dedupKey: String,
    val title: String,
    val categories: Set<String>,
    /** Titel + omschrijving, om op inhoud te vergelijken. */
    val text: String,
    val providerId: String,
    val at: Long,
    val weight: Double = 1.0,
)

data class Candidate(val item: ItemEntity, val categories: Set<String>)

/** [because] = titel van wat je keek en hier het meest op lijkt. */
data class Recommendation(val item: ItemEntity, val categories: Set<String>, val because: String)

/** Voorstellen op basis van kijkgedrag. Rekent volledig lokaal, zonder netwerk of AI. */
object Recommender {

    /** Rijen die niets over smaak zeggen. */
    private val NEUTRAL = setOf("popular", "live", "other")
    private const val KIDS = "kids"
    private const val AIRED_HALF_LIFE_MS = 7.0 * 24 * 3600_000
    private const val HALF_LIFE_MS = 30.0 * 24 * 3600_000

    private fun decayed(s: TasteSignal, now: Long) = s.weight * 0.5.pow((now - s.at).coerceAtLeast(0) / HALF_LIFE_MS)

    private fun categoryWeights(signals: List<TasteSignal>, now: Long): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (s in signals) {
            val cats = s.categories - NEUTRAL
            cats.forEach { out.merge(it, decayed(s, now) / sqrt(cats.size.toDouble()), Double::plus) }
        }
        return out
    }

    /** De [n] meest bekeken categorieën; aangevuld in de vaste volgorde van [ordered] zolang je weinig keek. */
    fun topCategories(signals: List<TasteSignal>, ordered: List<String>, now: Long, n: Int = 3): List<String> {
        val weights = categoryWeights(signals, now)
        val usable = ordered.filter { it !in NEUTRAL }
        val watched = usable.filter { it in weights }.sortedByDescending { weights.getValue(it) }
        return (watched + usable.filter { it !in weights && it != KIDS }).take(n)
    }

    /** [exclude] = dedupKeys die al elders staan (Mijn lijst). */
    fun recommend(
        candidates: List<Candidate>,
        signals: List<TasteSignal>,
        now: Long,
        limit: Int = 20,
        exclude: Set<String> = emptySet(),
        /** dedupKey → laatste keer in primetime op tv. */
        airedAt: Map<String, Long> = emptyMap(),
    ): List<Recommendation> {
        if (signals.isEmpty()) return emptyList()
        val weights = categoryWeights(signals, now)
        val maxWeight = weights.values.maxOrNull() ?: return emptyList()
        val seen = signals.map { it.dedupKey }.toSet() + exclude
        val watchesKids = (weights[KIDS] ?: 0.0) >= maxWeight * 0.1

        // Zelfde titel bij meerdere zenders = één voorstel.
        val pool = candidates
            .filter { it.item.kind != "LIVE" && it.item.dedupKey !in seen && (watchesKids || KIDS !in it.categories) }
            .distinctBy { it.item.dedupKey }

        // Zeldzame woorden wegen zwaarder: "commissaris" zegt meer dan "nieuwe".
        val top = signals.sortedByDescending { decayed(it, now) }.distinctBy { it.dedupKey }.take(MAX_SIGNALS)
        val poolTokens = pool.map { tokens("${it.item.title} ${it.item.description.orEmpty()}") }
        val documentCount = HashMap<String, Int>()
        poolTokens.forEach { t -> t.forEach { documentCount.merge(it, 1, Int::plus) } }
        fun idf(token: String) = ln((pool.size + 1.0) / ((documentCount[token] ?: 0) + 1.0)) + 0.1
        fun norm(tokens: Set<String>) = sqrt(tokens.sumOf { idf(it).pow(2) }).coerceAtLeast(1e-9)
        val signalTokens = top.map { tokens(it.text) }
        val signalNorms = signalTokens.map(::norm)
        val signalWeights = top.map { decayed(it, now) }.let { w -> val max = w.max().coerceAtLeast(1e-9); w.map { it / max } }
        val byToken = HashMap<String, MutableList<Int>>()
        signalTokens.forEachIndexed { i, t -> t.forEach { byToken.getOrPut(it) { mutableListOf() } += i } }
        val providers = signals.groupBy { it.providerId }.mapValues { (_, s) -> s.sumOf { decayed(it, now) } }
        val maxProvider = providers.values.max().coerceAtLeast(1e-9)

        data class Scored(val candidate: Candidate, val score: Double, val because: String)

        val scored = pool.mapIndexedNotNull { index, c ->
            val cats = c.categories - NEUTRAL
            val overlap = DoubleArray(top.size)
            poolTokens[index].forEach { t -> byToken[t]?.forEach { overlap[it] += idf(t).pow(2) } }
            val candidateNorm = norm(poolTokens[index])
            var best = -1
            var bestMatch = 0.0
            var bestText = 0.0
            for (i in top.indices) {
                val text = overlap[i] / (candidateNorm * signalNorms[i])
                val shared = cats.intersect(top[i].categories).size
                val category = if (shared == 0) 0.0 else shared / sqrt(cats.size.toDouble() * (top[i].categories - NEUTRAL).size)
                val match = (category + 2 * text) * (0.5 + 0.5 * signalWeights[i])
                if (match > bestMatch) { bestMatch = match; best = i }
                bestText = maxOf(bestText, text * signalWeights[i])
            }
            // Geen gedeelde categorie en amper dezelfde woorden: geen voorstel.
            val taste = cats.maxOfOrNull { weights[it] ?: 0.0 }?.div(maxWeight) ?: 0.0
            if (best < 0 || (taste == 0.0 && bestText < 0.15)) return@mapIndexedNotNull null
            val image = if (c.item.backdropUrl == null && c.item.posterUrl == null) -0.5 else 0.0
            val popular = if ("popular" in c.categories) 0.25 else 0.0
            val rank = 0.15 / (1 + c.item.rank / 20.0)
            val provider = 0.15 * (providers[c.item.providerId] ?: 0.0) / maxProvider
            // Een duwtje, geen toegangsticket: wat niet bij je smaak past, viel hierboven al weg.
            val aired = airedAt[c.item.dedupKey]?.let { 0.3 * 0.5.pow((now - it).coerceAtLeast(0) / AIRED_HALF_LIFE_MS) } ?: 0.0
            Scored(c, taste + 2 * bestText + popular + rank + provider + image + aired, top[best].title)
        }.sortedByDescending { it.score }.take(limit * 8)

        // Afwisselen: elk volgend voorstel uit dezelfde categorie of om dezelfde reden weegt minder.
        val remaining = scored.toMutableList()
        val picked = mutableListOf<Scored>()
        val categoryCount = HashMap<String, Int>()
        val reasonCount = HashMap<String, Int>()
        while (picked.size < limit && remaining.isNotEmpty()) {
            val next = remaining.maxBy { s ->
                val sameCategory = (s.candidate.categories - NEUTRAL).maxOfOrNull { categoryCount[it] ?: 0 } ?: 0
                s.score * 0.85.pow(sameCategory) * 0.9.pow(reasonCount[s.because] ?: 0)
            }
            remaining -= next
            picked += next
            (next.candidate.categories - NEUTRAL).forEach { categoryCount.merge(it, 1, Int::plus) }
            reasonCount.merge(next.because, 1, Int::plus)
        }
        return picked.map { Recommendation(it.candidate.item, it.candidate.categories, it.because) }
    }

    /** Zenders voor "Nu live voor jou": wat je volgt, dan waar je het langst naar kijkt, dan de populairste. */
    fun rankLive(
        channels: List<ItemEntity>,
        followed: Set<String>,
        channelMs: Map<String, Long>,
        popularity: (ItemEntity) -> Int,
    ): List<ItemEntity> = channels.sortedWith(
        compareByDescending<ItemEntity> { it.key in followed }
            .thenByDescending { channelMs[it.key] ?: 0L }
            .thenBy(popularity),
    )

    private const val MAX_SIGNALS = 40

    private val STOPWORDS = (
        "de het een en van in is op te met voor zijn dat die aan niet ook als om er maar naar bij uit dan nog wel door over " +
            "ze hij zij hun haar hem wordt worden werd was waren heeft hebben had kan kunnen moet moeten zal zullen gaat gaan " +
            "deze dit wat wie waar hoe tot tijdens tussen onder tegen zonder alle alles meer veel nieuwe nieuw twee drie eerste " +
            "elke elk na of je jij we wij ons onze zich zo al the and seizoen aflevering reeks serie programma maakt krijgt komt"
        ).split(' ').toSet()

    private fun tokens(text: String): Set<String> =
        CategoryMapper.normalize(text).split(' ').filterTo(HashSet()) { it.length > 2 && it !in STOPWORDS }
}
