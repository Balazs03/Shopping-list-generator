package com.example.shoppinglistgenerator.screen.additemtopantrytopantry

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.dto.PantryDto
import com.example.shoppinglistgenerator.model.repository.AuthRepository
import com.example.shoppinglistgenerator.model.repository.ItemRepository
import com.example.shoppinglistgenerator.model.repository.PantryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PantryOption(
    val id: String,
    val name: String,
    val isShared: Boolean = false
)

data class AddItemsPantryUiState(
    val name: String = "",
    val quantity: String = "1",
    val unit: String = "l",
    // Üres, amíg a felhasználó kamrái be nem töltődnek
    val selectedPantryId: String = "",
    val selectedPantryName: String = "",
    val availablePantries: List<PantryOption> = emptyList(),
    val availableUnits: List<String> = listOf("l", "dl", "ml", "g", "kg", "db", "csomag", "üveg", "doboz"),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val isSuccess: Boolean = false
)

class AddItemsPantryViewModel(
    private val itemRepository: ItemRepository = ItemRepository(),
    // Függvényként adjuk át, hogy a tesztekben Firebase nélkül is lecserélhető legyen
    private val currentUserId: suspend () -> String = { AuthRepository().ensureAuthenticated() },
    private val observePantries: (uid: String) -> Flow<List<PantryDto>> =
        { PantryRepository().observePantriesForUser(it) }
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddItemsPantryUiState())
    val uiState: StateFlow<AddItemsPantryUiState> = _uiState.asStateFlow()

    init {
        // A felhasználó valódi kamrái, élőben: ugyanaz a forrás, mint a kamrák képernyőn
        // (csak azok, amelyeknek ténylegesen tagja), így törlés/kilépés után is helyes a lista
        viewModelScope.launch {
            val uid = runCatching { currentUserId() }.getOrNull()
            if (uid == null) {
                _uiState.update { it.copy(errorMessage = "Nem sikerült a bejelentkezés.") }
                return@launch
            }
            observePantries(uid)
                .catch { error ->
                    Log.e(TAG, "Kamrák betöltése sikertelen", error)
                    _uiState.update { it.copy(errorMessage = "Nem sikerült betölteni a kamrákat.") }
                }
                .collect { pantries ->
                    val options = pantries.map {
                        PantryOption(id = it.pantryId, name = it.name, isShared = it.users.size > 1)
                    }
                    _uiState.update { state -> state.withPantries(options) }
                }
        }
    }

    // A navigációból kapott kamra előválasztása; ha a lista még nem jött meg, betöltéskor kap nevet
    fun updateCurrentPantry(pantryId: String) {
        if (pantryId.isBlank()) return
        _uiState.update { state ->
            state.copy(
                selectedPantryId = pantryId,
                selectedPantryName = state.availablePantries.find { it.id == pantryId }?.name.orEmpty()
            )
        }
    }

    private fun AddItemsPantryUiState.withPantries(options: List<PantryOption>): AddItemsPantryUiState {
        // A korábban kiválasztott kamra marad, ha még létezik; különben az első (a saját kamra)
        val selected = options.find { it.id == selectedPantryId } ?: options.firstOrNull()
        return copy(
            availablePantries = options,
            selectedPantryId = selected?.id.orEmpty(),
            selectedPantryName = selected?.name.orEmpty()
        )
    }

    fun onNameChanged(newName: String) {
        _uiState.update { it.copy(name = newName, errorMessage = null) }
    }

    fun onQuantityChanged(newQuantity: String) {
        if (newQuantity.isEmpty() || newQuantity.matches(Regex("^\\d*([.,]\\d*)?$"))) {
            _uiState.update { it.copy(quantity = newQuantity, errorMessage = null) }
        }
    }

    fun onUnitSelected(newUnit: String) {
        _uiState.update { it.copy(unit = newUnit) }
    }

    fun onPantrySelected(pantry: PantryOption) {
        _uiState.update {
            it.copy(
                selectedPantryId = pantry.id,
                selectedPantryName = pantry.name
            )
        }
    }

    fun createItem(onSuccess: () -> Unit = {}) {
        val currentState = _uiState.value
        val nameTrimmed = currentState.name.trim()

        if (nameTrimmed.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Kérjük, add meg az alapanyag nevét!") }
            return
        }

        if (currentState.selectedPantryId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Válassz kamrát!") }
            return
        }

        val qtyDouble = currentState.quantity.replace(',', '.').toDoubleOrNull() ?: 1.0

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            val newItem = ItemDto(
                name = nameTrimmed,
                quantity = qtyDouble,
                unit = currentState.unit,
                pantry = currentState.selectedPantryId,
                isPurchased = false
            )

            val result = itemRepository.createItem(newItem)

            result.onSuccess {
                _uiState.update { it.copy(isLoading = false, isSuccess = true) }
                onSuccess()
            }.onFailure { exception ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = exception.localizedMessage ?: "Hiba történt az elem mentése során."
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private companion object {
        const val TAG = "AddItemsPantryViewModel"
    }
}