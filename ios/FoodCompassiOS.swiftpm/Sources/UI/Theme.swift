import UIKit
import SwiftUI

extension Color {
    init(argb: UInt32) {
        self.init(.sRGB,
                  red: Double((argb >> 16) & 0xFF) / 255,
                  green: Double((argb >> 8) & 0xFF) / 255,
                  blue: Double(argb & 0xFF) / 255,
                  opacity: Double((argb >> 24) & 0xFF) / 255)
    }

    init(hex: UInt32) { self.init(argb: 0xFF00_0000 | hex) }

    /// Colour that follows the system light / dark appearance.
    static func adaptive(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                           blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        })
    }

    /// sRGB components (iOS replacement for NSColor.usingColorSpace).
    var rgba: (Double, Double, Double, Double) {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(self).getRed(&r, green: &g, blue: &b, alpha: &a)
        return (r, g, b, a)
    }

    // Brand colours on purpose, so the deal / route colours stay recognisable.
    static let fcPrimary = adaptive(light: 0x1B5E20, dark: 0x8BD18A)
    static let fcOnPrimary = adaptive(light: 0xFFFFFF, dark: 0x00390A)
    static let fcPrimaryContainer = adaptive(light: 0xC8E6C9, dark: 0x1B5E20)
    static let fcOnPrimaryContainer = adaptive(light: 0x0A3D12, dark: 0xC8E6C9)
    static let fcSecondary = adaptive(light: 0x5D4037, dark: 0xD7CCC8)
    static let fcSecondaryContainer = adaptive(light: 0xFFECB3, dark: 0x4E342E)
    static let fcBackground = adaptive(light: 0xF7F9F4, dark: 0x1A1C19)
    static let fcSurface = adaptive(light: 0xFFFFFF, dark: 0x232622)
    static let fcSurfaceVariant = adaptive(light: 0xE3E8DF, dark: 0x3A3F38)
    static let fcCard = adaptive(light: 0xF0F3EC, dark: 0x2A2E28)
    static let fcAmber = Color(hex: 0xFFB300)
    /// Colour used everywhere for near-expiry deals, so customers learn to recognise it.
    static let dealOrange = adaptive(light: 0xE65100, dark: 0xFFB74D)
    static let dealOrangeContainer = adaptive(light: 0xFFE0B2, dark: 0x7A2E00)
    static let dealOnContainer = adaptive(light: 0x4E1A00, dark: 0xFFE0B2)
    static let positionBlue = Color(hex: 0x1565C0)
    static let routeBlue = Color(hex: 0x1A73E8)
    static let routeBlueDark = Color(hex: 0x0B57D0)
    static let destinationRed = Color(hex: 0xEA4335)
    static let etaGreen = Color(hex: 0x188038)
    static let bannerGreen = Color(hex: 0x1B5E20)
    static let bannerGreenDark = Color(hex: 0x0F3F14)
}

// MARK: - Formatting

func euro(_ value: Double) -> String { "€" + String(format: "%.2f", value) }

/// "45 s" under a minute (5 s steps), otherwise whole minutes: "3 min".
func formatDuration(_ seconds: Int) -> String {
    if seconds < 60 { return "\((((seconds + 4) / 5) * 5).clamped(5, 55)) s" }
    return "\(Int((Double(seconds) / 60).rounded())) min"
}

func formatMinutes(_ seconds: Int) -> String { "~" + formatDuration(seconds) }

func metres(_ value: Double) -> String { "\(Int(value.rounded())) m" }

// MARK: - Shared components

/// Small orange "-35% · expires tomorrow" label used for every near-expiry deal.
struct DealBadge: View {
    let deal: Deal
    var compact = false
    var body: some View {
        Text(compact ? "-\(deal.discountPercent)%" : "-\(deal.discountPercent)% · \(deal.expiryLabel)")
            .font(.caption2.weight(.semibold))
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(Color.dealOrangeContainer, in: RoundedRectangle(cornerRadius: 6))
            .foregroundStyle(Color.dealOnContainer)
    }
}

struct DealPrice: View {
    let deal: Deal
    var body: some View {
        HStack(spacing: 6) {
            Text(euro(deal.discountedPrice)).bold().foregroundStyle(Color.dealOrange)
            Text(euro(deal.product.price)).font(.caption).strikethrough().foregroundStyle(.secondary)
        }
    }
}

/// Coloured dot + zone name + shelf, e.g. "● Fresh Produce · Pickup point 12".
struct ZoneLabel: View {
    let zone: Zone?
    let shelfName: String?
    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(zone.map { Color(argb: $0.color) } ?? .gray).frame(width: 8, height: 8)
            Text([zone?.name, shelfName].compactMap { $0 }.joined(separator: " · "))
                .font(.caption).foregroundStyle(.secondary)
        }
    }
}

struct QuantityStepper: View {
    let quantity: Int
    let onDecrease: () -> Void
    let onIncrease: () -> Void
    var body: some View {
        HStack(spacing: 4) {
            Button(action: onDecrease) { Image(systemName: "minus").frame(width: 14, height: 14) }
                .help("Fewer")
            Text("\(quantity)").font(.headline).monospacedDigit().frame(minWidth: 26)
            Button(action: onIncrease) { Image(systemName: "plus").frame(width: 14, height: 14) }
                .help("More")
        }
        .buttonStyle(.bordered)
        .controlSize(.small)
    }
}

struct SectionTitle: View {
    let text: String
    var subtitle: String? = nil
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(text).font(.title3.weight(.semibold))
            if let subtitle { Text(subtitle).font(.caption).foregroundStyle(.secondary) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 16).padding(.bottom, 6)
    }
}

struct EmptyStateView<Actions: View>: View {
    let title: String
    let message: String
    @ViewBuilder var actions: () -> Actions

    var body: some View {
        VStack(spacing: 8) {
            Text("🧭").font(.system(size: 48))
            Text(title).font(.title2.weight(.semibold))
            Text(message).font(.body).foregroundStyle(.secondary).multilineTextAlignment(.center).frame(maxWidth: 420)
            actions().padding(.top, 8)
        }
        .frame(maxWidth: .infinity)
        .padding(32)
    }
}

extension EmptyStateView where Actions == EmptyView {
    init(title: String, message: String) {
        self.init(title: title, message: message) { EmptyView() }
    }
}

/// Rounded card background used across the app.
struct CardBackground: ViewModifier {
    var color: Color = .fcCard
    func body(content: Content) -> some View {
        content
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(color, in: RoundedRectangle(cornerRadius: 14))
    }
}

extension View {
    func card(_ color: Color = .fcCard) -> some View { modifier(CardBackground(color: color)) }
}

/// Wrapping row of chips (FlowRow in Compose).
struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, maxX: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > width { x = 0; y += rowHeight + spacing; rowHeight = 0 }
            x += size.width + spacing
            maxX = max(maxX, x - spacing)
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: maxX, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX { x = bounds.minX; y += rowHeight + spacing; rowHeight = 0 }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}

/// Capsule chip (SuggestionChip / FilterChip / AssistChip in Compose).
struct Chip: View {
    let label: String
    var selected = false
    var systemImage: String? = nil
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                if selected { Image(systemName: "checkmark").font(.caption.bold()) }
                else if let systemImage { Image(systemName: systemImage).font(.caption) }
                Text(label)
            }
            .padding(.horizontal, 12).padding(.vertical, 6)
            .background(selected ? Color.fcPrimaryContainer : Color.fcSurface, in: Capsule())
            .overlay(Capsule().strokeBorder(selected ? Color.clear : Color.secondary.opacity(0.35)))
            .foregroundStyle(selected ? Color.fcOnPrimaryContainer : Color.primary)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
