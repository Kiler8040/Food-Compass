import SwiftUI

@main
struct FoodCompassApp: App {
    @State private var app = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                .tint(.fcPrimary)
        }
    }
}

/// Screens in the design's flow: Home → recipe / add products → confirm supermarket → route.
enum Screen: Hashable {
    case search, recipe, store, route, map, beacons
    /// Search opened from a category, e.g. "Vegetables".
    case searchQuery(String)
}

struct RootView: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        Group {
            switch app.storeState {
            case .loading:
                VStack(spacing: 12) {
                    ProgressView()
                    Text("Loading the store from the server…").foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .failed(let message):
                VStack(spacing: 10) {
                    Text("Could not load the store").font(.title2.bold())
                    Text(message).multilineTextAlignment(.center).foregroundStyle(.secondary).frame(maxWidth: 460)
                    Button("Try again") { Task { await app.loadStore(force: true) } }
                        .buttonStyle(.borderedProminent)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .ready(let store, let source):
                MainFlow(store: store, source: source)
                    .id(store.points.count &* 31 &+ store.products.count)
            }
        }
        .background(Color.fcBackground)
        .task { await app.loadStore() }
    }
}

struct MainFlow: View {
    let store: Store
    let source: StoreSource

    var body: some View { HomeTabs(store: store, source: source) }
}

/**
 * Owns the navigation state of one shopping trip. The model is created by the route screen
 * itself: a destination view does not reliably see state that its parent changed in the same
 * update, which left the route screen empty on iPhone.
 */
struct RouteScreen: View {
    let store: Store
    let onBack: () -> Void
    @Environment(AppModel.self) private var app
    @State private var model: NavigationModel?

    var body: some View {
        Group {
            if let model {
                RouteView(model: model, onBack: onBack)
            } else {
                ProgressView("Planning your route…")
            }
        }
        .onAppear {
            if model == nil { model = NavigationModel(store: store, app: app) }
        }
    }
}
