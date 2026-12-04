import SwiftUI

/// Add products manually: search box + zone filter.
struct SearchView: View {
    let store: Store
    @Environment(AppModel.self) private var app
    @State private var query: String

    init(store: Store, initialQuery: String? = nil) {
        self.store = store
        _query = State(initialValue: initialQuery ?? "")
    }
    @State private var zoneFilter: String?
    @FocusState private var focused: Bool

    var body: some View {
        let matcher = ProductMatcher(products: store.products)
        let recommender = NearExpiryRecommender(store: store)
        let productZones = Set(store.products.compactMap { store.shelfOf($0)?.zoneId })
        let zones = store.zones.filter { productZones.contains($0.id) }
        var results = matcher.search(query).filter { zoneFilter == nil || store.shelfOf($0)?.zoneId == zoneFilter }
        if query.trimmingCharacters(in: .whitespaces).isEmpty {
            results.sort { a, b in
                let sa = store.shelfOf(a)?.name ?? "", sb = store.shelfOf(b)?.name ?? ""
                return sa != sb ? sa.localizedStandardCompare(sb) == .orderedAscending : a.name < b.name
            }
        }
        let itemsByProduct = Dictionary(app.items.map { ($0.productId, $0) }, uniquingKeysWith: { a, _ in a })

        return VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                    TextField("Search, e.g. milk, pasta, chicken", text: $query)
                        .textFieldStyle(.plain).font(.title3).focused($focused)
                    if !query.isEmpty {
                        Button { query = "" } label: { Image(systemName: "xmark.circle.fill") }
                            .buttonStyle(.borderless).foregroundStyle(.secondary)
                    }
                }
                .padding(10)
                .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(Color.secondary.opacity(0.3)))

                FlowLayout {
                    ForEach(zones) { zone in
                        Chip(label: zone.name, selected: zoneFilter == zone.id) {
                            zoneFilter = zoneFilter == zone.id ? nil : zone.id
                        }
                    }
                }
            }
            .padding(.horizontal, 24).padding(.vertical, 14)

            if results.isEmpty {
                EmptyStateView(title: "Nothing found", message: "This product is not sold in this store. Try another word.")
                Spacer()
            } else {
                List(results) { product in
                    let item = itemsByProduct[product.id]
                    SearchResultRow(product: product, zone: store.zoneOf(product), shelfName: store.shelfOf(product)?.name,
                                    deal: recommender.dealFor(product.id), quantityInList: item?.quantity ?? 0,
                                    recipeAmount: item?.recipeAmountLabel,
                                    onAdd: { app.add(product.id) }, onRemove: { app.remove(product.id) })
                }
                .listStyle(.inset)
                .scrollContentBackground(.hidden)
            }
        }
        .frame(maxWidth: 860)
        .frame(maxWidth: .infinity)
        .navigationTitle("Add products")
        .onAppear { focused = true }
    }
}

private struct SearchResultRow: View {
    let product: Product
    let zone: Zone?
    let shelfName: String?
    let deal: Deal?
    let quantityInList: Int
    let recipeAmount: String?
    let onAdd: () -> Void
    let onRemove: () -> Void

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text(product.name).font(.headline)
                if let deal { DealPrice(deal: deal) }
                else {
                    Text([product.unit.isEmpty ? nil : product.unit, euro(product.price)].compactMap { $0 }.joined(separator: " · "))
                        .font(.caption).foregroundStyle(.secondary)
                }
                if let recipeAmount { Text("Recipe amount: \(recipeAmount)").font(.caption).foregroundStyle(Color.fcPrimary) }
                ZoneLabel(zone: zone, shelfName: shelfName)
                if product.soldOut { SoldOutLabel() }
                if let deal { DealBadge(deal: deal) }
            }
            Spacer()
            if quantityInList > 0 {
                Button(action: onRemove) {
                    Label("In list", systemImage: "checkmark.circle.fill")
                }
                .buttonStyle(.borderedProminent)
                .help("In your list – click to remove")
            } else {
                Button(action: onAdd) { Label("Add", systemImage: "plus") }
                    .buttonStyle(.bordered)
                    .help("Add \(product.name)")
            }
        }
        .padding(.vertical, 6)
    }
}
