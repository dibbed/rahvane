# Offline foundation milestone

## Phase 1: Stabilization

- Inspect the active PR and CI failures before modifying features.
- Repair the Kotlin fallback declaration and isolate the one-shot reroute
  gate from the older test-only class. Keep both sets of tests.
- Reject duplicate planner requests and serialize native installation,
  removal and route calculation.
- Verify the app builds and runs routing, search, map rendering and local
  controls with emulator networking disabled. Inspect the reported failures
  rather than treating a build alone as acceptance.

## Phase 2: Offline map management

- Use the existing versioned APK region catalog as the trust anchor.
- Validate a bounded local ZIP against the trusted manifest, not against
  metadata supplied by the ZIP.
- Stage complete verified files privately, publish the local copy atomically,
  preserve immutable versions, and allow explicit removal.
- Keep bundled maps usable after deletion. Select a region only if it covers
  both endpoints. Report actual version, size and local copy status.
- Export the matching archive with the CI-built APK.
- Test missing, extra, altered and traversal entries, storage rejection,
  reimport and removal. Exercise a real imported native graph in the
  network-disabled emulator.

## Release gates

The Android build and both offline application tests must pass before this
milestone is marked complete. The current catalog has only a pinned Gorgan
pack. Remote downloads, resumable transfer, independent catalog signing,
city upgrades and physical device checks remain separate acceptance gates.
The Docker image audit remains a deployment blocker; local map installation
does not mitigate package CVEs. No public backend deployment is included.
