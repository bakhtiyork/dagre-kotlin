// SPDX-License-Identifier: MIT
package io.github.bakhtiyork.dagre.internal

import io.github.bakhtiyork.dagre.*

internal fun initialOrder(graph: DagreGraph): List<List<String>> {
    val simple = graph.nodes.filter(graph::isLeaf)
    val max = simple.maxOfOrNull { graph.node(it)?.rank ?: 0 } ?: return emptyList()
    val layers = MutableList(max + 1) { mutableListOf<String>() }
    val visited = hashSetOf<String>()
    simple.sortedBy { graph.node(it)?.rank ?: 0 }.forEach { root ->
        depthFirst(root, visited, { graph.successors(it).orEmpty() }, enter = { id ->
            graph.node(id)?.rank?.takeIf { it in layers.indices }?.let { layers[it] += id }
        })
    }
    return layers
}

/** Weighted crossings between the edges of adjacent layers, where [outgoing] gives each node's out-edges. */
internal fun crossCount(layering: List<IntArray>, outgoing: List<Neighbors>): Int {
    val positions = IntArray(outgoing.size) { -1 }
    var result = 0
    for (layer in 1 until layering.size) result += twoLayerCrossCount(layering[layer - 1], layering[layer], outgoing, positions)
    return result
}

/** [positions] is scratch space, filled with -1 before and after. */
private fun twoLayerCrossCount(north: IntArray, south: IntArray, outgoing: List<Neighbors>, positions: IntArray): Int {
    if (south.isEmpty()) return 0
    south.forEachIndexed { index, node -> positions[node] = index }
    var first = 1
    while (first < south.size) first = first shl 1
    val tree = IntArray(2 * first - 1)
    first--
    var crossings = 0
    north.forEach { node ->
        val edges = outgoing[node]
        val inSouth = edges.nodes.indices.filter { positions[edges.nodes[it]] >= 0 }.toIntArray()
        sortedByKey(inSouth) { positions[edges.nodes[it]] }.forEach { edge ->
            val weight = edges.weights[edge]
            var index = positions[edges.nodes[edge]] + first
            tree[index] += weight
            var sum = 0
            while (index > 0) {
                if (index % 2 == 1) sum += tree[index + 1]
                index = (index - 1) shr 1
                tree[index] += weight
            }
            crossings += weight * sum
        }
    }
    south.forEach { positions[it] = -1 }
    return crossings
}

/**
 * What sorting one layer reads about a subgraph: its children in that layer apart from the border
 * nodes, the edges to them from the neighboring layer, and those children's own subgraphs.
 */
private class LayerSubgraph(
    val movable: IntArray,
    val incoming: List<Neighbors>,
    val nested: List<LayerSubgraph?>,
    val borders: Borders?,
)

/** A subgraph's border nodes in one layer, with the first neighbor of each when both have one. */
private class Borders(val left: Int, val right: Int, val neighbors: Pair<Int, Int>?)

/**
 * Builds the layer graphs that the sweeps sort. [parents] gives each node's parent, with [root]
 * for the top-level nodes.
 */
private class LayerBuilder(private val graph: IndexedGraph, private val parents: IntArray, private val root: Int) {
    /** The order in which the layer being built first mentions each node, or -1. */
    private val seen = IntArray(graph.size) { -1 }

    /**
     * The layer graph of [rank]: its [nodes] under their parents, and an edge to each from every
     * neighbor in [neighbors] with the weights of parallel edges summed. Children are in the order
     * the layer first mentions them, whether as a node, a parent or a neighbor.
     */
    fun build(rank: Int, nodes: List<Int>, neighbors: List<Neighbors>): LayerSubgraph {
        val mentioned = mutableListOf<Int>()
        fun see(node: Int) {
            if (seen[node] < 0) { seen[node] = mentioned.size; mentioned += node }
        }
        val children = hashMapOf<Int, MutableList<Int>>()
        val incoming = hashMapOf<Int, Neighbors>()
        nodes.forEach { node ->
            see(node)
            if (parents[node] != root) see(parents[node])
            children.getOrPut(parents[node]) { mutableListOf() } += node
            neighbors[node].nodes.forEach(::see)
            incoming[node] = neighbors[node].merged()
        }

        fun subgraph(node: Int): LayerSubgraph {
            val label = if (node == root) null else graph.labels[node]
            val left = label?.borderLeft?.get(rank)?.let(graph::indexOf)
            val right = label?.borderRight?.get(rank)?.let(graph::indexOf)
            var movable = sortedByKey(children.getValue(node).toIntArray()) { seen[it] }
            var borders: Borders? = null
            if (left != null && right != null) {
                movable = movable.filter { it != left && it != right }.toIntArray()
                val leftNeighbor = incoming[left]?.nodes?.firstOrNull()
                val rightNeighbor = incoming[right]?.nodes?.firstOrNull()
                borders = Borders(left, right, if (leftNeighbor != null && rightNeighbor != null) leftNeighbor to rightNeighbor else null)
            }
            return LayerSubgraph(
                movable,
                movable.map(incoming::getValue),
                movable.map { if (it in children) subgraph(it) else null },
                borders,
            )
        }

        val result = if (root in children) subgraph(root) else LayerSubgraph(IntArray(0), emptyList(), emptyList(), null)
        mentioned.forEach { seen[it] = -1 }
        return result
    }

    private fun Neighbors.merged(): Neighbors {
        if (nodes.size < 2) return this
        val weightsByNode = linkedMapOf<Int, Int>()
        nodes.forEachIndexed { index, node -> weightsByNode[node] = (weightsByNode[node] ?: 0) + weights[index] }
        return Neighbors(weightsByNode.keys.toIntArray(), weightsByNode.values.toIntArray())
    }
}

/** The left-to-right constraints between subgraphs that one sweep collects, without repeats. */
private class Constraints {
    private val targets = hashMapOf<Int, LinkedHashMap<Int, Int>>()
    private var count = 0

    fun add(source: Int, target: Int) {
        val ofSource = targets.getOrPut(source) { linkedMapOf() }
        if (target !in ofSource) ofSource[target] = count++
    }

    /** Constraints between two of [nodes] in the order they were added, as positions in [nodes]. */
    fun among(nodes: IntArray): List<Pair<Int, Int>> {
        if (nodes.none { it in targets }) return emptyList()
        val positions = hashMapOf<Int, Int>()
        nodes.forEachIndexed { index, node -> positions[node] = index }
        val found = sortedMapOf<Int, Pair<Int, Int>>()
        nodes.forEachIndexed { index, node ->
            targets[node]?.forEach { (target, number) -> positions[target]?.let { found[number] = index to it } }
        }
        return found.values.toList()
    }
}

/** One or more children of a subgraph, as positions among its movable ones, that sort as a unit. */
private class Entry(position: Int, var barycenter: Double?, var weight: Int) {
    var positions = intArrayOf(position)
    var index = position
    var merged = false
}
private class SortResult(val nodes: IntArray, var barycenter: Double? = null, var weight: Int = 0)

private fun sortSubgraph(subgraph: LayerSubgraph, order: IntArray, constraints: Constraints, biasRight: Boolean): SortResult {
    val entries = subgraph.incoming.mapIndexed { index, edges ->
        var sum = 0.0
        var weight = 0
        edges.nodes.forEachIndexed { edge, source ->
            sum += edges.weights[edge] * order[source].toDouble()
            weight += edges.weights[edge]
        }
        Entry(index, if (weight > 0) sum / weight else null, weight)
    }
    val nested = subgraph.nested.mapIndexed { index, child ->
        if (child == null) return@mapIndexed null
        val entry = entries[index]
        val sorted = sortSubgraph(child, order, constraints, biasRight)
        val other = sorted.barycenter
        if (other != null) {
            val own = entry.barycenter
            if (own != null) {
                val total = entry.weight + sorted.weight
                entry.barycenter = (own * entry.weight + other * sorted.weight) / total
                entry.weight = total
            } else { entry.barycenter = other; entry.weight = sorted.weight }
        }
        sorted
    }
    val resolved = resolveConflicts(entries, constraints.among(subgraph.movable))
    val sorted = ArrayList<Int>(subgraph.movable.size + 2)
    subgraph.borders?.let { sorted += it.left }
    sortEntries(resolved, biasRight).forEach { entry ->
        entry.positions.forEach { position ->
            val child = nested[position]
            if (child != null) child.nodes.forEach(sorted::add) else sorted += subgraph.movable[position]
        }
    }
    subgraph.borders?.let { sorted += it.right }
    val result = SortResult(sorted.toIntArray())
    subgraph.borders?.neighbors?.let { (left, right) ->
        result.barycenter = (0.0 + order[left] + order[right]) / 2
        result.weight = 2
    }
    if (result.barycenter == null) {
        var sum = 0.0
        var weight = 0
        resolved.forEach { entry -> entry.barycenter?.let { sum += it * entry.weight; weight += entry.weight } }
        if (weight > 0) { result.barycenter = sum / weight; result.weight = weight }
    }
    return result
}

/** Merges entries whose barycenters contradict [constraints], given as pairs of entry positions. */
private fun resolveConflicts(entries: List<Entry>, constraints: List<Pair<Int, Int>>): List<Entry> {
    // Every entry is then a source, taken from the end, and none merge.
    if (constraints.isEmpty()) return entries.asReversed()
    val indegrees = IntArray(entries.size)
    val incoming = List(entries.size) { mutableListOf<Entry>() }
    val outgoing = List(entries.size) { mutableListOf<Int>() }
    constraints.forEach { (source, target) ->
        indegrees[target]++
        outgoing[source] += target
    }
    val sources = entries.indices.filterTo(mutableListOf()) { indegrees[it] == 0 }
    val result = mutableListOf<Entry>()
    while (sources.isNotEmpty()) {
        val position = sources.removeLast()
        val entry = entries[position]
        result += entry
        incoming[position].asReversed().forEach { source ->
            if (!source.merged && (source.barycenter == null || entry.barycenter == null || source.barycenter!! >= entry.barycenter!!)) {
                var sum = 0.0
                var weight = 0
                if (entry.weight > 0 && entry.barycenter != null) { sum += entry.barycenter!! * entry.weight; weight += entry.weight }
                if (source.weight > 0 && source.barycenter != null) { sum += source.barycenter!! * source.weight; weight += source.weight }
                entry.positions = source.positions + entry.positions
                entry.barycenter = if (weight > 0) sum / weight else null
                entry.weight = weight
                entry.index = minOf(source.index, entry.index)
                source.merged = true
            }
        }
        outgoing[position].forEach { target ->
            incoming[target] += entry
            if (--indegrees[target] == 0) sources += target
        }
    }
    return result.filterNot { it.merged }
}

private fun sortEntries(entries: List<Entry>, biasRight: Boolean): List<Entry> {
    val sortable = entries.filter { it.barycenter != null }.sortedWith { a, b ->
        val byBarycenter = a.barycenter!!.compareTo(b.barycenter!!)
        if (byBarycenter != 0) byBarycenter else if (biasRight) b.index - a.index else a.index - b.index
    }
    val unsortable = entries.filter { it.barycenter == null }.sortedByDescending { it.index }.toMutableList()
    val result = ArrayList<Entry>(entries.size)
    var index = 0
    fun consume() {
        while (unsortable.isNotEmpty() && unsortable.last().index <= index) { result += unsortable.removeLast(); index++ }
    }
    consume()
    sortable.forEach { entry -> index += entry.positions.size; result += entry; consume() }
    return result
}

/** Keeps subgraphs in the order that [nodes], a sorted layer, puts them in. */
private fun addSubgraphConstraints(parents: IntArray, constraints: Constraints, nodes: IntArray) {
    val previous = hashMapOf<Int, Int>()
    nodes.forEach { node ->
        var child = parents[node]
        // Ends at the root, which has no parent and no siblings to keep in order.
        while (parents[child] >= 0) {
            val old = previous.put(parents[child], child)
            if (old != null && old != child) {
                constraints.add(old, child)
                break
            }
            child = parents[child]
        }
    }
}

internal fun order(graph: DagreGraph, custom: ((DagreGraph, List<List<String>>) -> Unit)? = null) {
    val initial = initialOrder(graph)
    if (custom != null) return custom(graph, initial)
    initial.forEach { layer -> layer.forEachIndexed { index, id -> graph.node(id)?.order = index } }

    // The sweeps work on node indices, and the index after the last node is the root of every layer.
    val indexed = IndexedGraph(graph)
    val root = indexed.size
    val parents = IntArray(root + 1) { index -> if (index == root) -1 else graph.parent(indexed.ids[index])?.let(indexed::indexOf) ?: root }
    val incoming = indexed.incoming()
    val outgoing = indexed.outgoing()
    val nodesByRank = indexed.nodesByRank()
    val maximum = nodesByRank.lastIndex
    // Unlike in nodesByRank, a subgraph belongs to every rank it spans.
    val members = List(maximum + 1) { mutableListOf<Int>() }
    indexed.labels.forEachIndexed { index, label ->
        for (rank in (label.minRank ?: label.rank)..(label.maxRank ?: label.rank)) members.getOrNull(rank)?.add(index)
    }
    val builder = LayerBuilder(indexed, parents, root)
    val down = (1..maximum).map { builder.build(it, members[it], incoming) }
    val up = (maximum - 1 downTo 0).map { builder.build(it, members[it], outgoing) }

    val order = IntArray(root) { indexed.labels[it].order }
    var bestCount = Int.MAX_VALUE
    var best = emptyList<IntArray>()
    var noImprovement = 0
    var iteration = 0
    while (noImprovement < 4) {
        val constraints = Constraints()
        val layers = if (iteration % 2 == 1) down else up
        layers.forEach { layer ->
            val sorted = sortSubgraph(layer, order, constraints, iteration % 4 >= 2).nodes
            sorted.forEachIndexed { index, node -> order[node] = index }
            addSubgraphConstraints(parents, constraints, sorted)
        }
        val layering = nodesByRank.map { layer -> sortedByKey(layer) { order[it] } }
        val count = crossCount(layering, outgoing)
        if (count < bestCount) { bestCount = count; best = layering; noImprovement = 0 } else noImprovement++
        iteration++
    }
    best.forEach { layer -> layer.forEachIndexed { index, node -> order[node] = index } }
    indexed.labels.forEachIndexed { index, label -> label.order = order[index] }
}
