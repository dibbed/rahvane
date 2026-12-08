# Road advisory prototype

This is a warning-only experiment using synthetic tests. It does not read
141.ir or other services, fetch live traffic, change route costs, or claim a
road is open. It is not connected to the web, API, or Android app.

An advisory can match only an explicitly identified route segment, direction,
vehicle type, and valid time window. A coordinate alone cannot identify a road
or its direction. Missing, stale, or ambiguous information yields unknown.
“No applicable report” is not an all-clear.

Before any public feature, verify data access and display rights, validate
segment matching on representative routes, and display the source and validity
of each warning. Keep automatic rerouting and ETA correction out of this scope.

## 141 source compatibility

The [141 service](https://141.ir/) provides public road information. Public
visibility is not a grant to fetch, store, or display its data in another
product. This prototype does not connect to 141. Confirm permission for
machine access, retention, user-facing display, and attribution first.

The [unofficial wrapper's output mapping](https://github.com/sepehr071/iran-roads-mcp/blob/main/src/iran_roads_mcp/roads.py)
suggests the following limits. They are source-code observations, not a
verified feed specification:

| Notice | Useful information | Do not assume |
| --- | --- | --- |
| Closure | Direction, reported time window, optional coordinates | A point identifies a segment, or a listed item remains active |
| Restriction | Direction, vehicle description, and reported window | An unfamiliar vehicle label applies to all traffic |
| Roadwork | Reported time, possible passage, optional coordinates | All roadwork closes the road |
| Traffic map | Image link | Structured speeds or travel times per road segment |

Keep observation time separate from the event's stated validity. Establish
the provider's calendar and timezone before interpreting dates. A missing
or unparseable end time must not become an indefinite route-specific claim.
Persian directions and vehicle labels require verified mappings. An unclear
location or direction may be shown only as general context after source
authorization; it must not be assigned to a specific route segment.

## Offline directed-edge observations

`rahvane.traffic` accepts operator-authorized speed observations or closure
reports keyed by directed edge ID, canonical length and graph snapshot.
Each observation must have a timezone-aware observation time and explicit
expiry. A fixed 15-minute freshness limit is a provisional conservative
setting, not a measured traffic refresh rate. Speeds are bounded from
0.1 to 55 m/s; a closure is not encoded as zero speed.

```sh
uv run python -m scripts.assess_traffic --route data/matched-route.json --snapshot data/traffic.json --at 2026-12-07T12:00:00Z
```

A complete ETA is reported only if all traversed spans have compatible,
fresh speed observations and no reported closure. Partial distance and time
are reported separately; missing, future, stale or mismatched information
does not become free-flow speed. Repeated traversal counts toward travel
distance; partial spans assume uniform speed on that directed edge. An
explicit closure report suppresses the complete ETA but is not independent
proof of legal access or road state. This is an offline, aggregate-only
experiment, not a live feed, a routing cost update or route fusion.
No route geometry, observations, or commercial data are included in Git.

Route fusion remains gated on permitted segment observations, validated
external shape matching, compatible graph identity and a graph-native
route generator that respects turn restrictions. Connecting candidate
polylines or treating shared spans as legal graph transitions is not valid.
