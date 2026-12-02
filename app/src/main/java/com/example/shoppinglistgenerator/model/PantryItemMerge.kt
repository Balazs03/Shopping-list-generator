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
 * - A név kis/nagybetű és szélső szóközök nélkül egyezzen.
 * - Az azonos mértékegységű tétel az első; ha nincs ilyen, egy átváltható egységű (pl. kg és g),
 *   ekkor a mennyiséget a meglévő tétel egységére váltjuk.
 * - Ha nincs ilyen tétel (vagy az egység nem váltható át, pl. kg és db), null: új tétel kell.
 */
fun findPantryItemMerge(
    existing: List<ItemDto>,
    name: String,
    quantity: Double,
    unit: String
): PantryItemMerge? {
    val key = name.trim().lowercase()
    val unitKey = unit.trim().lowercase()
    return existing
        .filter { it.name.trim().lowercase() == key }
        .sortedByDescending { it.unit.trim().lowercase() == unitKey }
        .firstNotNullOfOrNull { item ->
            convertUnit(quantity, unit, item.unit)?.let { PantryItemMerge(item, it) }
        }
}
