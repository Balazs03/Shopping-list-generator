package com.example.shoppinglistgenerator.screen.createshoppinglist

import com.example.shoppinglistgenerator.model.AiProductInfo
import com.example.shoppinglistgenerator.model.IngredientNames
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class LlmResponse(val items: List<LlmItem> = emptyList())

@Serializable
private data class LlmItem(
    val name: String = "",
    val product: String = "",
    val related: List<String> = emptyList()
)

private val llmJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

private const val MAX_PRODUCT_LENGTH = 60
private const val MAX_RELATED = 8

/**
 * Az LLM JSON válaszának feldolgozása: kulcs (a kérdezett név) -> termék és rokon termékek.
 *
 * Nem bízunk vakon a válaszban: csak a ténylegesen elküldött nevekhez tartozó, értelmes
 * hosszúságú neveket fogadjuk el. Hibás JSON esetén kivételt dob.
 */
internal fun parseLlmProducts(text: String, askedKeys: Collection<String>): Map<String, AiProductInfo> {
    val asked = askedKeys.associateBy { IngredientNames.normalize(it) }
    return llmJson.decodeFromString<LlmResponse>(text).items
        .mapNotNull { item ->
            val key = asked[IngredientNames.normalize(item.name)] ?: return@mapNotNull null
            val product = cleanName(item.product) ?: return@mapNotNull null
            val related = item.related.mapNotNull(::cleanName).filter { it != product }.distinct().take(MAX_RELATED)
            key to AiProductInfo(product, related)
        }
        .toMap()
}

private fun cleanName(raw: String): String? =
    IngredientNames.normalize(raw).takeIf { it.isNotEmpty() && it.length <= MAX_PRODUCT_LENGTH }
