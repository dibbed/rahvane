# Directed edge overlap

The Gorgan measurements below use the original graph, now superseded by the [corrected administrative graph](local-engine.md). Edge IDs and results are snapshot-specific. Corrected-graph measurements are recorded separately below.

The geometry comparison in the routing response is independent of the road graph. This module instead compares two routes that have already been matched to the same directed graph snapshot.

Each edge span contains the directed edge ID, full edge length in metres and the fractional start and end along its direction. Use the same graph snapshot identifier and canonical edge lengths on both sides. Opposite directions and parallel edges must have distinct IDs. Snapshot IDs are supplied by the caller; this module cannot authenticate their provenance.

For every directed edge, merge overlapping intervals, then calculate the intersection of the two interval sets. Length-weighted Jaccard similarity is shared length divided by union length. Directional coverage is shared length divided by the unique covered length of each route. Repeated traversal of an edge is counted once. These metrics describe road coverage, not route order or total travelled distance.

Valhalla's [trace serializer](https://github.com/valhalla/valhalla/blob/master/src/tyr/trace_serializer.cc) exposes edge IDs and partial-edge fractions. Before connecting it to this module, verify the deployed version's length semantics, disconnected matches, ambiguity, graph identity and trace quality on real data. In particular, do not assume that a returned partial edge length is the full canonical edge length.

The module is not registered with the API. Its tests use synthetic directed edges, not live map matching. It cannot prove route continuity, legality or equivalence, and its metrics must not yet be used for automatic deduplication or route fusion.


## Local edge-walk check

Valhalla 3.8.3 was run against the existing Gorgan graph described in [local engine validation](local-engine.md). Two alternatives from the same synthetic origin and destination were requested in OSRM GeoJSON format, then each shape was sent to `POST /trace_attributes` with `costing: auto`, `shape_match: edge_walk`, `units: kilometers` and an include filter for `edge.id`, `edge.length`, `edge.begin_shape_index` and `edge.end_shape_index`.

The [3.8.3 trip leg builder](https://github.com/valhalla/valhalla/blob/3.8.3/src/thor/triplegbuilder.cc) multiplies the full directed edge length by the traversed fraction. Its [trace serializer](https://github.com/valhalla/valhalla/blob/3.8.3/src/tyr/trace_serializer.cc) emits that trimmed length and partial-edge fractions. Recovering a full length by dividing rounded values is not reliable. The converter excludes explicitly partial edges and rejects noncontiguous shape indices and unsupported units or length precision. It assumes the caller has verified that both responses came from the same unchanged graph and exact edge-walk requests.

Observed on 2026-12-06:

| | First | Second |
| --- | ---: | ---: |
| Route distance (m) | 2944.682 | 3756.682 |
| HTTP status | 200 | 200 |
| Trace edges | 50 | 59 |
| Excluded partial edges | 2 | 2 |
| Reported partial length (m) | 58 | 58 |
| Unique full edge length (m) | 2883 | 3693 |

The shared full-edge length was 1275 m, giving Jaccard similarity 0.24052 on full-edge coverage only. These values were calculated from the actual local trace responses; they are not an accuracy or latency benchmark. No GPS traces or commercial provider data were used. The first canonical-length lookup was blocked by the local execution resource; the subsequent check below succeeded.

For two saved edge-walk responses in a JSON array, run:

```sh
uv run python -m scripts.check_trace_overlap --input data/gorgan/trace-probe.json --graph-id gorgan-261205-local
```

Keep raw results local. The graph label is an operator assertion, not a cryptographic proof of provenance. The converter is tested with synthetic inputs; the API does not expose it. External shape matching remains pending.


## Resolve partial endpoints

The exact edge-walk check now queries `POST /locate` with `verbose: true` for partial endpoint edges. It accepts a canonical length only when the returned directed ID matches the trace, and rejects missing or conflicting lengths, unexpected interior partial spans and incomplete shape coverage. It verifies the trimmed length against the reported fractions within a precision allowance; it does not reconstruct the full length by division.

```sh
uv run python -m scripts.check_edge_walk --url http://127.0.0.1:18003 --graph-id gorgan-261205-local --origin 36.84 54.43 --destination 36.85 54.44
```

Actual checks on the same local Gorgan graph (2026-12-06), using two alternatives per scenario:

| Scenario | Edge counts | Resolved partial spans (each) | Shared length (m) | Jaccard |
| --- | --- | ---: | ---: | ---: |
| Urban | 50 / 59 | 2 | 1334.610 | 0.248966 |
| Reverse | 45 / 59 | 2 | 512.188 | 0.106498 |
| Short | 28 / 40 | 2 | 508.105 | 0.171419 |

No partial spans were excluded in these checks. For the urban pair, the first and last canonical edge lengths were 42 and 194 m. Fractions are serialized with limited precision, so the resulting coverage lengths are approximate; they are not exact odometer distances. The scope is unique directed-edge coverage, not path equivalence or road legality. The graph must remain unchanged across all calls. This command works on routes generated by the same Valhalla instance; it is not an external-provider or GPS map matcher and does not change routing or ranking. Broader graph coverage and ambiguity tests remain necessary.


## Corrected country graph

On 2026-12-06, exact edge-walk checks were repeated against the corrected country graph (`gorgan-261205-country`).

| Scenario | Edge counts | Resolved partial spans (each) | Shared length (m) | Jaccard |
| --- | --- | ---: | ---: | ---: |
| Urban | 54 / 69 | 2 | 1055.610 | 0.184980 |
| Reverse | 45 / 61 | 2 | 564.180 | 0.115844 |
| Short | 28 / 40 | 2 | 508.105 | 0.171419 |

All three checks completed without excluding partial spans. These are unique directed-edge coverage measurements, not road-legality or driving accuracy results.

## Segment support

Use `--segments` with check_edge_walk to report unique metres partitioned
by the number of candidate routes covering each directed span. Partial
spans are split at every boundary, and repeated traversal by one route
contributes only once. The underlying analysis accepts at most six routes
and 20,000 total edge spans on the same graph, rejecting inconsistent
canonical lengths. It retains route indices per span for local analysis;
the command prints aggregates only. This measures common road coverage,
not the independence of providers, traffic speed, a continuous new path
or evidence that any road is legal or open.
