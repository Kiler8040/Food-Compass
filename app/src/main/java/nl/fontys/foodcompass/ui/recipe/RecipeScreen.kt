@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package nl.fontys.foodcompass.ui.recipe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import nl.fontys.foodcompass.data.source.instagramRecipeUrl
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.ui.components.SectionTitle
import nl.fontys.foodcompass.ui.components.euro

@Composable
fun RecipeScreen(viewModel: RecipeViewModel, onBack: () -> Unit, sharedUrl: String? = null, onSharedConsumed: () -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(sharedUrl, state.isExtracting) {
        if (sharedUrl != null && !state.isExtracting && viewModel.importSharedInstagram(sharedUrl)) {
            onSharedConsumed()
        }
    }

    LaunchedEffect(state.addedCount) {
        if (state.addedCount != null) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shop for a recipe") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = {
            if (!state.rows.isNullOrEmpty()) {
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                    Button(
                        onClick = viewModel::addSelectedToList,
                        enabled = state.selectedCount > 0 && !state.hasPendingChoices,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    ) { Text("Add ${state.selectedCount} products to my list") }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "Paste a recipe, ingredient list, or Instagram reel/post link. You can also share an Instagram link directly to Food Compass. Confirm uncertain matches before adding products.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecipeExamples.forEach { example ->
                        AssistChip(onClick = { viewModel.useExample(example) }, enabled = !state.isExtracting, label = { Text(example.name) })
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = state.recipeName,
                    onValueChange = viewModel::setName,
                    label = { Text("Recipe name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    value = state.text,
                    onValueChange = viewModel::setText,
                    enabled = !state.isExtracting,
                    label = { Text("Recipe or Instagram link") },
                    placeholder = { Text("200 g spaghetti\n2 eggs\n100 g parmesan …") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                )
            }
            item {
                Button(
                    onClick = viewModel::extract,
                    enabled = state.text.isNotBlank() && !state.isExtracting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.isExtracting) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (instagramRecipeUrl(state.text) != null) "Import Instagram recipe" else "Find ingredients")
                }
            }

            state.error?.let { error ->
                item {
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
            }

            state.notice?.let { notice ->
                item {
                    Text(notice, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }

            state.rows?.let { rows ->
                item {
                    SectionTitle(
                        "Found ${rows.size} ingredients",
                        subtitle = if (rows.isEmpty()) "Try writing one ingredient per line." else
                            "Check the matches. Orange rows need your choice.",
                    )
                }
                itemsIndexed(rows) { index, row ->
                    IngredientCard(
                        row = row,
                        onToggle = { viewModel.toggle(index) },
                        onChoose = { viewModel.choose(index, it) },
                        onSkip = { viewModel.skipChoice(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IngredientCard(
    row: IngredientRow,
    onToggle: () -> Unit,
    onChoose: (nl.fontys.foodcompass.data.model.Product) -> Unit,
    onSkip: () -> Unit,
) {
    val container = when (row.kind) {
        IngredientRow.Kind.MATCHED -> MaterialTheme.colorScheme.surfaceContainerLow
        IngredientRow.Kind.NEEDS_CHOICE -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
        IngredientRow.Kind.NOT_FOUND -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    Card(colors = CardDefaults.cardColors(containerColor = container)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        listOfNotNull(row.ingredient.quantityLabel, row.ingredient.name).joinToString(" "),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = when (row.kind) {
                        IngredientRow.Kind.MATCHED, IngredientRow.Kind.NEEDS_CHOICE -> row.selected?.let {
                            listOfNotNull("→ ${it.name}", it.unit.takeIf { unit -> unit.isNotBlank() }, euro(it.price)).joinToString(" · ")
                        } ?: if (row.skipped) "Skipped" else "Which product do you mean?"
                        IngredientRow.Kind.NOT_FOUND -> "Not sold in this store"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    row.kind == IngredientRow.Kind.NOT_FOUND ->
                        Icon(Icons.Default.Warning, contentDescription = "Not found", tint = MaterialTheme.colorScheme.outline)
                    row.selected != null -> Checkbox(checked = row.included, onCheckedChange = { onToggle() })
                }
            }
            if (row.kind == IngredientRow.Kind.NEEDS_CHOICE) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.candidates.forEach { product ->
                        FilterChip(
                            selected = row.selected?.id == product.id,
                            onClick = { onChoose(product) },
                            label = { Text(product.name + (row.candidateScores[product.id]?.let { " · %.2f".format(java.util.Locale.ROOT, it) } ?: "")) },
                        )
                    }
                }
                TextButton(onClick = onSkip) { Text(if (row.skipped) "Skipped" else "Skip ingredient") }
            }
        }
    }
}
