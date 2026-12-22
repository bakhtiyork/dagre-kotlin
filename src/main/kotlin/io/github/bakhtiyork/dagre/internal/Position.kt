// SPDX-License-Identifier: MIT
package io.github.bakhtiyork.dagre.internal

import io.github.bakhtiyork.dagre.*
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Pairs of nodes that mustn't share a block, by index. */
private class Conflicts(private val nodeCount: Int) {
    private val pairs = hashSetOf<Long>()
    private fun key(first: Int, second: Int) = min(first, second).toLong() * nodeCount + max(first, second)
    fun add(first: Int, second: Int) { pairs += key(first, second) }
    fun has(first: Int, second: Int): Boolean = pairs.isNotEmpty() && key(first, second) in pairs
}

internal fun position(graph: DagreGraph, nodeSeparation: Double, edgeSeparation: Double, rankSeparation: Double, alignment: Alignment?) {
    val simple = asNonCompoundGraph(graph)
    val indexed = IndexedGraph(simple)
    val layering = indexed.layers()
    var previousY = 0.0
    layering.forEach { layer ->
        val height = layer.maxOfOrNull { indexed.labels[it].height } ?: 0.0
        layer.forEach { indexed.labels[it].y = previousY + height / 2 }
        previousY += height + rankSeparation
    }
    positionX(simple, indexed, layering, nodeSeparation, edgeSeparation, alignment)
}

private fun positionX(
    graph: DagreGraph,
    indexed: IndexedGraph,
    layering: List<IntArray>,
    nodeSeparation: Double,
    edgeSeparation: Double,
    requested: Alignment?,
) {
    val labels = indexed.labels
    val predecessors = indexed.ids.map { id -> graph.predecessors(id).orEmpty().map(indexed::indexOf).toIntArray() }
    val successors = indexed.ids.map { id -> graph.successors(id).orEmpty().map(indexed::indexOf).toIntArray() }
    val conflicts = Conflicts(indexed.size)
    findType1Conflicts(labels, predecessors, layering, conflicts)
    findType2Conflicts(labels, predecessors, layering, conflicts)
    val placed = layering.flatMap { it.asList() }.toIntArray()
    if (placed.isEmpty()) return
    // One x-coordinate per node for each alignment: up-left, up-right, down-left and down-right.
    val all = listOf(true, false).flatMap { up ->
        val vertical = if (up) layering else layering.asReversed()
        listOf(true, false).map { left ->
            val adjusted = if (left) vertical else vertical.map { it.reversedArray() }
            val roots = verticalAlignment(adjusted, conflicts, if (up) predecessors else successors)
            val xs = horizontalCompaction(labels, adjusted, roots, !left, nodeSeparation, edgeSeparation)
            if (!left) placed.forEach { xs[it] = -xs[it] }
            xs
        }
    }
    val narrowest = all.minBy { xs -> placed.maxOf { xs[it] + labels[it].width / 2 } - placed.minOf { xs[it] - labels[it].width / 2 } }
    val targetMin = placed.minOf { narrowest[it] }
    val targetMax = placed.maxOf { narrowest[it] }
    all.forEachIndexed { index, xs ->
        val delta = if (index % 2 == 0) targetMin - placed.minOf { xs[it] } else targetMax - placed.maxOf { xs[it] }
        if (delta != 0.0) placed.forEach { xs[it] += delta }
    }
    val preferred = when (requested) {
        Alignment.UP_LEFT -> all[0]
        Alignment.UP_RIGHT -> all[1]
        Alignment.DOWN_LEFT -> all[2]
        Alignment.DOWN_RIGHT -> all[3]
        null -> null
    }
    val values = DoubleArray(4)
    placed.forEach { node ->
        labels[node].x = if (preferred != null) preferred[node] else {
            all.forEachIndexed { index, xs -> values[index] = xs[node] }
            values.sort()
            (values[1] + values[2]) / 2
        }
    }
}

private fun findType1Conflicts(labels: List<DagreNodeLabel>, predecessors: List<IntArray>, layering: List<IntArray>, conflicts: Conflicts) {
    for (rank in 1 until layering.size) {
        val north = layering[rank - 1]
        val south = layering[rank]
        var previous = 0
        var scan = 0
        south.forEachIndexed { index, node ->
            val other = if (labels[node].dummy != null) predecessors[node].firstOrNull { labels[it].dummy != null } else null
            val next = other?.let { labels[it].order } ?: north.size
            if (other != null || index == south.lastIndex) {
                for (position in scan..index) {
                    val current = south[position]
                    predecessors[current].forEach { predecessor ->
                        val predecessorPosition = labels[predecessor].order
                        if ((predecessorPosition < previous || next < predecessorPosition) &&
                            !(labels[predecessor].dummy != null && labels[current].dummy != null)
                        ) conflicts.add(predecessor, current)
                    }
                }
                scan = index + 1
                previous = next
            }
        }
    }
}

private fun findType2Conflicts(labels: List<DagreNodeLabel>, predecessors: List<IntArray>, layering: List<IntArray>, conflicts: Conflicts) {
    fun scan(south: IntArray, start: Int, end: Int, previous: Int, next: Int) {
        for (index in start until end) {
            val node = south[index]
            if (labels[node].dummy != null) predecessors[node].forEach { predecessor ->
                val label = labels[predecessor]
                if (label.dummy != null && (label.order < previous || label.order > next)) conflicts.add(predecessor, node)
            }
        }
    }
    for (rank in 1 until layering.size) {
        val north = layering[rank - 1]
        val south = layering[rank]
        var previousNorth = -1
        var nextNorth = 0
        var southPosition = 0
        // Scanning the rest of the layer again from the same place finds the same conflicts.
        var scanned: Pair<Int, Int>? = null
        south.forEachIndexed { lookahead, node ->
            if (labels[node].dummy == DummyType.BORDER) {
                predecessors[node].firstOrNull()?.let { predecessor ->
                    nextNorth = labels[predecessor].order
                    scan(south, southPosition, lookahead, previousNorth, nextNorth)
                    southPosition = lookahead
                    previousNorth = nextNorth
                }
            }
            val rest = southPosition to nextNorth
            if (scanned != rest) {
                scanned = rest
                scan(south, southPosition, south.size, nextNorth, north.size)
            }
        }
    }
}

/** Aligns nodes with their median neighbors into blocks. Gives each node's block root, or -1 outside [layering]. */
private fun verticalAlignment(layering: List<IntArray>, conflicts: Conflicts, neighborsOf: List<IntArray>): IntArray {
    val roots = IntArray(neighborsOf.size) { -1 }
    val alignments = IntArray(neighborsOf.size) { -1 }
    val positions = IntArray(neighborsOf.size)
    layering.forEach { layer -> layer.forEachIndexed { index, node -> roots[node] = node; alignments[node] = node; positions[node] = index } }
    layering.forEach { layer ->
        var previous = -1
        layer.forEach { node ->
            val neighbors = sortedByKey(neighborsOf[node]) { positions[it] }
            if (neighbors.isNotEmpty()) {
                val middle = (neighbors.size - 1) / 2.0
                for (index in floor(middle).toInt()..ceil(middle).toInt()) {
                    val neighbor = neighbors[index]
                    val position = positions[neighbor]
                    if (alignments[node] == node && previous < position && roots[neighbor] >= 0 && !conflicts.has(node, neighbor)) {
                        alignments[neighbor] = node
                        alignments[node] = roots[neighbor]
                        roots[node] = roots[neighbor]
                        previous = position
                    }
                }
            }
        }
    }
    return roots
}

/** Block roots, with an edge between blocks that are next to each other in some layer. Lists are in insertion order. */
private class BlockGraph(nodeCount: Int) {
    val nodes = mutableListOf<Int>()
    val sources = mutableListOf<Int>()
    val targets = mutableListOf<Int>()
    val separations = mutableListOf<Double>()
    val incoming = List(nodeCount) { ArrayList<Int>(0) }
    val outgoing = List(nodeCount) { ArrayList<Int>(0) }
}

private fun horizontalCompaction(
    labels: List<DagreNodeLabel>,
    layering: List<IntArray>,
    roots: IntArray,
    reverseSeparation: Boolean,
    nodeSeparation: Double,
    edgeSeparation: Double,
): DoubleArray {
    val blocks = BlockGraph(roots.size)
    val added = BooleanArray(roots.size)
    layering.forEach { layer ->
        layer.forEachIndexed { index, node ->
            val root = roots[node]
            if (!added[root]) { added[root] = true; blocks.nodes += root }
            if (index == 0) return@forEachIndexed
            val previous = layer[index - 1]
            val previousRoot = roots[previous]
            val separation = separation(labels[node], labels[previous], reverseSeparation, nodeSeparation, edgeSeparation)
            val edge = blocks.outgoing[previousRoot].firstOrNull { blocks.targets[it] == root }
            if (edge != null) blocks.separations[edge] = max(separation, blocks.separations[edge])
            else {
                blocks.outgoing[previousRoot] += blocks.targets.size
                blocks.incoming[root] += blocks.targets.size
                blocks.sources += previousRoot
                blocks.targets += root
                blocks.separations += max(separation, 0.0)
            }
        }
    }
    val xs = DoubleArray(roots.size)
    val visited = BooleanArray(roots.size)
    val stack = ArrayDeque(blocks.nodes)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (visited[node]) {
            xs[node] = blocks.incoming[node].maxOfOrNull { xs[blocks.sources[it]] + blocks.separations[it] } ?: 0.0
        } else {
            visited[node] = true; stack += node; blocks.incoming[node].forEach { stack += blocks.sources[it] }
        }
    }
    visited.fill(false)
    stack.addAll(blocks.nodes)
    val excludedBorder = if (reverseSeparation) BorderType.LEFT else BorderType.RIGHT
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (visited[node]) {
            val minimum = blocks.outgoing[node].minOfOrNull { xs[blocks.targets[it]] - blocks.separations[it] }
            if (minimum != null && minimum.isFinite() && labels[node].borderType != excludedBorder) xs[node] = max(xs[node], minimum)
        } else {
            visited[node] = true; stack += node; blocks.outgoing[node].forEach { stack += blocks.targets[it] }
        }
    }
    layering.forEach { layer -> layer.forEach { xs[it] = xs[roots[it]] } }
    return xs
}

private fun separation(
    currentLabel: DagreNodeLabel,
    previousLabel: DagreNodeLabel,
    reverse: Boolean,
    nodeSeparation: Double,
    edgeSeparation: Double,
): Double {
    var result = currentLabel.width / 2
    var delta = when (currentLabel.labelPosition) {
        LabelPosition.LEFT -> -currentLabel.width / 2
        LabelPosition.RIGHT -> currentLabel.width / 2
        else -> 0.0
    }
    if (delta != 0.0) result += if (reverse) delta else -delta
    result += (if (currentLabel.dummy != null) edgeSeparation else nodeSeparation) / 2
    result += (if (previousLabel.dummy != null) edgeSeparation else nodeSeparation) / 2
    result += previousLabel.width / 2
    delta = when (previousLabel.labelPosition) {
        LabelPosition.LEFT -> previousLabel.width / 2
        LabelPosition.RIGHT -> -previousLabel.width / 2
        else -> 0.0
    }
    if (delta != 0.0) result += if (reverse) delta else -delta
    return result
}
