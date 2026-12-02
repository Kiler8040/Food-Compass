import Foundation

/// The team's StoreServer, public through Tailscale Funnel (no VPN needed).
enum ServerConfig {
    static let storeBaseURL = URL(string: "https://storeserver.taild62fca.ts.net")!
    static let aiBaseURL = URL(string: "https://storeserver.taild62fca.ts.net:8443")!
    static let storeId = 1
}

/// Never follow redirects: data must come from the configured server only.
private final class NoRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private let session: URLSession = {
    let config = URLSessionConfiguration.ephemeral
    config.timeoutIntervalForRequest = 30
    config.timeoutIntervalForResource = 130
    return URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
}()

private func checkStatus(_ response: URLResponse, _ what: String) throws {
    guard let http = response as? HTTPURLResponse else { throw StoreDataError("\(what) gave no HTTP response") }
    guard (200...299).contains(http.statusCode) else { throw StoreDataError("\(what) returned HTTP \(http.statusCode)") }
}

/// Where the store currently shown came from.
enum StoreSource: Sendable, Equatable {
    case server
    case savedCopy(Date)
    case snapshot

    var label: String {
        switch self {
        case .server: return "Live server data"
        case .savedCopy(let date):
            return "Offline – saved copy from " + date.formatted(date: .abbreviated, time: .shortened)
        case .snapshot: return "Offline – built-in snapshot (24 Nov 2026)"
        }
    }

    var isLive: Bool { self == .server }
}

/**
 * Loads the authoritative store: live server → last good copy saved on this Mac → snapshot
 * bundled in the app (same server ids, so lists and routes stay valid offline).
 */
enum StoreLoader {
    private static var cacheURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("FoodCompass", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("store_\(ServerConfig.storeId).json")
    }

    static func decode(_ data: Data) throws -> Store {
        let store = try JSONDecoder().decode(RemoteStoreDto.self, from: data).toDomain()
        guard store.id == ServerConfig.storeId else { throw StoreDataError("Incorrect store returned by server") }
        let issues = StoreDataValidator.validate(store, checkNavigation: false)
        guard issues.isEmpty else { throw StoreDataError(issues.joined(separator: "\n")) }
        return store
    }

    static func fetchFromServer() async throws -> Store {
        // Same as Android: the anonymous Firebase user's ID token goes with every server request.
        let token = try await FirebaseAuth.shared.idTokenValue()
        var request = URLRequest(url: ServerConfig.storeBaseURL.appendingPathComponent("api/stores/\(ServerConfig.storeId)/data"))
        request.timeoutInterval = 15
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let (data, response) = try await session.data(for: request)
        try checkStatus(response, "Store server")
        let store = try decode(data)
        try? data.write(to: cacheURL, options: .atomic)
        return store
    }

    /// Returns the store and where it came from; throws only if nothing at all can be read.
    static func load() async throws -> (Store, StoreSource) {
        do {
            return (try await fetchFromServer(), .server)
        } catch {
            NSLog("Store server unavailable: \(error.localizedDescription)")
            if let data = try? Data(contentsOf: cacheURL), let store = try? decode(data) {
                let attributes = try? FileManager.default.attributesOfItem(atPath: cacheURL.path)
                return (store, .savedCopy(attributes?[.modificationDate] as? Date ?? Date()))
            }
            if let url = FoodCompassResources.snapshotURL,
               let data = try? Data(contentsOf: url), let store = try? decode(data) {
                return (store, .snapshot)
            }
            throw error
        }
    }
}

// MARK: - AI recipe service

/// AI request, version 2 (AI_V2_INTEGRATION.md in the team repository): a recipe text or a public
/// Instagram reel/post link; the answer lists every ingredient with a confirmed product or candidates.
struct RecipeRequest: Encodable {
    let storeId: Int
    let recipe: String
    let inputType: String
    let responseVersion: Int
    enum CodingKeys: String, CodingKey {
        case storeId = "store_id", recipe, inputType = "input_type", responseVersion = "response_version"
    }
}

/// Amount as written ("1/2", "2-3"); numbers are accepted too.
private func decodeAmount<K: CodingKey>(_ c: KeyedDecodingContainer<K>, _ key: K) -> String? {
    if let text = try? c.decodeIfPresent(String.self, forKey: key) { return text }
    if let number = try? c.decodeIfPresent(Double.self, forKey: key) {
        return number == number.rounded() ? String(Int(number)) : String(number)
    }
    return nil
}

struct AiProduct: Decodable {
    let productId: Int
    let name: String
    let storeId: Int
    let pickupPointId: Int?
    let quantity: String?
    let unit: String?
    /// Cosine similarity of the match (v2); not a calibrated accuracy.
    let similarity: Double?
    enum CodingKeys: String, CodingKey {
        case productId = "product_id", name, storeId = "store_id", pickupPointId = "pickup_point_id", quantity, unit, similarity
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        productId = try c.decode(Int.self, forKey: .productId)
        name = try c.decode(String.self, forKey: .name)
        storeId = try c.decode(Int.self, forKey: .storeId)
        pickupPointId = try c.decodeIfPresent(Int.self, forKey: .pickupPointId)
        unit = try c.decodeIfPresent(String.self, forKey: .unit)
        quantity = decodeAmount(c, .quantity)
        similarity = try? c.decodeIfPresent(Double.self, forKey: .similarity)
    }
}

/// One ingredient of the recipe. [product] is set when the match is above the server's threshold
/// (0.7); otherwise the shopper picks one of [candidates] or skips. No candidates = not sold here.
struct AiIngredient: Decodable {
    let ingredient: String
    let quantity: String?
    let unit: String?
    let product: AiProduct?
    let candidates: [AiProduct]
    enum CodingKeys: String, CodingKey { case ingredient, quantity, unit, product, candidates }

    init(ingredient: String, quantity: String?, unit: String?, product: AiProduct?, candidates: [AiProduct]) {
        self.ingredient = ingredient; self.quantity = quantity; self.unit = unit
        self.product = product; self.candidates = candidates
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ingredient = try c.decode(String.self, forKey: .ingredient)
        quantity = decodeAmount(c, .quantity)
        unit = try c.decodeIfPresent(String.self, forKey: .unit)
        product = try c.decodeIfPresent(AiProduct.self, forKey: .product)
        candidates = try c.decodeIfPresent([AiProduct].self, forKey: .candidates) ?? []
    }
}

enum AiApiClient {
    static func processRecipe(_ recipe: String, storeId: Int) async throws -> [AiIngredient] {
        let instagram = instagramRecipeURL(recipe)
        let token = try await FirebaseAuth.shared.idTokenValue()
        var request = URLRequest(url: ServerConfig.aiBaseURL.appendingPathComponent("process-recipe"))
        request.httpMethod = "POST"
        request.timeoutInterval = 120
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.httpBody = try JSONEncoder().encode(RecipeRequest(
            storeId: storeId, recipe: instagram ?? recipe.trimmingCharacters(in: .whitespacesAndNewlines),
            inputType: instagram == nil ? "text" : "instagram", responseVersion: 2))
        let (data, response) = try await session.data(for: request)
        try checkStatus(response, "AI server")
        if let rows = try? JSONDecoder().decode([AiIngredient].self, from: data) { return rows }
        // A server without the v2 module answers in the old format: one confirmed product per row.
        return try JSONDecoder().decode([AiProduct].self, from: data).map {
            AiIngredient(ingredient: $0.name, quantity: $0.quantity, unit: $0.unit, product: $0, candidates: [$0])
        }
    }
}

/// A public Instagram post/reel link from pasted or shared text, normalised to
/// https://www.instagram.com/<p|reel|tv>/<id>/ (same rules as InstagramRecipeUrl.kt), or nil.
func instagramRecipeURL(_ text: String) -> String? {
    guard let regex = try? NSRegularExpression(pattern: "https?://[^\\s<>]+", options: .caseInsensitive) else { return nil }
    let range = NSRange(text.startIndex..., in: text)
    for match in regex.matches(in: text, range: range) {
        guard let r = Range(match.range, in: text) else { continue }
        let candidate = String(text[r]).trimmingCharacters(in: CharacterSet(charactersIn: ".,)]\"'"))
        guard let url = URLComponents(string: candidate), let host = url.host?.lowercased(),
              host == "instagram.com" || host == "www.instagram.com",
              url.user == nil, url.password == nil, url.port == nil else { continue }
        let parts = url.path.split(separator: "/", omittingEmptySubsequences: true).map(String.init)
        guard parts.count == 2, ["p", "reel", "tv"].contains(parts[0]),
              parts[1].range(of: "^[A-Za-z0-9_-]+$", options: .regularExpression) != nil else { continue }
        return "https://www.instagram.com/\(parts[0])/\(parts[1])/"
    }
    return nil
}

/// Sends "zone + time + status" to the navigation backend. For now it logs the agreed JSON shape.
enum ZoneReporter {
    static func report(storeId: Int, estimate: ZoneEstimate) {
        let zone = estimate.zoneId.map { "\"\($0)\"" } ?? "null"
        NSLog("ZoneReporter {\"storeId\":\(storeId),\"zoneId\":\(zone),\"status\":\"\(estimate.status.rawValue)\",\"timestamp\":\(estimate.timestampMillis)}")
    }
}

/// Files bundled with the app.
enum FoodCompassResources {
    /// Server response of 24 Nov 2026, used when the server and the saved copy are unavailable.
    static var snapshotURL: URL? {
        // Xcode copies the resource into the app itself; Bundle.module is the fallback.
        Bundle.main.url(forResource: "store_snapshot", withExtension: "json")
            ?? Bundle.module.url(forResource: "store_snapshot", withExtension: "json")
    }
}
