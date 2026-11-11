package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.Connection
import java.util.PriorityQueue

/**
 * Walkable graph of the store. As decided in "Store Layout and Navigation Data", routing only
 * reads from_point_id, to_point_id and distance – never the image or product names.
 */
class StoreGraph(connections: List<Connection>) {

    private val adjacency: Map<Int, List<Edge>> = buildMap<Int, MutableList<Edge>> {
        connections.forEach { c ->
            getOrPut(c.from) { mutableListOf() }.add(Edge(c.to, c.distance))
            getOrPut(c.to) { mutableListOf() }.add(Edge(c.from, c.distance))
        }
    }

    val nodes: Set<Int> get() = adjacency.keys

    fun neighbours(pointId: Int): List<Edge> = adjacency[pointId].orEmpty()

    /** Dijkstra from [source] to every reachable point. */
    fun shortestPathsFrom(source: Int): ShortestPaths {
        val distance = HashMap<Int, Float>().apply { put(source, 0f) }
        val previous = HashMap<Int, Int>()
        val queue = PriorityQueue<Pair<Int, Float>>(compareBy { it.second }).apply { add(source to 0f) }

        while (queue.isNotEmpty()) {
            val (node, dist) = queue.poll()!!
            if (dist > (distance[node] ?: Float.MAX_VALUE)) continue // stale queue entry
            for (edge in neighbours(node)) {
                val candidate = dist + edge.distance
                if (candidate < (distance[edge.to] ?: Float.MAX_VALUE)) {
                    distance[edge.to] = candidate
                    previous[edge.to] = node
                    queue.add(edge.to to candidate)
                }
            }
        }
        return ShortestPaths(source, distance, previous)
    }

    data class Edge(val to: Int, val distance: Float)
}

class ShortestPaths(
    val source: Int,
    val distance: Map<Int, Float>,
    private val previous: Map<Int, Int>,
) {
    fun distanceTo(target: Int): Float = distance[target] ?: Float.POSITIVE_INFINITY

    /** Sequence of point ids from [source] to [target] (both included), or null when unreachable. */
    fun pathTo(target: Int): List<Int>? {
        if (target !in distance) return null
        val path = ArrayDeque<Int>()
        var current: Int? = target
        while (current != null) {
            path.addFirst(current)
            current = if (current == source) null else previous[current]
        }
        return path.toList()
    }
}
