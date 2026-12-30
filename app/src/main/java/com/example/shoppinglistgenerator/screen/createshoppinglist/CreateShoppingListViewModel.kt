package com.example.shoppinglistgenerator.screen.createshoppinglist

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.shoppinglistgenerator.model.IngredientNameResolver
import com.example.shoppinglistgenerator.model.MergeSuggestion
import com.example.shoppinglistgenerator.model.convertUnit
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.dto.PantryDto
import com.example.shoppinglistgenerator.model.dto.RecipeDto
import com.example.shoppinglistgenerator.model.repository.AuthRepository
import com.example.shoppinglistgenerator.model.repository.IngredientAliasRepository
import com.example.shoppinglistgenerator.model.repository.ItemRepository
import com.example.shoppinglistgenerator.model.repository.PantryRepository
import com.example.shoppinglistgenerator.model.repository.RecipeRepository
import com.example.shoppinglistgenerator.model.repository.ShoppingListOption
import com.example.shoppinglistgenerator.model.repository.ShoppingListRepository
import com.example.shoppinglistgenerator.model.repository.UserRepository
import com.example.shoppinglistgenerator.navigation.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Egy recept a kiválasztó listában. */
data class RecipeSelectUi(
    val id: String,
    val name: String,
    val ingredientCount: Int
)

/** Egy választható kamra (saját vagy olyan, amihez a felhasználó csatlakozott). */
data class PantryOptionUi(
    val id: String,
    val name: String,
    val memberCount: Int
)

/** A "Készlet összetétele" táblázat egy sora. */
data class IngredientRowUi(
    val name: String,
    val unit: String,
    val needed: Double,
    val inPantry: Double,
    val pantryUnit: String,
    /** 0, ha a kamrában elegendő mennyiség van. */
    val missing: Double
)

data class CreateShoppingListUiState(
    val isLoading: Boolean = true,
    val recipes: List<RecipeSelectUi> = emptyList(),
    val selectedRecipeIds: Set<String> = emptySet(),
    val pantries: List<PantryOptionUi> = emptyList(),
    val selectedPantryId: String? = null,
    /** null = a saját listára kerülnek a tételek, különben a kamra közös listájára. */
    val targetPantryId: String? = null,
    val rows: List<IngredientRowUi> = emptyList(),
    /** Kétes névpárok (pl. "cukkini" / "cukini"), amikre rá kell kérdezni. */
    val mergeSuggestions: List<MergeSuggestion> = emptyList(),
    /** true, amíg az LLM a hozzávalóneveket ellenőrzi. */
    val aiChecking: Boolean = false,
    val isCreating: Boolean = false,
    val errorMessage: String? = null,
    /** true, ha a hiányzó tételek felkerültek a listára; a screen ekkor visszanavigál. */
    val itemsAdded: Boolean = false
) {
    val missingRows: List<IngredientRowUi>
        get() = rows.filter { it.missing > 0.0 }

    val canCreate: Boolean
        get() = selectedRecipeIds.isNotEmpty() && missingRows.isNotEmpty() && !isCreating
}

class CreateShoppingListViewModel(
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val route = savedStateHandle.toRoute<Screen.AddRecipesToShoppingList>()

    private val recipeRepository = RecipeRepository()
    private val itemRepository = ItemRepository()
    private val pantryRepository = PantryRepository()
    private val shoppingListRepository = ShoppingListRepository()
    private val userRepository = UserRepository()
    private val authRepository = AuthRepository()
    private val aliasRepository = IngredientAliasRepository()

    private val _uiState = MutableStateFlow(
        CreateShoppingListUiState(targetPantryId = route.targetPantryId)
    )
    val uiState: StateFlow<CreateShoppingListUiState> = _uiState.asStateFlow()

    private var loadedRecipes: List<RecipeDto> = emptyList()
    private var pantriesById: Map<String, PantryDto> = emptyMap()

    /** Receptek hozzávalói (item ID -> item), igény szerint töltve. */
    private val itemCache = mutableMapOf<String, ItemDto>()

    /** Kamrák készlete (pantry ID -> elemek), igény szerint töltve. */
    private val pantryItemsCache = mutableMapOf<String, List<ItemDto>>()

    /** A kétes névpárokra adott válaszok (kulcspárok), a Firestore-ból töltve és menet közben bővítve. */
    private val confirmedMerges = mutableSetOf<Set<String>>()
    private val rejectedMerges = mutableSetOf<Set<String>>()

    /** Az LLM válaszai (Firestore-ban gyorsítótárazva, minden nevet csak egyszer kérdezünk). */
    private val aiCache = IngredientAiCache(aliasRepository)
    private var aiCallsInFlight = 0

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val recipesResult = recipeRepository.getAllRecipes()
            loadedRecipes = recipesResult.getOrDefault(emptyList())

            // A korábban eldöntött névpárok; ha nem töltődnek be, legfeljebb újra rákérdezünk.
            // A Firestore szabályok bejelentkezést kérhetnek, ezért előtte hitelesítünk.
            runCatching { authRepository.ensureAuthenticated() }
            aliasRepository.getAll()
                .onSuccess { aliases ->
                    aliases.forEach { alias ->
                        val pair = setOf(alias.keyA, alias.keyB)
                        if (alias.same) confirmedMerges += pair else rejectedMerges += pair
                    }
                }
                .onFailure { Log.w(TAG, "A névpárok betöltése nem sikerült", it) }
            aiCache.load()

            // Kamra lista esetén csak az adott kamra készletével hasonlítunk össze.
            // Saját lista esetén csak a saját (más tag nélküli) kamrával: a közös kamrához a kamra
            // listája tartozik, és mindig a listához tartozó kamra készletével számolunk.
            val pantryIds = route.targetPantryId?.let { listOf(it) } ?: run {
                val uid = runCatching { authRepository.ensureAuthenticated() }.getOrNull()
                uid?.let { userRepository.getUser(it).getOrNull()?.pantries }.orEmpty()
            }.filter { it.isNotBlank() }.distinct()
            val pantries = pantryRepository.getPantriesByIds(pantryIds).getOrDefault(emptyList())
                .filter { route.targetPantryId != null || it.users.size <= 1 }
            pantriesById = pantries.associateBy { it.pantryId }

            val selectedPantryId = pantries.firstOrNull()?.pantryId
            selectedPantryId?.let { loadPantryItems(it) }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    recipes = loadedRecipes.map { r -> RecipeSelectUi(r.recipeId, r.name, r.items.size) },
                    pantries = pantries.map { p -> PantryOptionUi(p.pantryId, p.name, p.users.size) },
                    selectedPantryId = selectedPantryId,
                    errorMessage = if (recipesResult.isFailure) "A receptek betöltése nem sikerült." else null
                )
            }
        }
    }

    fun onRecipeToggled(recipeId: String) {
        val nowSelected = recipeId !in _uiState.value.selectedRecipeIds
        _uiState.update {
            it.copy(
                selectedRecipeIds = if (nowSelected) {
                    it.selectedRecipeIds + recipeId
                } else {
                    it.selectedRecipeIds - recipeId
                }
            )
        }
        if (nowSelected) {
            viewModelScope.launch {
                loadRecipeItems(recipeId)
                recompute()
            }
        } else {
            recompute()
        }
    }

    fun onPantrySelected(pantryId: String) {
        if (pantryId == _uiState.value.selectedPantryId) return
        _uiState.update { it.copy(selectedPantryId = pantryId) }
        viewModelScope.launch {
            loadPantryItems(pantryId)
            recompute()
        }
    }

    /** A felhasználó válasza egy kétes párra: [same] = true esetén összevonjuk a kettőt. */
    fun onMergeAnswered(suggestion: MergeSuggestion, same: Boolean) {
        val pair = setOf(suggestion.keyA, suggestion.keyB)
        if (same) {
            confirmedMerges += pair
            rejectedMerges -= pair
        } else {
            rejectedMerges += pair
            confirmedMerges -= pair
        }
        recompute()

        // Mentés, hogy legközelebb (más felhasználónál is) ne kérdezzünk rá újra.
        // Offline módban a Firestore sorba állítja, és később küldi el.
        viewModelScope.launch {
            val userId = runCatching { authRepository.ensureAuthenticated() }.getOrNull()
            aliasRepository.save(suggestion.keyA, suggestion.keyB, same, userId)
                .onFailure { Log.w(TAG, "A névpár mentése nem sikerült", it) }
        }
    }

    fun onErrorShown() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun onCreateClick() {
        val state = _uiState.value
        if (!state.canCreate) return

        _uiState.update { it.copy(isCreating = true, errorMessage = null) }

        viewModelScope.launch {
            runCatching {
                // Offline módban a Firestore írás várakozna, ezért időkorlát van rajta.
                withTimeout(CREATE_TIMEOUT_MS) {
                    val userId = authRepository.ensureAuthenticated()
                    // Csak a ténylegesen hiányzó mennyiségek kerülnek a listára.
                    val newItems = state.missingRows.map {
                        ItemDto(
                            name = it.name,
                            unit = it.unit,
                            quantity = it.missing,
                            pantry = "",
                            isPurchased = false
                        )
                    }
                    // A meglévő saját / kamra listához adjuk hozzá (ha még nincs, létrejön).
                    val targetList = state.targetPantryId?.let { pantryId ->
                        ShoppingListOption.pantry(pantryId, pantriesById[pantryId]?.name.orEmpty())
                    } ?: ShoppingListOption.personal(userId)
                    shoppingListRepository.addItemsToList(
                        list = targetList,
                        userId = userId,
                        newItems = newItems,
                        recipeIds = state.selectedRecipeIds.toList()
                    ).getOrThrow()
                }
            }.onSuccess {
                _uiState.update { it.copy(isCreating = false, itemsAdded = true) }
            }.onFailure { e ->
                Log.e(TAG, "Listára tétel sikertelen", e)
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        errorMessage = "A tételek listára tétele nem sikerült (${e::class.simpleName})."
                    )
                }
            }
        }
    }

    private suspend fun loadPantryItems(pantryId: String) {
        if (pantryItemsCache.containsKey(pantryId)) return
        val ids = pantriesById[pantryId]?.items.orEmpty()
        itemRepository.getItemsByIds(ids)
            .onSuccess { pantryItemsCache[pantryId] = it }
            .onFailure { showError("A kamra készletének betöltése nem sikerült.") }
    }

    private suspend fun loadRecipeItems(recipeId: String) {
        val missingIds = loadedRecipes
            .firstOrNull { it.recipeId == recipeId }
            ?.items
            .orEmpty()
            .filter { it !in itemCache }
        if (missingIds.isEmpty()) return
        itemRepository.getItemsByIds(missingIds)
            .onSuccess { items -> items.forEach { itemCache[it.itemId] = it } }
            .onFailure { showError("A hozzávalók betöltése nem sikerült.") }
    }

    private fun recompute() {
        val state = _uiState.value
        val computed = buildRows(state.selectedRecipeIds, state.selectedPantryId)
        _uiState.update { it.copy(rows = computed.rows, mergeSuggestions = computed.suggestions) }
        if (state.selectedRecipeIds.isNotEmpty()) askAiAbout(computed.allKeys)
    }

    /**
     * A még ismeretlen nevek elküldése az LLM-nek. Az eredmény Firestore-ba kerül, így minden
     * nevet csak egyszer kell megkérdezni. Hiba esetén (nincs net, App Check, kvóta) csendben
     * a helyi egyeztetés marad.
     */
    private fun askAiAbout(keys: Set<String>) {
        if (!aiCache.hasUnknown(keys)) return
        aiCallsInFlight++
        _uiState.update { it.copy(aiChecking = true) }
        viewModelScope.launch {
            val changed = aiCache.fetchMissing(keys, viewModelScope)
            aiCallsInFlight--
            _uiState.update { it.copy(aiChecking = aiCallsInFlight > 0) }
            if (changed) recompute()
        }
    }

    /**
     * Üzleti logika: a kiválasztott receptek hozzávalóit (azonos név + mértékegység szerint
     * összevonva) összeveti a kamra készletével, és kiszámolja a hiányzó mennyiséget.
     *
     * A nevek egyeztetését az [IngredientNameResolver] végzi (normalizálás, szinonimák,
     * elírások). A kétes párokat a sorok mellett adja vissza, hogy rá lehessen kérdezni.
     *
     * Mértékegységek: az átváltható egységeket (g/dkg/kg, ml/cl/dl/l, ek/tk/csipet) átváltjuk,
     * a receptekben és a kamrával összevetve is. Ha nem válthatók át (pl. db vs kg), a kamrabeli
     * mennyiség nem számít bele, és a teljes szükséges mennyiség hiányzónak számít.
     */
    private data class Computed(
        val rows: List<IngredientRowUi>,
        val suggestions: List<MergeSuggestion>,
        /** A receptek és a kamra összes névkulcsa (az LLM-nek). */
        val allKeys: Set<String>
    )

    private fun buildRows(selectedRecipeIds: Set<String>, pantryId: String?): Computed {
        val selectedRecipes = loadedRecipes.filter { it.recipeId in selectedRecipeIds }
        val needed = selectedRecipes.flatMap { recipe -> recipe.items.mapNotNull { itemCache[it] } }
        val pantryItems = pantryId?.let { pantryItemsCache[it] }.orEmpty()

        // A kamra neveit is bevonjuk, hogy a "listz" a kamrabeli "liszt"-tel is egyezzen
        val resolver = IngredientNameResolver(
            names = needed.map { it.name } + pantryItems.map { it.name },
            confirmed = confirmedMerges,
            rejected = rejectedMerges,
            aiProducts = aiCache.snapshot
        )

        val rows = needed
            .groupBy { resolver.keyOf(it.name) }
            .flatMap { (key, group) ->
                val sameName = pantryItems.filter { resolver.keyOf(it.name) == key }
                // A kamratételekből még felhasználható mennyiség (a tétel saját egységében),
                // hogy két, nem átváltható egységű sor ne számolja kétszer ugyanazt
                val remaining = sameName.map { it.quantity }.toMutableList()

                // Az átváltható egységű hozzávalók egy sorba kerülnek (pl. 200 g + 0,5 kg)
                val buckets = mutableListOf<Pair<String, MutableList<ItemDto>>>()
                group.forEach { item ->
                    val bucket = buckets.firstOrNull { convertUnit(1.0, item.unit, it.first) != null }
                    if (bucket != null) bucket.second += item else buckets += item.unit to mutableListOf(item)
                }

                buckets.map { (unit, items) ->
                    val total = items.sumOf { convertUnit(it.quantity, it.unit, unit) ?: 0.0 }
                    val convertibleIdx = sameName.indices.filter { convertUnit(1.0, sameName[it].unit, unit) != null }

                    var have = 0.0
                    for (i in convertibleIdx) {
                        if (have >= total) break
                        val available = convertUnit(remaining[i].coerceAtLeast(0.0), sameName[i].unit, unit) ?: continue
                        val taken = minOf(available, total - have)
                        have += taken
                        remaining[i] = convertUnit(available - taken, unit, sameName[i].unit) ?: remaining[i]
                    }

                    // Megjelenítés: átváltható kamratétel esetén a sor egységében, különben a kamra egységében
                    val (inPantry, pantryUnit) = if (convertibleIdx.isNotEmpty()) {
                        convertibleIdx.sumOf { convertUnit(sameName[it].quantity, sameName[it].unit, unit) ?: 0.0 } to unit
                    } else {
                        sameName.sumOf { it.quantity } to (sameName.firstOrNull()?.unit ?: unit)
                    }

                    IngredientRowUi(
                        name = resolver.displayName(key),
                        unit = unit,
                        needed = roundAmount(total),
                        inPantry = roundAmount(inPantry),
                        pantryUnit = pantryUnit,
                        missing = roundAmount((total - have).coerceAtLeast(0.0))
                    )
                }
            }

        // Csak olyan párra kérdezünk rá, aminek legalább egyik fele szerepel a receptekben
        val recipeKeys = needed.map { resolver.keyOf(it.name) }.toSet()
        val suggestions = resolver.suggestions.filter { it.keyA in recipeKeys || it.keyB in recipeKeys }
        return Computed(rows, suggestions, resolver.keys)
    }

    private fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    private fun roundAmount(value: Double) = Math.round(value * 1000) / 1000.0

    private companion object {
        const val TAG = "CreateShoppingList"
        const val CREATE_TIMEOUT_MS = 15_000L    }
}