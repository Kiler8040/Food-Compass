@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.navigation

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.domain.deals.Alternative
import nl.fontys.foodcompass.domain.deals.Deal
import nl.fontys.foodcompass.domain.navigation.RouteComparison
import nl.fontys.foodcompass.domain.navigation.RouteStop
import nl.fontys.foodcompass.domain.navigation.StopItem
import nl.fontys.foodcompass.positioning.BleBeaconScanner
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.ui.components.DealBadge
import nl.fontys.foodcompass.ui.components.DealPrice
import nl.fontys.foodcompass.ui.components.EmptyState
import nl.fontys.foodcompass.ui.components.SectionTitle
import nl.fontys.foodcompass.ui.components.StoreMap
import nl.fontys.foodcompass.ui.components.ProofBadge
import nl.fontys.foodcompass.ui.components.ZoneProofPanel
import nl.fontys.foodcompass.ui.components.ZoneLabel
import nl.fontys.foodcompass.ui.components.euro
import nl.fontys.foodcompass.ui.components.formatMinutes
import nl.fontys.foodcompass.ui.components.metres
import nl.fontys.foodcompass.ui.navigation.live.LiveNavigationScreen
import nl.fontys.foodcompass.ui.navigation.live.NavIcons
import nl.fontys.foodcompass.ui.navigation.live.RouteBlue
import nl.fontys.foodcompass.ui.theme.DealOrange
import nl.fontys.foodcompass.ui.theme.PositionBlue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.saveable.rememberSaveable

@Composable
fun NavigationScreen(viewModel: NavigationViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Scan only while this screen is in the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onScreenVisible()
                Lifecycle.Event.ON_PAUSE -> viewModel.onScreenHidden()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onScreenHidden()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refreshPositioning() }

    var live by rememberSaveable { mutableStateOf(false) }
    if (live && state.totalItems > 0 && !state.shoppingCompleted) {
        LiveNavigationScreen(state = state, viewModel = viewModel, onExit = { live = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Your route", fontWeight = FontWeight.Bold)
                        Text(
                            "${state.handledCount} of ${state.totalItems} handled · ${state.store.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Simulate beacons (demo)") },
                            trailingIcon = { Switch(checked = state.simulate, onCheckedChange = null) },
                            onClick = { viewModel.setSimulation(!state.simulate); menuOpen = false },
                        )
                    }
                },
            )
        },
    ) { padding ->
        val plan = state.plan
        if (state.totalItems == 0) {
            EmptyState(
                title = "Nothing to collect",
                message = "Add products to your list first.",
                modifier = Modifier.padding(padding),
            ) { Button(onClick = onBack) { Text("Back to list") } }
            return@Scaffold
        }

        if (state.shoppingCompleted) {
            ShoppingCompletedContent(
                state = state,
                modifier = Modifier.padding(padding),
                onRestore = viewModel::restore,
                onFinish = { viewModel.finishShopping(); onBack() },
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                LinearProgressIndicator(
                    progress = { if (state.totalItems == 0) 0f else state.handledCount / state.totalItems.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
            item {
                PositioningBanner(
                    state = state,
                    onAllow = { permissionLauncher.launch(BleBeaconScanner.requiredPermissions()) },
                    onBluetoothSettings = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    onSimulate = { viewModel.setSimulation(true) },
                )
            }
            if (plan != null && (!state.allHandled || state.checkoutLegReady)) {
                item { StartLiveButton { live = true } }
            }
            item {
                ElevatedCard {
                    StoreMap(
                        store = state.store,
                        stops = if (state.allHandled && !state.checkoutLegReady) emptyList()
                            else plan?.stops.orEmpty(),
                        position = state.position,
                        positionConfident = state.positionConfident,
                        highlightedZoneId = state.positioningZone?.id ?: state.position?.zoneId,
                        deals = plan?.dealsOnRoute.orEmpty(),
                        modifier = Modifier.padding(8.dp),
                        onZoneTap = viewModel::pickZone,
                    )
                    MapLegend()
                }
            }

            if (plan == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                return@LazyColumn
            }

            val next = state.nextStop
            if (state.allHandled) {
                item {
                    if (next?.isCheckout == true) {
                        CheckoutStopCard(next, state, onArrived = viewModel::confirmCheckout)
                    } else {
                        Text(
                            if (state.checkoutLegReady) "No walkable route to checkout is available."
                            else "Calculating your route to checkout…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (next != null) {
                item {
                    NextStopCard(
                        stop = next,
                        stopCount = plan.stops.count { !it.isCheckout },
                        alternatives = plan.alternatives,
                        onPicked = viewModel::pick,
                        onSkip = viewModel::skip,
                        onSubstitute = viewModel::substitute,
                    )
                }
            }

            if (!state.allHandled || state.checkoutLegReady) {
                item { ComparisonCard(plan.comparison, plan.estimatedSeconds, plan.totalMetres) }
            }

            if (plan.alternatives.isNotEmpty()) {
                item { SectionTitle("Cheaper and saves food", subtitle = "Discounted alternatives that expire soon") }
                items(plan.alternatives, key = { "alt-" + it.original.id }) { alt ->
                    AlternativeCard(alt) { viewModel.substitute(alt) }
                }
            }

            if (plan.dealsOnRoute.isNotEmpty()) {
                item { SectionTitle("Deals on your way", subtitle = "Marked with % on the map") }
                items(plan.dealsOnRoute, key = { "deal-" + it.batch.id }) { deal ->
                    DealOnRouteRow(deal) { viewModel.addDeal(deal) }
                }
            }

            val upcoming = if (state.allHandled) emptyList() else plan.stops.drop(1).filterNot { it.isCheckout }
            if (upcoming.isNotEmpty()) {
                item { SectionTitle("Next stops") }
                items(upcoming, key = { "stop-" + it.point.id }) { stop ->
                    UpcomingStopRow(index = plan.stops.indexOf(stop) + 1, stop = stop)
                }
            }

            if (plan.unavailable.isNotEmpty()) {
                item {
                    Text(
                        "Cannot be reached in this store: " + plan.unavailable.joinToString { it.name },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (state.collected.isNotEmpty() || state.skipped.isNotEmpty()) {
                item { SectionTitle("Handled") }
                items(state.collected + state.skipped, key = { "done-" + it.product.id }) { handled ->
                    HandledRow(handled, skipped = handled in state.skipped) { viewModel.restore(handled.product.id) }
                }
            }
        }
    }
}

@Composable
private fun PositioningBanner(
    state: NavigationUiState,
    onAllow: () -> Unit,
    onBluetoothSettings: () -> Unit,
    onSimulate: () -> Unit,
) {
    val estimate = state.positioning
    val zoneName = state.positioningZone?.name
    val (title, detail) = when (estimate.status) {
        PositioningStatus.CONFIRMED -> "You are in ${zoneName ?: "the store"}" to
            (if (state.simulate) "Simulated beacon signal" else "Detected with in-store beacons") + when (state.positionSource) {
                PositionSource.SNAPPED_TO_ROUTE -> " · snapped to your route"
                PositionSource.BEACON_POINT -> " · route recalculated from here"
                else -> ""
            }
        PositioningStatus.UNCERTAIN -> "Position uncertain" to
            "${estimate.reason ?: "Signal unclear"}. Tap your zone on the map if needed."
        PositioningStatus.NO_SIGNAL -> "No beacon signal" to "Tap the zone you are in on the map."
        PositioningStatus.MANUAL -> "Zone picked: ${zoneName ?: "-"}" to
            "Automatic detection takes over as soon as the signal is clear."
        PositioningStatus.UNAVAILABLE -> "Blocked: ${estimate.reason ?: "zone detection is off"}" to
            "Tap the zone you are in on the map, or turn on zone detection."
    }
    val ok = estimate.status == PositioningStatus.CONFIRMED || estimate.status == PositioningStatus.MANUAL
    Surface(
        color = if (ok) PositionBlue.copy(alpha = 0.10f) else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (ok) Icons.Default.LocationOn else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (ok) PositionBlue else DealOrange,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.proof?.let { ProofBadge(it.level) }
            }
            // "Why here?": the beacon signals behind the zone, so the customer can check it.
            var showProof by remember { mutableStateOf(false) }
            if (estimate.status != PositioningStatus.UNAVAILABLE) {
                TextButton(onClick = { showProof = !showProof }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(if (showProof) "Hide signal proof" else "Why here? Show beacon signals")
                }
            }
            if (showProof) {
                ZoneProofPanel(state.proof, state.store.zonesById, simulated = state.simulate)
            }
            if (estimate.status == PositioningStatus.UNAVAILABLE && !state.simulate) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    when {
                        estimate.reason?.contains("Permission") == true -> Button(onClick = onAllow) { Text("Allow") }
                        estimate.reason?.contains("Bluetooth is off") == true ->
                            Button(onClick = onBluetoothSettings) { Text("Bluetooth settings") }
                    }
                    OutlinedButton(onClick = onSimulate) { Text("Simulate (demo)") }
                }
            }
        }
    }
}

/** Opens the full-screen 3D turn-by-turn navigation (like "Start" in Google Maps). */
@Composable
private fun StartLiveButton(onStart: () -> Unit) {
    Button(
        onClick = onStart,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(containerColor = RouteBlue, contentColor = Color.White),
    ) {
        Icon(NavIcons.Navigation, contentDescription = null)
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.Start) {
            Text("Start", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("3D view · turn-by-turn · voice", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MapLegend() {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendDot(PositionBlue, "You")
        LegendDot(MaterialTheme.colorScheme.primary, "Stops")
        LegendDot(DealOrange, "Deals")
        Text(
            "Tap a zone to set your position",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = color, shape = CircleShape, modifier = Modifier.size(10.dp)) {}
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/** Final route leg, shown while the map is still visible and positioning remains active. */
@Composable
private fun CheckoutStopCard(stop: RouteStop, state: NavigationUiState, onArrived: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "FINAL STOP · ${metres(stop.distanceFromPrevious)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                "Head to checkout",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                if (state.skipped.isEmpty()) "All products collected!"
                else "All products handled · ${state.skipped.size} skipped.",
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(stop.directions, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "Follow the route on the map. Confirm when you reach the checkout.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Button(onClick = onArrived, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("I've reached checkout")
            }
        }
    }
}

/** Design screen 5: next shelf, with every product to collect there. */
@Composable
private fun NextStopCard(
    stop: RouteStop,
    stopCount: Int,
    alternatives: List<Alternative>,
    onPicked: (Int) -> Unit,
    onSkip: (Int) -> Unit,
    onSubstitute: (Alternative) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "NEXT STOP · 1 of $stopCount · ${metres(stop.distanceFromPrevious)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                "${stop.point.name} – ${stop.zone?.name ?: ""}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(stop.directions, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            stop.items.forEach { stopItem ->
                ProductToCollect(
                    stopItem = stopItem,
                    stop = stop,
                    alternative = alternatives.firstOrNull { it.original.id == stopItem.product.id },
                    onPicked = { onPicked(stopItem.product.id) },
                    onSkip = { onSkip(stopItem.product.id) },
                    onSubstitute = onSubstitute,
                )
            }
        }
    }
}

@Composable
private fun ProductToCollect(
    stopItem: StopItem,
    stop: RouteStop,
    alternative: Alternative?,
    onPicked: () -> Unit,
    onSkip: () -> Unit,
    onSubstitute: (Alternative) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stopItem.product.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val shelf = stop.point.name.removePrefix("Shelf ").trim()
            stopItem.item.recipeAmountLabel?.let { DetailLine("Recipe amount", it) }
            val purchaseCount = if (stopItem.product.unit.isBlank()) "${stopItem.item.quantity}"
                else "${stopItem.item.quantity} × ${stopItem.product.unit}"
            DetailLine("Shopping count", purchaseCount)
            DetailLine("Found in", stop.zone?.name ?: "-")
            // "S23" → row 2; older codes such as "B3" → aisle B
            val row = Regex("^S(\\d)\\d").find(shelf)?.groupValues?.get(1)
            if (row != null) DetailLine("Row", row)
            else DetailLine("Aisle", shelf.takeWhile { it.isLetter() }.ifEmpty { "-" })
            DetailLine("Shelf", shelf)
            stopItem.item.note?.let { DetailLine("Note", it) }
            stopItem.deal?.let { deal ->
                DealBadge(deal)
                Text("Take the batch with the orange sticker", style = MaterialTheme.typography.bodySmall, color = DealOrange)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                Button(onClick = onPicked, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Picked")
                }
                OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f)) { Text("Skip") }
            }
            if (alternative != null) {
                TextButton(onClick = { onSubstitute(alternative) }) {
                    Text("Substitute: ${alternative.deal.product.name} −${alternative.deal.discountPercent}%")
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HandledRow(handled: HandledItem, skipped: Boolean, onUndo: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (skipped) Icons.Default.Close else Icons.Default.CheckCircle,
            contentDescription = if (skipped) "Skipped" else "Picked",
            tint = if (skipped) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${handled.item.quantity} × ${handled.product.name}" + if (skipped) " (skipped)" else "",
            modifier = Modifier.weight(1f),
            color = if (skipped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        TextButton(onClick = onUndo) { Text("Undo") }
    }
}

/** Design screen 6: shopping complete – review collected and skipped items. */
@Composable
private fun ShoppingCompletedContent(
    state: NavigationUiState,
    modifier: Modifier,
    onRestore: (Int) -> Unit,
    onFinish: () -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.size(72.dp)) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("FINISHED!", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${state.collected.size} collected · ${state.skipped.size} skipped · ${euro(state.collected.sumOf { it.price })}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text("Checkout reached · ${metres(state.walkedMetres)} walked", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (state.collected.isNotEmpty()) {
            item { SectionTitle("Collected") }
            items(state.collected, key = { "c-" + it.product.id }) { HandledRow(it, skipped = false) { onRestore(it.product.id) } }
        }
        if (state.skipped.isNotEmpty()) {
            item { SectionTitle("Skipped", subtitle = "These stay on your list for next time. Tap Undo to collect them now.") }
            items(state.skipped, key = { "s-" + it.product.id }) { HandledRow(it, skipped = true) { onRestore(it.product.id) } }
        }
        item {
            Button(onClick = onFinish, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Back to products") }
        }
    }
}

/** Shows that the calculated order is shorter than walking aisle by aisle (project goal 2). */
@Composable
private fun ComparisonCard(comparison: RouteComparison, seconds: Int, totalMetres: Float) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Remaining route", style = MaterialTheme.typography.labelMedium)
                    Text(
                        "${metres(totalMetres)} · ${formatMinutes(seconds)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (comparison.savedVsAislePercent > 0) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small) {
                        Text(
                            "−${comparison.savedVsAislePercent}% walking",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            CompareBar("Food Compass route", comparison.optimizedMetres, comparison.aisleByAisleMetres.coerceAtLeast(comparison.listOrderMetres), MaterialTheme.colorScheme.primary)
            CompareBar("Aisle by aisle", comparison.aisleByAisleMetres, comparison.aisleByAisleMetres.coerceAtLeast(comparison.listOrderMetres), MaterialTheme.colorScheme.outline)
            CompareBar("In list order", comparison.listOrderMetres, comparison.aisleByAisleMetres.coerceAtLeast(comparison.listOrderMetres), MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun CompareBar(label: String, value: Float, max: Float, color: Color) {
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(metres(value), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(
            progress = { if (max <= 0f) 0f else (value / max).coerceIn(0f, 1f) },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
            modifier = Modifier.fillMaxWidth().height(6.dp),
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun AlternativeCard(alternative: Alternative, onSwap: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${alternative.deal.product.name} instead of ${alternative.original.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                DealPrice(alternative.deal)
                DealBadge(alternative.deal)
            }
            TextButton(onClick = onSwap) { Text("Swap") }
        }
    }
}

@Composable
private fun DealOnRouteRow(deal: Deal, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(deal.product.name, style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                DealPrice(deal)
                Spacer(Modifier.width(8.dp))
                DealBadge(deal, compact = true)
            }
        }
        TextButton(onClick = onAdd) { Text("+ Add") }
    }
}

@Composable
private fun UpcomingStopRow(index: Int, stop: RouteStop) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.size(26.dp)) {
            Text(
                "$index",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 4.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stop.items.joinToString { "${it.item.quantity} × ${it.product.name}" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            ZoneLabel(stop.zone, stop.point.name)
            if (stop.items.any { it.deal != null }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = DealOrange, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Discounted batch available", style = MaterialTheme.typography.bodySmall, color = DealOrange)
                }
            }
        }
        Text(metres(stop.distanceFromPrevious), style = MaterialTheme.typography.bodySmall)
    }
}
