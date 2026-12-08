# Public OSM integration fixtures

Map data © OpenStreetMap contributors.
https://www.openstreetmap.org/copyright

The four PBF database extracts in this directory are distributed under the
Open Data Commons Open Database License (ODbL) 1.0:
https://opendatacommons.org/licenses/odbl/1-0/
This license applies to these map data files, not to Rahvane source code.

These are deliberately small, fixed engineering test inputs; not a current
navigation map, real trip data or a production database. Full Iran source,
raw API XML, tiles and derived indexes are kept outside Git.

| File | Source and provenance |
| --- | --- |
| gorgan-261205.osm.pbf | Geofabrik Iran, 2026-12-05 extract, SHA-256 958470185c3a806b63000dd82e516f6fc961ac9ee1f2c37e2211a803a2d918c3. Clipped to bbox 54.32,36.75,54.55,36.93 with Osmium 1.14.0 smart extraction, types=restriction,multipolygon. |
| aliabad-261205.osm.pbf | Same pinned Geofabrik Iran source as Gorgan; bbox 54.83,36.86,55.01,37.02; Osmium 1.14.0 smart extraction, types=restriction,multipolygon. Includes referenced objects outside the clip; app endpoints and output geometry are checked against the declared coverage. |
| iran-country-v426.osm.pbf | OSM public relation 304938/full, retrieved 2026-12-06. Relation version 426, 2026-11-25T01:30:17Z; source XML SHA-256 06eceb3c1c59c691bb07ef59d20f7854669c9e86f5b483621ff57b95df810217. Separate boundary snapshot used to qualify the Iran graph, not the regional clip. |
| monaco-261205.osm.pbf | Geofabrik Monaco 2026-12-05 extract, source SHA-256 184d87f4c232e3b46cac6ace9f1ae5051808a845c85d59c82211c54d13258893. |

Sources: https://download.geofabrik.de/asia/iran.html,
https://download.geofabrik.de/europe/monaco.html,
https://api.openstreetmap.org/api/0.6/relation/304938/full

Each file was processed using Osmium 1.14.0
`osmium cat -c user -c uid -c changeset INPUT -o OUTPUT`;
the national boundary was also sorted. Osmium fileinfo confirmed ordered
objects and only version/timestamp metadata. No trip observations, API keys
or OSM contributor identifiers are included. SHA256SUMS identifies the
exact distributed bytes. Use `sha256sum -c SHA256SUMS` here before building.
Do not update these inputs automatically. Review provenance, license,
country and direction metadata, and the acceptance cases for a new snapshot.
