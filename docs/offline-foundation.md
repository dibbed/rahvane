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

The Android build and four network-disabled application tests passed
at commit a06ab71 (run 47858306663), including signed external Gorgan
installation and native Aliabad routing. Public archives of those exact
verified builds are distributed under ODbL 1.0; catalog sequence 2
preserves the older map and adds Aliabad. The stable development endpoint
publishes the same signed bytes as the immutable versioned catalog.
At commit eec9d03 (run 47877946429), all five cloud jobs passed, including
the public Android HTTPS pause/resume test, four disconnected app tests,
and the independent release-key build boundary. The development milestone
is accepted for these two bounded regions, not production navigation.

Production key custody and recovery, release APK signing, physical-device
checks and wider geographic coverage remain separate gates. The Docker
image audit remains a deployment blocker; local map installation does not
mitigate package CVEs. No public backend deployment is included.
