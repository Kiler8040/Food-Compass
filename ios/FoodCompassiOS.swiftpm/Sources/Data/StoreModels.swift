import Foundation

/*
 * Domain model of one supermarket. It mirrors the tables described in
 * "Store Layout and Navigation Data": points, connections, products, devices (beacons).
 * Coordinates are in metres on the floor plan, (0,0) = top-left corner, y grows towards the entrance.
 */

/// Point types from the design document: shelf, junction, entrance, beacon (+ checkout).
enum PointType: String, Codable, Sendable {
    case entrance = "ENTRANCE", checkout = "CHECKOUT", junction = "JUNCTION", shelf = "SHELF", beacon = "BEACON"
}

struct MapPoint: Hashable, Sendable, Identifiable {
    let id: Int
    let type: PointType
    let name: String
    let x: Double
    let y: Double
    let zoneId: String?
}

/// A walkable connection between two points. Connections are walkable in both directions.
struct Connection: Hashable, Sendable {
    let id: Int
    let from: Int
    let to: Int
    let distance: Double
}

struct Zone: Hashable, Sendable, Identifiable {
    let id: String
    let name: String
    /// ARGB colour, used to draw the zone on the map.
    var color: UInt32
    var x: Double
    var y: Double
    var width: Double
    var height: Double
    /// Where the zone name is drawn on the map (metres); nil = centred along the top of the zone.
    var labelX: Double? = nil
    var labelY: Double? = nil

    func contains(_ px: Double, _ py: Double) -> Bool {
        width > 0 && height > 0 && px >= x && px <= x + width && py >= y && py <= y + height
    }
}

/// Side of a shelf section that customers take products from.
enum Side: String, Sendable { case N, E, S, W }

/// Display-only rectangle (shelf section, checkout counter). Never used for routing.
struct MapRect: Hashable, Sendable {
    let x: Double
    let y: Double
    let width: Double
    let height: Double
    /// Section code printed on the map, e.g. "S11".
    var label: String? = nil
    /// Drawn as a thick edge, like on the printed store map.
    var front: Side? = nil
}

/// Display-only wall segment (outer walls with entrance/exit gaps, partitions).
struct Wall: Hashable, Sendable {
    let x1: Double, y1: Double, x2: Double, y2: Double
}

struct Product: Hashable, Sendable, Identifiable {
    let id: Int
    let name: String
    let category: String
    let price: Double
    let unit: String
    let shelfPointId: Int
    let keywords: [String]
    /// Complementary products ("syrup when you buy pancakes").
    let pairsWith: [Int]
    /// Products that can replace this one (used for discounted near-expiry alternatives).
    var substitutes: [Int] = []
    /// Sellable stock from the server (expired deliveries not counted); nil = the server does not say.
    var stock: Int? = nil

    var soldOut: Bool { stock == 0 }
}

/// Category of products the server sends without one.
let uncategorized = "Uncategorized"

/// Picture of a product, chosen by the app from its name and category (the server sends none).
func productIcon(_ product: Product) -> String { productEmoji(product.name, product.category) }

/// Expiry dates are stored per batch: two batches of the same product can expire on different days.
struct ProductBatch: Hashable, Sendable {
    let id: String
    let productId: Int
    let expiryDate: Date
    let quantity: Int
    let discountPercent: Int
}

/// iBeacon identity: shared UUID for Food Compass, major = store, minor = beacon.
struct Beacon: Hashable, Sendable {
    let id: Int
    let uuid: String
    let major: Int
    let minor: Int
    let zoneId: String
    /// Point where the beacon is installed; used as the customer position for that zone.
    let pointId: Int

    var key: String { beaconKey(uuid, major, minor) }
}

func beaconKey(_ uuid: String, _ major: Int, _ minor: Int) -> String { "\(uuid.uppercased())/\(major)/\(minor)" }

struct Store: Sendable {
    let id: Int
    let name: String
    let address: String
    let width: Double
    let height: Double
    let entrancePointId: Int
    let checkoutPointId: Int
    let beaconMajor: Int
    let zones: [Zone]
    let shelfUnits: [MapRect]
    let walls: [Wall]
    let points: [MapPoint]
    let connections: [Connection]
    let products: [Product]
    let batches: [ProductBatch]
    let beacons: [Beacon]

    let pointsById: [Int: MapPoint]
    let productsById: [Int: Product]
    let zonesById: [String: Zone]
    let batchesByProduct: [Int: [ProductBatch]]

    init(id: Int, name: String, address: String, width: Double, height: Double,
         entrancePointId: Int, checkoutPointId: Int, beaconMajor: Int,
         zones: [Zone], shelfUnits: [MapRect] = [], walls: [Wall] = [], points: [MapPoint],
         connections: [Connection], products: [Product], batches: [ProductBatch], beacons: [Beacon]) {
        self.id = id; self.name = name; self.address = address
        self.width = width; self.height = height
        self.entrancePointId = entrancePointId; self.checkoutPointId = checkoutPointId
        self.beaconMajor = beaconMajor
        self.zones = zones; self.shelfUnits = shelfUnits; self.walls = walls
        self.points = points; self.connections = connections
        self.products = products; self.batches = batches; self.beacons = beacons
        self.pointsById = Dictionary(points.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        self.productsById = Dictionary(products.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        self.zonesById = Dictionary(zones.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        self.batchesByProduct = Dictionary(grouping: batches, by: { $0.productId })
    }

    /// Copy with some lists replaced (Kotlin's data class `copy`).
    func copy(points: [MapPoint]? = nil, connections: [Connection]? = nil, products: [Product]? = nil,
              batches: [ProductBatch]? = nil) -> Store {
        Store(id: id, name: name, address: address, width: width, height: height,
              entrancePointId: entrancePointId, checkoutPointId: checkoutPointId, beaconMajor: beaconMajor,
              zones: zones, shelfUnits: shelfUnits, walls: walls,
              points: points ?? self.points, connections: connections ?? self.connections,
              products: products ?? self.products, batches: batches ?? self.batches, beacons: beacons)
    }

    func zoneOf(_ product: Product) -> Zone? { pointsById[product.shelfPointId]?.zoneId.flatMap { zonesById[$0] } }
    func shelfOf(_ product: Product) -> MapPoint? { pointsById[product.shelfPointId] }
    func beaconPointFor(_ zoneId: String) -> Int? { beacons.first { $0.zoneId == zoneId }?.pointId }
    func zoneAt(_ x: Double, _ y: Double) -> Zone? { zones.first { $0.contains(x, y) } }
}

/// One line on the customer's shopping list.
struct ShoppingItem: Codable, Hashable, Sendable {
    var productId: Int
    var quantity: Int = 1
    /// Free text, e.g. the name of the recipe.
    var note: String? = nil
    /// Amounts requested by recipes, separate from the adjustable number of shopping items.
    var recipeAmounts: [String] = []

    var recipeAmountLabel: String? {
        let label = recipeAmounts.filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: " + ")
        return label.isEmpty ? nil : label
    }

    init(productId: Int, quantity: Int = 1, note: String? = nil, recipeAmounts: [String] = []) {
        self.productId = productId; self.quantity = quantity; self.note = note; self.recipeAmounts = recipeAmounts
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        productId = try c.decode(Int.self, forKey: .productId)
        quantity = try c.decodeIfPresent(Int.self, forKey: .quantity) ?? 1
        note = try c.decodeIfPresent(String.self, forKey: .note)
        recipeAmounts = try c.decodeIfPresent([String].self, forKey: .recipeAmounts) ?? []
    }
}

// MARK: - Small helpers shared by the whole app

extension Array {
    /// Kotlin's `zipWithNext`.
    func zipWithNext() -> [(Element, Element)] {
        guard count >= 2 else { return [] }
        return (0..<(count - 1)).map { (self[$0], self[$0 + 1]) }
    }

    subscript(safe index: Int) -> Element? { indices.contains(index) ? self[index] : nil }
}

extension Sequence {
    func distinctBy<K: Hashable>(_ key: (Element) -> K) -> [Element] {
        var seen = Set<K>()
        return filter { seen.insert(key($0)).inserted }
    }
}

extension Array where Element: Hashable {
    func distinct() -> [Element] { distinctBy { $0 } }
}

extension Comparable {
    func clamped(_ lo: Self, _ hi: Self) -> Self { Swift.min(Swift.max(self, lo), hi) }
}

func hypot2(_ dx: Double, _ dy: Double) -> Double { (dx * dx + dy * dy).squareRoot() }
