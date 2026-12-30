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
