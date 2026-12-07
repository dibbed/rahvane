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
- A hosted screenshot showed the rendered route under a background Pixel
  Launcher ANR. Permit one explicitly identified system-dialog recovery in
  the visual test, capture that dialog, and still require the original
  route-pixel assertion. Never dismiss an application crash.

## Phase 2: Offline map management

- Use the existing versioned APK region catalog as the trust anchor.
- Validate a bounded local ZIP against the trusted manifest, not against
  metadata supplied by the ZIP.
- Stage complete verified files privately, publish the local copy atomically,
  preserve immutable versions, and allow explicit removal.
- Keep bundled maps usable after deletion. Select a region only if it covers
  both endpoints. Report actual version, size and local copy status.
- Export the matching archive with the CI-built APK.
- Accept explicit direct HTTPS transfer for an APK-authorized archive.
  Bound transfer size and time; support pause and validated Range resume.
  A partial file cannot be installed; full archives still use trusted hashes.
- Test missing, extra, altered and traversal entries, storage rejection,
  reimport and removal. Exercise a real imported native graph in the
  network-disabled emulator.

## Release gates

The Android build and both offline application tests must pass before this
milestone is marked complete. The previously verified package is Gorgan; the build now also qualifies the pinned Aliabad Katul snapshot. The direct transfer path has unit and loopback TLS integration tests;
Android CI and a real distribution endpoint must still be verified.
Public map distribution uses the tested GitHub release archive, and a
signed development catalog authorizes separately versioned archives.
Android verification of the signed external version, the additional
region, and transfer behavior is required. Production key custody,
physical-device checks, larger regional coverage and automatic discovery
of new release tags remain separate acceptance gates.
The Docker image audit remains a deployment blocker; local map installation
does not mitigate package CVEs. No public backend deployment is included.
