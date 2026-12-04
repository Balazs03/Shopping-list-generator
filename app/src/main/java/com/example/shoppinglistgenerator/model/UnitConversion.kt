package com.example.shoppinglistgenerator.model

/*
 * Mértékegységek átváltása (g/dkg/kg, ml/cl/dl/l, ek/tk/csipet).
 * A recept elkészítése és a kamratételek összevonása is ezt használja.
 */

private enum class Dimension { MASS, VOLUME }

// Mértékegység -> (dimenzió -> szorzó az alapegységhez: g, illetve ml)
private val unitTable: Map<String, Map<Dimension, Double>> = mapOf(
    "g" to mapOf(Dimension.MASS to 1.0),
    "dkg" to mapOf(Dimension.MASS to 10.0),
    "kg" to mapOf(Dimension.MASS to 1000.0),
    "ml" to mapOf(Dimension.VOLUME to 1.0),
    "cl" to mapOf(Dimension.VOLUME to 10.0),
    "dl" to mapOf(Dimension.VOLUME to 100.0),
    "l" to mapOf(Dimension.VOLUME to 1000.0),
    // Kanalak: közelítő középérték (1 ek ≈ 15 ml ≈ 15 g, 1 tk ≈ 5 ml ≈ 5 g),
    // ezért tömegre és térfogatra is átválthatók
    "ek" to mapOf(Dimension.MASS to SPOON_EK, Dimension.VOLUME to SPOON_EK),
    "tk" to mapOf(Dimension.MASS to SPOON_TK, Dimension.VOLUME to SPOON_TK),
    // Csipet (só, bors, fűszerek): kb. 0,5 g, hogy a kamrában grammban tárolt fűszerből levonható legyen
    "csipet" to mapOf(Dimension.MASS to PINCH, Dimension.VOLUME to PINCH)
)

// Kiírt és pontos alakok a rövidítésre
private val unitAliases = mapOf(
    "evőkanál" to "ek",
    "teáskanál" to "tk",
    "gramm" to "g",
    "kilogramm" to "kg",
    "deka" to "dkg",
    "liter" to "l",
    "deciliter" to "dl",
    "milliliter" to "ml"
)

private fun String.normalized() = trim().lowercase()

private fun normalizeUnit(unit: String): String {
    val u = unit.normalized().removeSuffix(".")
    return unitAliases[u] ?: u
}

/** [amount] átváltása [from] egységből [to] egységbe; null, ha nem átválthatók. */
fun convertUnit(amount: Double, from: String, to: String): Double? {
    val f = normalizeUnit(from)
    val t = normalizeUnit(to)
    if (f == t) return amount
    val fromFactors = unitTable[f] ?: return null
    val toFactors = unitTable[t] ?: return null
    // Elsőként a tömeget próbáljuk, utána a térfogatot
    val dimension = Dimension.entries.firstOrNull { it in fromFactors && it in toFactors } ?: return null
    return amount * fromFactors.getValue(dimension) / toFactors.getValue(dimension)
}

private const val SPOON_EK = 15.0
private const val SPOON_TK = 5.0
private const val PINCH = 0.5
