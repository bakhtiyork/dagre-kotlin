package io.github.bakhtiyork.dagre

import java.lang.management.ManagementFactory

/**
 * Times layout of seeded random graphs, in CPU time of the layout thread.
 * Run with `./gradlew benchmark --args="[sizes=250,500,1000] [clusters=0] [repetitions=5]"`.
 */
fun main(args: Array<String>) {
    val sizes = args.getOrElse(0) { "250,500,1000" }.split(',').map(String::toInt)
    val clusters = args.getOrElse(1) { "0" }.toInt()
    val repetitions = args.getOrElse(2) { "5" }.toInt()
    // Compile the hot paths before timing anything.
    repeat(20) { benchmarkGraph(nodes = 100, clusters = clusters, seed = it.toLong()).layout() }
    val threads = ManagementFactory.getThreadMXBean()
    sizes.forEach { size ->
        val best = (0 until repetitions).minOf { repetition ->
            val graph = benchmarkGraph(size, clusters, seed = 42L + repetition)
            val start = threads.currentThreadCpuTime
            graph.layout()
            threads.currentThreadCpuTime - start
        }
        println("nodes=$size edges=${size * 9 / 5} clusters=$clusters best=${best / 100_000 / 10.0} ms")
    }
}

/**
 * Mostly-forward graph with edges spanning a few ranks, about 5% back edges and labels on about
 * 10% of edges. With clusters, every third node joins one of them.
 */
private fun benchmarkGraph(nodes: Int, clusters: Int, seed: Long): DagreGraph {
    var state = seed
    fun next(bound: Int): Int {
        state = state * 6364136223846793005L + 1442695040888963407L
        return ((state ushr 33) % bound).toInt()
    }
    val graph = DagreGraph(GraphOptions(directed = true, multigraph = true, compound = clusters > 0))
    repeat(nodes) { graph.setNode("n$it", DagreNodeLabel(80.0, 40.0)) }
    repeat(clusters) { graph.setNode("c$it", DagreNodeLabel()) }
    if (clusters > 0) for (i in 0 until nodes step 3) graph.setParent("n$i", "c${(i / 3) % clusters}")
    repeat(nodes * 9 / 5) { k ->
        val a = next(nodes)
        var b = a + 1 + next(maxOf(1, nodes / 25))
        if (b >= nodes) b = next(nodes)
        val back = next(20) == 0
        val label = DagreEdgeLabel()
        if (next(10) == 0) { label.width = 40.0; label.height = 14.0 }
        graph.setEdge(if (back) "n$b" else "n$a", if (back) "n$a" else "n$b", label, "e$k")
    }
    return graph
}
