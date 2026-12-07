import argparse
import base64
import hashlib
import json
import re
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile

RELEASE_URL = re.compile(r"https://github\.com/dibbed/rahvane/releases/download/[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+")


def map_entry(apk: Path, region: str, archive: Path, url: str) -> dict:
    if not RELEASE_URL.fullmatch(url) or not re.fullmatch(r"[a-z0-9-]{1,19}", region):
        raise ValueError("Invalid map release URL or region")
    if not 1 <= archive.stat().st_size <= 64_000_000:
        raise ValueError("Invalid map archive size")
    with apk.open("rb") as stream, ZipFile(stream) as app, ZipFile(archive) as pack:
        catalog = json.loads(app.read("assets/regions.json"))
        descriptor = next(row for row in catalog["regions"] if row["directory"] == region)
        manifest = json.loads(app.read(f"assets/{region}/manifest.json"))
        entries = manifest["files"]
        if manifest["region"] != descriptor["id"] or len(pack.namelist()) != len(entries) or set(pack.namelist()) != set(entries):
            raise ValueError("Map manifest/archive mismatch")
        if sum(item["bytes"] for item in entries.values()) != descriptor["assetBytes"]:
            raise ValueError("Map size mismatch")
        for name, item in entries.items():
            if pack.getinfo(name).file_size != item["bytes"]:
                raise ValueError("Map file size mismatch")
            data = pack.read(name)
            if hashlib.sha256(data).hexdigest() != item["sha256"] or data != app.read(f"assets/{region}/{name}"):
                raise ValueError("Map file hash mismatch")
    digest = hashlib.sha256()
    with archive.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    version = digest.hexdigest()[:12]
    descriptor = dict(descriptor, id=f"{descriptor['id']}-{version}", directory=f"{region}-{version}")
    manifest = dict(manifest, region=descriptor["id"])
    return {"region": descriptor, "manifest": manifest, "url": url}


def sign_catalog(sequence: int, entries: list[dict], key: Path, destination: Path) -> None:
    if not 1 <= sequence <= 1_000_000_000 or not 1 <= len(entries) <= 16 or destination.exists():
        raise ValueError("Invalid catalog sequence, count or output")
    if len({entry["region"]["id"] for entry in entries}) != len(entries):
        raise ValueError("Duplicate map version")
    key = key.resolve()
    if key.is_relative_to(Path.cwd().resolve()) or not key.is_file():
        raise ValueError("Signing key must be stored outside the repository")
    payload = json.dumps({"schema": 1, "sequence": sequence, "maps": entries},
                         ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode()
    if len(payload) > 1_000_000:
        raise ValueError("Catalog payload exceeds limit")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as directory:
        path = Path(directory) / "payload"
        path.write_bytes(payload)
        signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(key), str(path)],
                                   check=True, capture_output=True).stdout
        if not 1 <= len(signature) <= 128:
            raise ValueError("Expected a P-256 ECDSA signature")
        envelope = {"payload": base64.b64encode(payload).decode("ascii"),
                    "signature": base64.b64encode(signature).decode("ascii")}
        output = Path(directory) / "catalog.json"
        output.write_text(json.dumps(envelope, separators=(",", ":")), encoding="utf-8")
        output.rename(destination)


def main():
    parser = argparse.ArgumentParser(description="Sign a catalog of exact, qualified APK map archives")
    parser.add_argument("--key", required=True, type=Path)
    parser.add_argument("--sequence", required=True, type=int)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--entry", nargs=4, action="append", required=True,
                        metavar=("APK", "REGION", "ZIP", "URL"))
    args = parser.parse_args()
    entries = [map_entry(Path(apk), region, Path(archive), url) for apk, region, archive, url in args.entry]
    sign_catalog(args.sequence, entries, args.key, args.output)
    print(f"Signed catalog sequence {args.sequence}; {len(entries)} qualified map version(s)")


if __name__ == "__main__":
    main()
