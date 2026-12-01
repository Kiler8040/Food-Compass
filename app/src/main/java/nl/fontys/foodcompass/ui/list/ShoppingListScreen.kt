@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.list

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.ui.components.DealBadge
import nl.fontys.foodcompass.ui.components.EmptyState
import nl.fontys.foodcompass.ui.components.QuantityStepper
import nl.fontys.foodcompass.ui.components.SectionTitle
import nl.fontys.foodcompass.ui.components.ZoneLabel
import nl.fontys.foodcompass.ui.components.categoryEmoji
import nl.fontys.foodcompass.ui.components.euro
import nl.fontys.foodcompass.ui.components.formatMinutes
import nl.fontys.foodcompass.ui.components.metres
import nl.fontys.foodcompass.ui.components.productEmoji
import nl.fontys.foodcompass.ui.navigation.live.NavIcons
import nl.fontys.foodcompass.ui.theme.DealOrange
import nl.fontys.foodcompass.ui.theme.DealOrangeContainer
import nl.fontys.foodcompass.ui.theme.FcGreen
import java.time.LocalTime

enum class HomeTab(val label: String) { HOME("Home"), DEALS("Deals"), RECIPE("Recipe"), LIST("My list") }

private val HeaderGreen = Color(0xFF0F3F14)
private val HeaderText = Color(0xFFE8F5E9)
private val TileGreen = Color(0xFFE8F5E9)

/**
 * Home of the app with a bottom menu (Home · Deals · Recipe · My list), laid out like a
 * supermarket app: store header with search, the next trip, quick tiles, near-expiry deals,
 * categories and the shopping list. The Food Compass parts (shortest route, deals that reduce
 * food waste) stay in front.
 */
@Composable
fun ShoppingListScreen(
    viewModel: ShoppingListViewModel,
    /** Recipe screen shown in the Recipe tab; call onDone(true) after products were added. */
    recipeTab: @Composable (onDone: (added: Boolean) -> Unit) -> Unit,
    onSearch: (query: String?) -> Unit,
    onStartRoute: () -> Unit,
    onStoreMap: () -> Unit,
    onBeaconCheck: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // System back on another tab goes to Home first, like other shopping apps.
    BackHandler(enabled = tab != HomeTab.HOME) { tab = HomeTab.HOME }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Column {
                if (tab == HomeTab.LIST && state.rows.isNotEmpty()) RouteBar(state, onStartRoute)
                BottomMenu(tab, listCount = state.rows.size, dealCount = state.allDeals.size) { tab = it }
            }
        },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
        when (tab) {
            HomeTab.HOME -> HomeTabContent(
                state = state,
                viewModel = viewModel,
                modifier = content,
                onSearch = onSearch,
                onStartRoute = onStartRoute,
                onStoreMap = onStoreMap,
                onTab = { tab = it },
                onClear = { confirmClear = true },
                onBeaconCheck = onBeaconCheck,
            )
            HomeTab.DEALS -> DealsTabContent(state, viewModel, content)
            HomeTab.RECIPE -> Box(content) { recipeTab { added -> tab = if (added) HomeTab.LIST else HomeTab.HOME } }
            HomeTab.LIST -> ListTabContent(
                state = state,
                viewModel = viewModel,
                modifier = content,
                onSearch = { onSearch(null) },
                onRecipe = { tab = HomeTab.RECIPE },
                onClear = { confirmClear = true },
            )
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

// --- Bottom menu ---------------------------------------------------------------------------------

@Composable
private fun BottomMenu(selected: HomeTab, listCount: Int, dealCount: Int, onSelect: (HomeTab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        HomeTab.entries.forEach { tab ->
            val icon: ImageVector = when (tab) {
                HomeTab.HOME -> Icons.Default.Home
                HomeTab.DEALS -> NavIcons.LocalOffer
                HomeTab.RECIPE -> NavIcons.Restaurant
                HomeTab.LIST -> Icons.Default.ShoppingCart
            }
            val count = when (tab) {
                HomeTab.LIST -> listCount
                HomeTab.DEALS -> dealCount
                else -> 0
            }
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = {
                    BadgedBox(badge = {
                        if (count > 0) {
                            Badge(containerColor = if (tab == HomeTab.DEALS) DealOrange else FcGreen, contentColor = Color.White) {
                                Text("$count")
                            }
                        }
                    }) { Icon(icon, contentDescription = null) }
                },
                label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = TileGreen, selectedIconColor = FcGreen, selectedTextColor = FcGreen),
            )
        }
    }
}

// --- Home tab ------------------------------------------------------------------------------------

@Composable
private fun HomeTabContent(
    state: ShoppingListUiState,
    viewModel: ShoppingListViewModel,
    modifier: Modifier,
    onSearch: (String?) -> Unit,
    onStartRoute: () -> Unit,
    onStoreMap: () -> Unit,
    onTab: (HomeTab) -> Unit,
    onClear: () -> Unit,
    onBeaconCheck: () -> Unit,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item { HomeHeader(state, onSearch = { onSearch(null) }, onClear = onClear, onBeaconCheck = onBeaconCheck) }
        item { TripCard(state, onStartRoute, onAdd = { onSearch(null) }, onRecipe = { onTab(HomeTab.RECIPE) }) }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickTile("🔎", "Add product", Modifier.weight(1f)) { onSearch(null) }
                QuickTile("🍳", "From recipe", Modifier.weight(1f)) { onTab(HomeTab.RECIPE) }
                QuickTile("🏷️", "All deals", Modifier.weight(1f)) { onTab(HomeTab.DEALS) }
                QuickTile("🗺️", "Store map", Modifier.weight(1f), onStoreMap)
            }
        }

        if (state.allDeals.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Save food, save money",
                    subtitle = "Expires soon, so it's cheaper today" + if (state.dealsAreSamples) " · sample offers" else "",
                    action = "See all",
                ) { onTab(HomeTab.DEALS) }
            }
            item {
                val deals = state.deals.ifEmpty { state.allDeals }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(deals.take(8), key = { it.batch.id }) { deal ->
                        DealTile(deal, inList = deal.product.id in state.inList, modifier = Modifier.width(150.dp)) {
                            viewModel.add(deal.product.id)
                        }
                    }
                }
            }
        }

        if (state.categories.isNotEmpty()) {
            item { SectionHeader("Shop by category") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.categories, key = { it }) { category ->
                        Surface(
                            onClick = { onSearch(category) },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            modifier = Modifier.border(1.dp, Color(0xFFC8E6C9), RoundedCornerShape(50)),
                        ) {
                            Text(
                                "${categoryEmoji(category)}  $category",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }

        if (state.rows.isNotEmpty()) {
            item { SectionHeader("Your list", subtitle = "${state.rows.size} products · ${euro(state.totalPrice)}", action = "See all") { onTab(HomeTab.LIST) } }
            item {
                Card(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    state.rows.take(3).forEachIndexed { i, row ->
                        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
                        CompactRow(row)
                    }
                    if (state.rows.size > 3) {
                        TextButton(onClick = { onTab(HomeTab.LIST) }, modifier = Modifier.padding(start = 4.dp)) {
                            Text("+ ${state.rows.size - 3} more")
                        }
                    }
                }
            }
        }

        if (state.suggestions.isNotEmpty()) {
            item { SectionHeader("Goes well with your list") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.suggestions, key = { it.id }) { product ->
                        SuggestionChip(onClick = { viewModel.add(product.id) }, label = { Text("+ ${product.name}") })
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(state: ShoppingListUiState, onSearch: () -> Unit, onClear: () -> Unit, onBeaconCheck: () -> Unit) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(HeaderGreen, RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
            .statusBarsPadding()
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Place, contentDescription = null, tint = HeaderText, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                "${state.storeName} · Food Compass",
                color = HeaderText,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More", tint = HeaderText) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Clear list") },
                        enabled = state.rows.isNotEmpty(),
                        onClick = { menuOpen = false; onClear() },
                    )
                    DropdownMenuItem(
                        text = { Text("Beacon check") },
                        enabled = false, // Calibration screen is not present on this branch.
                        onClick = { menuOpen = false; onBeaconCheck() },
                    )
                }
            }
        }
        Text(greeting, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(
            "Your shortest way through the store",
            color = HeaderText.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        Surface(
            onClick = onSearch,
            shape = RoundedCornerShape(14.dp),
            color = Color.White,
            modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF5F6368))
                Spacer(Modifier.width(10.dp))
                Text("Search products", color = Color(0xFF5F6368), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun TripCard(state: ShoppingListUiState, onStartRoute: () -> Unit, onAdd: () -> Unit, onRecipe: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFC8E6C9)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (state.rows.isEmpty()) {
                Text("Plan your trip", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Add products or a recipe. Food Compass plans the shortest walk past every shelf.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onAdd, modifier = Modifier.weight(1f)) { Text("Add product") }
                    OutlinedButton(onClick = onRecipe, modifier = Modifier.weight(1f)) { Text("From recipe") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your next trip", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(
                        "${state.rows.size} products · ${euro(state.totalPrice)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = FcGreen,
                    )
                }
                Text(
                    when {
                        !state.navigationAvailable -> "Navigation unavailable: store paths missing or incomplete"
                        state.routeMetres != null -> listOfNotNull(
                            state.estimatedSeconds?.let(::formatMinutes),
                            "${metres(state.routeMetres)} walk",
                            if (state.paceLearned) "your pace" else "optimized order",
                        ).joinToString(" · ")
                        else -> "Calculating the shortest route…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                Button(onClick = onStartRoute, enabled = state.navigationAvailable, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start route", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

@Composable
private fun QuickTile(emoji: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = TileGreen,
        modifier = modifier,
    ) {
        Column(Modifier.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(emoji, fontSize = 24.sp)
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFF0A3D12), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

/** Deal card like a supermarket offer: picture, discount sticker, old and new price, add button. */
@Composable
private fun DealTile(deal: Deal, inList: Boolean, modifier: Modifier = Modifier, onAdd: () -> Unit) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = androidx.compose.foundation.BorderStroke(1.dp, DealOrangeContainer),
    ) {
        Box(Modifier.fillMaxWidth().height(84.dp).background(Color(0xFFFFF3E0)), contentAlignment = Alignment.Center) {
            Text(productEmoji(deal.product.name, deal.product.category), fontSize = 40.sp)
            Surface(
                color = DealOrange,
                contentColor = Color.White,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            ) {
                Text(
                    "-${deal.discountPercent}%",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(deal.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                deal.product.unit.ifBlank { deal.product.category },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                euro(deal.product.price),
                style = MaterialTheme.typography.bodySmall,
                textDecoration = TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(euro(deal.discountedPrice), color = DealOrange, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Surface(
                    onClick = onAdd,
                    enabled = !inList,
                    shape = CircleShape,
                    color = if (inList) TileGreen else FcGreen,
                    contentColor = if (inList) FcGreen else Color.White,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (inList) Icon(Icons.Default.Check, contentDescription = "${deal.product.name} is on your list", modifier = Modifier.size(18.dp))
                        else Text("+", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(deal.expiryLabel, style = MaterialTheme.typography.labelSmall, color = DealOrange)
        }
    }
}

@Composable
private fun ProductPicture(name: String, category: String, size: Int = 40) {
    Box(
        Modifier.size(size.dp).background(TileGreen, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(productEmoji(name, category), fontSize = (size / 2).sp) }
}

@Composable
private fun CompactRow(row: ListRow) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ProductPicture(row.product.name, row.product.category, size = 36)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            ZoneLabel(row.zone, row.shelfName)
        }
        Text("${row.item.quantity} ×", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// --- Deals tab -----------------------------------------------------------------------------------

@Composable
private fun DealsTabContent(state: ShoppingListUiState, viewModel: ShoppingListViewModel, modifier: Modifier) {
    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("Deals", fontWeight = FontWeight.Bold)
                    Text(
                        "Near-expiry products · less food waste (SDG 12.3)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
        if (state.allDeals.isEmpty()) {
            EmptyState(title = "No deals right now", message = "Discounted products that expire soon show up here.")
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 150.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.dealsAreSamples) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Surface(color = DealOrangeContainer, contentColor = Color(0xFF4E1A00), shape = RoundedCornerShape(12.dp)) {
                        Text(
                            "Sample offers: the store server does not send expiry dates and discounts yet. " +
                                "Real offers replace these as soon as it does.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
            items(state.allDeals, key = { it.batch.id }) { deal ->
                DealTile(deal, inList = deal.product.id in state.inList) { viewModel.add(deal.product.id) }
            }
        }
    }
}

// --- My list tab ---------------------------------------------------------------------------------

@Composable
private fun ListTabContent(
    state: ShoppingListUiState,
    viewModel: ShoppingListViewModel,
    modifier: Modifier,
    onSearch: () -> Unit,
    onRecipe: () -> Unit,
    onClear: () -> Unit,
) {
    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("My list", fontWeight = FontWeight.Bold)
                    if (state.rows.isNotEmpty()) {
                        Text(
                            "${state.rows.size} products · ${euro(state.totalPrice)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            actions = {
                IconButton(onClick = onSearch) { Icon(Icons.Default.Search, contentDescription = "Search products") }
                if (state.rows.isNotEmpty()) IconButton(onClick = onClear) { Icon(Icons.Default.Delete, contentDescription = "Clear list") }
            },
        )
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            if (state.rows.isEmpty()) {
                item {
                    EmptyState(
                        title = "Your list is empty",
                        message = "Add products or paste a recipe. Food Compass then plans the shortest walk " +
                            "through the store and shows discounted products that expire soon.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = onSearch) { Text("Add product") }
                            OutlinedButton(onClick = onRecipe) { Text("From recipe") }
                        }
                    }
                }
            } else {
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
                            SuggestionChip(onClick = { viewModel.add(product.id) }, label = { Text("+ ${product.name}") })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListRowCard(row: ListRow, onIncrease: () -> Unit, onDecrease: () -> Unit, onRemove: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductPicture(row.product.name, row.product.category)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.product.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(row.product.unit.takeIf { it.isNotBlank() }, euro(row.product.price)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ZoneLabel(row.zone, row.shelfName, Modifier.padding(top = 2.dp))
                row.item.recipeAmountLabel?.let {
                    Text("Recipe amount: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                row.item.note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                row.deal?.let { DealBadge(it, Modifier.padding(top = 4.dp)) }
            }
            QuantityStepper(row.item.quantity, onDecrease = onDecrease, onIncrease = onIncrease)
            IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, contentDescription = "Remove ${row.product.name}") }
        }
    }
}

@Composable
private fun RouteBar(state: ShoppingListUiState, onStartRoute: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(state.estimatedSeconds?.let(::formatMinutes) ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
