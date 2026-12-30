package com.example.shoppinglistgenerator.screen.additemtopantry

import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.model.dto.PantryDto
import com.example.shoppinglistgenerator.model.repository.ItemRepository
import com.example.shoppinglistgenerator.model.repository.ShoppingListOption
import com.example.shoppinglistgenerator.screen.additemtopantrytopantry.AddItemsPantryViewModel
import com.example.shoppinglistgenerator.screen.additemtopantrytopantry.PantryOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeItemRepository : ItemRepository() {
    val createdItems = mutableListOf<ItemDto>()
    var shouldFail = false

    override suspend fun createItem(item: ItemDto): Result<String> {
        if (shouldFail) {
            return Result.failure(Exception("Hiba történt"))
        }
        createdItems.add(item)
        return Result.success("fake-id-${createdItems.size}")
    }
}

class AddItemsPantryViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeItemRepository: FakeItemRepository
    private lateinit var viewModel: AddItemsPantryViewModel
    // A bevásárlólistáról levonások (Firebase nélkül)
    private val consumed = mutableListOf<Pair<ShoppingListOption, ItemDto>>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeItemRepository = FakeItemRepository()
        viewModel = AddItemsPantryViewModel(
            itemRepository = fakeItemRepository,
            currentUserId = { "user-1" },
            observePantries = { flowOf(listOf(personalPantry, sharedPantry)) },
            consumeFromShoppingList = { list, item ->
                consumed += list to item
                Result.success(1)
            }
        )
    }

    @Test
    fun init_loadsRealPantries_andSelectsFirst() {
        val state = viewModel.uiState.value
        assertEquals(listOf("p-sajat", "p-kozos"), state.availablePantries.map { it.id })
        assertEquals("p-sajat", state.selectedPantryId)
        assertEquals("Saját kamra", state.selectedPantryName)
        assertTrue(state.availablePantries.single { it.id == "p-kozos" }.isShared)
    }

    @Test
    fun updateCurrentPantry_showsNameInsteadOfId() {
        viewModel.updateCurrentPantry("p-kozos")
        assertEquals("p-kozos", viewModel.uiState.value.selectedPantryId)
        assertEquals("Közös", viewModel.uiState.value.selectedPantryName)
    }

    @Test
    fun createItem_withoutPantry_showsErrorAndDoesNotCallRepository() {
        val vm = AddItemsPantryViewModel(
            itemRepository = fakeItemRepository,
            currentUserId = { "user-1" },
            observePantries = { flowOf(emptyList()) }
        )
        vm.onNameChanged("Tej")
        vm.createItem()
        assertTrue(fakeItemRepository.createdItems.isEmpty())
        assertEquals("Válassz kamrát!", vm.uiState.value.errorMessage)
    }

    private companion object {
        val personalPantry = PantryDto(pantryId = "p-sajat", name = "Saját kamra", users = listOf("user-1"))
        val sharedPantry = PantryDto(pantryId = "p-kozos", name = "Közös", users = listOf("user-1", "user-2"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun createItem_success_createsItemWithCorrectPantryAndTriggersCallback() {
        val selectedPantry = PantryOption(id = "sajat", name = "Saját", isShared = false)
        viewModel.onPantrySelected(selectedPantry)
        viewModel.onNameChanged("Búzaliszt")
        viewModel.onQuantityChanged("2")
        viewModel.onUnitSelected("kg")

        var onSuccessCalled = false
        viewModel.createItem { onSuccessCalled = true }

        assertTrue("onSuccess callback should be called", onSuccessCalled)
        assertEquals("One item should be created in repository", 1, fakeItemRepository.createdItems.size)

        val createdItem = fakeItemRepository.createdItems.first()
        assertEquals("Item name should match", "Búzaliszt", createdItem.name)
        assertEquals("Pantry ID should be set to the selected pantry", "sajat", createdItem.pantry)
        assertEquals("Quantity should match", 2.0, createdItem.quantity, 0.001)
        assertEquals("Unit should match", "kg", createdItem.unit)
        assertFalse("isPurchased should be false", createdItem.isPurchased)
        assertTrue("isSuccess should be true in UI state", viewModel.uiState.value.isSuccess)
    }

    @Test
    fun createItem_personalPantry_consumesFromPersonalList() {
        viewModel.onNameChanged("Tojás")
        viewModel.onQuantityChanged("6")
        viewModel.onUnitSelected("db")
        viewModel.createItem()

        val (list, item) = consumed.single()
        assertEquals(ShoppingListOption.personal("user-1"), list)
        assertEquals("Tojás", item.name)
        assertEquals(6.0, item.quantity, 0.001)
        assertEquals("db", item.unit)
    }

    @Test
    fun createItem_sharedPantry_consumesFromPantryList() {
        viewModel.updateCurrentPantry("p-kozos")
        viewModel.onNameChanged("Tej")
        viewModel.createItem()

        assertEquals(ShoppingListOption.pantry("p-kozos", "Közös"), consumed.single().first)
    }

    @Test
    fun createItem_failure_doesNotTouchShoppingList() {
        fakeItemRepository.shouldFail = true
        viewModel.onNameChanged("Tej")
        viewModel.createItem()

        assertTrue(consumed.isEmpty())
    }

    @Test
    fun createItem_blankName_showsErrorMessageAndDoesNotCallRepository() {
        viewModel.onNameChanged("   ")

        var onSuccessCalled = false
        viewModel.createItem(onSuccess = { onSuccessCalled = true })

        assertFalse("onSuccess callback should NOT be called", onSuccessCalled)
        assertTrue("Repository should not contain any created item", fakeItemRepository.createdItems.isEmpty())

        val errorMessage = viewModel.uiState.value.errorMessage
        assertNotNull("Error message should not be null for blank name", errorMessage)
        assertEquals("Kérjük, add meg az alapanyag nevét!", errorMessage)
    }

    @Test
    fun onQuantityChanged_allowsDoubleWithDotAndComma_andParsesCorrectlyOnCreate() {
        // Test with dot decimal separator
        viewModel.onNameChanged("Tej")
        viewModel.onQuantityChanged("1.5")
        assertEquals("Quantity with dot should be accepted in UI state", "1.5", viewModel.uiState.value.quantity)

        viewModel.createItem()
        assertEquals("First created item quantity should be parsed as 1.5", 1.5, fakeItemRepository.createdItems.first().quantity, 0.001)

        // Test with comma decimal separator
        viewModel.onNameChanged("Cukor")
        viewModel.onQuantityChanged("2,75")
        assertEquals("Quantity with comma should be accepted in UI state", "2,75", viewModel.uiState.value.quantity)

        viewModel.createItem()
        assertEquals("Second created item quantity should be parsed as 2.75", 2.75, fakeItemRepository.createdItems[1].quantity, 0.001)
    }

    @Test
    fun onQuantityChanged_rejectsInvalidQuantityInput() {
        viewModel.onQuantityChanged("2.5")
        assertEquals("Initial valid quantity should be set", "2.5", viewModel.uiState.value.quantity)

        viewModel.onQuantityChanged("2.5abc")
        assertEquals("Invalid text input should be ignored and quantity unchanged", "2.5", viewModel.uiState.value.quantity)
    }
}