package com.example.shoppinglistgenerator.model

import java.text.Normalizer

/** Két hozzávalónév összevetésének eredménye. */
enum class NameMatch {
    /** Biztosan ugyanaz: automatikusan összevonjuk. */
    SAME,

    /** Kétes: rákérdezünk a felhasználónál. */
    ASK,

    /** Különböző termékek. */
    DIFFERENT
}

/**
 * Bizonytalan párosítás, amire rá kell kérdezni.
 * [keyA] / [keyB] a belső kulcsok (a válasz rögzítéséhez), [nameA] / [nameB] a megjelenített nevek.
 */
data class MergeSuggestion(
    val keyA: String,
    val keyB: String,
    val nameA: String,
    val nameB: String,
    /** Az LLM véleménye; null, ha még nincs válasz. */
    val aiOpinion: AiOpinion? = null
)

/** Az LLM véleménye két névről. */
enum class AiOpinion {
    /** Ugyanaz a termék (pl. krumpli / burgonya). */
    SAME,

    /** Lehet ugyanaz: az egyik a másik általánosabb neve (pl. barack / sárgabarack). */
    MAYBE,

    /** Különböző termékek. */
    DIFFERENT
}

/**
 * Az LLM válasza egy névre: a termék egységes neve és a rokon termékek, amikre ugyanezzel
 * a névvel is szoktak utalni (pl. "barack" -> őszibarack, sárgabarack).
 */
data class AiProductInfo(
    val product: String,
    val related: List<String> = emptyList()
)

object IngredientNames {

    private val PUNCTUATION = Regex("[\\p{P}\\p{S}&&[^%]]")
    private val WHITESPACE = Regex("\\s+")
    private val DIACRITICS = Regex("\\p{Mn}+")

    /** A többes szám jele mássalhangzó után (folded alak: ök -> ok). */
    private val PLURAL_AFTER_CONSONANT = listOf("ok", "ek", "ak")
    private const val VOWELS = "aeiou"

    /** Ennél rövidebb szavakat nem vetünk össze elírásként (só, tej, tea, bab...). */
    private const val MIN_FUZZY_LENGTH = 4

    /** Az ékezetben eltérő alakok csak ennyi betűtől vonhatók össze automatikusan (sör / sor). */
    private const val MIN_AUTO_ACCENT_LENGTH = 4

    /** Egy betűs cserének vagy kihagyásnak ennyi betűtől hiszünk el automatikusan egy elírást. */
    private const val MIN_AUTO_TYPO_LENGTH = 7

    /** Szomszédos betűk felcserélésének (liszt / listz) ennyi betűtől hiszünk el automatikusan egy elírást. */
    private const val MIN_AUTO_SWAP_LENGTH = 5

    /** 1. lépés: kisbetű, írásjelek ki, a szóközök összevonva. */
    fun normalize(name: String): String =
        name.lowercase()
            .replace(PUNCTUATION, " ")
            .replace(WHITESPACE, " ")
            .trim()

    /** Ékezetek és szóközök nélküli alak, csak a hasonlításhoz. */
    fun fold(key: String): String =
        Normalizer.normalize(key, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .replace(" ", "")

    /** 2. lépés: normalizálás, majd a szinonimaszótár szerinti kanonikus kulcs. */
    fun canonicalKey(name: String): String {
        val key = normalize(name)
        return IngredientSynonyms.lookup(fold(key)) ?: key
    }

    /** 3. lépés: két kanonikus kulcs összevetése elírásokra. */
    fun compare(a: String, b: String): NameMatch {
        if (a == b) return NameMatch.SAME
        val fa = fold(a)
        val fb = fold(b)
        val minLength = minOf(fa.length, fb.length)

        // Csak ékezetben vagy szóközben tér el ("líszt" / "liszt", "zsemle morzsa" / "zsemlemorzsa")
        if (fa == fb) return if (minLength >= MIN_AUTO_ACCENT_LENGTH) NameMatch.SAME else NameMatch.ASK
        if (IngredientSynonyms.areKnownDifferent(fa, fb)) return NameMatch.DIFFERENT
        // Eltérő számok, pl. "tejföl 20%" / "tejföl 12%": más termék
        if (fa.filter(Char::isDigit) != fb.filter(Char::isDigit)) return NameMatch.DIFFERENT
        if (minLength < MIN_FUZZY_LENGTH) return NameMatch.DIFFERENT
        if (isPlural(fa, fb)) return NameMatch.SAME

        val distance = editDistance(fa, fb)
        return when {
            // Az egyik a másik folytatása (paprika / paprikás): lehet más termék
            distance == 1 && isExtension(fa, fb) -> NameMatch.ASK
            distance == 1 && isAdjacentSwap(fa, fb) ->
                if (minLength >= MIN_AUTO_SWAP_LENGTH) NameMatch.SAME else NameMatch.ASK
            distance == 1 && minLength >= MIN_AUTO_TYPO_LENGTH -> NameMatch.SAME
            distance == 1 -> NameMatch.ASK
            distance == 2 && minLength >= MIN_AUTO_TYPO_LENGTH -> NameMatch.ASK
            else -> NameMatch.DIFFERENT
        }
    }

    /** A szótárban "hasonló, de különböző"-ként jelölt pár (pl. bors / borsó). */
    fun isKnownDifferent(a: String, b: String): Boolean =
        IngredientSynonyms.areKnownDifferent(fold(a), fold(b))

    private fun isExtension(a: String, b: String): Boolean =
        if (a.length < b.length) b.startsWith(a) else a.startsWith(b)

    /** "alma" / "almák", "tojás" / "tojások" (hajtogatott alakban). */
    private fun isPlural(a: String, b: String): Boolean {
        val (short, long) = if (a.length < b.length) a to b else b to a
        if (!long.startsWith(short)) return false
        val suffix = long.substring(short.length)
        return if (short.last() in VOWELS) suffix == "k" else suffix in PLURAL_AFTER_CONSONANT
    }

    private fun isAdjacentSwap(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        val diff = a.indices.filter { a[it] != b[it] }
        return diff.size == 2 && diff[1] == diff[0] + 1 &&
            a[diff[0]] == b[diff[1]] && a[diff[1]] == b[diff[0]]
    }

    /** Damerau–Levenshtein (OSA) távolság: beszúrás, törlés, csere és szomszédos betűk cseréje. */
    internal fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }
}

/**
 * A hozzávalónevek (receptek és kamra) csoportosítása: a biztosan egyező neveket egy kulcs alá
 * vonja, a kétes párokat pedig [suggestions]-ben adja vissza.
 *
 * @param confirmed a felhasználó által "ugyanaz"-nak jelölt kulcspárok
 * @param rejected a felhasználó által "nem ugyanaz"-nak jelölt kulcspárok
 * @param aiProducts az LLM válaszai: kulcs -> termék és rokon termékek. Ha két név terméke
 *   egyezik, vagy az egyik a másik rokona (barack / sárgabarack), az is rákérdezést vált ki
 *   (a helyi lépések által nem felismert szinonimákhoz, pl. újhagyma / zöldhagyma).
 */
class IngredientNameResolver(
    names: List<String>,
    confirmed: Set<Set<String>> = emptySet(),
    rejected: Set<Set<String>> = emptySet(),
    aiProducts: Map<String, AiProductInfo> = emptyMap()
) {
    private data class Pending(val a: String, val b: String, val ai: AiOpinion?)

    /** Az LLM válasza kulcsokra alakítva. */
    private data class AiKeys(val product: String, val related: Set<String>)

    private val parent = mutableMapOf<String, String>()
    private val priority: Map<String, Int>
    private val rawNamesByKey: Map<String, List<String>>
    private val aiKeys: Map<String, AiKeys> = aiProducts.mapValues { (_, info) ->
        AiKeys(
            product = IngredientNames.canonicalKey(info.product),
            related = info.related.map { IngredientNames.canonicalKey(it) }.filter { it.isNotEmpty() }.toSet()
        )
    }

    val suggestions: List<MergeSuggestion>

    /** Az összes előforduló kulcs (ezekről kérdezhetjük az LLM-et). */
    val keys: Set<String>
        get() = priority.keys

    init {
        rawNamesByKey = names
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .groupBy { IngredientNames.canonicalKey(it) }
            .filterKeys { it.isNotEmpty() }

        // Egy csoport kulcsa: a szótárbeli név, különben a leggyakoribb, különben az első előforduló
        val ordered = rawNamesByKey.keys
            .sortedWith(
                compareByDescending<String> { IngredientSynonyms.isCanonical(it) }
                    .thenByDescending { rawNamesByKey.getValue(it).size }
            )
        priority = ordered.withIndex().associate { it.value to it.index }
        ordered.forEach { parent[it] = it }

        val pending = mutableListOf<Pending>()
        for (i in ordered.indices) {
            for (j in i + 1 until ordered.size) {
                val a = ordered[i]
                val b = ordered[j]
                val pair = setOf(a, b)
                when {
                    pair in rejected -> Unit
                    pair in confirmed -> union(a, b)
                    else -> {
                        val ai = aiOpinion(a, b)
                        when (IngredientNames.compare(a, b)) {
                            NameMatch.SAME -> union(a, b)
                            NameMatch.ASK -> pending += Pending(a, b, ai)
                            // Helyben különbözőnek tűnik, de az AI szerint (lehet) ugyanaz: rákérdezünk
                            NameMatch.DIFFERENT ->
                                if ((ai == AiOpinion.SAME || ai == AiOpinion.MAYBE) &&
                                    !IngredientNames.isKnownDifferent(a, b)
                                ) {
                                    pending += Pending(a, b, ai)
                                }
                        }
                    }
                }
            }
        }

        suggestions = pending
            .map { Pending(root(it.a), root(it.b), it.ai) }
            .filter { it.a != it.b && setOf(it.a, it.b) !in rejected }
            .groupBy { setOf(it.a, it.b) }
            .map { (_, group) ->
                val first = group.first()
                // A legerősebb vélemény számít: ugyanaz > lehet > különböző
                val ai = listOf(AiOpinion.SAME, AiOpinion.MAYBE, AiOpinion.DIFFERENT)
                    .firstOrNull { opinion -> group.any { it.ai == opinion } }
                MergeSuggestion(first.a, first.b, displayName(first.a), displayName(first.b), ai)
            }
    }

    private fun aiOpinion(a: String, b: String): AiOpinion? {
        val ia = aiKeys[a] ?: return null
        val ib = aiKeys[b] ?: return null
        return when {
            ia.product == ib.product || IngredientNames.compare(ia.product, ib.product) == NameMatch.SAME ->
                AiOpinion.SAME
            ib.product in ia.related || ia.product in ib.related || b in ia.related || a in ib.related ->
                AiOpinion.MAYBE
            else -> AiOpinion.DIFFERENT
        }
    }

    /** A név csoportjának kulcsa; az azonos kulcsú neveket kell összevonni. */
    fun keyOf(name: String): String {
        val key = IngredientNames.canonicalKey(name)
        return if (key in parent) root(key) else key
    }

    /** A csoport megjelenített neve: a kulcshoz tartozó leggyakoribb eredeti írásmód. */
    fun displayName(key: String): String =
        rawNamesByKey[root(key)].orEmpty()
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: key

    private fun root(key: String): String {
        val p = parent[key] ?: return key
        if (p == key) return key
        return root(p).also { parent[key] = it }
    }

    private fun union(a: String, b: String) {
        val ra = root(a)
        val rb = root(b)
        if (ra == rb) return
        if (priority.getValue(ra) <= priority.getValue(rb)) parent[rb] = ra else parent[ra] = rb
    }
}
