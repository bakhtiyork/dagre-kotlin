// SPDX-License-Identifier: MIT
package io.github.bakhtiyork.dagre.internal

import io.github.bakhtiyork.dagre.*

/**
 * The nodes of [graph] numbered in graph order, so passes that visit them many times don't hash
 * node IDs. Reads the graph once: build a new one after the graph's structure or ranks change.
 */
internal class IndexedGraph(private val graph: DagreGraph) {
    val ids: List<String> = graph.nodes
    val labels: List<DagreNodeLabel> = ids.map { graph.node(it)!! }
    private val indices = HashMap<String, Int>(ids.size * 2).also { ids.forEachIndexed { index, id -> it[id] = index } }

    val size: Int get() = ids.size
    fun indexOf(id: String): Int = indices.getValue(id)

    /** Edges into each node, one per edge of the graph. */
    fun incoming(): List<Neighbors> = ids.map { id -> neighbors(graph.inEdges(id).orEmpty()) { it.source } }
    /** Edges out of each node, one per edge of the graph. */
    fun outgoing(): List<Neighbors> = ids.map { id -> neighbors(graph.outEdges(id).orEmpty()) { it.target } }

    private inline fun neighbors(edges: List<Edge>, other: (Edge) -> String) = Neighbors(
        IntArray(edges.size) { indexOf(other(edges[it])) },
        IntArray(edges.size) { graph.edge(edges[it].id)?.weight ?: 1 },
    )

    /** The nodes of each rank, sorted by their order. */
    fun layers(): List<IntArray> = nodesByRank().map { layer -> sortedByKey(layer) { labels[it].order } }

    /** The nodes of each rank, in graph order. */
    fun nodesByRank(): List<IntArray> {
        val layers = List(maxOf(0, (labels.maxOfOrNull { it.rank } ?: -1) + 1)) { mutableListOf<Int>() }
        labels.forEachIndexed { index, label -> if (label.rank >= 0) layers[label.rank] += index }
        return layers.map { it.toIntArray() }
    }
}

/** One end's view of a node's edges: the nodes at the other end, and the edge weights. */
internal class Neighbors(val nodes: IntArray, val weights: IntArray)

/** A copy of [nodes] in ascending order of [key], with ties in their original order. */
internal inline fun sortedByKey(nodes: IntArray, key: (Int) -> Int): IntArray {
    val keys = LongArray(nodes.size) { (key(nodes[it]).toLong() shl 32) or it.toLong() }
    keys.sort()
    return IntArray(nodes.size) { nodes[keys[it].toInt()] }
}
