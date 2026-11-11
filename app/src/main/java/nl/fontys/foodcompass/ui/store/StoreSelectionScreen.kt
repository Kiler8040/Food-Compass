@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.store

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.positioning.BleBeaconScanner
import nl.fontys.foodcompass.positioning.ScannerAvailability

enum class DetectionState { SEARCHING, DETECTED, NOT_FOUND, BLOCKED_PERMISSION, BLOCKED_BLUETOOTH, UNSUPPORTED }

data class StoreSelectionUiState(
    val stores: List<Store>,
    val selectedStoreId: Int?,
    val detectedStoreId: Int? = null,
    val detection: DetectionState = DetectionState.SEARCHING,
)

/**
 * Design step "Confirm supermarket – automatic or manual": a short BLE scan looks for the
 * Food Compass beacons; the iBeacon major number identifies the store. The customer always
 * confirms (or picks manually) before the route starts.
 *
 * TODO(network & cloud): load the list of stores from the server instead of the one demo store.
 */
class StoreSelectionViewModel(container: AppContainer, store: Store) : ViewModel() {
    private val stores = listOf(store)
    private val scanner = BleBeaconScanner(container.appContext, store.beacons.firstOrNull()?.uuid ?: "")
    private var scanJob: Job? = null

    private val _state = MutableStateFlow(StoreSelectionUiState(stores, selectedStoreId = stores.singleOrNull()?.id))
    val state: StateFlow<StoreSelectionUiState> = _state.asStateFlow()

    init { detect() }

    fun detect() {
        scanJob?.cancel()
        val blocked = when (scanner.availability()) {
            ScannerAvailability.READY -> null
            ScannerAvailability.MISSING_PERMISSION -> DetectionState.BLOCKED_PERMISSION
            ScannerAvailability.BLUETOOTH_OFF -> DetectionState.BLOCKED_BLUETOOTH
            ScannerAvailability.UNSUPPORTED -> DetectionState.UNSUPPORTED
        }
        if (blocked != null) {
            _state.update { it.copy(detection = blocked) }
            return
        }
        _state.update { it.copy(detection = DetectionState.SEARCHING) }
        scanJob = viewModelScope.launch {
            val reading = withTimeoutOrNull(SCAN_MILLIS) {
                runCatching { scanner.readings().first { r -> stores.any { it.beaconMajor == r.major } } }.getOrNull()
            }
            val detected = reading?.let { r -> stores.firstOrNull { it.beaconMajor == r.major } }
            _state.update {
                it.copy(
                    detectedStoreId = detected?.id,
                    selectedStoreId = detected?.id ?: it.selectedStoreId,
                    detection = if (detected != null) DetectionState.DETECTED else DetectionState.NOT_FOUND,
                )
            }
        }
    }

    fun select(storeId: Int) = _state.update { it.copy(selectedStoreId = storeId) }

    private companion object {
        const val SCAN_MILLIS = 6_000L
    }
}

@Composable
fun StoreSelectionScreen(viewModel: StoreSelectionViewModel, onBack: () -> Unit, onConfirm: (Int) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.detect()
    }
    LaunchedEffect(Unit) {
        if (state.detection == DetectionState.BLOCKED_PERMISSION) {
            permissionLauncher.launch(BleBeaconScanner.requiredPermissions())
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Confirm supermarket") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Button(
                    onClick = { state.selectedStoreId?.let(onConfirm) },
                    enabled = state.selectedStoreId != null,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) { Text("Start shopping route") }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { DetectionBanner(state.detection, onRetry = viewModel::detect, onAllow = {
                permissionLauncher.launch(BleBeaconScanner.requiredPermissions())
            }) }
            items(state.stores, key = { it.id }) { store ->
                val selected = store.id == state.selectedStoreId
                Card(
                    modifier = Modifier.selectable(selected = selected, role = Role.RadioButton) { viewModel.select(store.id) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(store.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(store.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${store.products.size} products · ${store.zones.size} zones · ${store.beacons.size} beacons",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (store.id == state.detectedStoreId) {
                            Icon(Icons.Default.Place, contentDescription = "Detected nearby", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetectionBanner(detection: DetectionState, onRetry: () -> Unit, onAllow: () -> Unit) {
    val text = when (detection) {
        DetectionState.SEARCHING -> "Looking for Food Compass beacons nearby…"
        DetectionState.DETECTED -> "Store detected automatically. Please confirm."
        DetectionState.NOT_FOUND -> "No store beacons found. Choose your supermarket manually."
        DetectionState.BLOCKED_PERMISSION -> "Allow nearby devices to detect the store automatically, or choose manually."
        DetectionState.BLOCKED_BLUETOOTH -> "Bluetooth is off. Choose your supermarket manually."
        DetectionState.UNSUPPORTED -> "This device has no Bluetooth LE. Choose your supermarket manually."
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (detection == DetectionState.SEARCHING) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            when (detection) {
                DetectionState.NOT_FOUND, DetectionState.BLOCKED_BLUETOOTH -> TextButton(onClick = onRetry) { Text("Retry") }
                DetectionState.BLOCKED_PERMISSION -> TextButton(onClick = onAllow) { Text("Allow") }
                else -> Unit
            }
        }
    }
}
