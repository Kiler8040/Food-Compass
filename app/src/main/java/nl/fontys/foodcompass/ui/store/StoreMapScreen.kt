@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.store

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.deals.NearExpiryRecommender
import nl.fontys.foodcompass.ui.components.StoreMap

/** The store's floor plan with its zones and the shelves that have deals, before starting a route. */
@Composable
fun StoreMapScreen(store: Store, onBack: () -> Unit) {
    val deals = remember(store) { NearExpiryRecommender(store).allDeals() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Store map", fontWeight = FontWeight.Bold)
                        Text(
                            "${store.name} · ${store.zones.size} zones · ${store.products.size} products",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        StoreMap(
            store = store,
            stops = emptyList(),
            position = store.pointsById[store.entrancePointId],
            positionConfident = false,
            highlightedZoneId = null,
            deals = deals,
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        )
    }
}
