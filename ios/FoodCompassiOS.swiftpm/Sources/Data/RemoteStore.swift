import Foundation

/// Wire format of GET /api/stores/{id}/data-v2 (the team's AppServer; the old /data has the same shape without stock).
struct RemoteStoreDto: Decodable {
    let store: RemoteStoreInfoDto
    let zones: [RemoteZoneDto]
    let beacons: [RemoteBeaconDto]
    let products: [RemoteProductDto]
    let points: [RemotePointDto]
    let connections: [RemoteConnectionDto]
    let missing: [String]
    /// Deliveries with expiry date and discount (nil = the server sends no stock data: no offers, stock unknown).
    let batches: [RemoteBatchDto]?
    /// Display only: shelf units and walls for the map.
    let shelfUnits: [RemoteShelfUnitDto]
    let walls: [RemoteWallDto]

    enum CodingKeys: String, CodingKey {
        case store, zones, beacons, products, batches, walls
        case shelfUnits = "shelf_units"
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
        batches = try c.decodeIfPresent([RemoteBatchDto].self, forKey: .batches)
        shelfUnits = try c.decodeIfPresent([RemoteShelfUnitDto].self, forKey: .shelfUnits) ?? []
        walls = try c.decodeIfPresent([RemoteWallDto].self, forKey: .walls) ?? []
    }
}

/**
 * One delivery of a product that can still be sold (expired ones are left out by the server), e.g.
 * {"batch_id": 7, "product_id": 1, "expiry_date": "2026-11-30", "quantity": 6, "discount_percent": 35}
 */
struct RemoteBatchDto: Decodable {
    let id: Int
    let productId: Int
    /// nil for a delivery that does not expire; such a delivery is never a near-expiry offer.
    let expiryDate: String?
    let quantity: Int
    let discountPercent: Int?
    enum CodingKeys: String, CodingKey {
        case id = "batch_id", productId = "product_id", expiryDate = "expiry_date", quantity, discountPercent = "discount_percent"
    }
}

struct RemoteShelfUnitDto: Decodable {
    let x: Double
    let y: Double
    let width: Double
    let height: Double
    let label: String?
    let front: String?
}

struct RemoteWallDto: Decodable {
    let x1: Double, y1: Double, x2: Double, y2: Double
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
    let description: String?
    let color: String?
    let areaX: Double?
    let areaY: Double?
    let areaWidth: Double?
    let areaHeight: Double?
    let labelX: Double?
    let labelY: Double?
    enum CodingKeys: String, CodingKey {
        case id = "zone_id", storeId = "store_id", name, startPointId = "start_point_id", x, y, description, color
        case areaX = "area_x", areaY = "area_y", areaWidth = "area_width", areaHeight = "area_height"
        case labelX = "label_x", labelY = "label_y"
    }

    var hasArea: Bool {
        guard let areaX, let areaY, let w = areaWidth, let h = areaHeight else { return false }
        return areaX.isFinite && areaY.isFinite && w > 0 && h > 0 && w.isFinite && h.isFinite
    }
}

/// "#43A047" → 0xFF43A047; grey when missing or invalid.
func zoneColor(_ hex: String?) -> UInt32 {
    guard let hex else { return 0xFF64748B }
    let digits = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
    guard digits.count == 6, let rgb = UInt32(digits, radix: 16) else { return 0xFF64748B }
    return 0xFF000000 | rgb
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
    let keywords: [String]?
    let substitutes: [Int]?
    let pairsWith: [Int]?
    /// New format: sellable stock (expired deliveries excluded). Old format: shelf quantity, not trusted.
    let quantity: Int?
    enum CodingKeys: String, CodingKey {
        case id = "product_id", storeId = "store_id", name, category, price, unit, pickupPointId = "pickup_point_id"
        case keywords, substitutes, pairsWith = "pairs_with", quantity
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
            // The area comes from the server; without one only the anchor is known (no invented rectangles).
            zones: zones.map { z in
                z.hasArea
                    ? Zone(id: String(z.id), name: z.name, color: zoneColor(z.color),
                           x: z.areaX!, y: z.areaY!, width: z.areaWidth!, height: z.areaHeight!,
                           labelX: z.labelX, labelY: z.labelY)
                    : Zone(id: String(z.id), name: z.name, color: zoneColor(z.color),
                           x: z.x, y: z.y, width: 0, height: 0, labelX: z.labelX ?? z.x, labelY: z.labelY ?? z.y)
            },
            shelfUnits: shelfUnits.filter { $0.width > 0 && $0.height > 0 }.map {
                MapRect(x: $0.x, y: $0.y, width: $0.width, height: $0.height, label: $0.label,
                        front: $0.front.flatMap { Side(rawValue: $0.uppercased()) })
            },
            walls: walls.map { Wall(x1: $0.x1, y1: $0.y1, x2: $0.x2, y2: $0.y2) },
            points: mapped,
            connections: missing.contains("navigation_connection") ? []
                : connections.map { Connection(id: $0.id, from: $0.from, to: $0.to, distance: $0.distance) },
            products: products.map {
                Product(id: $0.id, name: $0.name, category: $0.category ?? uncategorized, price: $0.price,
                        unit: $0.unit ?? "", shelfPointId: $0.pickupPointId, keywords: $0.keywords ?? [],
                        pairsWith: $0.pairsWith ?? [], substitutes: $0.substitutes ?? [],
                        // Stock is only trusted from the new response, which also sends the deliveries.
                        stock: batches == nil ? nil : max($0.quantity ?? 0, 0))
            },
            batches: try (batches ?? []).compactMap { b in
                try require(products.contains { $0.id == b.productId }, "Batch \(b.id) has unknown product \(b.productId)")
                guard let expiry = b.expiryDate else { return nil }
                guard let date = Self.isoDay.date(from: expiry) else { throw StoreDataError("Batch \(b.id) has an invalid expiry date") }
                return ProductBatch(id: "S\(b.id)", productId: b.productId, expiryDate: date, quantity: b.quantity,
                                    discountPercent: (b.discountPercent ?? 0).clamped(0, 100))
            },
            beacons: mappedBeacons
        )
    }
}
