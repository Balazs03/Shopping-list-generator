package com.example.shoppinglistgenerator.model.repository

import android.util.Log
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.findPantryItemMerge
import com.example.shoppinglistgenerator.model.planListConsumption
import com.example.shoppinglistgenerator.model.dto.ShoppingListDto
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Egy bevásárlólista, amit a felhasználó láthat.
 *
 * - Saját lista: [pantryId] = null, a dokumentum ID-ja a felhasználó UID-ja.
 * - Kamra lista: [pantryId] = a kamra ID-ja, a dokumentum ID-ja "pantry_<pantryId>",
 *   a kamra minden tagja ugyanazt a listát látja.
 */
data class ShoppingListOption(
    val listId: String,
    val pantryId: String?,
    val name: String
) {
    val isPersonal: Boolean get() = pantryId == null

    companion object {
        fun personal(userId: String) = ShoppingListOption(userId, null, "Saját")
        fun pantry(pantryId: String, pantryName: String) =
            ShoppingListOption("pantry_$pantryId", pantryId, pantryName)

        /**
         * Egy kamrához tartozó lista: a közös kamráé a kamra listája, a saját kamráé
         * (aminek a felhasználón kívül nincs más tagja) a "Saját" lista, lásd [getAvailableLists].
         */
        fun forPantry(userId: String, pantryId: String, pantryName: String, isShared: Boolean) =
            if (isShared) pantry(pantryId, pantryName) else personal(userId)
    }
}

class ShoppingListRepository(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val itemRepository: ItemRepository = ItemRepository { db },
    private val userRepository: UserRepository = UserRepository(db),
    private val pantryRepository: PantryRepository = PantryRepository { db },
    private val aliasRepository: IngredientAliasRepository = IngredientAliasRepository(db)
) {
    private val collection = db.collection("shopping_lists")
    private val itemsCollection = db.collection("items")

    /**
     * A felhasználó által elérhető listák: mindig az első a saját lista, utána a közös kamrák listái.
     * Az a kamra, aminek a felhasználón kívül nincs más tagja, a saját kamrája: annak nincs
     * külön listája, a "Saját" lista felel meg neki.
     * Ha a kamrák nem tölthetők be (pl. offline), csak a saját lista jelenik meg.
     */
    suspend fun getAvailableLists(userId: String): List<ShoppingListOption> {
        val pantryIds = userRepository.getUser(userId).getOrNull()?.pantries.orEmpty()
            .filter { it.isNotBlank() }
            .distinct()
        val sharedPantries = pantryRepository.getPantriesByIds(pantryIds).getOrDefault(emptyList())
            // Csak az a kamra számít, aminek a felhasználó ténylegesen tagja (a user "pantries" tömbje
            // elavult ID-kat is tartalmazhat), és van rajta kívül más tagja is
            .filter { pantry -> userId in pantry.users && pantry.users.any { it.isNotBlank() && it != userId } }
        return listOf(ShoppingListOption.personal(userId)) +
                sharedPantries.map { ShoppingListOption.pantry(it.pantryId, it.name) }
    }

    /**
     * Tételek hozzáadása egy listához (ha még nincs ilyen lista, létrejön).
     * Ha a listán már van ugyanilyen nevű, azonos vagy átváltható mértékegységű (pl. g és kg),
     * még nem kipipált tétel, annak a mennyisége nő (a saját egységében), különben új tétel kerül a listára.
     *
     * Offline is működik: ha a meglévő tételek nem olvashatók (pl. nincsenek a cache-ben),
     * az összevonás kimarad, és új tételek jönnek létre. Az írás nem várja meg a szerver
     * visszaigazolását: a Firestore helyben azonnal alkalmazza, és online állapotban feltölti.
     */
    suspend fun addItemsToList(
        list: ShoppingListOption,
        userId: String,
        newItems: List<ItemDto>,
        recipeIds: List<String> = emptyList()
    ): Result<Unit> = runCatching {
        val listRef = collection.document(list.listId)
        val existingIds = runCatching { listRef.get().await() }
            .onFailure { Log.w(TAG, "A lista nem olvasható (offline?), összevonás nélkül", it) }
            .getOrNull()
            ?.toObject(ShoppingListDto::class.java)
            ?.items
            .orEmpty()
        val openItems = itemRepository.getItemsByIds(existingIds)
            .onFailure { Log.w(TAG, "A tételek nem olvashatók (offline?), összevonás nélkül", it) }
            .getOrDefault(emptyList())
            .filter { !it.isPurchased }

        val batch = db.batch()
        // Meglévő tétel ID -> hozzáadandó mennyiség (a meglévő tétel egységében)
        val increments = mutableMapOf<String, Double>()
        // Újonnan létrehozandó tételek (előre kiosztott ID-val)
        val toCreate = mutableListOf<ItemDto>()

        // A felhasználók döntései az elírt / szinonim nevekről (pl. cukkini = cukini)
        val decisions = aliasRepository.getDecisions()

        // Azonos nevű, átváltható egységű (g/dkg/kg, ml/cl/dl/l, ek/tk...) tételeket összevonjuk:
        // előbb a listán lévő nyitott tétellel, utána az ebben a hozzáadásban már szereplővel.
        // Az "azonos név" elírást és szinonimát is jelenthet (liszt = listz, krumpli = burgonya).
        for (item in newItems) {
            val toExisting = findPantryItemMerge(
                openItems, item.name, item.quantity, item.unit, decisions.confirmed, decisions.rejected
            )
            if (toExisting != null) {
                increments.merge(toExisting.target.itemId, toExisting.addedQuantity, Double::plus)
                continue
            }
            val toNew = findPantryItemMerge(
                toCreate, item.name, item.quantity, item.unit, decisions.confirmed, decisions.rejected
            )
            if (toNew != null) {
                val index = toCreate.indexOfFirst { it.itemId == toNew.target.itemId }
                toCreate[index] = toNew.target.copy(quantity = toNew.target.quantity + toNew.addedQuantity)
            } else {
                toCreate += item.copy(
                    itemId = itemsCollection.document().id,
                    pantry = "",
                    isPurchased = false
                )
            }
        }

        increments.forEach { (itemId, quantity) ->
            batch.update(itemsCollection.document(itemId), "quantity", FieldValue.increment(quantity))
        }
        toCreate.forEach { batch.set(itemsCollection.document(it.itemId), it) }
        val createdIds = toCreate.map { it.itemId }

        val listFields = mutableMapOf<String, Any>()
        if (list.pantryId != null) {
            listFields["pantry"] = list.pantryId
        } else {
            listFields["creator"] = userId
        }
        if (createdIds.isNotEmpty()) {
            listFields["items"] = FieldValue.arrayUnion(*createdIds.toTypedArray())
        }
        if (recipeIds.isNotEmpty()) {
            listFields["recipes"] = FieldValue.arrayUnion(*recipeIds.toTypedArray())
        }
        batch.set(listRef, listFields, SetOptions.merge())

        // Nem várunk a szerverre: a commit() hívás után a változás helyben már látszik,
        // a feltöltés a háttérben (offline esetén a kapcsolat visszatérésekor) történik.
        batch.commit()
            .addOnFailureListener { Log.e(TAG, "A lista mentése a szerverre nem sikerült", it) }
    }

    /**
     * A kamrába került alapanyagot levonja a lista még nem kipipált tételeiből: ugyanaz az
     * alapanyag (név + szinonimák, átváltható mértékegység) ennyivel kevesebb kell. Ha egy tétel
     * mennyisége 0-ra csökken, lekerül a listáról. A visszatérési érték a módosított tételek száma.
     *
     * Ha a lista még nem létezik, vagy nincs rajta ilyen tétel, nem történik semmi.
     * Az írás nem várja meg a szervert (lásd [addItemsToList]).
     */
    suspend fun consumeFromList(
        list: ShoppingListOption,
        name: String,
        quantity: Double,
        unit: String
    ): Result<Int> = runCatching {
        val listRef = collection.document(list.listId)
        val itemIds = listRef.get().await()
            .toObject(ShoppingListDto::class.java)
            ?.items
            .orEmpty()
        if (itemIds.isEmpty()) return@runCatching 0

        val openItems = itemRepository.getItemsByIds(itemIds).getOrThrow().filter { !it.isPurchased }
        val decisions = aliasRepository.getDecisions()
        val changes = planListConsumption(
            openItems, name, quantity, unit, decisions.confirmed, decisions.rejected
        )
        if (changes.isEmpty()) return@runCatching 0

        val batch = db.batch()
        for (change in changes) {
            val itemRef = itemsCollection.document(change.item.itemId)
            if (change.isRemoved) {
                batch.update(listRef, "items", FieldValue.arrayRemove(change.item.itemId))
                batch.delete(itemRef)
            } else {
                batch.update(itemRef, "quantity", change.newQuantity)
            }
        }
        batch.commit()
            .addOnFailureListener { Log.e(TAG, "A lista frissítése a szerveren nem sikerült", it) }
        changes.size
    }

    /** Tétel törlése a listáról (ID eltávolítása a tömbből + az item dokumentum törlése). */
    suspend fun removeItem(listId: String, itemId: String): Result<Unit> = runCatching {
        val batch = db.batch()
        batch.update(collection.document(listId), "items", FieldValue.arrayRemove(itemId))
        batch.delete(itemsCollection.document(itemId))
        batch.commit().await()
    }

    /** Valós idejű figyelés egy listára. null = még nincs ilyen lista (üresnek számít). */
    fun observeList(listId: String): Flow<ShoppingListDto?> =
        collection.document(listId)
            .snapshotFlow()
            .map { if (it.exists()) it.toObject(ShoppingListDto::class.java) else null }

    private companion object {
        const val TAG = "ShoppingListRepository"
    }
}
