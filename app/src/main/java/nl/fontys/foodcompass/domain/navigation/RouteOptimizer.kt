package nl.fontys.foodcompass.domain.navigation

/** Result of ordering a set of shelves: visiting order, total walking distance and full point path. */
data class OrderedRoute(
    /** Target point ids in visiting order (start and end not included). */
    val order: List<Int>,
    val distance: Float,
    /** Every point the customer walks over, from start to end. */
    val path: List<Int>,
    /** Targets that cannot be reached through the connections table. */
    val unreachable: List<Int> = emptyList(),
)

/**
 * Finds the shortest walk that starts at the customer's position, visits every shelf once and
 * (optionally) ends at the checkout. This is the travelling-salesman problem on the store graph:
 *  - up to [EXACT_LIMIT] shelves: exact Held–Karp dynamic programming (guaranteed optimal);
 *  - more shelves: nearest-neighbour start improved with 2-opt (fast, near-optimal).
 * Distances between shelves come from Dijkstra on [StoreGraph].
 */
class RouteOptimizer(private val graph: StoreGraph) {

    private val cache = HashMap<Int, ShortestPaths>()

    private fun paths(from: Int): ShortestPaths = cache.getOrPut(from) { graph.shortestPathsFrom(from) }

    fun distance(from: Int, to: Int): Float = paths(from).distanceTo(to)

    fun optimize(start: Int, targets: Collection<Int>, end: Int? = null): OrderedRoute {
        val (reachable, unreachable) = targets.distinct().partition { distance(start, it).isFinite() }
        val ordered = when {
            reachable.size <= 1 -> reachable
            reachable.size <= EXACT_LIMIT -> heldKarp(start, reachable, end)
            else -> twoOpt(start, nearestNeighbour(start, reachable), end)
        }
        return evaluate(start, ordered, end).copy(unreachable = unreachable)
    }

    /** Distance and path of visiting [order] exactly as given (used for the baseline comparisons). */
    fun evaluate(start: Int, order: List<Int>, end: Int? = null): OrderedRoute {
        val reachable = order.filter { distance(start, it).isFinite() }
        val stops = buildList {
            add(start)
            addAll(reachable)
            if (end != null && distance(start, end).isFinite()) add(end)
        }
        val path = mutableListOf(start)
        var total = 0f
        for ((a, b) in stops.zipWithNext()) {
            total += distance(a, b)
            path += paths(a).pathTo(b).orEmpty().drop(1)
        }
        return OrderedRoute(reachable, total, path, unreachable = order - reachable.toSet())
    }

    private fun legCost(order: List<Int>, start: Int, end: Int?): Float {
        var total = 0f
        var current = start
        for (t in order) {
            total += distance(current, t); current = t
        }
        if (end != null) total += distance(current, end)
        return total
    }

    // --- Exact: Held–Karp, O(2^n · n²) ----------------------------------------------------------

    private fun heldKarp(start: Int, targets: List<Int>, end: Int?): List<Int> {
        val n = targets.size
        val full = (1 shl n) - 1
        val d = Array(n) { i -> FloatArray(n) { j -> distance(targets[i], targets[j]) } }
        val fromStart = FloatArray(n) { distance(start, targets[it]) }
        val toEnd = FloatArray(n) { if (end == null) 0f else distance(targets[it], end) }

        val dp = Array(1 shl n) { FloatArray(n) { Float.POSITIVE_INFINITY } }
        val parent = Array(1 shl n) { IntArray(n) { -1 } }
        for (i in 0 until n) dp[1 shl i][i] = fromStart[i]

        for (mask in 1..full) {
            for (last in 0 until n) {
                val cost = dp[mask][last]
                if ((mask and (1 shl last)) == 0 || cost == Float.POSITIVE_INFINITY) continue
                for (next in 0 until n) {
                    if ((mask and (1 shl next)) != 0) continue
                    val nextMask = mask or (1 shl next)
                    val candidate = cost + d[last][next]
                    if (candidate < dp[nextMask][next]) {
                        dp[nextMask][next] = candidate
                        parent[nextMask][next] = last
                    }
                }
            }
        }

        var bestLast = 0
        var best = Float.POSITIVE_INFINITY
        for (i in 0 until n) {
            val total = dp[full][i] + toEnd[i]
            if (total < best) { best = total; bestLast = i }
        }

        val order = ArrayDeque<Int>()
        var mask = full
        var current = bestLast
        while (current != -1) {
            order.addFirst(targets[current])
            val prev = parent[mask][current]
            mask = mask and (1 shl current).inv()
            current = prev
        }
        return order.toList()
    }

    // --- Heuristic for long lists ----------------------------------------------------------------

    private fun nearestNeighbour(start: Int, targets: List<Int>): List<Int> {
        val remaining = targets.toMutableList()
        val order = mutableListOf<Int>()
        var current = start
        while (remaining.isNotEmpty()) {
            val next = remaining.minBy { distance(current, it) }
            order += next; remaining -= next; current = next
        }
        return order
    }

    private fun twoOpt(start: Int, initial: List<Int>, end: Int?): List<Int> {
        var best = initial
        var bestCost = legCost(best, start, end)
        var improved = true
        while (improved) {
            improved = false
            for (i in 0 until best.size - 1) {
                for (k in i + 1 until best.size) {
                    val candidate = best.subList(0, i) + best.subList(i, k + 1).reversed() + best.subList(k + 1, best.size)
                    val cost = legCost(candidate, start, end)
                    if (cost + 1e-3f < bestCost) {
                        best = candidate; bestCost = cost; improved = true
                    }
                }
            }
        }
        return best
    }

    companion object {
        const val EXACT_LIMIT = 13
    }
}
