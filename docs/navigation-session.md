# Foreground navigation session

The existing experimental planner now owns a single session for one selected
route. The session holds the route identity, progress, proximity status and
pending and in-flight bounded reroute. The activity still owns GPS registration and
permission checks.

- Idle starts a new session only on an explicit user action.
- Running accepts fresh, ordered GPS fixes after the start time.
- Paused unregisters GPS and drops progress, arrival and reroute evidence.
  Resume requires the same route instance and fresh fixes; it does not
  reset the session retry budget or cooldown.
- Arrived is a candidate for reaching the end of the snapped route shape,
  not confirmation of the driven road or actual requested destination.
  Three reliable near-end fixes spanning at least six seconds and within
  40 metres including reported accuracy retire the GPS registration.
- Ending or changing the selected route clears the session. Leaving the
  foreground pauses an active session and unregisters GPS. Only explicit
  resume in the same activity is allowed; nothing is persisted or resumed
  after process death. Planning and rerouting use mutually exclusive
  foreground tickets; a result from a retired ticket is ignored.

Repeated local rerouting remains bounded by explicit consent, coverage,
fresh departure evidence, a per-session budget and backoff. See
[Smart rerouting](smart-rerouting.md). Experimental anticipatory voice cues are gated separately; see
[offline voice guidance](offline-voice-guidance.md). Background navigation
remains outside this session's scope. The proximity and arrival thresholds are provisional, not validated
against physical trips.

## Acceptance

Unit tests exercise pause/resume, retired fixes, arrival evidence, loop
ambiguity and reroute consent. The live emulator planner test exercises
pause/resume and foreground retirement. Mock GPS is still rejected in
the actual application; synthetic core tests are not field validation.
