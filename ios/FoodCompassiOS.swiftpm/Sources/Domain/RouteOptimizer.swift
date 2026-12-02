import Foundation

/**
 * Walkable graph of the store. As decided in "Store Layout and Navigation Data", routing only
 * reads from_point_id, to_point_id and distance – never the image or product names.
 */
struct StoreGraph {
    struct Edge { let to: Int; let distance: Double }
    private var adjacency: [Int: [Edge]] = [:]

    init(_ connections: [Connection]) {
        for c in connections {
            adjacency[c.from, default: []].append(Edge(to: c.to, distance: c.distance))
            adjacency[c.to, default: []].append(Edge(to: c.from, distance: c.distance))
        }
    }

    var nodes: Set<Int> { Set(adjacency.keys) }
    func neighbours(_ id: Int) -> [Edge] { adjacency[id] ?? [] }

    /// Dijkstra from [source] to every reachable point.
    func shortestPaths(from source: Int) -> ShortestPaths {
        var distance: [Int: Double] = [source: 0]
        var previous: [Int: Int] = [:]
        var queue = MinHeap()
        queue.push(source, 0)
        while let (node, dist) = queue.pop() {
            if dist > (distance[node] ?? .greatestFiniteMagnitude) { continue } // stale entry
            for edge in neighbours(node) {
                let candidate = dist + edge.distance
                if candidate < (distance[edge.to] ?? .greatestFiniteMagnitude) {
                    distance[edge.to] = candidate
                    previous[edge.to] = node
                    queue.push(edge.to, candidate)
                }
            }
        }
        return ShortestPaths(source: source, distance: distance, previous: previous)
    }
}

/// Binary min-heap of (node, priority) for Dijkstra.
private struct MinHeap {
    private var items: [(Int, Double)] = []

    mutating func push(_ node: Int, _ priority: Double) {
        items.append((node, priority))
        var i = items.count - 1
        while i > 0 {
            let parent = (i - 1) / 2
            if items[parent].1 <= items[i].1 { break }
            items.swapAt(parent, i); i = parent
        }
    }

    mutating func pop() -> (Int, Double)? {
        guard !items.isEmpty else { return nil }
        items.swapAt(0, items.count - 1)
        let top = items.removeLast()
        var i = 0
        while true {
            let l = 2 * i + 1, r = l + 1
            var smallest = i
            if l < items.count && items[l].1 < items[smallest].1 { smallest = l }
            if r < items.count && items[r].1 < items[smallest].1 { smallest = r }
            if smallest == i { break }
            items.swapAt(i, smallest); i = smallest
        }
        return top
    }
}

struct ShortestPaths {
    let source: Int
    let distance: [Int: Double]
    let previous: [Int: Int]

    func distanceTo(_ target: Int) -> Double { distance[target] ?? .infinity }

    /// Point ids from [source] to [target] (both included), or nil when unreachable.
    func pathTo(_ target: Int) -> [Int]? {
        guard distance[target] != nil else { return nil }
        var path: [Int] = []
        var current: Int? = target
        while let c = current {
            path.append(c)
            current = c == source ? nil : previous[c]
        }
        return path.reversed()
    }
}

/// Result of ordering a set of shelves: visiting order, total walking distance and full point path.
struct OrderedRoute {
    /// Target point ids in visiting order (start and end not included).
    var order: [Int]
    var distance: Double
    /// Every point the customer walks over, from start to end.
    var path: [Int]
    /// Targets that cannot be reached through the connections table.
    var unreachable: [Int] = []
}

/**
 * Finds the shortest walk that starts at the customer's position, visits every shelf once and
 * (optionally) ends at the checkout – the travelling-salesman problem on the store graph:
 *  - up to [exactLimit] shelves: exact Held–Karp dynamic programming (guaranteed optimal);
 *  - more shelves: nearest-neighbour start improved with 2-opt (fast, near-optimal).
 * Distances between shelves come from Dijkstra on [StoreGraph].
 */
final class RouteOptimizer {
    static let exactLimit = 13
    private let graph: StoreGraph
    private var cache: [Int: ShortestPaths] = [:]

    init(graph: StoreGraph) { self.graph = graph }

    private func paths(_ from: Int) -> ShortestPaths {
        if let cached = cache[from] { return cached }
        let computed = graph.shortestPaths(from: from)
        cache[from] = computed
        return computed
    }

    func distance(_ from: Int, _ to: Int) -> Double { paths(from).distanceTo(to) }

    func optimize(start: Int, targets: [Int], end: Int? = nil) -> OrderedRoute {
        let unique = targets.distinct()
        let reachable = unique.filter { distance(start, $0).isFinite }
        let unreachable = unique.filter { !distance(start, $0).isFinite }
        let ordered: [Int]
        if reachable.count <= 1 { ordered = reachable }
        else if reachable.count <= Self.exactLimit { ordered = heldKarp(start, reachable, end) }
        else { ordered = twoOpt(start, nearestNeighbour(start, reachable), end) }
        var route = evaluate(start: start, order: ordered, end: end)
        route.unreachable = unreachable
        return route
    }

    /// Distance and path of visiting [order] exactly as given (used for the baseline comparisons).
    func evaluate(start: Int, order: [Int], end: Int? = nil) -> OrderedRoute {
        let reachable = order.filter { distance(start, $0).isFinite }
        var stops = [start] + reachable
        if let end, distance(start, end).isFinite { stops.append(end) }
        var path = [start]
        var total = 0.0
        for (a, b) in stops.zipWithNext() {
            total += distance(a, b)
            path += (paths(a).pathTo(b) ?? []).dropFirst()
        }
        let reachableSet = Set(reachable)
        return OrderedRoute(order: reachable, distance: total, path: path, unreachable: order.filter { !reachableSet.contains($0) })
    }

    private func legCost(_ order: [Int], _ start: Int, _ end: Int?) -> Double {
        var total = 0.0
        var current = start
        for t in order { total += distance(current, t); current = t }
        if let end { total += distance(current, end) }
        return total
    }

    // MARK: Exact: Held–Karp, O(2^n · n²)

    private func heldKarp(_ start: Int, _ targets: [Int], _ end: Int?) -> [Int] {
        let n = targets.count
        let full = (1 << n) - 1
        let d = (0..<n).map { i in (0..<n).map { j in distance(targets[i], targets[j]) } }
        let fromStart = (0..<n).map { distance(start, targets[$0]) }
        let toEnd = (0..<n).map { end == nil ? 0 : distance(targets[$0], end!) }

        var dp = [[Double]](repeating: [Double](repeating: .infinity, count: n), count: 1 << n)
        var parent = [[Int]](repeating: [Int](repeating: -1, count: n), count: 1 << n)
        for i in 0..<n { dp[1 << i][i] = fromStart[i] }

        for mask in 1...full {
            for last in 0..<n {
                let cost = dp[mask][last]
                if mask & (1 << last) == 0 || cost == .infinity { continue }
                for next in 0..<n where mask & (1 << next) == 0 {
                    let nextMask = mask | (1 << next)
                    let candidate = cost + d[last][next]
                    if candidate < dp[nextMask][next] {
                        dp[nextMask][next] = candidate
                        parent[nextMask][next] = last
                    }
                }
            }
        }

        var bestLast = 0
        var best = Double.infinity
        for i in 0..<n where dp[full][i] + toEnd[i] < best {
            best = dp[full][i] + toEnd[i]; bestLast = i
        }
        var order: [Int] = []
        var mask = full
        var current = bestLast
        while current != -1 {
            order.insert(targets[current], at: 0)
            let prev = parent[mask][current]
            mask &= ~(1 << current)
            current = prev
        }
        return order
    }

    // MARK: Heuristic for long lists

    private func nearestNeighbour(_ start: Int, _ targets: [Int]) -> [Int] {
        var remaining = targets
        var order: [Int] = []
        var current = start
        while !remaining.isEmpty {
            let index = remaining.indices.min { distance(current, remaining[$0]) < distance(current, remaining[$1]) }!
            let next = remaining.remove(at: index)
            order.append(next); current = next
        }
        return order
    }

    private func twoOpt(_ start: Int, _ initial: [Int], _ end: Int?) -> [Int] {
        var best = initial
        var bestCost = legCost(best, start, end)
        var improved = true
        while improved {
            improved = false
            for i in 0..<(best.count - 1) {
                for k in (i + 1)..<best.count {
                    let candidate = Array(best[0..<i]) + best[i...k].reversed() + Array(best[(k + 1)...])
                    let cost = legCost(candidate, start, end)
                    if cost + 1e-3 < bestCost { best = candidate; bestCost = cost; improved = true }
                }
            }
        }
        return best
    }
}
