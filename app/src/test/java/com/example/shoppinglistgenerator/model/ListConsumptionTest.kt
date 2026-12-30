package com.example.shoppinglistgenerator.model

import com.example.shoppinglistgenerator.model.dto.ItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListConsumptionTest {

    private val eggs = ItemDto(itemId = "e", name = "Tojás", quantity = 10.0, unit = "db")
    private val potatoes = ItemDto(itemId = "b", name = "Burgonya", quantity = 2.0, unit = "kg")

    @Test
    fun partialAmount_reducesListItem() {
        val change = planListConsumption(listOf(eggs), "tojás", 4.0, "db").single()
        assertEquals("e", change.item.itemId)
        assertEquals(6.0, change.newQuantity, 1e-9)
        assertFalse(change.isRemoved)
    }

    @Test
    fun enoughOrMore_removesListItem() {
        val change = planListConsumption(listOf(eggs), "Tojás", 12.0, "db").single()
        assertEquals(0.0, change.newQuantity, 1e-9)
        assertTrue(change.isRemoved)
    }

    @Test
    fun synonymAndConvertibleUnit_match() {
        val change = planListConsumption(listOf(potatoes), "Krumpli", 500.0, "g").single()
        assertEquals(1.5, change.newQuantity, 1e-9)
    }

    @Test
    fun uncertainName_isOnlyConsumedAfterUserConfirmedIt() {
        val zucchini = ItemDto(itemId = "c", name = "Cukkini", quantity = 3.0, unit = "db")
        assertTrue(planListConsumption(listOf(zucchini), "cukini", 1.0, "db").isEmpty())

        val confirmed = setOf(setOf("cukkini", "cukini"))
        val change = planListConsumption(listOf(zucchini), "cukini", 1.0, "db", confirmed = confirmed).single()
        assertEquals(2.0, change.newQuantity, 1e-9)
    }

    @Test
    fun amountIsSpreadOverSeveralItems_sameUnitFirst() {
        val grams = potatoes.copy(itemId = "g", quantity = 300.0, unit = "g")
        val changes = planListConsumption(listOf(grams, potatoes), "burgonya", 2.1, "kg")
        assertEquals(listOf("b", "g"), changes.map { it.item.itemId })
        assertTrue(changes[0].isRemoved)
        assertEquals(200.0, changes[1].newQuantity, 1e-9)
    }

    @Test
    fun purchasedIncompatibleOrOtherItems_areNotTouched() {
        val purchased = eggs.copy(itemId = "p", isPurchased = true)
        val eggsInKg = eggs.copy(itemId = "k", unit = "kg")
        val milk = ItemDto(itemId = "m", name = "Tej", quantity = 1.0, unit = "l")
        assertTrue(planListConsumption(listOf(purchased, eggsInKg, milk), "Tojás", 5.0, "db").isEmpty())
    }

    @Test
    fun roundQuantity_keepsThreeDecimals() {
        assertEquals(0.125, roundQuantity(0.125), 1e-9)
        assertEquals(0.004, roundQuantity(0.004), 1e-9)
        assertEquals(0.333, roundQuantity(1.0 / 3), 1e-9)
    }

    @Test
    fun roundingDoesNotLeaveTinyRemainders() {
        val milk = ItemDto(itemId = "m", name = "Tej", quantity = 0.3, unit = "l")
        val change = planListConsumption(listOf(milk), "Tej", 1.0, "dl").single()
        assertEquals(0.2, change.newQuantity, 0.0)
    }
}
