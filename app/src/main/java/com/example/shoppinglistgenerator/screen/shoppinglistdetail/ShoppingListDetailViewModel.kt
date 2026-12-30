package com.example.shoppinglistgenerator.screen.shoppinglistdetail

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.shoppinglistgenerator.model.IngredientNames
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.planListAddition
import com.example.shoppinglistgenerator.screen.createshoppinglist.IngredientAiCache
import com.example.shoppinglistgenerator.model.repository.AuthRepository
import com.example.shoppinglistgenerator.model.repository.IngredientAliasRepository
import com.example.shoppinglistgenerator.model.repository.ItemRepository
import com.example.shoppinglistgenerator.model.repository.NameDecisions
import com.example.shoppinglistgenerator.model.repository.PantryRepository
import com.example.shoppinglistgenerator.model.repository.ShoppingListOption
import com.example.shoppinglistgenerator.model.repository.ShoppingListRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Egy tétel a listanézetben, a címkéje megmutatja, melyik listához (Saját / kamra) tartozik. */
data class ShoppingListItemUi(
    val id: String,
    val name: String,
    val quantity: Double,
    val unit: String,
    val purchased: Boolean,
    /** A tételt tartalmazó lista dokumentum ID-ja (törléshez). */
    val listId: String,
    /** A címke szövege: "Saját" vagy a kamra neve. */
    val tag: String
)

data class ShoppingListDetailUiState(
    val isLoading: Boolean = true,
    /** Saját lista + a kamrák listái. A szűrő csak akkor látszik, ha több van. */
    val lists: List<ShoppingListOption> = emptyList(),
    /** A szűrő: null = minden tétel, különben csak az adott lista tételei. */
    val selectedListId: String? = null,
    /** Az összes lista összes tétele, egyetlen listába fésülve. */
    val items: List<ShoppingListItemUi> = emptyList(),
    /** false = "Összes", true = "Hiányzó" (még nem kipipált) tételek. */
    val showOnlyRemaining: Boolean = false,
    /** Kétes névpárok a lista és a kamra között (pl. kókuszkrém / kókuszkemr), amikre rákérdezünk. */
    val pantryNameQuestions: List<PantryNameQuestion> = emptyList(),
    val errorMessage: String? = null
) {
    /** A lista szűrő szerinti kérdések. */
    val visibleQuestions: List<PantryNameQuestion>
        get() = if (selectedListId == null) pantryNameQuestions else pantryNameQuestions.filter { it.listId == selectedListId }

    val hasMultipleLists: Boolean
        get() = lists.size > 1

    val selectedList: ShoppingListOption?
        get() = lists.firstOrNull { it.listId == selectedListId }

    /** A lista szűrő (Mind / Saját / kamra) szerinti tételek. */
    val filteredItems: List<ShoppingListItemUi>
        get() = if (selectedListId == null) items else items.filter { it.listId == selectedListId }

    /** A lista szűrő és az Összes / Hiányzó szűrő szerinti tételek. */
    val visibleItems: List<ShoppingListItemUi>
        get() = if (showOnlyRemaining) filteredItems.filter { !it.purchased } else filteredItems

    val purchasedCount: Int
        get() = filteredItems.count { it.purchased }

    val progress: Float
        get() = if (filteredItems.isEmpty()) 0f else purchasedCount.toFloat() / filteredItems.size
}

/**
 * A "Lista" fül: egyetlen bevásárlólista, ami a saját és a kamrák tételeit együtt mutatja.
 * A tárolás továbbra is külön dokumentumokban történik, így a kamra tételeit a többi tag is látja.
 */
class ShoppingListDetailViewModel : ViewModel() {

    private val shoppingListRepository = ShoppingListRepository()
    private val itemRepository = ItemRepository()
    private val authRepository = AuthRepository()
    private val pantryRepository = PantryRepository()
    private val aliasRepository = IngredientAliasRepository()

    private val _uiState = MutableStateFlow(ShoppingListDetailUiState())
    val uiState: StateFlow<ShoppingListDetailUiState> = _uiState.asStateFlow()

    private var userId: String? = null

    /** A felhasználó kamráinak készlete (valós időben), a kérdésekhez. */
    private var pantryStocks: List<PantryStock> = emptyList()
    private val stocksLoaded = CompletableDeferred<Unit>()

    /** A névpárokra adott döntések (Firestore-ból). */
    private var decisions = NameDecisions()

    /** Az AI válaszai nevenként (Firestore-ban gyorsítótárazva, minden nevet csak egyszer kérdezünk). */
    private val aiCache = IngredientAiCache(aliasRepository)
    private var aiReady = false
    private var aiRunning = false

    init {
        loadLists()
        observeAllLists()
        observePantries()
    }

    /**
     * A kamrák készletének figyelése, hogy a listán lévő tételeket össze lehessen vetni vele
     * (pl. "kókuszkrém" a listán, "kókuszkemr" a kamrában: rákérdezünk).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observePantries() {
        viewModelScope.launch {
            val uid = runCatching { authRepository.ensureAuthenticated() }.getOrNull() ?: return@launch
            decisions = aliasRepository.getDecisions()
            aiCache.load()
            aiReady = true

            pantryRepository.observePantriesForUser(uid)
                .flatMapLatest { pantries ->
                    if (pantries.isEmpty()) {
                        flowOf(emptyList())
                    } else {
                        combine(
                            pantries.map { pantry ->
                                itemRepository.observeItemsByPantry(pantry.pantryId)
                                    .map { items ->
                                        PantryStock(
                                            pantryId = pantry.pantryId,
                                            pantryName = pantry.name,
                                            items = items,
                                            isShared = pantry.users.any { it.isNotBlank() && it != uid }
                                        )
                                    }
                            }
                        ) { it.toList() }
                    }
                }
                .catch { Log.w(TAG, "A kamrák készlete nem tölthető be", it) }
                .collect { stocks ->
                    pantryStocks = stocks
                    stocksLoaded.complete(Unit)
                    recomputeQuestions()
                }
        }
    }

    private fun recomputeQuestions() {
        _uiState.update { state ->
            state.copy(
                pantryNameQuestions = findPantryNameQuestions(
                    listItems = state.items,
                    lists = state.lists,
                    pantries = pantryStocks,
                    decisions = decisions,
                    aiProducts = aiCache.snapshot
                )
            )
        }
        Log.d(
            TAG,
            "Névkérdések: " + _uiState.value.pantryNameQuestions.joinToString {
                "${it.listItemName} ~ ${it.pantryItemName} (AI: ${it.aiOpinion})"
            }
        )
        askAiAboutNewNames()
    }

    /**
     * A listán (még nem kipipált) és a kamrákban lévő, az AI által még nem látott nevek
     * elküldése az AI-nak. Az AI a szinonimák mellett a rokon termékeket is megadja
     * (pl. barack -> sárgabarack), így ezekre is rá tudunk kérdezni.
     */
    private fun askAiAboutNewNames() {
        if (!aiReady || aiRunning) return
        val names = _uiState.value.items.filter { !it.purchased }.map { it.name } +
            pantryStocks.flatMap { stock -> stock.items.map { it.name } }
        val keys = names.map { IngredientNames.canonicalKey(it) }.filter { it.isNotEmpty() }.toSet()
        if (!aiCache.hasUnknown(keys)) return

        aiRunning = true
        viewModelScope.launch {
            val changed = aiCache.fetchMissing(keys, viewModelScope)
            aiRunning = false
            // Újraszámolás: az új válaszok kérdéseket hozhatnak, és közben új nevek is jöhettek
            if (changed) {
                recomputeQuestions()
            } else {
                askAiAboutNewNames()
                // Sikertelen hívás után kicsit később magától is újrapróbálja
                delay(AI_RETRY_CHECK_MS)
                askAiAboutNewNames()
            }
        }
    }

    /**
     * Válasz egy kérdésre. "Igen" esetén a listán lévő mennyiség a kamrában lévővel csökken,
     * és ha elég van otthon, a tétel lekerül a listáról. A döntés elmentődik, így máskor
     * (és a főzésnél, receptek hozzáadásánál is) már automatikusan egyezik a két név.
     */
    fun onPantryNameAnswered(question: PantryNameQuestion, same: Boolean) {
        val pair: Set<Set<String>> = setOf(setOf(question.listKey, question.pantryKey))
        decisions = if (same) {
            NameDecisions(decisions.confirmed + pair, decisions.rejected - pair)
        } else {
            NameDecisions(decisions.confirmed - pair, decisions.rejected + pair)
        }
        recomputeQuestions()

        viewModelScope.launch {
            aliasRepository.save(question.listKey, question.pantryKey, same, userId)
                .onFailure { Log.w(TAG, "A névpár mentése nem sikerült", it) }
            if (!same) return@launch

            val remaining = Math.round((question.listQuantity - question.pantryQuantity) * 1000) / 1000.0
            val result = if (remaining <= 0.0) {
                shoppingListRepository.removeItem(question.listId, question.listItemId)
            } else {
                itemRepository.updateItem(question.listItemId, question.listItemName, remaining, question.listUnit)
            }
            result.onFailure { showError("A lista frissítése nem sikerült.") }
        }
    }

    private fun loadLists() {
        viewModelScope.launch {
            val uid = runCatching { authRepository.ensureAuthenticated() }.getOrElse {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = "A bejelentkezés nem sikerült.")
                }
                return@launch
            }
            userId = uid
            val lists = shoppingListRepository.getAvailableLists(uid)
            _uiState.update { state ->
                state.copy(
                    lists = lists,
                    // Ha a korábban szűrt lista már nem elérhető, vissza a "Mind" nézetre.
                    selectedListId = state.selectedListId?.takeIf { id -> lists.any { it.listId == id } }
                )
            }
            recomputeQuestions()
        }
    }

    /**
     * Valós idejű figyelés az összes listára egyszerre (Firestore snapshot listenerek),
     * a tételek egyetlen, címkézett listába fésülve.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeAllLists() {
        viewModelScope.launch {
            _uiState
                .map { it.lists }
                .filter { it.isNotEmpty() }
                .distinctUntilChanged()
                .flatMapLatest { lists ->
                    // Egy tétel csak egyszer jelenhet meg. Offline -> online váltáskor a Firestore
                    // snapshotok átmenetileg ugyanazt a dokumentumot többször is adhatják,
                    // ilyenkor az első előfordulás marad (a saját lista van elöl).
                    combine(lists.distinctBy { it.listId }.map(::observeListItems)) { parts ->
                        parts.toList().flatten().distinctBy { it.id }
                    }
                }
                .collect { items ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            // A kipipált tételek a lista aljára kerülnek, a Figma szerint.
                            items = items.sortedWith(
                                compareBy<ShoppingListItemUi>({ ui -> ui.purchased }, { ui -> ui.name.lowercase() })
                            )
                        )
                    }
                    recomputeQuestions()
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeListItems(list: ShoppingListOption): Flow<List<ShoppingListItemUi>> =
        shoppingListRepository.observeList(list.listId)
            .flatMapLatest { dto -> itemRepository.observeItemsByIds(dto?.items.orEmpty()) }
            .map { items -> items.map { it.toUi(list) } }
            .catch {
                showError("A(z) ${list.name} lista betöltése nem sikerült.")
                emit(emptyList())
            }

    /** Lista szűrő: null = minden tétel. */
    fun onListFilterChanged(listId: String?) {
        _uiState.update { it.copy(selectedListId = listId) }
    }

    fun onFilterChanged(showOnlyRemaining: Boolean) {
        _uiState.update { it.copy(showOnlyRemaining = showOnlyRemaining) }
    }

    /**
     * Kipipálás. A Firestore a helyi nézetet azonnal frissíti (a snapshot listener jelez),
     * a szerverre és a többi tagnak csak online állapotban kerül ki.
     */
    fun onItemChecked(itemId: String, checked: Boolean) {
        viewModelScope.launch {
            itemRepository.setPurchased(itemId, checked)
                .onFailure { showError("A módosítás mentése nem sikerült.") }
        }
    }

    /**
     * Új tétel felvétele a megadott listára (Saját vagy kamra). Csak annyi kerül fel, amennyi a
     * listához tartozó kamrából hiányzik; ha levontunk valamit, arról üzenetet mutatunk.
     */
    fun addItem(name: String, quantity: Double, unit: String, listId: String) {
        val list = _uiState.value.lists.firstOrNull { it.listId == listId } ?: return
        val uid = userId ?: return
        viewModelScope.launch {
            // Közvetlenül a képernyő megnyitása után a készlet még töltődhet
            withTimeoutOrNull(STOCKS_TIMEOUT_MS) { stocksLoaded.await() }
            val addition = planListAddition(
                openItems = _uiState.value.items
                    .filter { it.listId == listId && !it.purchased }
                    .map { ItemDto(itemId = it.id, name = it.name, quantity = it.quantity, unit = it.unit) },
                pantryItems = pantryStocks
                    .filter { if (list.pantryId != null) it.pantryId == list.pantryId else !it.isShared }
                    .flatMap { it.items },
                name = name,
                quantity = quantity,
                unit = unit,
                confirmed = decisions.confirmed,
                rejected = decisions.rejected
            )
            val inPantryText = "${formatAmount(addition.inPantry)} $unit $name"
            if (addition.toBuy <= 0.0) {
                showError("A kamrában van elég ($inPantryText), nem került a listára.")
                return@launch
            }
            shoppingListRepository.addItemsToList(
                list = list,
                userId = uid,
                newItems = listOf(
                    ItemDto(
                        name = name,
                        unit = unit,
                        quantity = addition.toBuy,
                        pantry = "",
                        isPurchased = false
                    )
                )
            ).onSuccess {
                if (addition.inPantry > 0.0) {
                    showError("A kamrában már van $inPantryText, ezért ${formatAmount(addition.toBuy)} $unit került a listára.")
                }
            }.onFailure { showError("Az új tétel mentése nem sikerült.") }
        }
    }

    /** Meglévő tétel módosítása (név, mennyiség, mértékegység). */
    fun updateItem(itemId: String, name: String, quantity: Double, unit: String) {
        viewModelScope.launch {
            itemRepository.updateItem(itemId, name, quantity, unit)
                .onFailure { showError("A módosítás mentése nem sikerült.") }
        }
    }

    /** Meglévő tétel törlése arról a listáról, amelyikhez tartozik. */
    fun deleteItem(item: ShoppingListItemUi) {
        viewModelScope.launch {
            shoppingListRepository.removeItem(item.listId, item.id)
                .onFailure { showError("A tétel törlése nem sikerült.") }
        }
    }

    fun onErrorShown() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    private companion object {
        const val TAG = "ShoppingListDetail"
        const val AI_RETRY_CHECK_MS = 61_000L
        const val STOCKS_TIMEOUT_MS = 5_000L
    }

    private fun ItemDto.toUi(list: ShoppingListOption) = ShoppingListItemUi(
        id = itemId,
        name = name,
        quantity = quantity,
        unit = unit,
        purchased = isPurchased,
        listId = list.listId,
        tag = list.name
    )
}
