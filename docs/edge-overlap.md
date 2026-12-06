# Directed edge overlap

The geometry comparison in the routing response is independent of the road graph. This module instead compares two routes that have already been matched to the same directed graph snapshot.

Each edge span contains the directed edge ID, full edge length in metres and the fractional start and end along its direction. Use the same graph snapshot identifier and canonical edge lengths on both sides. Opposite directions and parallel edges must have distinct IDs. Snapshot IDs are supplied by the caller; this module cannot authenticate their provenance.

For every directed edge, merge overlapping intervals, then calculate the intersection of the two interval sets. Length-weighted Jaccard similarity is shared length divided by union length. Directional coverage is shared length divided by the unique covered length of each route. Repeated traversal of an edge is counted once. These metrics describe road coverage, not route order or total travelled distance.

Valhalla's [trace serializer](https://github.com/valhalla/valhalla/blob/master/src/tyr/trace_serializer.cc) exposes edge IDs and partial-edge fractions. Before connecting it to this module, verify the deployed version's length semantics, disconnected matches, ambiguity, graph identity and trace quality on real data. In particular, do not assume that a returned partial edge length is the full canonical edge length.

The module is not registered with the API. Its tests use synthetic directed edges, not live map matching. It cannot prove route continuity, legality or equivalence, and its metrics must not yet be used for automatic deduplication or route fusion.
