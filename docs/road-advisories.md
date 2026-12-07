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
