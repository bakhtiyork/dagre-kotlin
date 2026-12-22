# dagre-kotlin

An idiomatic, dependency-free Kotlin/JVM port of
[dagre](https://github.com/dagrejs/dagre), based on the behavior of the
[`dagre-swift`](https://github.com/lukilabs/dagre-swift) implementation. It computes layered layouts for
directed graphs and is suitable for Android, server, and desktop JVM projects.

## Requirements

- JVM 11 or newer
- Kotlin 2.3.21 when building from source

The published library itself has no Android dependency.

## Quick start

```kotlin
import io.github.bakhtiyork.dagre.*

val graph = DagreGraph(
    GraphOptions(directed = true, multigraph = false, compound = false),
)

graph.setNode("a", DagreNodeLabel(width = 100.0, height = 50.0))
graph.setNode("b", DagreNodeLabel(width = 100.0, height = 50.0))
graph.setEdge("a", "b", DagreEdgeLabel())

val bounds = graph.layout(
    LayoutOptions(
        rankDirection = RankDirection.TOP_TO_BOTTOM,
        nodeSeparation = 50.0,
        rankSeparation = 50.0,
    ),
)

println(graph.node("a")!!.x)
println(graph.edge("a", "b")!!.points)
println("${bounds.width} x ${bounds.height}")
```

Layout mutates only the output fields on the supplied node and edge labels:
node `x`, `y`, `rank`, and `order`, plus edge `x`, `y`, and `points`. Compound
node width and height are also updated to their computed bounds. Input options
and edge constraints are not modified, so the same graph and options may be
laid out repeatedly.

## Capabilities

- Network-simplex, tight-tree, and longest-path ranking
- Greedy and DFS cycle removal
- Barycenter-based crossing minimization
- Brandes–Köpf coordinate assignment and four alignment modes
- Top-to-bottom, bottom-to-top, left-to-right, and right-to-left layouts
- Compound graphs, multigraphs, self-edges, and edge labels
- Deterministic insertion-order traversal and per-graph temporary IDs

## Build

```shell
./gradlew test
./gradlew build
```

## Performance

The ordering, positioning and network-simplex passes run on integer node indices, and the graph
store answers its queries without scanning every node or edge, following the speed-ups in the
[`dagre-swift` fork](https://github.com/bakhtiyork/dagre-swift). Layouts are the same as before that work, which golden
tests check for every node coordinate and edge point. CPU time on an Apple silicon Mac, best of 3:

| Random graph | Before | After |
| --- | --- | --- |
| 250 nodes, 450 edges | 0.47 s | 0.10 s |
| 500 nodes, 900 edges | 2.5 s | 0.33 s |
| 1000 nodes, 1800 edges | 14.4 s | 0.71 s |
| 300 nodes in 20 clusters, 540 edges | 15.2 s | 0.77 s |

Measure with `./gradlew benchmark --args="250,500,1000"`, or `--args="300 20"` for clusters.

Depth-first walks over nodes are iterative, so long chains lay out on a 512 KB thread stack.
Recursion remains only over cluster nesting depth.

## Notes

- Node identifiers are strings.
- Layout requires a directed graph and labels on every node and edge.
- Graph and label instances are mutable and are not safe for concurrent
  mutation. Separate graph instances can be laid out concurrently.
- Algorithm implementation details are internal; the supported entry points
  are `Dagre.layout(graph, options)` and `graph.layout(options)`.

## License

MIT. This project derives from dagrejs/dagre and SwiftDagre; see `LICENSE` and
the source headers for attribution.
