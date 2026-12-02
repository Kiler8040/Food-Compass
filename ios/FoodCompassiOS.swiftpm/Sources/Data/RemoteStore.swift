import Foundation

/// Wire format of GET /api/stores/{id}/data (the team's StoreServer).
struct RemoteStoreDto: Decodable {
    let store: RemoteStoreInfoDto
    let zones: [RemoteZoneDto]
    let beacons: [RemoteBeaconDto]
    let products: [RemoteProductDto]
    let points: [RemotePointDto]
    let connections: [RemoteConnectionDto]
    let missing: [String]
    /// Optional: near-expiry stock. Without it the app shows its own sample offers (SampleDeals).
    let batches: [RemoteBatchDto]

    enum CodingKeys: String, CodingKey {
        case store, zones, beacons, products, batches
        case points = "navigation_points"
        case connections = "navigation_connections"
        case missing = "_missing"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        store = try c.decode(RemoteStoreInfoDto.self, forKey: .store)
        zones = try c.decode([RemoteZoneDto].self, forKey: .zones)
        beacons = try c.decode([RemoteBeaconDto].self, forKey: .beacons)
        products = try c.decode([RemoteProductDto].self, forKey: .products)
        points = try c.decode([RemotePointDto].self, forKey: .points)
        connections = try c.decodeIfPresent([RemoteConnectionDto].self, forKey: .connections) ?? []
        // The server has sent both a list of names and a plain count (0) here.
        missing = (try? c.decodeIfPresent([String].self, forKey: .missing)) ?? []
        batches = try c.decodeIfPresent([RemoteBatchDto].self, forKey: .batches) ?? []
    }
}

/**
 * Proposed contract for the server team (one row per delivery of a product), e.g.
 * {"batch_id": 7, "product_id": 1, "expiry_date": "2026-11-30", "quantity": 6, "discount_percent": 35}
 */
struct RemoteBatchDto: Decodable {
    let id: Int
    let productId: Int
    let expiryDate: String
    let quantity: Int
    let discountPercent: Int?
    enum CodingKeys: String, CodingKey {
        case id = "batch_id", productId = "product_id", expiryDate = "expiry_date", quantity, discountPercent = "discount_percent"
    }
}

struct RemoteStoreInfoDto: Decodable {
    let id: Int
    let name: String
    let width: Double
    let height: Double
    enum CodingKeys: String, CodingKey {
        case id = "store_id", name, width = "storedimension_x", height = "storedimension_y"
    }
}

struct RemoteZoneDto: Decodable {
    let id: Int
    let storeId: Int
    let name: String
    let startPointId: Int
    let x: Double
    let y: Double
    enum CodingKeys: String, CodingKey {
        case id = "zone_id", storeId = "store_id", name, startPointId = "start_point_id", x, y
    }
}

struct RemoteBeaconDto: Decodable {
    let id: Int
    let storeId: Int
    let uuid: String
    let major: Int
    let minor: Int
    let zoneId: Int
    enum CodingKeys: String, CodingKey {
        case id = "beacon_id", storeId = "store_id", uuid, major, minor, zoneId = "zone_id"
    }
}

struct RemotePointDto: Decodable {
    let id: Int
    let storeId: Int
    let type: String
    let x: Double
    let y: Double
    let zoneId: Int?
    enum CodingKeys: String, CodingKey {
        case id = "point_id", storeId = "store_id", type = "point_type", x, y, zoneId = "zone_id"
    }
}

struct RemoteConnectionDto: Decodable {
    let id: Int
    let from: Int
    let to: Int
    let distance: Double
    let storeId: Int?
    enum CodingKeys: String, CodingKey {
        case id = "connection_id", from = "from_point_id", to = "to_point_id", distance, storeId = "store_id"
    }
}

struct RemoteProductDto: Decodable {
    let id: Int
    let storeId: Int
    let name: String
    let category: String?
    let price: Double
    let unit: String?
    let pickupPointId: Int
    enum CodingKeys: String, CodingKey {
        case id = "product_id", storeId = "store_id", name, category, price, unit, pickupPointId = "pickup_point_id"
    }
}

struct StoreDataError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

private func require(_ condition: Bool, _ message: @autoclosure () -> String) throws {
    if !condition { throw StoreDataError(message()) }
}

extension RemoteStoreDto {
    /// "yyyy-MM-dd" in the phone's time zone, so "expires today" matches the local day.
    static let isoDay: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    func toDomain() throws -> Store {
        try require(store.width > 0 && store.height > 0 && store.width.isFinite && store.height.isFinite, "Invalid store dimensions")
        try require(zones.allSatisfy { $0.storeId == store.id } && beacons.allSatisfy { $0.storeId == store.id } &&
                    products.allSatisfy { $0.storeId == store.id } && points.allSatisfy { $0.storeId == store.id } &&
                    connections.allSatisfy { $0.storeId == nil || $0.storeId == store.id },
                    "Store response contains records from another store")
        try require(Set(zones.map(\.id)).count == zones.count, "Duplicate zone IDs")
        try require(Set(zones.map(\.startPointId)).count == zones.count, "Duplicate zone start points")
        let zonesById = Dictionary(zones.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let zoneByStart = Dictionary(zones.map { ($0.startPointId, $0) }, uniquingKeysWith: { a, _ in a })

        let mapped: [MapPoint] = try points.map { p in
            try require((0...store.width).contains(p.x) && (0...store.height).contains(p.y), "Point \(p.id) is outside the store")
            let kind = p.type.lowercased()
            let type: PointType
            switch kind {
            case "entrance": type = .entrance
            // The route planner ends at CHECKOUT. The server labels its end point EXIT.
            case "exit", "checkout": type = .checkout
            case "shelf": type = .shelf
            case "beacon": type = .beacon
            case "junction": type = .junction
            default: throw StoreDataError("Unknown navigation point type: \(p.type)")
            }
            var zone: RemoteZoneDto? = zoneByStart[p.id]
            if let zid = p.zoneId {
                guard let z = zonesById[zid] else { throw StoreDataError("Unknown zone \(zid)") }
                zone = z
            }
            let name: String
            switch kind {
            case "exit": name = "Exit"
            case "checkout": name = "Checkout"
            case "entrance": name = "Entrance"
            case "shelf": name = "Pickup point \(p.id)"
            case "junction": name = zone?.name ?? "Walkway"
            default: name = zone?.name ?? "Point \(p.id)"
            }
            return MapPoint(id: p.id, type: type, name: name, x: p.x, y: p.y, zoneId: zone.map { String($0.id) })
        }
        let entrances = mapped.filter { $0.type == .entrance }
        let checkouts = mapped.filter { $0.type == .checkout }
        guard entrances.count == 1, let entrance = entrances.first else { throw StoreDataError("Store must provide one entrance") }
        guard checkouts.count == 1, let checkout = checkouts.first else { throw StoreDataError("Store must provide one exit or checkout") }
        let majors = beacons.map(\.major).distinct()
        try require(majors.count <= 1, "Store has inconsistent beacon major numbers")
        let mappedBeacons: [Beacon] = try beacons.map { b in
            guard let zone = zonesById[b.zoneId] else { throw StoreDataError("Beacon \(b.id) has unknown zone \(b.zoneId)") }
            // The beacon's position comes from zones.start_point_id, not from the beacon record itself.
            return Beacon(id: b.id, uuid: b.uuid, major: b.major, minor: b.minor, zoneId: String(zone.id), pointId: zone.startPointId)
        }
        return Store(
            id: store.id, name: store.name, address: "",
            width: store.width, height: store.height,
            entrancePointId: entrance.id, checkoutPointId: checkout.id,
            beaconMajor: majors.count == 1 ? majors[0] : store.id,
            // Only a zone anchor is known; do not invent coverage rectangles.
            zones: zones.map { Zone(id: String($0.id), name: $0.name, color: 0xFF64748B,
                                    x: $0.x, y: $0.y, width: 0, height: 0, labelX: $0.x, labelY: $0.y) },
            points: mapped,
            connections: missing.contains("navigation_connection") ? []
                : connections.map { Connection(id: $0.id, from: $0.from, to: $0.to, distance: $0.distance) },
            products: products.map {
                Product(id: $0.id, name: $0.name, category: $0.category ?? "Uncategorized", price: $0.price,
                        unit: $0.unit ?? "", shelfPointId: $0.pickupPointId, keywords: [], pairsWith: [])
            },
            batches: try batches.map { b in
                try require(products.contains { $0.id == b.productId }, "Batch \(b.id) has unknown product \(b.productId)")
                guard let date = Self.isoDay.date(from: b.expiryDate) else { throw StoreDataError("Batch \(b.id) has an invalid expiry date") }
                return ProductBatch(id: "S\(b.id)", productId: b.productId, expiryDate: date, quantity: b.quantity,
                                    discountPercent: (b.discountPercent ?? 0).clamped(0, 100))
            },
            beacons: mappedBeacons
        )
    }
}
