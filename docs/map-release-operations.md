# Offline map release operations

The development map channel is public and deliberately experimental.
The catalog and archive are map data, not a release-signed APK.

## Publish a qualified version

1. Review OSM source provenance, ODbL attribution and graph bounds. Build
   the graph with the pinned tools. Do not copy unqualified tiles into a
   public release.
2. Require the exact Android offline app CI job to pass. Download its
   APK and region archive together. The APK embeds the expected file
   hashes; `scripts/sign_map_catalog.py` compares the archive byte for
   byte against those assets.
3. Publish the immutable archive, manifest, SHA256SUMS and NOTICE to a
   versioned GitHub prerelease. Verify public download and archive hash.
4. Sign the next catalog sequence using an operator-controlled P-256 key
   outside the repository. Include all still-installed version identities
   unchanged, and never reuse a sequence for different payload bytes.
   Publish the immutable catalog and verify its signature and public bytes.
5. For the development channel, explicitly promote the reviewed catalog
   to the `maps-catalog-current` asset. Verify that endpoint returns the
   exact immutable catalog bytes. A temporary failure during promotion
   leaves installed maps usable. Never promote a lower sequence.
6. Keep the prior archive and catalog releases available for existing
   installs. The app rejects lower sequences, not a request to keep a
   previously installed map. Catalog refresh is explicit.

## Production trust root

The debug public key is in `android/app/src/debug/assets` only. Do not
reuse it or the development catalog channel in production.

The owner generates and retains a separate P-256 signing key in a private,
access-controlled location, makes an encrypted recovery backup, records
its public fingerprint, and tests restoration before first publication.
Never upload private key bytes to GitHub, CI artifacts, chat or the APK.
For example, on an owner-controlled offline machine:

```sh
umask 077
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:prime256v1 \
  -out /private/location/map-signing.pem
openssl pkey -in /private/location/map-signing.pem -pubout -outform DER \
  -out /public-only-directory/map-catalog-public.der
```

The example paths are placeholders. The public-only directory must contain
exactly that DER file; set `RAHVANE_RELEASE_CATALOG_ASSETS` to it and
`RAHVANE_RELEASE_CATALOG_URL` to a separate project release catalog URL.
The offline release build gate rejects missing keys, the development key,
non-P-256 keys and development channel URLs. CI exercises the gate with
temporary, disposable test material only. This is separate from Android
APK signing and does not authorize a release.

A key compromise requires an owner-reviewed new trust root and app update;
remote key rotation is not supported. Do not destroy the old key or retire
its releases without a tested migration. Data loss or app reinstall resets
the local sequence floor; the signature and trusted public key still apply.

Production key custody and final signed APK release are not completed by
a green debug build. Physical-device GPS, native dependencies, security
audit and actual road-navigation acceptance remain required.
