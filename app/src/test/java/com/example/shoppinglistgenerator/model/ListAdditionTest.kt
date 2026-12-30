package com.example.shoppinglistgenerator.model

import com.example.shoppinglistgenerator.model.dto.ItemDto
import org.junit.Assert.assertEquals
import org.junit.Test

class ListAdditionTest {

    private val potatoes = ItemDto(itemId = "k", name = "Krumpli", quantity = 555.0, unit = "g")

    @Test
    fun onlyTheMissingAmountIsAdded_withSynonymAndUnitConversion() {
        val addition = planListAddition(emptyList(), listOf(potatoes), "Burgonya", 1.0, "kg")
        assertEquals(ListAddition(inPantry = 0.555, toBuy = 0.445), addition)
    }

    @Test
    fun enoughInPantry_nothingToBuy() {
        assertEquals(0.0, planListAddition(emptyList(), listOf(potatoes), "burgonya", 500.0, "g").toBuy, 0.0)
    }

    @Test
    fun alreadyOnList_pantryIsNotSubtractedTwice() {
        val listed = ItemDto(itemId = "l", name = "Burgonya", quantity = 0.445, unit = "kg")
        assertEquals(1.0, planListAddition(listOf(listed), listOf(potatoes), "burgonya", 1.0, "kg").toBuy, 0.0)
        // A kipipált tétel nem számít
        val purchased = listed.copy(isPurchased = true)
        assertEquals(0.445, planListAddition(listOf(purchased), listOf(potatoes), "burgonya", 1.0, "kg").toBuy, 0.0)
    }

    @Test
    fun otherItemOrIncompatibleUnit_isNotSubtracted() {
        val pieces = potatoes.copy(unit = "db")
        val rice = potatoes.copy(name = "Rizs")
        assertEquals(ListAddition(0.0, 1.0), planListAddition(emptyList(), listOf(pieces, rice), "burgonya", 1.0, "kg"))
    }

    @Test
    fun uncertainName_isOnlySubtractedAfterConfirmation() {
        val zucchini = ItemDto(itemId = "c", name = "cukkini", quantity = 1.0, unit = "db")
        assertEquals(3.0, planListAddition(emptyList(), listOf(zucchini), "cukini", 3.0, "db").toBuy, 0.0)
        val confirmed = setOf(setOf("cukkini", "cukini"))
        assertEquals(2.0, planListAddition(emptyList(), listOf(zucchini), "cukini", 3.0, "db", confirmed).toBuy, 0.0)
    }
}
