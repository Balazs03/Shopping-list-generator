package com.example.shoppinglistgenerator.screen.recipe.cook

import com.example.shoppinglistgenerator.model.Ingredient
import com.example.shoppinglistgenerator.model.IngredientNameResolver
import com.example.shoppinglistgenerator.model.convertUnit
import com.example.shoppinglistgenerator.model.dto.ItemDto

/** Egy kamratétel, amiből levonunk: a régi és az új mennyiség (a tétel saját mértékegységében). */
data class PantryDeduction(
    val item: ItemDto,
    val newQuantity: Double
) {
    val deductedAmount: Double get() = item.quantity - newQuantity
}

/** Egy hozzávaló, amiből a kamrában nincs (elég): ennyi hiányzik a recept mértékegységében. */
data class MissingIngredient(
    val name: String,
    val quantity: Double,
    val unit: String
)

data class CookPlan(
    val deductions: List<PantryDeduction>,
    val missing: List<MissingIngredient>
)

/**
 * Kiszámolja, mit kell levonni a kamrából a recept elkészítéséhez.
 *
 * - A hozzávalót név alapján párosítjuk a kamratételekhez, az [IngredientNameResolver]-rel:
 *   kis/nagybetű, ékezet, szinonimák (krumpli = burgonya) és biztos elírások (liszt = listz)
 *   nem számítanak. A felhasználó által korábban eldöntött párokat ([confirmed] / [rejected])
 *   is figyelembe vesszük; a kétes párokat itt különbözőnek tekintjük.
 * - Átváltható mértékegységeknél (g/dkg/kg, ml/cl/dl/l, ek/tk/csipet) átváltunk, máskülönben egyezniük kell.
 * - A vizet kihagyjuk: csapvíz, nem kell a kamrában tartani vagy megvenni.
 * - A tojássárgáját és a tojásfehérjét egész tojásként keressük (lásd [mergeEggParts]).
 * - Ha nincs elég, a tétel 0-ra csökken (a kamra listája ezt "elfogyott"-ként jelzi),
 *   a hiányzó rész pedig a [CookPlan.missing] listába kerül.
 */
fun planCooking(
    ingredients: List<Ingredient>,
    pantryItems: List<ItemDto>,
    confirmed: Set<Set<String>> = emptySet(),
    rejected: Set<Set<String>> = emptySet()
): CookPlan {
    // Tételenként a még meglévő mennyiség, hogy két azonos hozzávaló ne vonja le kétszer ugyanazt
    val remaining = pantryItems.associate { it.itemId to it.quantity }.toMutableMap()
    val missing = mutableListOf<MissingIngredient>()

    val merged = mergeEggParts(ingredients)
    val names = IngredientNameResolver(
        names = merged.map { it.name } + pantryItems.map { it.name },
        confirmed = confirmed,
        rejected = rejected
    )

    for (ingredient in merged) {
        if (ingredient.quantity <= 0.0 || ingredient.name.normalized() == WATER) continue
        // Minden számolás a recept mértékegységében történik
        var stillNeeded = ingredient.quantity

        val key = names.keyOf(ingredient.name)
        val candidates = pantryItems.filter {
            names.keyOf(it.name) == key && convertUnit(1.0, it.unit, ingredient.unit) != null
        }
        for (item in candidates) {
            if (stillNeeded <= EPSILON) break
            val available = convertUnit(
                remaining.getValue(item.itemId).coerceAtLeast(0.0), item.unit, ingredient.unit
            ) ?: continue
            val taken = minOf(available, stillNeeded)
            remaining[item.itemId] = convertUnit(available - taken, ingredient.unit, item.unit) ?: continue
            stillNeeded -= taken
        }

        if (stillNeeded > EPSILON) {
            missing += MissingIngredient(
                name = ingredient.name,
                quantity = stillNeeded,
                unit = ingredient.unit
            )
        }
    }

    val deductions = pantryItems.mapNotNull { item ->
        val newQuantity = remaining.getValue(item.itemId)
        if (newQuantity < item.quantity - EPSILON) PantryDeduction(item, newQuantity) else null
    }
    return CookPlan(deductions = deductions, missing = missing)
}

private fun String.normalized() = trim().lowercase()

private const val WATER = "víz"
private const val EGG = "tojás"
private val EGG_PARTS = setOf("tojássárgája", "tojásfehérje")

/**
 * A darabban megadott tojássárgáját és tojásfehérjét egész tojásra cseréli, mert a kamrában
 * tojás van. Ugyanabból a tojásból jön a sárgája és a fehérje, ezért a kettő közül a nagyobb
 * darabszám kell (3 sárgája + 3 fehérje = 3 tojás), ami az egész tojásokhoz hozzáadódik.
 */
internal fun mergeEggParts(ingredients: List<Ingredient>): List<Ingredient> {
    val parts = ingredients.filter { it.name.normalized() in EGG_PARTS && it.unit.normalized() == "db" }
    if (parts.isEmpty()) return ingredients
    val yolks = parts.filter { it.name.normalized() == "tojássárgája" }.sumOf { it.quantity }
    val whites = parts.filter { it.name.normalized() == "tojásfehérje" }.sumOf { it.quantity }
    return ingredients.filterNot { it in parts } + Ingredient(EGG, maxOf(yolks, whites), "db")
}

private const val EPSILON = 1e-9
