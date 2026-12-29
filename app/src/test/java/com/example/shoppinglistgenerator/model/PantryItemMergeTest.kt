package com.example.shoppinglistgenerator.model

import com.example.shoppinglistgenerator.model.dto.ItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PantryItemMergeTest {

    private val apple = ItemDto(itemId = "a1", pantry = "p", name = "Alma", quantity = 1.0, unit = "kg")

    @Test
    fun sameNameAndUnit_mergesIntoExisting() {
        val merge = findPantryItemMerge(listOf(apple), "Alma", 5.0, "kg")!!
        assertEquals("a1", merge.target.itemId)
        assertEquals(5.0, merge.addedQuantity, 1e-9)
    }

    @Test
    fun nameIgnoresCaseAndSpaces() {
        val merge = findPantryItemMerge(listOf(apple), "  alma ", 2.0, "KG")
        assertEquals("a1", merge?.target?.itemId)
    }

    @Test
    fun misspelledName_mergesIntoExisting() {
        val flour = ItemDto(itemId = "f1", pantry = "p", name = "Liszt", quantity = 1.0, unit = "kg")
        val merge = findPantryItemMerge(listOf(flour), "listz", 500.0, "g")
        assertEquals("f1", merge?.target?.itemId)
        assertEquals(0.5, merge!!.addedQuantity, 1e-9)
    }

    @Test
    fun synonym_mergesIntoExisting() {
        val potato = ItemDto(itemId = "b1", pantry = "p", name = "burgonya", quantity = 1.0, unit = "kg")
        assertEquals("b1", findPantryItemMerge(listOf(potato), "Krumpli", 1.0, "kg")?.target?.itemId)
    }

    @Test
    fun similarButDifferentProduct_doesNotMerge() {
        val pepper = ItemDto(itemId = "p1", pantry = "p", name = "bors", quantity = 50.0, unit = "g")
        assertNull(findPantryItemMerge(listOf(pepper), "borsó", 200.0, "g"))
    }

    @Test
    fun convertibleUnit_isConvertedToExistingUnit() {
        val merge = findPantryItemMerge(listOf(apple), "Alma", 500.0, "g")!!
        assertEquals(0.5, merge.addedQuantity, 1e-9)
    }

    @Test
    fun sameUnitIsPreferredOverConvertible() {
        val appleGrams = apple.copy(itemId = "a2", unit = "g", quantity = 300.0)
        val merge = findPantryItemMerge(listOf(appleGrams, apple), "Alma", 2.0, "kg")!!
        assertEquals("a1", merge.target.itemId)
        assertEquals(2.0, merge.addedQuantity, 1e-9)
    }

    @Test
    fun incompatibleUnit_createsNewItem() {
        assertNull(findPantryItemMerge(listOf(apple), "Alma", 3.0, "db"))
    }

    @Test
    fun differentName_createsNewItem() {
        assertNull(findPantryItemMerge(listOf(apple), "Körte", 1.0, "kg"))
    }
}
