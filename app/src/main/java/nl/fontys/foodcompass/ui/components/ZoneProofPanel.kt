package nl.fontys.foodcompass.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.positioning.ProofLevel
import nl.fontys.foodcompass.positioning.ZoneProofResult
import java.util.Locale

private val ProofGreen = Color(0xFF1E8E3E)
private val ProofBlue = Color(0xFF1A73E8)
private val ProofAmber = Color(0xFFF9AB00)
private val ProofGrey = Color(0xFF80868B)

fun ProofLevel.color(): Color = when (this) {
    ProofLevel.STRONG -> ProofGreen
    ProofLevel.LIKELY -> ProofBlue
    ProofLevel.WEAK -> ProofAmber
    ProofLevel.MANUAL, ProofLevel.NONE -> ProofGrey
}

fun ProofLevel.label(): String = when (this) {
    ProofLevel.STRONG -> "Proven by beacons"
    ProofLevel.LIKELY -> "Likely"
    ProofLevel.WEAK -> "Not sure"
    ProofLevel.MANUAL -> "Picked by you"
    ProofLevel.NONE -> "No signal"
}

/** Small coloured pill: how sure the app is about the zone. */
@Composable
fun ProofBadge(level: ProofLevel, modifier: Modifier = Modifier) {
    Surface(color = level.color().copy(alpha = 0.14f), shape = RoundedCornerShape(50), modifier = modifier) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(7.dp).height(7.dp).clip(RoundedCornerShape(50)).background(level.color()))
            Spacer(Modifier.width(5.dp))
            Text(level.label(), style = MaterialTheme.typography.labelSmall, color = level.color(), fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * "Why the app thinks you are here": one bar per zone beacon (strongest first, the shown zone
 * highlighted), the dB lead, how stable it was and a rough distance. The customer can check it
 * by walking: the bar of the zone they walk into grows, the others shrink.
 */
@Composable
fun ZoneProofPanel(
    proof: ZoneProofResult?,
    zones: Map<String, Zone>,
    simulated: Boolean,
    modifier: Modifier = Modifier,
) {
    val name = { id: String -> zones[id]?.name ?: "Zone $id" }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (proof == null) {
            Text("Measuring the beacon signals…", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProofBadge(proof.level)
            if (simulated) {
                Spacer(Modifier.width(6.dp))
                Text("simulated beacons", style = MaterialTheme.typography.labelSmall, color = ProofGrey)
            }
        }
        Text(proof.summary(name), style = MaterialTheme.typography.bodySmall)

        if (proof.ranking.isNotEmpty()) {
            proof.ranking.forEach { signal ->
                SignalBar(
                    label = name(signal.zoneId),
                    rssi = signal.rssi,
                    highlighted = signal.zoneId == proof.zoneId,
                    color = if (signal.zoneId == proof.zoneId) proof.level.color() else ProofGrey,
                )
            }
            val facts = listOfNotNull(
                proof.marginDb?.takeIf { proof.runnerUpZone != null }?.let { "lead ${if (it > 0) "+" else ""}$it dB" },
                "stable ${proof.agreeingWindows}/${proof.windows} s".takeIf { proof.windows > 0 && proof.zoneId != null },
                proof.distanceMetres?.let { "≈ ${String.format(Locale.US, "%.1f", it)} m from beacon" },
            )
            if (facts.isNotEmpty()) {
                Text(
                    facts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "Stronger = closer. Proven needs ≥ 8 dB lead in 8 of 10 seconds. Distance is only a hint.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** RSSI −100 dBm (empty) … −40 dBm (full). */
@Composable
private fun SignalBar(label: String, rssi: Int, highlighted: Boolean, color: Color) {
    val fraction = ((rssi + 100) / 60f).coerceIn(0.03f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(110.dp),
        )
        Box(
            Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(color))
        }
        Text(
            "$rssi dBm",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(start = 6.dp).width(56.dp),
        )
    }
}
