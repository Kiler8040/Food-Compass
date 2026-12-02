import SwiftUI

struct ListRow: Identifiable {
    let item: ShoppingItem
    let product: Product
    let zone: Zone?
    let shelfName: String?
    let deal: Deal?
    var id: Int { product.id }
}

enum HomeTab: Hashable { case home, deals, recipe, list }

/// Everything the home tabs show, computed once per update from the store and the shopping list.
@MainActor
struct HomeData {
    let rows: [ListRow]
    let inList: Set<Int>
    let suggestions: [Product]
    /// Deals for products that are not on the list yet (home screen row).
    let deals: [Deal]
    let allDeals: [Deal]
    let categories: [String]
    let total: Double

    init(store: Store, items: [ShoppingItem]) {
        let recommender = NearExpiryRecommender(store: store)
        rows = items.compactMap { item in
            guard let product = store.productsById[item.productId] else { return nil }
            return ListRow(item: item, product: product, zone: store.zoneOf(product), shelfName: store.shelfOf(product)?.name,
                           deal: recommender.dealFor(product.id))
        }
        let inList = Set(items.map(\.productId))
        self.inList = inList
        suggestions = Array(rows.flatMap(\.product.pairsWith).distinct().filter { !inList.contains($0) }
            .compactMap { store.productsById[$0] }.prefix(6))
        allDeals = recommender.allDeals()
        deals = allDeals.filter { !inList.contains($0.product.id) }
        let counts = Dictionary(grouping: store.products, by: \.category).mapValues(\.count)
        categories = counts.filter { !$0.key.isEmpty && $0.key != ProductCatalog.uncategorized }
            .sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }.map(\.key)
        total = rows.reduce(0.0) { $0 + ($1.deal?.discountedPrice ?? $1.product.price) * Double($1.item.quantity) }
    }
}

/**
 * Home of the app with a bottom menu (Home · Deals · Recipe · My list), laid out like a supermarket
 * app: store header with search, the next trip, quick tiles, near-expiry deals, categories and the
 * shopping list. Same design as the Android app.
 */
struct HomeTabs: View {
    let store: Store
    let source: StoreSource
    @Environment(AppModel.self) private var app
    @State private var tab: HomeTab = .home
    @State private var homePath: [Screen] = []
    @State private var listPath: [Screen] = []
    @State private var recipeReset = 0

    var body: some View {
        let data = HomeData(store: store, items: app.items)
        TabView(selection: $tab) {
            NavigationStack(path: $homePath) {
                HomeTabView(store: store, source: source, data: data, path: $homePath, tab: $tab)
                    .flowDestinations(store: store, path: $homePath)
            }
            .tabItem { Label("Home", systemImage: "house.fill") }
            .tag(HomeTab.home)

            NavigationStack {
                DealsTabView(store: store, data: data)
            }
            .tabItem { Label("Deals", systemImage: "tag.fill") }
            .badge(data.allDeals.count)
            .tag(HomeTab.deals)

            NavigationStack {
                RecipeView(store: store, onDone: { tab = .list; recipeReset += 1 })
                    .id(recipeReset)
            }
            .tabItem { Label("Recipe", systemImage: "fork.knife") }
            .tag(HomeTab.recipe)

            NavigationStack(path: $listPath) {
                ListTabView(store: store, data: data, path: $listPath, tab: $tab)
                    .flowDestinations(store: store, path: $listPath)
            }
            .tabItem { Label("My list", systemImage: "cart.fill") }
            .badge(data.rows.count)
            .tag(HomeTab.list)
        }
    }
}

extension View {
    /// The screens that can be opened from a tab: search, store map, confirm supermarket, route.
    func flowDestinations(store: Store, path: Binding<[Screen]>) -> some View {
        navigationDestination(for: Screen.self) { screen in
            switch screen {
            case .search: SearchView(store: store)
            case .searchQuery(let query): SearchView(store: store, initialQuery: query)
            case .recipe: RecipeView(store: store, onDone: { path.wrappedValue.removeLast() })
            case .map: StoreMapScreen(store: store)
            case .beacons: BeaconCheckView(store: store)
            case .store: StoreSelectionView(store: store) { path.wrappedValue = [.route] }
            case .route:
                RouteScreen(store: store, onBack: { path.wrappedValue = [] })
                    .toolbar(.hidden, for: .tabBar)
            }
        }
    }
}

// MARK: - Home tab

private struct HomeTabView: View {
    let store: Store
    let source: StoreSource
    let data: HomeData
    @Binding var path: [Screen]
    @Binding var tab: HomeTab
    @Environment(AppModel.self) private var app
    @State private var confirmClear = false

    private var navigationAvailable: Bool { StoreDataValidator.navigationIssues(store).isEmpty }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                header
                TripCard(store: store, data: data, navigationAvailable: navigationAvailable,
                         onStartRoute: { if navigationAvailable { path.append(.store) } },
                         onAdd: { path.append(.search) }, onRecipe: { tab = .recipe })
                    .padding(16)
                HStack(spacing: 8) {
                    QuickTile(emoji: "🔎", label: "Add product") { path.append(.search) }
                    QuickTile(emoji: "🍳", label: "From recipe") { tab = .recipe }
                    QuickTile(emoji: "🏷️", label: "All deals") { tab = .deals }
                    QuickTile(emoji: "🗺️", label: "Store map") { path.append(.map) }
                }
                .padding(.horizontal, 16)

                if !data.allDeals.isEmpty {
                    SectionHeader(title: "Save food, save money",
                                  subtitle: "Expires soon, so it's cheaper today" + (store.dealsAreSamples ? " · sample offers" : ""),
                                  action: "See all") { tab = .deals }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(Array((data.deals.isEmpty ? data.allDeals : data.deals).prefix(8)), id: \.batch.id) { deal in
                                DealTile(deal: deal, inList: data.inList.contains(deal.product.id)) { app.add(deal.product.id) }
                                    .frame(width: 150)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }

                if !data.categories.isEmpty {
                    SectionHeader(title: "Shop by category")
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(data.categories, id: \.self) { category in
                                Button { path.append(.searchQuery(category)) } label: {
                                    Text("\(categoryEmoji(category))  \(category)")
                                        .font(.subheadline.weight(.medium))
                                        .padding(.horizontal, 14).padding(.vertical, 8)
                                        .background(Color.fcSurface, in: Capsule())
                                        .overlay(Capsule().strokeBorder(Color.fcPrimaryContainer, lineWidth: 1))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }

                if !data.rows.isEmpty {
                    SectionHeader(title: "Your list", subtitle: "\(data.rows.count) products · \(euro(data.total))",
                                  action: "See all") { tab = .list }
                    VStack(spacing: 0) {
                        ForEach(Array(data.rows.prefix(3).enumerated()), id: \.element.id) { i, row in
                            if i > 0 { Divider() }
                            CompactRow(row: row)
                        }
                        if data.rows.count > 3 {
                            Divider()
                            Button("+ \(data.rows.count - 3) more") { tab = .list }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                        }
                    }
                    .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Color.fcSurfaceVariant))
                    .padding(.horizontal, 16)
                }

                if !data.suggestions.isEmpty {
                    SectionHeader(title: "Goes well with your list")
                    FlowLayout {
                        ForEach(data.suggestions) { product in
                            Chip(label: "+ \(product.name)") { app.add(product.id) }
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
            .padding(.bottom, 24)
        }
        // The green belongs to the header and scrolls away with it. Only the strip behind the status
        // bar stays green, so the content scrolls under a green status bar, like other shopping apps.
        .background(Color.fcBackground.ignoresSafeArea())
        .safeAreaInset(edge: .top, spacing: 0) {
            Color.clear.frame(height: 0)
                .background(Color.bannerGreenDark.ignoresSafeArea(edges: .top))
        }
        .toolbar(.hidden, for: .navigationBar)
        .confirmationDialog("Clear the whole list?", isPresented: $confirmClear) {
            Button("Clear", role: .destructive) { app.clear() }
        }
    }

    private var greeting: String {
        switch Calendar.current.component(.hour, from: Date()) {
        case 5..<12: return "Good morning"
        case 12..<18: return "Good afternoon"
        default: return "Good evening"
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Label("\(store.name) · Food Compass", systemImage: "storefront")
                    .font(.subheadline.weight(.medium))
                Spacer()
                Menu {
                    Button("Clear list", role: .destructive) { confirmClear = true }.disabled(app.items.isEmpty)
                    Button("Reload store data") { Task { await app.loadStore(force: true) } }
                    Button("Beacon check") { path.append(.beacons) }
                } label: {
                    Image(systemName: "ellipsis.circle").font(.title3)
                }
            }
            .foregroundStyle(Color(hex: 0xE8F5E9))
            Text(greeting).font(.system(size: 30, weight: .bold)).foregroundStyle(.white).padding(.top, 6)
            Text("Your shortest way through the store").font(.subheadline).foregroundStyle(Color(hex: 0xE8F5E9).opacity(0.85))
            if !source.isLive {
                Label(source.label, systemImage: "wifi.slash").font(.caption).foregroundStyle(Color(hex: 0xE8F5E9))
            }
            Button { path.append(.search) } label: {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                    Text("Search products")
                    Spacer()
                }
                .font(.body)
                .foregroundStyle(Color(hex: 0x5F6368))
                .padding(.horizontal, 14).padding(.vertical, 13)
                .background(.white, in: RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(.plain)
            .padding(.top, 10)
        }
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 20)
        .background(alignment: .bottom) {
            // Reaches far above the header, so pulling the list down still shows green, not a gap.
            UnevenRoundedRectangle(bottomLeadingRadius: 24, bottomTrailingRadius: 24)
                .fill(Color.bannerGreenDark)
                .padding(.top, -600)
        }
    }
}

private struct TripCard: View {
    let store: Store
    let data: HomeData
    let navigationAvailable: Bool
    let onStartRoute: () -> Void
    let onAdd: () -> Void
    let onRecipe: () -> Void
    @Environment(AppModel.self) private var app

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if data.rows.isEmpty {
                Text("Plan your trip").font(.headline)
                Text("Add products or a recipe. Food Compass plans the shortest walk past every shelf.")
                    .font(.subheadline).foregroundStyle(.secondary)
                    .padding(.bottom, 10)
                HStack(spacing: 8) {
                    Button(action: onAdd) { Text("Add product").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent)
                    Button(action: onRecipe) { Text("From recipe").frame(maxWidth: .infinity) }
                        .buttonStyle(.bordered)
                }
                .controlSize(.large)
            } else {
                let pace = app.pace
                let plan = navigationAvailable
                    ? ShoppingRoutePlanner(store: store, recommender: NearExpiryRecommender(store: store), pace: { pace })
                        .plan(startPointId: store.entrancePointId, items: app.items)
                    : nil
                HStack {
                    Text("Your next trip").font(.headline)
                    Spacer()
                    Text("\(data.rows.count) products · \(euro(data.total))")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(Color.fcPrimary)
                }
                Text(!navigationAvailable ? "Navigation unavailable: store paths missing or incomplete"
                     : plan.map { [formatMinutes($0.estimatedSeconds), "\(metres($0.totalMetres)) walk",
                                   pace.samples > 0 ? "your pace" : "optimized order"].joined(separator: " · ") }
                        ?? "Calculating the shortest route…")
                    .font(.subheadline).foregroundStyle(.secondary)
                    .padding(.bottom, 10)
                Button(action: onStartRoute) {
                    Label("Start route", systemImage: "location.fill").font(.headline).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(!navigationAvailable)
            }
        }
        .padding(16)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(Color.fcPrimaryContainer))
        .shadow(color: .black.opacity(0.06), radius: 6, y: 2)
    }
}

private struct QuickTile: View {
    let emoji: String
    let label: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Text(emoji).font(.system(size: 26))
                Text(label).font(.caption.weight(.medium)).lineLimit(1).minimumScaleFactor(0.8)
                    .foregroundStyle(Color.fcOnPrimaryContainer)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .background(Color(hex: 0xE8F5E9), in: RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
    }
}

private struct SectionHeader: View {
    let title: String
    var subtitle: String? = nil
    var action: String? = nil
    var onAction: () -> Void = {}
    var body: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.title3.bold())
                if let subtitle { Text(subtitle).font(.caption).foregroundStyle(.secondary) }
            }
            Spacer()
            if let action { Button(action, action: onAction).font(.subheadline.weight(.semibold)) }
        }
        .padding(.horizontal, 16).padding(.top, 22).padding(.bottom, 8)
    }
}

/// Deal card like a supermarket offer: picture, discount sticker, old and new price, add button.
struct DealTile: View {
    let deal: Deal
    let inList: Bool
    let onAdd: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .topLeading) {
                Text(productEmoji(deal.product.name, deal.product.category)).font(.system(size: 44))
                    .frame(maxWidth: .infinity, minHeight: 84)
                    .background(Color(hex: 0xFFF3E0))
                Text("-\(deal.discountPercent)%")
                    .font(.subheadline.bold()).foregroundStyle(.white)
                    .padding(.horizontal, 6).padding(.vertical, 2)
                    .background(Color.dealOrange, in: RoundedRectangle(cornerRadius: 8))
                    .padding(8)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(deal.product.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                Text(deal.product.unit.isEmpty ? deal.product.category : deal.product.unit)
                    .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                Text(euro(deal.product.price)).font(.caption).strikethrough().foregroundStyle(.secondary).padding(.top, 2)
                HStack {
                    Text(euro(deal.discountedPrice)).font(.title3.bold()).foregroundStyle(Color.dealOrange)
                    Spacer()
                    Button(action: onAdd) {
                        Image(systemName: inList ? "checkmark" : "plus")
                            .font(.system(size: 15, weight: .bold))
                            .frame(width: 32, height: 32)
                            .foregroundStyle(inList ? Color.fcPrimary : .white)
                            .background(inList ? Color(hex: 0xE8F5E9) : Color.fcPrimary, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .disabled(inList)
                    .accessibilityLabel(inList ? "\(deal.product.name) is on your list" : "Add \(deal.product.name)")
                }
                Text(deal.expiryLabel).font(.caption2.weight(.medium)).foregroundStyle(Color.dealOrange)
            }
            .padding(.horizontal, 10).padding(.vertical, 8)
        }
        .background(Color.fcSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Color.dealOrangeContainer))
    }
}

private struct ProductPicture: View {
    let product: Product
    var size: CGFloat = 40
    var body: some View {
        Text(productEmoji(product.name, product.category)).font(.system(size: size / 2))
            .frame(width: size, height: size)
            .background(Color(hex: 0xE8F5E9), in: RoundedRectangle(cornerRadius: 12))
    }
}

private struct CompactRow: View {
    let row: ListRow
    var body: some View {
        HStack(spacing: 12) {
            ProductPicture(product: row.product, size: 36)
            VStack(alignment: .leading, spacing: 2) {
                Text(row.product.name).font(.subheadline.weight(.semibold))
                ZoneLabel(zone: row.zone, shelfName: row.shelfName)
            }
            Spacer()
            Text("\(row.item.quantity) ×").font(.subheadline).foregroundStyle(.secondary)
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
    }
}

// MARK: - Deals tab

private struct DealsTabView: View {
    let store: Store
    let data: HomeData
    @Environment(AppModel.self) private var app

    var body: some View {
        ScrollView {
            if data.allDeals.isEmpty {
                EmptyStateView(title: "No deals right now", message: "Discounted products that expire soon show up here.") { EmptyView() }
            } else {
                VStack(spacing: 10) {
                    if store.dealsAreSamples {
                        Text("Sample offers: the store server does not send expiry dates and discounts yet. Real offers replace these as soon as it does.")
                            .font(.caption).foregroundStyle(Color.dealOnContainer)
                            .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color.dealOrangeContainer, in: RoundedRectangle(cornerRadius: 12))
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 10)], spacing: 10) {
                        ForEach(data.allDeals, id: \.batch.id) { deal in
                            DealTile(deal: deal, inList: data.inList.contains(deal.product.id)) { app.add(deal.product.id) }
                        }
                    }
                }
                .padding(16)
            }
        }
        .background(Color.fcBackground)
        .navigationTitle("Deals")
        .safeAreaInset(edge: .top) {
            Text("Near-expiry products · less food waste (SDG 12.3)")
                .font(.caption).foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20).padding(.bottom, 4)
                .background(.bar)
        }
    }
}

// MARK: - My list tab

private struct ListTabView: View {
    let store: Store
    let data: HomeData
    @Binding var path: [Screen]
    @Binding var tab: HomeTab
    @Environment(AppModel.self) private var app
    @State private var confirmClear = false

    private var navigationAvailable: Bool { StoreDataValidator.navigationIssues(store).isEmpty }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    if data.rows.isEmpty {
                        EmptyStateView(
                            title: "Your list is empty",
                            message: "Add products or paste a recipe. Food Compass then plans the shortest walk through the store and shows discounted products that expire soon."
                        ) {
                            HStack {
                                Button("Add product") { path.append(.search) }.buttonStyle(.borderedProminent)
                                Button("From recipe") { tab = .recipe }.buttonStyle(.bordered)
                            }
                        }
                    } else {
                        Text("\(data.rows.count) products · \(euro(data.total))").font(.subheadline).foregroundStyle(.secondary)
                        ForEach(data.rows) { row in
                            ListRowCard(row: row,
                                        onIncrease: { app.setQuantity(row.product.id, row.item.quantity + 1) },
                                        onDecrease: { app.setQuantity(row.product.id, row.item.quantity - 1) },
                                        onRemove: { app.remove(row.product.id) })
                        }
                    }
                    if !data.suggestions.isEmpty {
                        SectionTitle(text: "Goes well with your list")
                        FlowLayout {
                            ForEach(data.suggestions) { product in
                                Chip(label: "+ \(product.name)") { app.add(product.id) }
                            }
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
            }
            if !data.rows.isEmpty {
                RouteBar(store: store, items: app.items, pace: app.pace, navigationAvailable: navigationAvailable) {
                    if navigationAvailable { path.append(.store) }
                }
            }
        }
        .background(Color.fcBackground)
        .navigationTitle("My list")
        .toolbar {
            ToolbarItemGroup {
                Button { path.append(.search) } label: { Label("Search products", systemImage: "magnifyingglass") }
                if !data.rows.isEmpty {
                    Button { confirmClear = true } label: { Label("Clear list", systemImage: "trash") }
                }
            }
        }
        .confirmationDialog("Clear the whole list?", isPresented: $confirmClear) {
            Button("Clear", role: .destructive) { app.clear() }
        }
    }
}

private struct ListRowCard: View {
    let row: ListRow
    let onIncrease: () -> Void
    let onDecrease: () -> Void
    let onRemove: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            ProductPicture(product: row.product)
            VStack(alignment: .leading, spacing: 3) {
                Text(row.product.name).font(.headline)
                Text([row.product.unit.isEmpty ? nil : row.product.unit, euro(row.product.price)].compactMap { $0 }.joined(separator: " · "))
                    .font(.caption).foregroundStyle(.secondary)
                ZoneLabel(zone: row.zone, shelfName: row.shelfName)
                if let amount = row.item.recipeAmountLabel {
                    Text("Recipe amount: \(amount)").font(.callout).foregroundStyle(Color.fcPrimary)
                }
                if let note = row.item.note {
                    Text(note).font(.caption).foregroundStyle(Color.fcPrimary).lineLimit(1)
                }
                if let deal = row.deal { DealBadge(deal: deal).padding(.top, 2) }
            }
            Spacer()
            QuantityStepper(quantity: row.item.quantity, onDecrease: onDecrease, onIncrease: onIncrease)
            Button(action: onRemove) { Image(systemName: "trash") }
                .buttonStyle(.borderless)
                .accessibilityLabel("Remove \(row.product.name)")
        }
        .card(Color.fcSurface)
    }
}

private struct RouteBar: View {
    let store: Store
    let items: [ShoppingItem]
    let pace: ShoppingPace
    let navigationAvailable: Bool
    let onStartRoute: () -> Void

    var body: some View {
        let plan = navigationAvailable
            ? ShoppingRoutePlanner(store: store, recommender: NearExpiryRecommender(store: store), pace: { pace })
                .plan(startPointId: store.entrancePointId, items: items)
            : nil
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(plan.map { formatMinutes($0.estimatedSeconds) } ?? "").font(.title3.bold())
                Text(!navigationAvailable ? "Navigation unavailable: store paths missing or incomplete"
                     : plan.map { "\(metres($0.totalMetres)) walk + picking" + (pace.samples > 0 ? " · your pace" : " · optimized route") } ?? "")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Button(action: onStartRoute) {
                Label("Start route", systemImage: "location.fill").padding(.horizontal, 6)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(!navigationAvailable)
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
        .background(.bar)
        .overlay(alignment: .top) { Divider() }
    }
}

// MARK: - Store map

/// The store's floor plan with its zones and the shelves that have deals, before starting a route.
struct StoreMapScreen: View {
    let store: Store
    var body: some View {
        ScrollView {
            StoreMapView(store: store, stops: [], position: store.pointsById[store.entrancePointId],
                         positionConfident: false, highlightedZoneId: nil,
                         deals: NearExpiryRecommender(store: store).allDeals())
                .padding(16)
        }
        .background(Color.fcBackground)
        .navigationTitle("Store map")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Product pictures

/// Picture for a product without photos: a food emoji by product name, else by category.
func productEmoji(_ name: String, _ category: String) -> String {
    let n = name.lowercased()
    let byName: [(String, String)] = [
        ("ice cream", "🍨"), ("pizza", "🍕"), ("salmon", "🐟"), ("berries", "🍓"), ("peas", "🥦"),
        ("orange juice", "🍊"), ("water", "💧"), ("cola", "🥤"), ("tomato sauce", "🥫"), ("olive oil", "🍶"),
        ("milk", "🥛"), ("yogurt", "🥛"), ("bread", "🍞"), ("rolls", "🥐"), ("cheese", "🧀"), ("eggs", "🥚"),
        ("bacon", "🥓"), ("chicken", "🍗"), ("beef", "🥩"), ("apple", "🍎"), ("banana", "🍌"),
        ("tomato", "🍅"), ("cucumber", "🥒"), ("potato", "🥔"), ("carrot", "🥕"), ("lettuce", "🥬"),
        ("pasta", "🍝"), ("rice", "🍚"), ("cereal", "🥣"), ("oats", "🥣"), ("coffee", "☕"), ("tea", "🍵"),
        ("chocolate", "🍫"), ("cookie", "🍪"), ("salt", "🧂"), ("pepper", "🌶️"),
    ]
    return byName.first { n.contains($0.0) }?.1 ?? categoryEmoji(category)
}

func categoryEmoji(_ category: String) -> String {
    switch category {
    case "Dairy": return "🥛"
    case "Eggs": return "🥚"
    case "Cheese": return "🧀"
    case "Bakery": return "🍞"
    case "Meat": return "🥩"
    case "Fish": return "🐟"
    case "Fruit": return "🍎"
    case "Vegetables": return "🥕"
    case "Pasta & Rice": return "🍝"
    case "Sauces & Oil": return "🥫"
    case "Breakfast": return "🥣"
    case "Hot drinks": return "☕"
    case "Drinks": return "🥤"
    case "Baking & Spices": return "🧂"
    case "Sweets": return "🍫"
    case "Frozen": return "🍨"
    default: return "🛒"
    }
}
