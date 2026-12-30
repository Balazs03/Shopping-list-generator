package com.example.shoppinglistgenerator.screen.createshoppinglist

import com.example.shoppinglistgenerator.model.AiOpinion
import com.example.shoppinglistgenerator.model.AiProductInfo
import com.example.shoppinglistgenerator.model.IngredientNameResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientAiMatchTest {

    private fun ai(product: String, vararg related: String) = AiProductInfo(product, related.toList())

    // --- A válasz feldolgozása ---

    @Test
    fun parse_validResponse_withRelated() {
        val text = """{"items":[
            {"name":"barack","product":"Barack","related":["őszibarack","sárgabarack"]},
            {"name":"sárgabarack","product":"sárgabarack","related":["barack","sárgabarack"]}
        ]}"""
        val result = parseLlmProducts(text, listOf("barack", "sárgabarack"))
        assertEquals(ai("barack", "őszibarack", "sárgabarack"), result["barack"])
        // A termék önmaga nem kerül a rokonok közé
        assertEquals(ai("sárgabarack", "barack"), result["sárgabarack"])
    }

    @Test
    fun parse_missingRelatedField_isEmptyList() {
        val text = """{"items":[{"name":"cukor","product":"cukor"}]}"""
        assertEquals(ai("cukor"), parseLlmProducts(text, listOf("cukor"))["cukor"])
    }

    @Test
    fun parse_ignoresNamesThatWereNotAsked_andBlankProducts() {
        val text = """{"items":[{"name":"liszt","product":""},{"name":"valami más","product":"x"},{"name":"cukor","product":"cukor"}]}"""
        val result = parseLlmProducts(text, listOf("liszt", "cukor"))
        assertEquals(setOf("cukor"), result.keys)
    }

    @Test(expected = Exception::class)
    fun parse_invalidJson_throws() {
        parseLlmProducts("nem json", listOf("liszt"))
    }

    // --- Az AI véleménye a resolverben ---

    @Test
    fun aiSynonym_unknownLocally_becomesQuestion() {
        val resolver = IngredientNameResolver(
            names = listOf("újhagyma", "zöldhagyma"),
            aiProducts = mapOf("újhagyma" to ai("újhagyma"), "zöldhagyma" to ai("újhagyma"))
        )
        // Automatikusan nem vonjuk össze, csak rákérdezünk
        assertNotEquals(resolver.keyOf("újhagyma"), resolver.keyOf("zöldhagyma"))
        assertEquals(AiOpinion.SAME, resolver.suggestions.single().aiOpinion)
    }

    @Test
    fun generalName_relatedToSpecific_becomesMaybeQuestion() {
        val resolver = IngredientNameResolver(
            names = listOf("sárgabarack", "barack"),
            aiProducts = mapOf(
                "barack" to ai("barack", "őszibarack", "sárgabarack"),
                "sárgabarack" to ai("sárgabarack")
            )
        )
        assertEquals(AiOpinion.MAYBE, resolver.suggestions.single().aiOpinion)
    }

    @Test
    fun relatedOnOneSideOnly_isEnough() {
        val resolver = IngredientNameResolver(
            names = listOf("sárgabarack", "barack"),
            aiProducts = mapOf("barack" to ai("barack"), "sárgabarack" to ai("sárgabarack", "barack"))
        )
        assertEquals(AiOpinion.MAYBE, resolver.suggestions.single().aiOpinion)
    }

    @Test
    fun unrelatedProducts_noQuestion() {
        val resolver = IngredientNameResolver(
            names = listOf("sárgabarack", "cukor"),
            aiProducts = mapOf("cukor" to ai("cukor"), "sárgabarack" to ai("sárgabarack", "barack"))
        )
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun aiCannotOverrideKnownDifferentPair() {
        val resolver = IngredientNameResolver(
            names = listOf("bors", "borsó"),
            aiProducts = mapOf("bors" to ai("bors"), "borsó" to ai("bors"))
        )
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun localQuestion_getsAiHint() {
        val same = IngredientNameResolver(
            names = listOf("cukkini", "cukini"),
            aiProducts = mapOf("cukkini" to ai("cukkini"), "cukini" to ai("cukkini"))
        )
        assertEquals(AiOpinion.SAME, same.suggestions.single().aiOpinion)

        val different = IngredientNameResolver(
            names = listOf("cukkini", "cukini"),
            aiProducts = mapOf("cukkini" to ai("cukkini"), "cukini" to ai("uborka"))
        )
        assertEquals(AiOpinion.DIFFERENT, different.suggestions.single().aiOpinion)
    }

    @Test
    fun withoutAiAnswer_hintIsNull() {
        val resolver = IngredientNameResolver(listOf("cukkini", "cukini"))
        assertNull(resolver.suggestions.single().aiOpinion)
    }

    @Test
    fun rejectedPair_isNotAskedAgainEvenIfAiSaysSame() {
        val resolver = IngredientNameResolver(
            names = listOf("újhagyma", "zöldhagyma"),
            rejected = setOf(setOf("újhagyma", "zöldhagyma")),
            aiProducts = mapOf("újhagyma" to ai("újhagyma"), "zöldhagyma" to ai("újhagyma"))
        )
        assertTrue(resolver.suggestions.isEmpty())
    }

    @Test
    fun keys_containAllNames() {
        val resolver = IngredientNameResolver(listOf("Liszt", "listz", "cukor"))
        assertEquals(setOf("liszt", "listz", "cukor"), resolver.keys)
    }
}
