package io.github.bakhtiyork.dagre

import java.io.File
import kotlin.test.*

/**
 * Compares complete layout output (every node coordinate, edge point and graph size) with golden
 * files, so performance work can't move anything. Set `DAGRE_RECORD_GOLDEN` to a directory to
 * write new files there after an intentional change.
 */
class GoldenLayoutTest {
    @Test fun `small shapes`() {
        val graph = newGraph()
        listOf("a" to "b", "a" to "c", "b" to "d", "c" to "d", "d" to "e", "a" to "e", "x" to "y")
            .forEach { (source, target) -> addEdge(graph, source, target) }
        graph.setNode("lonely", DagreNodeLabel(30.0, 30.0))
        assertGolden("small-shapes", graph)
    }

    @Test fun `random graph with greedy acyclicer`() =
        assertGolden("random-200-greedy", randomGraph(nodes = 200, edges = 360, seed = 1))

    @Test fun `random graph with depth-first acyclicer`() = assertGolden(
        "random-150-dfs",
        randomGraph(nodes = 150, edges = 270, seed = 2),
        LayoutOptions(acyclicAlgorithm = AcyclicAlgorithm.DFS),
    )

    @Test fun `rank directions`() {
        mapOf(
            "LR" to RankDirection.LEFT_TO_RIGHT,
            "BT" to RankDirection.BOTTOM_TO_TOP,
            "RL" to RankDirection.RIGHT_TO_LEFT,
        ).forEach { (name, direction) ->
            assertGolden("random-80-$name", randomGraph(nodes = 80, edges = 140, seed = 3), LayoutOptions(rankDirection = direction))
        }
    }

    @Test fun rankers() {
        mapOf("tight-tree" to RankingAlgorithm.TIGHT_TREE, "longest-path" to RankingAlgorithm.LONGEST_PATH).forEach { (name, ranker) ->
            assertGolden("random-100-$name", randomGraph(nodes = 100, edges = 180, seed = 4), LayoutOptions(rankingAlgorithm = ranker))
        }
    }

    @Test fun alignments() {
        mapOf("UL" to Alignment.UP_LEFT, "DR" to Alignment.DOWN_RIGHT).forEach { (name, alignment) ->
            assertGolden("random-80-align-$name", randomGraph(nodes = 80, edges = 140, seed = 5), LayoutOptions(alignment = alignment))
        }
    }

    @Test fun `edge labels and weights`() = assertGolden(
        "labels-120",
        randomGraph(nodes = 120, edges = 220, seed = 6, labelEvery = 3, varyLengthAndWeight = true),
        LayoutOptions(nodeSeparation = 30.0, edgeSeparation = 10.0, rankSeparation = 70.0, marginX = 12.0, marginY = 8.0),
    )

    @Test fun `self loops and parallel edges`() {
        val graph = randomGraph(nodes = 60, edges = 100, seed = 7)
        for (i in 0 until 60 step 7) {
            addEdge(graph, "n$i", "n$i", "self$i")
            addEdge(graph, "n$i", "n${(i + 1) % 60}", "multi${i}a")
            addEdge(graph, "n$i", "n${(i + 1) % 60}", "multi${i}b")
        }
        assertGolden("selfloops-multiedges-60", graph)
    }

    @Test fun clusters() = assertGolden("clusters-120-12", randomGraph(nodes = 120, edges = 210, seed = 8, clusters = 12))

    @Test fun `nested clusters left to right`() {
        val graph = randomGraph(nodes = 90, edges = 160, seed = 9, clusters = 9, labelEvery = 5)
        // Nest clusters c1..c8 three to a parent: c0 <- c1, c2; c3 <- c4, c5; c6 <- c7, c8.
        for (c in 0 until 9) if (c % 3 != 0) graph.setParent("c$c", "c${c - c % 3}")
        assertGolden("nested-clusters-90-LR", graph, LayoutOptions(rankDirection = RankDirection.LEFT_TO_RIGHT))
    }

    @Test fun `disconnected components`() {
        val graph = newGraph()
        repeat(6) { k ->
            randomGraph(nodes = 15, edges = 22, seed = 100L + k).edges.forEach {
                addEdge(graph, "k$k${it.source}", "k$k${it.target}", it.name)
            }
        }
        assertGolden("components-6x15", graph)
    }

    private class Random(private var state: Long) {
        fun next(bound: Int): Int {
            state = state * 6364136223846793005L + 1442695040888963407L
            return ((state ushr 33) % bound).toInt()
        }
    }

    private fun newGraph(compound: Boolean = false) =
        DagreGraph(GraphOptions(directed = true, multigraph = true, compound = compound))

    private fun addEdge(graph: DagreGraph, source: String, target: String, name: String? = null) {
        listOf(source, target).filterNot(graph::hasNode).forEach { graph.setNode(it, DagreNodeLabel(60.0 + it.length * 4, 36.0)) }
        graph.setEdge(source, target, DagreEdgeLabel(), name)
    }

    /** Mostly-forward random graph spanning a few ranks per edge, with about 5% back edges. */
    private fun randomGraph(
        nodes: Int, edges: Int, seed: Long,
        clusters: Int = 0, labelEvery: Int = 0, varyLengthAndWeight: Boolean = false,
    ): DagreGraph {
        val random = Random(seed)
        val graph = newGraph(compound = clusters > 0)
        repeat(nodes) { graph.setNode("n$it", DagreNodeLabel(40.0 + random.next(80), 20.0 + random.next(30))) }
        repeat(clusters) { graph.setNode("c$it", DagreNodeLabel()) }
        if (clusters > 0) {
            // Contiguous blocks so clusters hold related nodes; every third block stays top-level.
            val block = maxOf(1, nodes / (clusters * 3 / 2))
            for (i in 0 until nodes) if ((i / block) % 3 != 2) graph.setParent("n$i", "c${(i / block) % clusters}")
        }
        repeat(edges) { k ->
            val a = random.next(nodes)
            var b = a + 1 + random.next(maxOf(1, nodes / 20))
            if (b >= nodes) b = random.next(nodes)
            val back = random.next(20) == 0
            val label = if (varyLengthAndWeight) DagreEdgeLabel(minLength = 1 + random.next(2), weight = 1 + random.next(3))
            else DagreEdgeLabel()
            if (labelEvery > 0 && k % labelEvery == 0) {
                label.width = 20.0 + random.next(40)
                label.height = 14.0
                label.labelPosition = listOf(LabelPosition.LEFT, LabelPosition.CENTER, LabelPosition.RIGHT)[random.next(3)]
            }
            graph.setEdge(if (back) "n$b" else "n$a", if (back) "n$a" else "n$b", label, "e$k")
        }
        return graph
    }

    private fun serialize(graph: DagreGraph, size: LayoutResult): String = buildString {
        append("graph ${size.width} ${size.height}\n")
        graph.nodes.forEach { id -> graph.node(id)!!.run { append("node $id $x $y $width $height\n") } }
        graph.edges.forEach { edge ->
            graph.edge(edge.id)!!.run {
                append("edge ${edge.source} ${edge.target} ${edge.name ?: "-"} $x $y [")
                append(points.joinToString(" ") { "${it.x},${it.y}" })
                append("]\n")
            }
        }
    }

    /** Numbers compare by value: how a Double prints differs between JDKs. */
    private fun tokens(line: String): List<Any> = line.split(' ', ',', '[', ']').map { it.toDoubleOrNull() ?: it }

    private fun assertGolden(name: String, graph: DagreGraph, options: LayoutOptions = LayoutOptions()) {
        val actual = serialize(graph, graph.layout(options))
        System.getenv("DAGRE_RECORD_GOLDEN")?.let {
            File(it).apply { mkdirs() }.resolve("$name.txt").writeText(actual)
            return
        }
        val expected = assertNotNull(javaClass.getResource("/golden/$name.txt"), "missing golden file $name.txt").readText()
        val actualLines = actual.lines()
        val expectedLines = expected.lines()
        actualLines.zip(expectedLines).forEachIndexed { index, (a, e) ->
            if (a != e && tokens(a) != tokens(e)) fail("$name: line ${index + 1} differs\n  expected: $e\n  actual:   $a")
        }
        assertEquals(expectedLines.size, actualLines.size, "$name: line count")
    }
}
