@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.ui.components.DealBadge
import nl.fontys.foodcompass.ui.components.DealPrice
import nl.fontys.foodcompass.ui.components.EmptyState
import nl.fontys.foodcompass.ui.components.ZoneLabel
import nl.fontys.foodcompass.ui.components.euro

@Composable
fun SearchScreen(viewModel: SearchViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add products") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
                placeholder = { Text("Search, e.g. milk, pasta, chicken") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setQuery("") }) { Icon(Icons.Default.Clear, contentDescription = "Clear") }
                    }
                },
                singleLine = true,
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.zones, key = { it.id }) { zone ->
                    FilterChip(
                        selected = state.zoneFilter == zone.id,
                        onClick = { viewModel.setZoneFilter(zone.id) },
                        label = { Text(zone.name) },
                    )
                }
            }
            if (state.results.isEmpty()) {
                EmptyState(
                    title = "Nothing found",
                    message = "This product is not sold in this store. Try another word.",
                )
            }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(state.results, key = { it.product.id }) { row ->
                    SearchResultRow(
                        row = row,
                        onAdd = { viewModel.add(row.product.id) },
                        onRemove = { viewModel.remove(row.product.id) },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(row: SearchRow, onAdd: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (row.deal != null) {
                DealPrice(row.deal)
            } else {
                Text(
                    listOfNotNull(row.product.unit.takeIf { it.isNotBlank() }, euro(row.product.price)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            row.recipeAmount?.let {
                Text("Recipe amount: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            ZoneLabel(row.zone, row.shelfName)
            if (row.product.soldOut) {
                Text("Sold out", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
            if (row.deal != null) {
                Spacer(Modifier.height(2.dp))
                DealBadge(row.deal)
            }
        }
        if (row.quantityInList > 0) {
            FilledIconButton(onClick = onRemove) {
                Icon(Icons.Default.Check, contentDescription = "In your list – tap to remove")
            }
        } else {
            OutlinedIconButton(onClick = onAdd, colors = IconButtonDefaults.outlinedIconButtonColors()) {
                Icon(Icons.Default.Add, contentDescription = "Add ${row.product.name}")
            }
        }
    }
}
