import UIKit
import SwiftUI

/// Design screens 5–6: the route with the map, next stop (Picked / Skip / Substitute), and completion.
struct RouteView: View {
    @Bindable var model: NavigationModel
    let onBack: () -> Void
    @State private var live = false

    var body: some View {
        Group {
            if live && model.totalItems > 0 && !model.shoppingCompleted {
                LiveNavigationView(model: model, onExit: { live = false })
            } else if model.totalItems == 0 {
                EmptyStateView(title: "Nothing to collect", message: "Add products to your list first.") {
                    Button("Back to list", action: onBack).buttonStyle(.borderedProminent)
                }
            } else if model.shoppingCompleted {
                ShoppingCompletedView(model: model, onFinish: { model.finishShopping(); onBack() })
            } else {
                routeContent
            }
        }
        .navigationTitle(live ? "" : "Your route")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(live ? .hidden : .visible, for: .navigationBar)
        .toolbar {
            ToolbarItemGroup {
                Toggle(isOn: Binding(get: { model.simulate }, set: { model.setSimulation($0) })) {
                    Label("Simulate beacons (demo)", systemImage: "antenna.radiowaves.left.and.right")
                }
                .toggleStyle(.button)
            }
        }
        .onAppear { model.onScreenVisible() }
        .onDisappear { model.onScreenHidden() }
    }

    private var routeContent: some View {
        let plan = model.plan
        let showStops = !(model.allHandled && !model.checkoutLegReady)
        return ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("\(model.handledCount) of \(model.totalItems) handled · \(model.store.name)")
                    .font(.caption).foregroundStyle(.secondary)
                ProgressView(value: model.totalItems == 0 ? 0 : Double(model.handledCount) / Double(model.totalItems))
                PositioningBanner(model: model)
                if plan != nil && (!model.allHandled || model.checkoutLegReady) {
                    StartLiveButton { live = true }
                }
                VStack(alignment: .leading, spacing: 8) {
                    StoreMapView(
                        store: model.store,
                        stops: showStops ? (plan?.stops ?? []) : [],
                        position: model.position,
                        positionConfident: model.positionConfident,
                        highlightedZoneId: model.positioningZone?.id ?? model.position?.zoneId,
                        deals: plan?.dealsOnRoute ?? [],
                        onZoneTap: { model.pickZone($0) }
                    )
                    .frame(maxHeight: 420)
                    MapLegend()
                }
                .padding(10)
                .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 16))
                if let plan {
                    guidance(plan)
                } else {
                    ProgressView().frame(maxWidth: .infinity)
                }
            }
            .padding(16)
        }
    }

    @ViewBuilder
    private func guidance(_ plan: RoutePlan) -> some View {
        let next = model.nextStop
        if model.allHandled {
            if let next, next.isCheckout {
                CheckoutStopCard(stop: next, skippedCount: model.skippedItems.count, onArrived: model.confirmCheckout)
            } else {
                Text(model.checkoutLegReady ? "No walkable route to checkout is available." : "Calculating your route to checkout…")
                    .foregroundStyle(.secondary)
            }
        } else if let next {
            NextStopCard(stop: next, stopCount: plan.stops.filter { !$0.isCheckout }.count, alternatives: plan.alternatives,
                         onPicked: model.pick, onSkip: model.skip, onSubstitute: model.substitute)
        }

        if !model.allHandled || model.checkoutLegReady {
            ComparisonCard(comparison: plan.comparison, seconds: plan.estimatedSeconds, totalMetres: plan.totalMetres)
        }

        if !plan.alternatives.isEmpty {
            SectionTitle(text: "Cheaper and saves food", subtitle: "Discounted alternatives that expire soon")
            ForEach(plan.alternatives, id: \.original.id) { alt in AlternativeCard(alternative: alt) { model.substitute(alt) } }
        }
        if !plan.dealsOnRoute.isEmpty {
            SectionTitle(text: "Deals on your way", subtitle: "Marked with % on the map")
            ForEach(plan.dealsOnRoute, id: \.batch.id) { deal in DealOnRouteRow(deal: deal) { model.addDeal(deal) } }
        }

        let upcoming = model.allHandled ? [] : Array(plan.stops.dropFirst().filter { !$0.isCheckout })
        if !upcoming.isEmpty {
            SectionTitle(text: "Next stops")
            ForEach(upcoming, id: \.point.id) { stop in
                UpcomingStopRow(index: (plan.stops.firstIndex(of: stop) ?? 0) + 1, stop: stop)
            }
        }
        if !plan.unavailable.isEmpty {
            Text("Cannot be reached in this store: " + plan.unavailable.map(\.name).joined(separator: ", "))
                .font(.caption).foregroundStyle(.red)
        }
        let handled = model.collected + model.skippedItems
        if !handled.isEmpty {
            SectionTitle(text: "Handled")
            ForEach(handled) { item in
                HandledRow(handled: item, skipped: model.skippedItems.contains(item)) { model.restore(item.product.id) }
            }
        }
    }
}

private struct PositioningBanner: View {
    let model: NavigationModel
    @State private var showProof = false

    var body: some View {
        let estimate = model.positioning
        let zoneName = model.positioningZone?.name
        let ok = estimate.status == .confirmed || estimate.status == .manual
        let (title, detail): (String, String) = {
            switch estimate.status {
            case .confirmed:
                let source = model.simulate ? "Simulated beacon signal" : "Detected with in-store beacons"
                let extra = model.positionSource == .snappedToRoute ? " · snapped to your route"
                    : model.positionSource == .beaconPoint ? " · route recalculated from here" : ""
                return ("You are in \(zoneName ?? "the store")", source + extra)
            case .uncertain: return ("Position uncertain", "\(estimate.reason ?? "Signal unclear"). Tap your zone on the map if needed.")
            case .noSignal: return ("No beacon signal", "Tap the zone you are in on the map.")
            case .manual: return ("Zone picked: \(zoneName ?? "-")", "Automatic detection takes over as soon as the signal is clear.")
            case .unavailable: return ("Blocked: \(estimate.reason ?? "zone detection is off")", "Tap the zone you are in on the map, or turn on zone detection.")
            }
        }()
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: ok ? "location.fill" : "info.circle.fill").foregroundStyle(ok ? Color.positionBlue : Color.dealOrange)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline)
                    Text(detail).font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if let proof = model.engine.proof { ProofBadge(level: proof.level) }
            }
            // "Why here?": the beacon signals behind the zone, so the customer can check it.
            if estimate.status != .unavailable {
                Button(showProof ? "Hide signal proof" : "Why here? Show beacon signals") { showProof.toggle() }
                    .font(.caption.bold())
            }
            if showProof {
                ZoneProofPanel(proof: model.engine.proof, zones: model.store.zonesById, simulated: model.simulate)
            }
            if estimate.status == .unavailable && !model.simulate {
                HStack {
                    if estimate.reason?.contains("not allowed") == true {
                        Button("Settings") {
                            UIApplication.shared.open(URL(string: UIApplication.openSettingsURLString)!)
                        }
                    }
                    Button("Simulate (demo)") { model.setSimulation(true) }
                }
            }
        }
        .card(ok ? Color.positionBlue.opacity(0.10) : Color.dealOrangeContainer.opacity(0.5))
    }
}

/// Opens the full-window 3D turn-by-turn navigation (like "Start" in a car satnav).
private struct StartLiveButton: View {
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: "location.north.fill")
                VStack(alignment: .leading, spacing: 0) {
                    Text("Start").font(.headline)
                    Text("3D view · turn-by-turn · voice").font(.caption2)
                }
                Spacer()
            }
            .padding(.horizontal, 18).padding(.vertical, 10)
            .foregroundStyle(.white)
            .background(Color.routeBlue, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

private struct MapLegend: View {
    var body: some View {
        HStack(spacing: 14) {
            legend(.positionBlue, "You")
            legend(.fcPrimary, "Stops")
            legend(.dealOrange, "Deals")
            Text("Tap a zone to set your position").font(.caption2).foregroundStyle(.secondary)
        }
    }

    private func legend(_ color: Color, _ label: String) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 10, height: 10)
            Text(label).font(.caption2)
        }
    }
}

/// Final route leg; positioning stays active until arrival is confirmed.
private struct CheckoutStopCard: View {
    let stop: RouteStop
    let skippedCount: Int
    let onArrived: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("FINAL STOP · \(metres(stop.distanceFromPrevious))").font(.caption.weight(.semibold))
            Text("Head to checkout").font(.title2.bold())
            Text(skippedCount == 0 ? "All products collected!" : "All products handled · \(skippedCount) skipped.")
            Text(stop.directions)
            Text("Follow the route on the map. Confirm when you reach the checkout.").font(.caption)
            Button(action: onArrived) { Label("I've reached checkout", systemImage: "checkmark").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).controlSize(.large)
        }
        .foregroundStyle(Color.fcOnPrimaryContainer)
        .card(.fcPrimaryContainer)
    }
}

/// Design screen 5: next shelf, with every product to collect there.
private struct NextStopCard: View {
    let stop: RouteStop
    let stopCount: Int
    let alternatives: [Alternative]
    let onPicked: (Int) -> Void
    let onSkip: (Int) -> Void
    let onSubstitute: (Alternative) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("NEXT STOP · 1 of \(stopCount) · \(metres(stop.distanceFromPrevious))").font(.caption.weight(.semibold))
            Text("\(stop.point.name) – \(stop.zone?.name ?? "")").font(.title2.bold())
            Text(stop.directions)
            ForEach(stop.items, id: \.product.id) { stopItem in
                ProductToCollect(stopItem: stopItem, stop: stop,
                                 alternative: alternatives.first { $0.original.id == stopItem.product.id },
                                 onPicked: { onPicked(stopItem.product.id) }, onSkip: { onSkip(stopItem.product.id) },
                                 onSubstitute: onSubstitute)
            }
        }
        .foregroundStyle(Color.fcOnPrimaryContainer)
        .card(.fcPrimaryContainer)
    }
}

private struct ProductToCollect: View {
    let stopItem: StopItem
    let stop: RouteStop
    let alternative: Alternative?
    let onPicked: () -> Void
    let onSkip: () -> Void
    let onSubstitute: (Alternative) -> Void

    var body: some View {
        let shelf = stop.point.name.replacingOccurrences(of: "Shelf ", with: "").trimmingCharacters(in: .whitespaces)
        VStack(alignment: .leading, spacing: 4) {
            Text(stopItem.product.name).font(.title3.bold())
            if let amount = stopItem.item.recipeAmountLabel { DetailLine(label: "Recipe amount", value: amount) }
            DetailLine(label: "Shopping count",
                       value: stopItem.product.unit.isEmpty ? "\(stopItem.item.quantity)" : "\(stopItem.item.quantity) × \(stopItem.product.unit)")
            DetailLine(label: "Found in", value: stop.zone?.name ?? "-")
            DetailLine(label: "Shelf", value: shelf)
            if let note = stopItem.item.note { DetailLine(label: "Note", value: note) }
            if let deal = stopItem.deal {
                DealBadge(deal: deal)
                Text("Take the batch with the orange sticker").font(.caption).foregroundStyle(Color.dealOrange)
            }
            HStack(spacing: 8) {
                Button(action: onPicked) { Label("Picked", systemImage: "checkmark").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent)
                Button(action: onSkip) { Text("Skip").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered)
            }
            .controlSize(.large)
            .padding(.top, 4)
            if let alternative {
                Button("Substitute: \(alternative.deal.product.name) −\(alternative.deal.discountPercent)%") { onSubstitute(alternative) }
                    .buttonStyle(.borderless)
            }
        }
        .foregroundStyle(Color.primary)
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 12))
    }
}

private struct DetailLine: View {
    let label: String
    let value: String
    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(label).font(.caption).foregroundStyle(.secondary).frame(width: 100, alignment: .leading)
            Text(value).font(.caption.weight(.semibold))
        }
    }
}

private struct HandledRow: View {
    let handled: HandledItem
    let skipped: Bool
    let onUndo: () -> Void
    var body: some View {
        HStack {
            Image(systemName: skipped ? "xmark" : "checkmark.circle.fill").foregroundStyle(skipped ? Color.secondary : Color.fcPrimary)
            Text("\(handled.item.quantity) × \(handled.product.name)" + (skipped ? " (skipped)" : ""))
                .foregroundStyle(skipped ? .secondary : .primary)
            Spacer()
            Button("Undo", action: onUndo).buttonStyle(.borderless)
        }
    }
}

/// Design screen 6: shopping complete – review collected and skipped items.
private struct ShoppingCompletedView: View {
    let model: NavigationModel
    let onFinish: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                VStack(spacing: 8) {
                    Image(systemName: "checkmark").font(.system(size: 34, weight: .bold)).foregroundStyle(Color.fcOnPrimary)
                        .frame(width: 72, height: 72).background(Color.fcPrimary, in: Circle())
                    Text("FINISHED!").font(.largeTitle.bold())
                    Text("\(model.collected.count) collected · \(model.skippedItems.count) skipped · \(euro(model.collected.reduce(0) { $0 + $1.price }))")
                        .foregroundStyle(.secondary)
                    Text("Checkout reached · \(metres(model.walkedMetres)) walked")
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 16)
                if !model.collected.isEmpty {
                    SectionTitle(text: "Collected")
                    ForEach(model.collected) { item in HandledRow(handled: item, skipped: false) { model.restore(item.product.id) } }
                }
                if !model.skippedItems.isEmpty {
                    SectionTitle(text: "Skipped", subtitle: "These stay on your list for next time. Tap Undo to collect them now.")
                    ForEach(model.skippedItems) { item in HandledRow(handled: item, skipped: true) { model.restore(item.product.id) } }
                }
                Button(action: onFinish) { Text("Back to products").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent).controlSize(.large).padding(.top, 8)
            }
            .padding(24)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
    }
}

/// Shows that the calculated order is shorter than walking aisle by aisle (project goal 2).
private struct ComparisonCard: View {
    let comparison: RouteComparison
    let seconds: Int
    let totalMetres: Double

    var body: some View {
        let maxValue = max(comparison.aisleByAisleMetres, comparison.listOrderMetres)
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                VStack(alignment: .leading) {
                    Text("Remaining route").font(.caption)
                    Text("\(metres(totalMetres)) · \(formatMinutes(seconds))").font(.title3.bold())
                }
                Spacer()
                if comparison.savedVsAislePercent > 0 {
                    Text("−\(comparison.savedVsAislePercent)% walking")
                        .font(.callout.weight(.semibold))
                        .padding(.horizontal, 8).padding(.vertical, 4)
                        .background(Color.fcPrimary, in: RoundedRectangle(cornerRadius: 8))
                        .foregroundStyle(Color.fcOnPrimary)
                }
            }
            CompareBar(label: "Food Compass route", value: comparison.optimizedMetres, max: maxValue, color: .fcPrimary)
            CompareBar(label: "Aisle by aisle", value: comparison.aisleByAisleMetres, max: maxValue, color: .gray)
            CompareBar(label: "In list order", value: comparison.listOrderMetres, max: maxValue, color: .gray)
        }
        .card()
    }
}

private struct CompareBar: View {
    let label: String
    let value: Double
    let max: Double
    let color: Color
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack { Text(label).font(.caption); Spacer(); Text(metres(value)).font(.caption.weight(.semibold)) }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.fcSurfaceVariant)
                    Capsule().fill(color).frame(width: geo.size.width * (max <= 0 ? 0 : (value / max).clamped(0, 1)))
                }
            }
            .frame(height: 6)
        }
    }
}

private struct AlternativeCard: View {
    let alternative: Alternative
    let onSwap: () -> Void
    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text("\(alternative.deal.product.name) instead of \(alternative.original.name)").font(.headline)
                DealPrice(deal: alternative.deal)
                DealBadge(deal: alternative.deal)
            }
            Spacer()
            Button("Swap", action: onSwap)
        }
        .card(Color.dealOrangeContainer.opacity(0.45))
    }
}

private struct DealOnRouteRow: View {
    let deal: Deal
    let onAdd: () -> Void
    var body: some View {
        HStack {
            VStack(alignment: .leading) {
                Text(deal.product.name).font(.headline)
                HStack { DealPrice(deal: deal); DealBadge(deal: deal, compact: true) }
            }
            Spacer()
            Button("+ Add", action: onAdd).buttonStyle(.borderless)
        }
    }
}

private struct UpcomingStopRow: View {
    let index: Int
    let stop: RouteStop
    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Text("\(index)").font(.callout.bold()).foregroundStyle(Color.fcOnPrimary)
                .frame(width: 26, height: 26).background(Color.fcPrimary, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(stop.items.map { "\($0.item.quantity) × \($0.product.name)" }.joined(separator: ", ")).font(.callout.weight(.semibold))
                ZoneLabel(zone: stop.zone, shelfName: stop.point.name)
                if stop.items.contains(where: { $0.deal != nil }) {
                    Label("Discounted batch available", systemImage: "exclamationmark.triangle.fill")
                        .font(.caption).foregroundStyle(Color.dealOrange)
                }
            }
            Spacer()
            Text(metres(stop.distanceFromPrevious)).font(.caption)
        }
    }
}
