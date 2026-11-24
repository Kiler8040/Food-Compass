@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.ui.components.DealBadge
import nl.fontys.foodcompass.ui.components.DealPrice
import nl.fontys.foodcompass.ui.components.EmptyState
import nl.fontys.foodcompass.ui.components.QuantityStepper
import nl.fontys.foodcompass.ui.components.SectionTitle
import nl.fontys.foodcompass.ui.components.ZoneLabel
import nl.fontys.foodcompass.ui.components.euro
import nl.fontys.foodcompass.ui.components.formatMinutes
import nl.fontys.foodcompass.ui.components.metres

@Composable
fun ShoppingListScreen(
    viewModel: ShoppingListViewModel,
    onSearch: () -> Unit,
    onRecipe: () -> Unit,
    onStartRoute: () -> Unit,
    onBeaconCheck: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Food Compass", fontWeight = FontWeight.Bold)
                        Text(
                            state.storeName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Default.Search, contentDescription = "Search products") }
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Clear list") },
                            enabled = state.rows.isNotEmpty(),
                            onClick = { menuOpen = false; confirmClear = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Beacon check") },
                            enabled = false, // Calibration screen is not present on this branch.
                            onClick = { menuOpen = false; onBeaconCheck() },
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (state.rows.isNotEmpty()) RouteBar(state, onStartRoute)
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(onClick = onSearch, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add product")
                    }
                    FilledTonalButton(onClick = onRecipe, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("From recipe")
                    }
                }
            }

            if (state.rows.isEmpty()) {
                item {
                    EmptyState(
                        title = "Your list is empty",
                        message = "Add products or paste a recipe. Food Compass then plans the shortest walk " +
                            "through the store and shows discounted products that expire soon.",
                    ) {
                        OutlinedButton(onClick = onRecipe) { Text("Try a recipe") }
                    }
                }
            } else {
                item { SectionTitle("Shopping list", subtitle = "${state.rows.size} products · ${euro(state.totalPrice)}") }
                items(state.rows, key = { it.product.id }) { row ->
                    ListRowCard(
                        row = row,
                        onIncrease = { viewModel.increase(row) },
                        onDecrease = { viewModel.decrease(row) },
                        onRemove = { viewModel.remove(row.product.id) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            if (state.suggestions.isNotEmpty()) {
                item {
                    SectionTitle("Goes well with your list")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.suggestions, key = { it.id }) { product ->
                            SuggestionChip(
                                onClick = { viewModel.add(product.id) },
                                label = { Text("+ ${product.name}") },
                            )
                        }
                    }
                }
            }

            if (state.deals.isNotEmpty()) {
                item {
                    SectionTitle(
                        "Save food, save money",
                        subtitle = "Discounted products that expire soon (SDG 12.3 – less food waste)",
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.deals, key = { it.batch.id }) { deal -> DealCard(deal) { viewModel.add(deal.product.id) } }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the whole list?") },
            confirmButton = {
                TextButton(onClick = { viewModel.clear(); confirmClear = false }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ListRowCard(row: ListRow, onIncrease: () -> Unit, onDecrease: () -> Unit, onRemove: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(row.product.unit.takeIf { it.isNotBlank() }, euro(row.product.price)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ZoneLabel(row.zone, row.shelfName, Modifier.padding(top = 2.dp))
                row.item.recipeAmountLabel?.let {
                    Text(
                        "Recipe amount: $it",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                row.item.note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                row.deal?.let { DealBadge(it, Modifier.padding(top = 4.dp)) }
            }
            QuantityStepper(row.item.quantity, onDecrease = onDecrease, onIncrease = onIncrease)
            IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, contentDescription = "Remove ${row.product.name}") }
        }
    }
}

@Composable
private fun DealCard(deal: Deal, onAdd: () -> Unit) {
    Card(
        modifier = Modifier.widthIn(min = 170.dp, max = 190.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DealBadge(deal)
            Text(deal.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            DealPrice(deal)
            TextButton(onClick = onAdd, contentPadding = PaddingValues(0.dp)) { Text("+ Add to list") }
        }
    }
}

@Composable
private fun RouteBar(state: ShoppingListUiState, onStartRoute: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.estimatedSeconds?.let(::formatMinutes) ?: "",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (!state.navigationAvailable) "Navigation unavailable: store paths missing or incomplete"
                    else state.routeMetres?.let {
                        "${metres(it)} walk + picking" + if (state.paceLearned) " · your pace" else " · optimized route"
                    } ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onStartRoute, enabled = state.navigationAvailable) {
                Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Start route")
            }
        }
    }
}
