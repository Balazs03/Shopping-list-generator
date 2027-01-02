package com.example.shoppinglistgenerator.screen.pantryitems

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.shoppinglistgenerator.R
import com.example.shoppinglistgenerator.model.dto.ItemDto
import com.example.shoppinglistgenerator.screen.theme.ShoppingListGeneratorTheme
import kotlinx.coroutines.launch
import java.text.DecimalFormat

@Composable
fun PantryItemsScreen(
    pantryId: String,
    onBackClick: () -> Unit,
    onAddItemClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PantryItemsViewModel = viewModel(key = pantryId) { PantryItemsViewModel(pantryId) }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val deleteFailedMessage = stringResource(R.string.pantry_items_delete_failed)
    val editFailedMessage = stringResource(R.string.pantry_items_edit_failed)

    LaunchedEffect(uiState.deleteFailed) {
        if (uiState.deleteFailed) {
            snackbarHostState.showSnackbar(deleteFailedMessage)
            viewModel.onDeleteErrorShown()
        }
    }

    LaunchedEffect(uiState.editFailed) {
        if (uiState.editFailed) {
            snackbarHostState.showSnackbar(editFailedMessage)
            viewModel.onEditErrorShown()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        PantryItemsContent(
            uiState = uiState,
            onBackClick = onBackClick,
            onEditItemClick = viewModel::onEditRequest,
            onDeleteItemRequest = viewModel::onDeleteRequest,
            onAddItemClick = onAddItemClick
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    uiState.itemPendingDelete?.let { item ->
        DeleteItemDialog(
            itemName = item.name,
            onConfirm = viewModel::onDeleteConfirm,
            onDismiss = viewModel::onDeleteDismiss
        )
    }

    uiState.itemBeingEdited?.let { item ->
        EditItemDialog(
            item = item,
            onSave = viewModel::onEditSave,
            onDismiss = viewModel::onEditDismiss
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantryItemsContent(
    uiState: PantryItemsUiState,
    onBackClick: () -> Unit,
    onEditItemClick: (ItemDto) -> Unit,
    onDeleteItemRequest: (ItemDto) -> Unit,
    onAddItemClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    // Betöltés közben / hiba esetén általános cím
                    text = uiState.pantryName.ifBlank { stringResource(R.string.pantry_items_default_title) },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            navigationIcon = {
                IconButton(onClick = onBackClick) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            when {
                uiState.isLoading -> CenteredBox { CircularProgressIndicator() }
                uiState.loadFailed -> CenteredBox {
                    MutedText(stringResource(R.string.pantry_items_load_failed))
                }
                else -> {
                    ItemsHeader(
                        itemCount = uiState.items.size,
                        memberCount = uiState.memberCount
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (uiState.items.isEmpty()) {
                        CenteredBox(modifier = Modifier.weight(1f)) {
                            MutedText(stringResource(R.string.pantry_items_empty))
                        }
                    } else {
                        ItemsCard(
                            items = uiState.items,
                            onEditItemClick = onEditItemClick,
                            onDeleteItemRequest = onDeleteItemRequest,
                            // fill = false: kevés tételnél a kártya ne nyúljon le a gombig
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onAddItemClick,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.pantry_items_add_button),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ItemsHeader(
    itemCount: Int,
    memberCount: Int,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.pantry_items_heading),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = stringResource(R.string.pantry_items_count, itemCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.pantry_items_subtitle, memberCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ItemsCard(
    items: List<ItemDto>,
    onEditItemClick: (ItemDto) -> Unit,
    onDeleteItemRequest: (ItemDto) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        LazyColumn {
            itemsIndexed(items, key = { _, item -> item.itemId }) { index, item ->
                SwipeToDeleteRow(onDelete = { onDeleteItemRequest(item) }) {
                    ItemRow(
                        item = item,
                        onClick = { onEditItemClick(item) }
                    )
                }
                if (index < items.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun SwipeToDeleteRow(
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val state = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()

    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = {
            // A sor visszaugrik, a tényleges törlés a megerősítő dialógus után történik
            onDelete()
            scope.launch { state.reset() }
        },
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                if (state.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.pantry_items_delete),
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    ) {
        content()
    }
}

@Composable
private fun ItemRow(
    item: ItemDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = quantityFormat.format(item.quantity),
            style = MaterialTheme.typography.bodyLarge,
            // Elfogyott alapanyag kiemelése
            color = if (item.quantity <= 0.0) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
        Text(
            text = item.unit,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            // Legalább ennyi, de a hosszabb egység (csipet, csomag) is egy sorban férjen el
            modifier = Modifier
                .widthIn(min = 36.dp)
                .padding(start = 8.dp)
        )
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.pantry_items_edit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DeleteItemDialog(
    itemName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pantry_items_delete_title)) },
        text = { Text(stringResource(R.string.pantry_items_delete_message, itemName)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.pantry_items_delete),
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditItemDialog(
    item: ItemDto,
    onSave: (name: String, quantity: Double, unit: String) -> Unit,
    onDismiss: () -> Unit
) {
    // Az item az azonosítója szerint kulcsolja az állapotot, így egy másik tétel friss értékekkel nyílik
    var name by remember(item.itemId) { mutableStateOf(item.name) }
    var quantityText by remember(item.itemId) { mutableStateOf(quantityFormat.format(item.quantity)) }
    var unit by remember(item.itemId) { mutableStateOf(item.unit.ifBlank { "db" }) }

    val quantity = quantityText.replace(',', '.').toDoubleOrNull()
    // A kamrában a 0 is érvényes: azt jelenti, hogy elfogyott
    val valid = name.isNotBlank() && quantity != null && quantity >= 0.0
    val unitOptions = (UNIT_OPTIONS + unit).distinct()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pantry_items_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.pantry_items_edit_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { new ->
                        if (new.isEmpty() || new.matches(Regex("^\\d*([.,]\\d*)?$"))) quantityText = new
                    },
                    label = { Text(stringResource(R.string.pantry_items_edit_quantity)) },
                    singleLine = true,
                    isError = quantity == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(R.string.pantry_items_edit_unit),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    unitOptions.forEach { option ->
                        FilterChip(
                            selected = option == unit,
                            onClick = { unit = option },
                            label = { Text(option) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { quantity?.let { onSave(name, it, unit) } },
                enabled = valid
            ) {
                Text(stringResource(R.string.pantry_items_edit_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

// Ugyanazok a mértékegységek, mint az új tétel felvételénél
private val UNIT_OPTIONS = listOf("l", "dl", "ml", "g", "kg", "db", "csomag", "üveg", "doboz")

@Composable
private fun CenteredBox(
    modifier: Modifier = Modifier.fillMaxSize(),
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun MutedText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private val quantityFormat = DecimalFormat("#.##")

@Preview(showBackground = true, heightDp = 800)
@Composable
private fun PantryItemsContentPreview() {
    ShoppingListGeneratorTheme {
        Surface {
            PantryItemsContent(
                uiState = PantryItemsUiState(
                    pantryName = "Otthoni kamra",
                    memberCount = 3,
                    items = previewPantryItems,
                    isLoading = false
                ),
                onBackClick = {},
                onEditItemClick = {},
                onDeleteItemRequest = {},
                onAddItemClick = {}
            )
        }
    }
}

private val previewPantryItems = listOf(
    ItemDto(itemId = "1", name = "Spagetti", quantity = 250.0, unit = "g"),
    ItemDto(itemId = "2", name = "Darabolt paradicsom", quantity = 400.0, unit = "g"),
    ItemDto(itemId = "3", name = "Fokhagyma", quantity = 6.0, unit = "db"),
    ItemDto(itemId = "4", name = "Olívaolaj", quantity = 250.0, unit = "ml"),
    ItemDto(itemId = "5", name = "Bazsalikom", quantity = 0.0, unit = "g"),
    ItemDto(itemId = "6", name = "Parmezán", quantity = 20.0, unit = "g"),
    ItemDto(itemId = "7", name = "Rizs", quantity = 1000.0, unit = "g"),
    ItemDto(itemId = "8", name = "Tojás", quantity = 6.0, unit = "db")
)
