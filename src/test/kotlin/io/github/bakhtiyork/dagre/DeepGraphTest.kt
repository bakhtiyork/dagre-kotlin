package io.github.bakhtiyork.dagre

import kotlin.test.*

/** Lays out chains far deeper than recursion over their nodes could go on a small thread stack. */
class DeepGraphTest {
    @Test fun `simple chain`() = assertLaidOut(chain(5_000))

    @Test fun `chain inside a cluster`() {
        val graph = chain(3_000, compound = true)
        graph.setNode("cluster", DagreNodeLabel())
        repeat(3_000) { graph.setParent("n$it", "cluster") }
        assertLaidOut(graph)
        assertTrue(graph.node("cluster")!!.height > 0)
    }

    @Test fun `long cycle with each acyclicer`() = AcyclicAlgorithm.entries.forEach { algorithm ->
        val graph = chain(3_000)
        graph.setEdge("n2999", "n0", DagreEdgeLabel())
        assertLaidOut(graph, LayoutOptions(acyclicAlgorithm = algorithm))
    }

    @Test fun `chain with the simpler rankers`() =
        listOf(RankingAlgorithm.LONGEST_PATH, RankingAlgorithm.TIGHT_TREE).forEach { ranker ->
            assertLaidOut(chain(3_000), LayoutOptions(rankingAlgorithm = ranker))
        }

    private fun chain(size: Int, compound: Boolean = false) =
        DagreGraph(GraphOptions(directed = true, multigraph = true, compound = compound)).apply {
            repeat(size) { setNode("n$it", DagreNodeLabel(50.0, 30.0)) }
            for (i in 1 until size) setEdge("n${i - 1}", "n$i", DagreEdgeLabel())
        }

    /** Lays [graph] out on a 512 KB stack and checks that every node of the chain is below the one before it. */
    private fun assertLaidOut(graph: DagreGraph, options: LayoutOptions = LayoutOptions()) {
        var failure: Throwable? = null
        Thread(null, { try { graph.layout(options) } catch (error: Throwable) { failure = error } }, "small stack", 512 * 1024)
            .apply { start(); join() }
        failure?.let { throw AssertionError("layout failed", it) }
        val ys = graph.nodes.filter { it.startsWith("n") }.map { graph.node(it)!!.y }
        ys.zipWithNext().forEach { (above, below) -> assertTrue(below > above) }
    }
}
