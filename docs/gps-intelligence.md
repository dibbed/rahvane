# GPS intelligence (foreground experimental mode)

The application consumes fresh GPS fixes only after explicit user start.
The filter preserves the reported accuracy, rejects duplicate/out-of-order
fixes, stale fixes and implausible short-interval displacement (55 m/s plus
reported uncertainty). Small stationary jitter is smoothed within the
reported radius. Movement direction is estimated only when displacement
exceeds both the combined uncertainty and 12 metres, and there is no
heading extrapolation across a gap longer than ten seconds.

Route progress uses projection onto the selected route shape. Candidate
branches with materially different positions along that shape are treated
as ambiguous, even if a heading is available. Opposing movement suppresses
the estimate. An optional bounded spatial index of local road linework
can veto an estimate when a distinct nearby parallel line is within
the location uncertainty. It does not identify a directed graph edge,
lane, or road actually driven. The index is prepared off the UI thread;
a missing or over-limit index leaves the explicit shape-only mode.

Initial engine-declared maneuver times and distances are optional. A
piecewise estimate is used only when their shape boundaries are ordered,
the spans cover the route, and the sums match the route totals within
the stated tolerances (10% or 30 m/3 s). Otherwise the initial ETA is
scaled by remaining shape distance. Neither estimate includes live
traffic, learned speed, or time spent stopped.

The existing session clears evidence on pause, signal loss and route
replacement. Probable arrival is still only a geometric end-of-route
candidate. Local native maneuver timing alone does not authorize live spoken
turns; see the separately gated anticipatory [voice cues](offline-voice-guidance.md). Native graph map matching is not enabled in the foreground
session. The pinned mobile wrapper has a reported native stack-overflow
risk for long traces (Rallista/valhalla-mobile issue 89); the pinned API is therefore exercised only through a debug-only
qualification method. It accepts 3–8 samples, 20–350 metres total trace
length, bounded gaps and search radius, and rejects alternate paths,
discontinuity, non-monotonic edge positions and inconsistent offsets.
It uses the verified local graph and reports only aggregate candidate
statistics in the emulator. No continuous native matching or GPS trace
storage is enabled. The native stack issue must be resolved and tested
before expanding that boundary.

Synthetic unit tests cover noise, movement, reverse direction, parallel
roads, crossing roads, timing fallback, and signal loss. The offline
emulator additionally replays points from a real bundled native route
and constructs the local road index. These are not physical drives or
road-identification accuracy measurements.
