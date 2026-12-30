package com.example.shoppinglistgenerator.screen.shoppinglistdetail

import com.example.shoppinglistgenerator.model.AiOpinion
import com.example.shoppinglistgenerator.model.AiProductInfo
import com.example.shoppinglistgenerator.model.IngredientNameResolver
import com.example.shoppinglistgenerator.model.convertUnit
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.repository.NameDecisions
import com.example.shoppinglistgenerator.model.repository.ShoppingListOption

/** Egy kamra készlete. */
data class PantryStock(
    val pantryId: String,
    val pantryName: String,
    val items: List<ItemDto>,
    /** Van más tagja is: ilyenkor saját bevásárlólistája van, különben a "Saját" lista tartozik hozzá. */
    val isShared: Boolean = false
)

/**
 * Kérdés a Lista fülön: a listán lévő tétel ugyanaz-e, mint egy hasonló nevű kamratétel
 * (pl. "kókuszkrém" a listán, "kókuszkemr" a kamrában).
 *
 * "Igen" esetén a listán lévő mennyiség [pantryQuantity]-vel csökken (ha elfogy, a tétel lekerül).
 */
data class PantryNameQuestion(
    val listItemId: String,
    val listId: String,
    val listItemName: String,
    val listQuantity: Double,
    val listUnit: String,
    val pantryId: String,
    val pantryItemName: String,
    val pantryName: String,
    /** A kamrában lévő mennyiség a listán lévő tétel mértékegységében. */
    val pantryQuantity: Double,
    val listKey: String,
    val pantryKey: String,
    /** Az LLM véleménye (ha van). */
    val aiOpinion: AiOpinion?
)

/**
 * A kétes párok a listán lévő (még nem kipipált) tételek és a kamrák készlete között.
 *
 * - Kamra listájának tételét az adott kamrával, a saját lista tételét csak a saját (nem közös)
 *   kamrával vetjük össze, mert a közös kamrához a kamra listája tartozik.
 * - Csak a kétes párokra kérdezünk (a biztos egyezéseket és a már eldöntött párokat kihagyjuk).
 * - Csak átváltható mértékegységnél (pl. ml és dl), mert különben nem tudnánk levonni.
 */
fun findPantryNameQuestions(
    listItems: List<ShoppingListItemUi>,
    lists: List<ShoppingListOption>,
    pantries: List<PantryStock>,
    decisions: NameDecisions = NameDecisions(),
    aiProducts: Map<String, AiProductInfo> = emptyMap()
): List<PantryNameQuestion> {
    val open = listItems.filter { !it.purchased && it.quantity > 0.0 }
    if (open.isEmpty() || pantries.isEmpty()) return emptyList()

    val resolver = IngredientNameResolver(
        names = open.map { it.name } + pantries.flatMap { p -> p.items.map { it.name } },
        confirmed = decisions.confirmed,
        rejected = decisions.rejected,
        aiProducts = aiProducts
    )
    val uncertain = resolver.suggestions.associate { setOf(it.keyA, it.keyB) to it.aiOpinion }
    if (uncertain.isEmpty()) return emptyList()

    val listsById = lists.associateBy { it.listId }
    return open.flatMap { listItem ->
        val listKey = resolver.keyOf(listItem.name)
        val pantryId = listsById[listItem.listId]?.pantryId
        val candidatePantries = pantries.filter {
            if (pantryId != null) it.pantryId == pantryId else !it.isShared
        }

        candidatePantries.flatMap { pantry ->
            pantry.items
                .filter { it.quantity > 0.0 }
                .groupBy { resolver.keyOf(it.name) }
                .mapNotNull { (pantryKey, items) ->
                    val pair = setOf(listKey, pantryKey)
                    if (listKey == pantryKey || pair !in uncertain) return@mapNotNull null
                    val quantity = items.sumOf { convertUnit(it.quantity, it.unit, listItem.unit) ?: 0.0 }
                    val convertible = items.any { convertUnit(1.0, it.unit, listItem.unit) != null }
                    if (!convertible) return@mapNotNull null
                    PantryNameQuestion(
                        listItemId = listItem.id,
                        listId = listItem.listId,
                        listItemName = listItem.name,
                        listQuantity = listItem.quantity,
                        listUnit = listItem.unit,
                        pantryId = pantry.pantryId,
                        pantryItemName = items.first().name,
                        pantryName = pantry.pantryName,
                        pantryQuantity = quantity,
                        listKey = listKey,
                        pantryKey = pantryKey,
                        aiOpinion = uncertain[pair]
                    )
                }
        }
    }
}
