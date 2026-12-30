package com.example.shoppinglistgenerator.model

import com.example.shoppinglistgenerator.model.dto.ItemDto

/** Egy meglévő kamratétel, amihez az új tételt hozzáadjuk, és a hozzáadott mennyiség a tétel egységében. */
data class PantryItemMerge(
    val target: ItemDto,
    val addedQuantity: Double
)

/**
 * Megkeresi a kamra [existing] tételei közül azt, amihez az új tétel hozzáadható.
 *
 * - A név az [IngredientNameResolver] szerint egyezzen: kis/nagybetű, ékezet, szinonimák
 *   (krumpli = burgonya) és biztos elírások (liszt = listz) nem számítanak, valamint a
 *   felhasználók által "ugyanaz"-nak jelölt párok ([confirmed], [rejected]) is.
 * - Az azonos mértékegységű tétel az első; ha nincs ilyen, egy átváltható egységű (pl. kg és g),
 *   ekkor a mennyiséget a meglévő tétel egységére váltjuk.
 * - Ha nincs ilyen tétel (vagy az egység nem váltható át, pl. kg és db), null: új tétel kell.
 */
fun findPantryItemMerge(
    existing: List<ItemDto>,
    name: String,
    quantity: Double,
    unit: String,
    confirmed: Set<Set<String>> = emptySet(),
    rejected: Set<Set<String>> = emptySet()
): PantryItemMerge? {
    val names = IngredientNameResolver(existing.map { it.name } + name, confirmed, rejected)
    val key = names.keyOf(name)
    val unitKey = unit.trim().lowercase()
    return existing
        .filter { names.keyOf(it.name) == key }
        .sortedByDescending { it.unit.trim().lowercase() == unitKey }
        .firstNotNullOfOrNull { item ->
            convertUnit(quantity, unit, item.unit)?.let { PantryItemMerge(item, it) }
        }
}

/** Egy bevásárlólista tétel új mennyisége (a tétel egységében); 0 = a tétel lekerül a listáról. */
data class ListItemConsumption(
    val item: ItemDto,
    val newQuantity: Double
) {
    val isRemoved: Boolean get() = newQuantity <= CONSUME_EPSILON
}

/**
 * Ha a kamrába bekerül egy alapanyag, a bevásárlólistán ennyivel kevesebb kell belőle.
 * Kiszámolja, hogy a lista [openItems] (még nem kipipált) tételei közül melyik mennyivel csökken.
 *
 * - Ugyanaz az alapanyag: a név az [IngredientNameResolver] szerint egyezik (szinonimák, biztos
 *   elírások, a felhasználók [confirmed] / [rejected] döntései), átváltható mértékegységgel.
 * - Az azonos egységű tételek az elsők, a hozzáadott mennyiség sorban fogy el a tételeken.
 * - Ha egy tétel mennyisége 0-ra csökken, lekerül a listáról ([ListItemConsumption.isRemoved]).
 * - A maradék (ha több került a kamrába, mint ami a listán volt) nem számít.
 */
fun planListConsumption(
    openItems: List<ItemDto>,
    name: String,
    quantity: Double,
    unit: String,
    confirmed: Set<Set<String>> = emptySet(),
    rejected: Set<Set<String>> = emptySet()
): List<ListItemConsumption> {
    if (quantity <= 0.0) return emptyList()
    val names = IngredientNameResolver(openItems.map { it.name } + name, confirmed, rejected)
    val key = names.keyOf(name)
    val unitKey = unit.trim().lowercase()
    var remaining = quantity
    val result = mutableListOf<ListItemConsumption>()

    val candidates = openItems
        .filter { !it.isPurchased && names.keyOf(it.name) == key }
        .sortedByDescending { it.unit.trim().lowercase() == unitKey }
    for (item in candidates) {
        if (remaining <= CONSUME_EPSILON) break
        // A hozzáadott mennyiség a lista tétel egységében
        val available = convertUnit(remaining, unit, item.unit) ?: continue
        val taken = minOf(available, item.quantity)
        val newQuantity = roundQuantity(item.quantity - taken)
        result += ListItemConsumption(item, newQuantity.coerceAtLeast(0.0))
        remaining -= convertUnit(taken, item.unit, unit) ?: remaining
    }
    return result
}

/** Egy listára felvett tételből mennyi van már otthon, és mennyi kerül a listára (a tétel egységében). */
data class ListAddition(
    val inPantry: Double,
    val toBuy: Double
)

/**
 * Ha a bevásárlólistára kézzel felveszünk valamit, csak annyi kerül fel, amennyi a kamrából
 * ([pantryItems]) hiányzik. A nevek egyeztetése ugyanaz, mint a [planListConsumption]-nél.
 *
 * Ha az alapanyag már rajta van a listán ([openItems]), a kamra készletét ott már beszámítottuk,
 * ezért nem vonjuk le még egyszer: a teljes mennyiség hozzáadódik.
 */
fun planListAddition(
    openItems: List<ItemDto>,
    pantryItems: List<ItemDto>,
    name: String,
    quantity: Double,
    unit: String,
    confirmed: Set<Set<String>> = emptySet(),
    rejected: Set<Set<String>> = emptySet()
): ListAddition {
    val names = IngredientNameResolver(
        openItems.map { it.name } + pantryItems.map { it.name } + name, confirmed, rejected
    )
    val key = names.keyOf(name)
    val alreadyListed = openItems.any {
        !it.isPurchased && names.keyOf(it.name) == key && convertUnit(1.0, it.unit, unit) != null
    }
    if (alreadyListed) return ListAddition(inPantry = 0.0, toBuy = quantity)

    val inPantry = pantryItems
        .filter { it.quantity > 0.0 && names.keyOf(it.name) == key }
        .sumOf { convertUnit(it.quantity, it.unit, unit) ?: 0.0 }
    return ListAddition(
        inPantry = roundQuantity(inPantry),
        toBuy = roundQuantity(quantity - inPantry).coerceAtLeast(0.0)
    )
}

// 3 tizedesjegyre, mint a listán, hogy ne maradjon pl. 0.30000000004
internal fun roundQuantity(value: Double) = Math.round(value * 1000) / 1000.0

private const val CONSUME_EPSILON = 1e-9
