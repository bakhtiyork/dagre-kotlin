// SPDX-License-Identifier: MIT
package io.github.bakhtiyork.dagre.internal

import io.github.bakhtiyork.dagre.*

internal fun rank(graph: DagreGraph, algorithm: RankingAlgorithm, custom: ((DagreGraph) -> Unit)?) {
    if (custom != null) return custom(graph)
    when (algorithm) {
        RankingAlgorithm.LONGEST_PATH -> longestPath(graph)
        RankingAlgorithm.TIGHT_TREE -> { longestPath(graph); feasibleTree(RankGraph(graph)) }
        RankingAlgorithm.NETWORK_SIMPLEX -> networkSimplex(graph)
        RankingAlgorithm.NONE -> Unit
    }
}

internal fun longestPath(graph: DagreGraph) {
    val visited = hashSetOf<String>()
    graph.sources.forEach { source ->
        depthFirst(source, visited, { graph.successors(it).orEmpty() }, leave = { id ->
            graph.node(id)?.rank = graph.outEdges(id).orEmpty().minOfOrNull { edge ->
                (graph.node(edge.target)?.rank ?: 0) - (graph.edge(edge.id)?.minLength ?: 1)
            } ?: 0
        })
    }
}

/** A graph's nodes and edges by index, for the passes that go over them many times. Ranks stay in the labels. */
private class RankGraph(graph: DagreGraph) {
    private val indexed = IndexedGraph(graph)
    private val edges = graph.edges
    val labels = indexed.labels
    val edgeCount: Int get() = edges.size
    val sources = IntArray(edges.size) { indexed.indexOf(edges[it].source) }
    val targets = IntArray(edges.size) { indexed.indexOf(edges[it].target) }
    val minLengths = IntArray(edges.size) { graph.edge(edges[it].id)!!.minLength }
    val weights = IntArray(edges.size) { graph.edge(edges[it].id)!!.weight }
    /** The edges at each node: those into it, then those out of it. */
    val edgesAt = List(labels.size) { mutableListOf<Int>() }.also { lists ->
        targets.forEachIndexed { edge, node -> lists[node] += edge }
        sources.forEachIndexed { edge, node -> lists[node] += edge }
    }.map { it.toIntArray() }

    fun slack(edge: Int): Int = labels[targets[edge]].rank - labels[sources[edge]].rank - minLengths[edge]
    fun otherEnd(edge: Int, node: Int): Int = if (sources[edge] == node) targets[edge] else sources[edge]
    fun comesFirst(edge: Int): Boolean = edges[edge].source <= edges[edge].target
}

/** Shifts ranks until edges without slack connect the graph, and returns the ones that span it. */
private fun feasibleTree(graph: RankGraph): List<Int> {
    if (graph.labels.isEmpty()) return emptyList()
    val treeEdges = mutableListOf<Int>()
    val treeNodes = mutableListOf(0)
    val inTree = BooleanArray(graph.labels.size).also { it[0] = true }
    // The path being followed, and how many edges have been tried at each node on it.
    val path = IntArray(graph.labels.size)
    val tried = IntArray(graph.labels.size)
    fun growTightTree() {
        treeNodes.toIntArray().forEach { start ->
            var depth = 0
            path[0] = start
            tried[0] = 0
            while (depth >= 0) {
                val node = path[depth]
                if (tried[depth] == graph.edgesAt[node].size) { depth--; continue }
                val edge = graph.edgesAt[node][tried[depth]++]
                val other = graph.otherEnd(edge, node)
                if (!inTree[other] && graph.slack(edge) == 0) {
                    inTree[other] = true
                    treeNodes += other
                    treeEdges += edge
                    depth++
                    path[depth] = other
                    tried[depth] = 0
                }
            }
        }
    }
    growTightTree()
    while (treeNodes.size < graph.labels.size) {
        var closest = -1
        for (edge in 0 until graph.edgeCount) {
            if (inTree[graph.sources[edge]] != inTree[graph.targets[edge]] && (closest < 0 || graph.slack(edge) < graph.slack(closest))) closest = edge
        }
        if (closest < 0) break
        val delta = if (inTree[graph.sources[closest]]) graph.slack(closest) else -graph.slack(closest)
        treeNodes.forEach { graph.labels[it].rank += delta }
        growTightTree()
    }
    return treeEdges
}

internal fun networkSimplex(graph: DagreGraph) {
    // Shares its node labels with the graph, so ranking it ranks the graph.
    val simplified = simplify(graph)
    if (simplified.nodeCount == 0) return
    longestPath(simplified)
    val indexed = RankGraph(simplified)
    val tree = SpanningTree(indexed, feasibleTree(indexed))
    while (true) {
        val leave = tree.edges.firstOrNull { tree.cutValues[it] < 0 } ?: break
        val enter = tree.enterEdge(leave) ?: break
        tree.exchange(leave, enter)
        tree.updateRanks()
    }
}

/** A spanning tree of [graph] rooted at its first node, with the cut value of every tree edge. */
private class SpanningTree(private val graph: RankGraph, treeEdges: List<Int>) {
    /**
     * The edge that stands for each edge in the tree. It is the edge itself, unless the graph also
     * has the opposite edge (a cycle that was left in): the tree is undirected, so those two share one.
     */
    private val treeEdge = IntArray(graph.edgeCount) { it }
    private val opposite = IntArray(graph.edgeCount) { -1 }
    init {
        val byEnds = HashMap<Pair<Int, Int>, Int>()
        for (edge in 0 until graph.edgeCount) {
            byEnds[graph.sources[edge] to graph.targets[edge]] = edge
            val other = byEnds[graph.targets[edge] to graph.sources[edge]] ?: continue
            opposite[edge] = other
            opposite[other] = edge
            val shared = if (graph.comesFirst(edge)) edge else other
            treeEdge[edge] = shared
            treeEdge[other] = shared
        }
    }

    /** Tree edges, oldest first. */
    val edges = treeEdges.mapTo(mutableListOf()) { treeEdge[it] }
    val cutValues = IntArray(graph.edgeCount)
    private val inTree = BooleanArray(graph.edgeCount).also { flags -> edges.forEach { flags[it] = true } }
    private val edgesAt = List(graph.labels.size) { mutableListOf<Int>() }.also { lists ->
        edges.forEach { lists[graph.sources[it]] += it; lists[graph.targets[it]] += it }
    }

    /** Nodes with parents before children and every subtree in one run, starting at [positions] and [sizes] long. */
    private val order = IntArray(graph.labels.size)
    private var reached = 0
    private val positions = IntArray(graph.labels.size) { -1 }
    private val sizes = IntArray(graph.labels.size)
    /** The tree edge to each node's parent, or -1. */
    private val parentEdges = IntArray(graph.labels.size) { -1 }

    init { update() }

    fun exchange(leave: Int, enter: Int) {
        edges.remove(leave)
        inTree[leave] = false
        edgesAt[graph.sources[leave]].remove(leave)
        edgesAt[graph.targets[leave]].remove(leave)
        val added = treeEdge[enter]
        edges += added
        inTree[added] = true
        edgesAt[graph.sources[added]] += added
        edgesAt[graph.targets[added]] += added
        update()
    }

    private fun update() {
        val stack = IntArray(order.size)
        var depth = 1
        reached = 0
        while (depth > 0) {
            val node = stack[--depth]
            positions[node] = reached
            order[reached++] = node
            sizes[node] = 1
            edgesAt[node].forEach { edge ->
                if (edge != parentEdges[node]) {
                    val child = graph.otherEnd(edge, node)
                    parentEdges[child] = edge
                    stack[depth++] = child
                }
            }
        }
        for (index in reached - 1 downTo 1) {
            val child = order[index]
            sizes[parent(child)] += sizes[child]
            cutValues[parentEdges[child]] = cutValue(child)
        }
    }

    private fun parent(node: Int): Int = graph.otherEnd(parentEdges[node], node)

    /** The graph's edge from [node] to its parent, or if it has none, the one from its parent. */
    private fun edgeToParent(node: Int): Int {
        val edge = parentEdges[node]
        return if (graph.sources[edge] != node && opposite[edge] >= 0) opposite[edge] else edge
    }

    /** The cut value of the edge between [child] and its parent, given those of the edges below it. */
    private fun cutValue(child: Int): Int {
        val parent = parent(child)
        val base = edgeToParent(child)
        val childIsTail = graph.sources[base] == child
        var cut = graph.weights[base]
        graph.edgesAt[child].forEach { edge ->
            if (graph.otherEnd(edge, child) == parent) return@forEach
            val pointsToHead = (graph.sources[edge] == child) == childIsTail
            cut += if (pointsToHead) graph.weights[edge] else -graph.weights[edge]
            if (inTree[treeEdge[edge]]) cut += if (pointsToHead) -cutValues[treeEdge[edge]] else cutValues[treeEdge[edge]]
        }
        return cut
    }

    /** The edge with the least slack that reconnects the tree, the other way across the cut, without [leave]. */
    fun enterEdge(leave: Int): Int? {
        val flip = parentEdges[graph.targets[leave]] == leave
        val tail = if (flip) graph.targets[leave] else graph.sources[leave]
        val below = positions[tail] until positions[tail] + sizes[tail]
        var best: Int? = null
        for (edge in 0 until graph.edgeCount) {
            val source = positions[graph.sources[edge]]
            val target = positions[graph.targets[edge]]
            if (source < 0 || target < 0 || (source in below) != flip || (target in below) == flip) continue
            if (best == null || graph.slack(edge) < graph.slack(best)) best = edge
        }
        return best
    }

    /** Gives every node the rank that makes the edge to its parent tight. */
    fun updateRanks() {
        for (index in 1 until reached) {
            val node = order[index]
            val edge = edgeToParent(node)
            val length = if (graph.sources[edge] == node) -graph.minLengths[edge] else graph.minLengths[edge]
            graph.labels[node].rank = graph.labels[parent(node)].rank + length
        }
    }
}
