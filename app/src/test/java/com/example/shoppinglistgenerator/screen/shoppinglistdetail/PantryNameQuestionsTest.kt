package com.example.shoppinglistgenerator.screen.shoppinglistdetail

import com.example.shoppinglistgenerator.model.AiOpinion
import com.example.shoppinglistgenerator.model.AiProductInfo
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.repository.NameDecisions
import com.example.shoppinglistgenerator.model.repository.ShoppingListOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PantryNameQuestionsTest {

    private val personal = ShoppingListOption.personal("u1")
    private val sharedList = ShoppingListOption.pantry("p2", "Közös kamra")

    private fun listItem(id: String, name: String, quantity: Double, unit: String, list: ShoppingListOption = personal, purchased: Boolean = false) =
        ShoppingListItemUi(id, name, quantity, unit, purchased, list.listId, list.name)

    private fun stock(id: String, name: String, vararg items: ItemDto) = PantryStock(id, name, items.toList())

    private fun pantryItem(name: String, quantity: Double, unit: String) =
        ItemDto(itemId = name, pantry = "p", name = name, quantity = quantity, unit = unit)

    @Test
    fun misspelledPantryItem_isAsked() {
        val questions = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "kókuszkrém", 200.0, "ml")),
            lists = listOf(personal),
            pantries = listOf(stock("p1", "Saját kamra", pantryItem("kókuszkemr", 4.0, "dl")))
        )
        val q = questions.single()
        assertEquals("kókuszkrém", q.listItemName)
        assertEquals("kókuszkemr", q.pantryItemName)
        assertEquals("Saját kamra", q.pantryName)
        // 4 dl a lista egységében (ml)
        assertEquals(400.0, q.pantryQuantity, 1e-6)
    }

    @Test
    fun barackInPantry_isOfferedForSargabarackOnList_whenAiSaysRelated() {
        val questions = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "sárgabarack", 1.0, "kg")),
            lists = listOf(personal),
            pantries = listOf(stock("p1", "Saját kamra", pantryItem("barack", 500.0, "g"))),
            aiProducts = mapOf(
                "barack" to AiProductInfo("barack", listOf("őszibarack", "sárgabarack")),
                "sárgabarack" to AiProductInfo("sárgabarack", listOf("barack"))
            )
        )
        val q = questions.single()
        assertEquals(AiOpinion.MAYBE, q.aiOpinion)
        assertEquals(0.5, q.pantryQuantity, 1e-6)
    }

    @Test
    fun answeredPairs_areNotAskedAgain() {
        val items = listOf(listItem("i1", "kókuszkrém", 200.0, "ml"))
        val pantries = listOf(stock("p1", "Saját kamra", pantryItem("kókuszkemr", 400.0, "ml")))
        val q = findPantryNameQuestions(items, listOf(personal), pantries).single()
        val pair = setOf(q.listKey, q.pantryKey)

        assertTrue(findPantryNameQuestions(items, listOf(personal), pantries, NameDecisions(rejected = setOf(pair))).isEmpty())
        assertTrue(findPantryNameQuestions(items, listOf(personal), pantries, NameDecisions(confirmed = setOf(pair))).isEmpty())
    }

    @Test
    fun pantryList_isComparedOnlyWithItsOwnPantry() {
        val questions = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "kókuszkrém", 200.0, "ml", list = sharedList)),
            lists = listOf(personal, sharedList),
            pantries = listOf(
                stock("p1", "Saját kamra", pantryItem("kókuszkemr", 400.0, "ml")),
                stock("p2", "Közös kamra")
            )
        )
        assertTrue(questions.isEmpty())
    }

    @Test
    fun sameItemInTwoPantries_questionsAreDistinguishedByPantry() {
        // A képernyő a pantryId-t is a LazyColumn kulcsába teszi; azonos kulcsnál összeomlana
        val questions = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "kókuszkrém", 500.0, "ml")),
            lists = listOf(personal),
            pantries = listOf(
                stock("p1", "Saját kamra", pantryItem("kókuszkemr", 100.0, "ml")),
                stock("p2", "Nyaraló", pantryItem("kókuszkemr", 200.0, "ml"))
            )
        )
        assertEquals(listOf("p1", "p2"), questions.map { it.pantryId })
    }

    @Test
    fun personalList_isNotComparedWithSharedPantry() {
        val questions = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "kókuszkrém", 500.0, "ml")),
            lists = listOf(personal, sharedList),
            pantries = listOf(
                stock("p1", "Saját kamra", pantryItem("kókuszkemr", 100.0, "ml")),
                stock("p2", "Közös kamra", pantryItem("kókuszkemr", 200.0, "ml")).copy(isShared = true)
            )
        )
        assertEquals(listOf("p1"), questions.map { it.pantryId })
    }

    @Test
    fun noQuestion_forSureMatches_unrelatedNames_purchasedItems_orIncompatibleUnits() {
        val pantries = listOf(
            stock("p1", "Saját kamra", pantryItem("lizst", 1.0, "kg"), pantryItem("kókuszkemr", 2.0, "db"))
        )
        val questions = findPantryNameQuestions(
            listItems = listOf(
                listItem("i1", "liszt", 500.0, "g"),            // biztos egyezés: nem kérdés
                listItem("i2", "cukor", 1.0, "kg"),             // nincs hasonló
                listItem("i3", "kókuszkrém", 200.0, "ml")       // db vs ml: nem váltható át
            ),
            lists = listOf(personal),
            pantries = pantries
        )
        assertTrue(questions.isEmpty())

        val purchased = findPantryNameQuestions(
            listItems = listOf(listItem("i1", "kókuszkrém", 200.0, "ml", purchased = true)),
            lists = listOf(personal),
            pantries = listOf(stock("p1", "Saját kamra", pantryItem("kókuszkemr", 400.0, "ml")))
        )
        assertTrue(purchased.isEmpty())
    }
}
