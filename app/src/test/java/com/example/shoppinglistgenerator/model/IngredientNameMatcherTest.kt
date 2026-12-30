package com.example.shoppinglistgenerator.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientNameMatcherTest {

    private fun compare(a: String, b: String) =
        IngredientNames.compare(IngredientNames.canonicalKey(a), IngredientNames.canonicalKey(b))

    // --- 1. Normalizálás ---

    @Test
    fun normalize_removesCasePunctuationAndExtraSpaces() {
        assertEquals("liszt", IngredientNames.normalize("  Liszt, "))
        assertEquals("darált hús", IngredientNames.normalize("Darált   hús"))
        assertEquals("tejföl 20%", IngredientNames.normalize("Tejföl 20%"))
    }

    @Test
    fun accentAndSpaceDifferences_areSame() {
        assertEquals(NameMatch.SAME, compare("líszt", "liszt"))
        assertEquals(NameMatch.SAME, compare("zsemle morzsa", "zsemlemorzsa"))
    }

    // --- 2. Szinonimák ---

    @Test
    fun synonyms_mapToSameKey() {
        val key = IngredientNames.canonicalKey("hagyma")
        assertEquals(key, IngredientNames.canonicalKey("Vöröshagyma"))
        assertEquals(key, IngredientNames.canonicalKey("vörös hagyma"))
        assertEquals(IngredientNames.canonicalKey("burgonya"), IngredientNames.canonicalKey("krumpli"))
        assertEquals(IngredientNames.canonicalKey("liszt"), IngredientNames.canonicalKey("finomliszt"))
    }

    @Test
    fun regionalAndColloquialNames_areSynonyms() {
        listOf(
            "pityóka" to "burgonya", "disznózsír" to "zsír", "vinete" to "padlizsán", "kecsap" to "ketchup",
            "citrom leve" to "citromlé", "zabpelyhek" to "zabpehely", "paradicsomsűrítmény" to "paradicsompüré"
        ).forEach { (alias, canonical) ->
            assertEquals(canonical, IngredientNames.canonicalKey(alias))
        }
    }

    @Test
    fun differentSpices_areNotSynonyms() {
        assertNotEquals(IngredientNames.canonicalKey("paprika"), IngredientNames.canonicalKey("pirospaprika"))
        assertNotEquals(IngredientNames.canonicalKey("cukor"), IngredientNames.canonicalKey("porcukor"))
    }

    // --- 3. Elírások: automatikus összevonás ---

    @Test
    fun swappedLetters_areSame() {
        assertEquals(NameMatch.SAME, compare("liszt", "listz"))
    }

    @Test
    fun singleTypoInLongWord_isSame() {
        assertEquals(NameMatch.SAME, compare("paradicsom", "paradicsm"))
    }

    @Test
    fun plural_isSame() {
        assertEquals(NameMatch.SAME, compare("tojás", "tojások"))
        assertEquals(NameMatch.SAME, compare("alma", "almák"))
    }

    // --- 3. Elírások: kétes esetek, rákérdezés ---

    @Test
    fun singleTypoInShortWord_asks() {
        assertEquals(NameMatch.ASK, compare("cukkini", "cukini"))
        assertEquals(NameMatch.ASK, compare("tejföl", "tejfel"))
    }

    @Test
    fun twoTyposInLongWord_asks() {
        assertEquals(NameMatch.ASK, compare("kókuszkrém", "kókuszkemr"))
    }

    @Test
    fun oneWordExtendsTheOther_asks() {
        assertEquals(NameMatch.ASK, compare("paprika", "paprikás"))
    }

    // --- 3. Különböző termékek ---

    @Test
    fun knownDifferentPair_isDifferent() {
        assertEquals(NameMatch.DIFFERENT, compare("bors", "borsó"))
    }

    @Test
    fun shortWords_areNeverFuzzyMatched() {
        assertEquals(NameMatch.DIFFERENT, compare("tej", "tea"))
        assertEquals(NameMatch.DIFFERENT, compare("só", "sör"))
    }

    @Test
    fun differentNumbers_areDifferent() {
        assertEquals(NameMatch.DIFFERENT, compare("tejföl 20%", "tejföl 12%"))
    }

    @Test
    fun unrelatedWords_areDifferent() {
        assertEquals(NameMatch.DIFFERENT, compare("cukor", "porcukor"))
        assertEquals(NameMatch.DIFFERENT, compare("fokhagyma", "vöröshagyma"))
    }

    // --- Resolver ---

    @Test
    fun resolver_mergesTypoAndPrefersDictionarySpelling() {
        val resolver = IngredientNameResolver(listOf("listz", "Liszt", "cukor"))
        assertEquals(resolver.keyOf("listz"), resolver.keyOf("Liszt"))
        assertNotEquals(resolver.keyOf("listz"), resolver.keyOf("cukor"))
        assertEquals("Liszt", resolver.displayName(resolver.keyOf("listz")))
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun resolver_recipeNamesMatchMisspelledPantryNames() {
        // Receptben: liszt, kókusztej; kamrában elírva: lizst, kókusztje
        val resolver = IngredientNameResolver(listOf("liszt", "kókusztej", "lizst", "kókusztje"))
        assertEquals(resolver.keyOf("liszt"), resolver.keyOf("lizst"))
        assertEquals(resolver.keyOf("kókusztej"), resolver.keyOf("kókusztje"))
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun resolver_asksAboutUncertainPair() {
        val resolver = IngredientNameResolver(listOf("cukkini", "cukini"))
        assertNotEquals(resolver.keyOf("cukkini"), resolver.keyOf("cukini"))
        assertEquals(1, resolver.suggestions.size)
    }

    @Test
    fun resolver_confirmedPair_isMerged() {
        val first = IngredientNameResolver(listOf("cukkini", "cukini"))
        val s = first.suggestions.single()
        val resolver = IngredientNameResolver(
            listOf("cukkini", "cukini"),
            confirmed = setOf(setOf(s.keyA, s.keyB))
        )
        assertEquals(resolver.keyOf("cukkini"), resolver.keyOf("cukini"))
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun resolver_rejectedPair_staysSeparateWithoutQuestion() {
        val first = IngredientNameResolver(listOf("cukkini", "cukini"))
        val s = first.suggestions.single()
        val resolver = IngredientNameResolver(
            listOf("cukkini", "cukini"),
            rejected = setOf(setOf(s.keyA, s.keyB))
        )
        assertNotEquals(resolver.keyOf("cukkini"), resolver.keyOf("cukini"))
        assertTrue(resolver.suggestions.isEmpty())
    }
}
