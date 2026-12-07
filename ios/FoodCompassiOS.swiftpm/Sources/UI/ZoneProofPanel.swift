import SwiftUI

extension ProofLevel {
    var color: Color {
        switch self {
        case .strong: Color(hex: 0x1E8E3E)
        case .likely: Color(hex: 0x1A73E8)
        case .weak: Color(hex: 0xF9AB00)
        case .manual, .none: Color(hex: 0x80868B)
        }
    }
}

/// Small coloured pill: how sure the app is about the zone.
struct ProofBadge: View {
    let level: ProofLevel

    var body: some View {
        HStack(spacing: 5) {
            Circle().fill(level.color).frame(width: 7, height: 7)
            Text(level.label).font(.caption2.bold()).foregroundStyle(level.color)
        }
        .padding(.horizontal, 8).padding(.vertical, 3)
        .background(level.color.opacity(0.14), in: Capsule())
    }
}

/**
 * "Why the app thinks you are here": one bar per zone beacon (strongest first, the shown zone
 * highlighted), the dB lead, how stable it was and a rough distance. The customer can check it by
 * walking: the bar of the zone they walk into grows, the others shrink.
 */
struct ZoneProofPanel: View {
    let proof: ZoneProofResult?
    let zones: [String: Zone]
    let simulated: Bool

    private func name(_ id: String) -> String { zones[id]?.name ?? "Zone \(id)" }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let proof {
                HStack(spacing: 6) {
                    ProofBadge(level: proof.level)
                    if simulated { Text("simulated beacons").font(.caption2).foregroundStyle(.secondary) }
                }
                Text(proof.summary(name)).font(.caption)
                if !proof.ranking.isEmpty {
                    ForEach(proof.ranking, id: \.zoneId) { signal in
                        let own = signal.zoneId == proof.zoneId
                        SignalBarRow(label: name(signal.zoneId), rssi: signal.rssi, highlighted: own,
                                     color: own ? proof.level.color : Color(hex: 0x80868B))
                    }
                    let facts = [
                        proof.runnerUpZone != nil ? proof.marginDb.map { "lead \($0 > 0 ? "+" : "")\($0) dB" } : nil,
                        proof.windows > 0 && proof.zoneId != nil ? "stable \(proof.agreeingWindows)/\(proof.windows) s" : nil,
                        proof.distanceMetres.map { String(format: "≈ %.1f m from beacon", $0) },
                    ].compactMap { $0 }
                    if !facts.isEmpty {
                        Text(facts.joined(separator: " · ")).font(.caption2).foregroundStyle(.secondary)
                    }
                    Text("Stronger = closer. Proven needs ≥ 8 dB lead in 8 of 10 seconds. Distance is only a hint.")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            } else {
                Text("Measuring the beacon signals…").font(.caption)
            }
        }
    }
}

/// RSSI −100 dBm (empty) … −40 dBm (full).
private struct SignalBarRow: View {
    let label: String
    let rssi: Int
    let highlighted: Bool
    let color: Color

    var body: some View {
        let fraction = min(1, max(0.03, Double(rssi + 100) / 60))
        HStack(spacing: 6) {
            Text(label).font(.caption.weight(highlighted ? .bold : .regular)).lineLimit(1).frame(width: 110, alignment: .leading)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.fcSurfaceVariant)
                    Capsule().fill(color).frame(width: geo.size.width * fraction)
                }
            }
            .frame(height: 10)
            Text("\(rssi) dBm").font(.caption2.weight(highlighted ? .bold : .regular)).monospacedDigit()
                .frame(width: 56, alignment: .leading)
        }
    }
}
