package com.example.shoppinglistgenerator.model.repository

import android.util.Log
import com.example.shoppinglistgenerator.model.AiProductInfo
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await

/** Egy eldöntött névpár: [same] = true, ha a két név ugyanazt a terméket jelenti. */
data class IngredientAlias(
    val keyA: String,
    val keyB: String,
    val same: Boolean
)

/** A felhasználók döntései: "ugyanaz" ([confirmed]) és "nem ugyanaz" ([rejected]) kulcspárok. */
data class NameDecisions(
    val confirmed: Set<Set<String>> = emptySet(),
    val rejected: Set<Set<String>> = emptySet()
)

/**
 * A kétes hozzávalónév-párokra adott válaszok (pl. "cukkini" = "cukini") az
 * `ingredientAliases` gyűjteményben. Közös minden felhasználónak: amit egyszer eldöntöttek,
 * arra nem kérdezünk rá újra. Az LLM nevenkénti válaszai az `ingredientLlmNames` gyűjteménybe
 * kerülnek, így egy nevet csak egyszer kell megkérdezni.
 *
 * Dokumentum ID: a két kulcs ábécérendben, "|"-lal elválasztva. A kulcsokban a normalizálás
 * miatt nem lehet "|" vagy "/".
 */
class IngredientAliasRepository(
    private val db: FirebaseFirestore = Firebase.firestore
) {
    private val collection = db.collection("ingredientAliases")

    /**
     * Az LLM válaszai nevenként (dokumentum ID = a név kulcsa, "product" = a termék,
     * "related" = rokon termékek). A régebbi formátumú (rokon termékek nélküli) bejegyzéseket
     * kihagyjuk, így azokat egyszer újra megkérdezzük.
     */
    private val llmCollection = db.collection("ingredientLlmNames")

    suspend fun getLlmProducts(): Result<Map<String, AiProductInfo>> = runCatching {
        llmCollection.get().await().documents.mapNotNull { doc ->
            val version = doc.getLong("version") ?: 1L
            if (version < LLM_FORMAT_VERSION) return@mapNotNull null
            val product = doc.getString("product") ?: return@mapNotNull null
            val related = (doc.get("related") as? List<*>).orEmpty().filterIsInstance<String>()
            doc.id to AiProductInfo(product, related)
        }.toMap()
    }

    suspend fun saveLlmProducts(products: Map<String, AiProductInfo>, model: String): Result<Unit> = runCatching {
        // Egy batch legfeljebb 500 írást tartalmazhat
        products.entries.chunked(MAX_BATCH_WRITES).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { (key, info) ->
                batch.set(
                    llmCollection.document(key),
                    mapOf(
                        "product" to info.product,
                        "related" to info.related,
                        "version" to LLM_FORMAT_VERSION,
                        "model" to model,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
        }
    }

    /**
     * A döntések kulcspárokként, az IngredientNameResolver-nek.
     * Hiba esetén üres (legfeljebb a korábbi döntések nélkül egyeztetünk).
     */
    suspend fun getDecisions(): NameDecisions =
        getAll()
            .onFailure { Log.w(TAG, "A névpárok betöltése nem sikerült", it) }
            .getOrDefault(emptyList())
            .let { aliases ->
                NameDecisions(
                    confirmed = aliases.filter { it.same }.map { setOf(it.keyA, it.keyB) }.toSet(),
                    rejected = aliases.filterNot { it.same }.map { setOf(it.keyA, it.keyB) }.toSet()
                )
            }

    suspend fun getAll(): Result<List<IngredientAlias>> = runCatching {
        collection.get().await().documents.mapNotNull { doc ->
            val a = doc.getString("keyA") ?: return@mapNotNull null
            val b = doc.getString("keyB") ?: return@mapNotNull null
            val same = doc.getBoolean("same") ?: return@mapNotNull null
            IngredientAlias(a, b, same)
        }
    }

    /** A felhasználó döntése egy párról. */
    suspend fun save(keyA: String, keyB: String, same: Boolean, userId: String?): Result<Unit> =
        runCatching {
            val (a, b) = if (keyA <= keyB) keyA to keyB else keyB to keyA
            collection.document("$a|$b").set(
                mapOf(
                    "keyA" to a,
                    "keyB" to b,
                    "same" to same,
                    "updatedBy" to userId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }

    private companion object {
        const val TAG = "IngredientAliases"
        const val MAX_BATCH_WRITES = 500

        /** 2: a "related" (rokon termékek) mezővel. */
        const val LLM_FORMAT_VERSION = 2L
    }
}
