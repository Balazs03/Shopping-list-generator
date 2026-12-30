package com.example.shoppinglistgenerator.model

/**
 * Kézi szinonimaszótár: kanonikus név -> az ugyanazt jelentő alakok.
 *
 * Az egyezés kis/nagybetűtől, ékezettől, szóközöktől és írásjelektől függetlenül történik,
 * ezért pl. a "vörös hagyma", "Vöröshagyma" és "voroshagyma" alakot nem kell külön felvenni.
 * A többes szám (pl. "tojások") és az elírások (pl. "listz") kezeléséhez sem kell bejegyzés.
 *
 * Bővíthető: csak olyan párt vegyél fel, ami a bevásárlásnál biztosan ugyanaz a termék.
 */
object IngredientSynonyms {

    private val groups: Map<String, List<String>> = mapOf(
        "liszt" to listOf("finomliszt", "búzaliszt", "búzafinomliszt", "BL55", "fehér liszt"),
        "cukor" to listOf("kristálycukor"),
        "hagyma" to listOf("vöröshagyma"),
        "étolaj" to listOf("olaj", "napraforgóolaj", "napraforgó étolaj"),
        "burgonya" to listOf("krumpli", "pityóka", "kolompér"),
        "sárgarépa" to listOf("répa", "murok"),
        "bors" to listOf("őrölt bors", "fekete bors", "őrölt fekete bors"),
        "só" to listOf("asztali só", "konyhasó"),
        "tojás" to listOf("tyúktojás"),
        "csirkemell" to listOf("csirkemellfilé", "csirkemell filé", "csirkemellfilet"),
        "pirospaprika" to listOf("őrölt paprika", "őrölt pirospaprika", "fűszerpaprika", "őrölt fűszerpaprika"),
        "paradicsompüré" to listOf("sűrített paradicsom", "paradicsomsűrítmény"),
        "spagetti" to listOf("spaghetti", "spagettitészta"),
        "zsemlemorzsa" to listOf("prézli"),
        "zsír" to listOf("sertészsír", "disznózsír"),
        "padlizsán" to listOf("tojásgyümölcs", "vinete"),
        "citromlé" to listOf("citrom leve"),
        "ketchup" to listOf("kecsap"),
        "zabpehely" to listOf("zabpelyhek")
    )

    /**
     * Hasonló írású, de különböző termékek: ezeket soha nem vonjuk össze
     * és nem is kérdezünk rájuk.
     */
    private val knownDifferent: List<Pair<String, String>> = listOf(
        "bors" to "borsó"
    )

    private val canonicalKeys: Set<String> by lazy {
        groups.keys.map { IngredientNames.normalize(it) }.toSet()
    }

    /** Hajtogatott (ékezet és szóköz nélküli) alak -> kanonikus kulcs. */
    private val index: Map<String, String> by lazy {
        buildMap {
            groups.forEach { (canonical, aliases) ->
                val key = IngredientNames.normalize(canonical)
                (aliases + canonical).forEach { put(IngredientNames.fold(IngredientNames.normalize(it)), key) }
            }
        }
    }

    private val differentPairs: Set<Set<String>> by lazy {
        knownDifferent.map { (a, b) ->
            setOf(IngredientNames.fold(IngredientNames.normalize(a)), IngredientNames.fold(IngredientNames.normalize(b)))
        }.toSet()
    }

    fun lookup(folded: String): String? = index[folded]

    fun isCanonical(key: String): Boolean = key in canonicalKeys

    fun areKnownDifferent(foldedA: String, foldedB: String): Boolean = setOf(foldedA, foldedB) in differentPairs
}
