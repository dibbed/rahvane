import hashlib
import json
from zipfile import ZipFile

import pytest

from scripts.sign_map_catalog import map_entry


def test_catalog_entry_requires_exact_apk_archive(tmp_path):
    apk, archive = tmp_path / "app.apk", tmp_path / "gorgan.zip"
    payload = b"qualified graph"
    files = {"tiles/0/001.gph": {"bytes": len(payload), "sha256": hashlib.sha256(payload).hexdigest()}}
    descriptor = {"id": "gorgan-261205", "directory": "gorgan", "assetBytes": len(payload)}
    with ZipFile(apk, "w") as app:
        app.writestr("assets/regions.json", json.dumps({"regions": [descriptor]}))
        app.writestr("assets/gorgan/manifest.json", json.dumps({"region": descriptor["id"], "files": files}))
        app.writestr("assets/gorgan/tiles/0/001.gph", payload)
    with ZipFile(archive, "w") as pack:
        pack.writestr("tiles/0/001.gph", payload)
    url = "https://github.com/dibbed/rahvane/releases/download/maps-v1/gorgan.zip"
    entry = map_entry(apk, "gorgan", archive, url)
    assert entry["region"]["id"].startswith("gorgan-261205-")
    assert entry["manifest"]["region"] == entry["region"]["id"]
    assert entry["manifest"]["files"] == files
    with pytest.raises(ValueError):
        map_entry(apk, "gorgan", archive, "https://example.test/gorgan.zip")
    with ZipFile(archive, "w") as pack:
        pack.writestr("tiles/0/001.gph", b"modified graph!")
    with pytest.raises(ValueError):
        map_entry(apk, "gorgan", archive, url)
