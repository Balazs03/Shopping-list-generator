package com.example.shoppinglistgenerator.screen.createshoppinglist

import android.util.Log
import com.example.shoppinglistgenerator.model.AiProductInfo
import com.example.shoppinglistgenerator.model.repository.IngredientAliasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Az LLM válaszai nevenként, Firestore-ban gyorsítótárazva: minden nevet csak egyszer
 * kérdezünk meg. A Lista fül és a "Hozzáadás receptekből" képernyő is ezt használja.
 *
 * Hiba esetén (nincs net, App Check, kvóta) csak naplózunk: a helyi egyeztetés megy tovább.
 * Nem szálbiztos: a ViewModel fő szálán kell hívni.
 */
class IngredientAiCache(
    private val repository: IngredientAliasRepository = IngredientAliasRepository(),
    private val matcher: IngredientLlmMatcher = IngredientLlmMatcher()
) {
    private val products = mutableMapOf<String, AiProductInfo>()

    /** Az ebben a munkamenetben már elküldött kulcsok (hiba esetén se kérdezzük újra és újra). */
    private val requested = mutableSetOf<String>()
    private var loaded = false

    /** Az eddig ismert válaszok (kulcs -> termék és rokon termékek). */
    val snapshot: Map<String, AiProductInfo>
        get() = products.toMap()

    /** A korábbi válaszok betöltése a Firestore-ból (egyszer). */
    suspend fun load() {
        if (loaded) return
        loaded = true
        repository.getLlmProducts()
            .onSuccess { products += it }
            .onFailure { Log.w(TAG, "Az AI válaszok betöltése nem sikerült", it) }
    }

    /** Sikertelen hívás után eddig nem próbálkozunk újra (ms, System.currentTimeMillis). */
    private var retryNotBefore = 0L

    /** Van-e olyan kulcs, amit még nem kérdeztünk meg (és most szabad kérdezni). */
    fun hasUnknown(keys: Set<String>): Boolean =
        System.currentTimeMillis() >= retryNotBefore && (keys - products.keys - requested).isNotEmpty()

    /**
     * A még ismeretlen kulcsok elküldése az LLM-nek. Az új válaszokat a [scope]-ban, a háttérben
     * menti Firestore-ba (offline módban a Firestore később küldi el).
     *
     * @return true, ha érkezett új válasz (ilyenkor újra kell számolni a kérdéseket)
     */
    suspend fun fetchMissing(keys: Set<String>, scope: CoroutineScope): Boolean {
        if (System.currentTimeMillis() < retryNotBefore) return false
        val unknown = (keys - products.keys - requested).toList()
        if (unknown.isEmpty()) return false
        requested += unknown
        Log.d(TAG, "AI kérdés ${unknown.size} névről: $unknown")

        var changed = false
        for (chunk in unknown.chunked(IngredientLlmMatcher.MAX_NAMES_PER_CALL)) {
            val known = products.values.map { it.product }.toSet()
            askWithRetry(chunk, known)
                .onSuccess { answers ->
                    answers.forEach { (key, info) ->
                        Log.d(TAG, "AI válasz: $key -> ${info.product}, rokon: ${info.related}")
                    }
                    if (answers.isEmpty()) return@onSuccess
                    products += answers
                    changed = true
                    scope.launch {
                        repository.saveLlmProducts(answers, IngredientLlmMatcher.MODEL_NAME)
                            .onFailure { Log.w(TAG, "Az AI válaszok mentése nem sikerült", it) }
                    }
                }
                .onFailure {
                    Log.w(TAG, "Az AI névegyeztetés nem sikerült, később újrapróbáljuk", it)
                    // Később (a következő változáskor, de legkorábban 1 perc múlva) újra megkérdezzük
                    requested -= chunk.toSet()
                    retryNotBefore = System.currentTimeMillis() + RETRY_LATER_MS
                }
        }
        return changed
    }

    /** Átmeneti hibánál (pl. "overloaded", időtúllépés) néhányszor újrapróbáljuk, egyre később. */
    private suspend fun askWithRetry(chunk: List<String>, known: Set<String>): Result<Map<String, AiProductInfo>> {
        var last: Result<Map<String, AiProductInfo>> = Result.failure(IllegalStateException())
        for ((attempt, wait) in RETRY_DELAYS_MS.withIndex()) {
            if (wait > 0) delay(wait)
            last = runCatching { withTimeout(TIMEOUT_MS) { matcher.products(chunk, known).getOrThrow() } }
            if (last.isSuccess) return last
            Log.w(TAG, "AI hívás sikertelen (${attempt + 1}/${RETRY_DELAYS_MS.size}): ${last.exceptionOrNull()?.message}")
        }
        return last
    }

    private companion object {
        const val TAG = "IngredientAi"
        const val TIMEOUT_MS = 20_000L
        val RETRY_DELAYS_MS = listOf(0L, 3_000L, 10_000L)
        const val RETRY_LATER_MS = 60_000L
    }
}
