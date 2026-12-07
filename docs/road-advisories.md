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
