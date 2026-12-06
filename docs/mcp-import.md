# Importing MCP responses

The official [Neshan MCP](https://github.com/NeshanMaps/Neshan-MCP) exposes `neshan_direction` with the raw direction response, including the overview polyline. It requires a service key. Rahvane now shares the same direction parser between its HTTP adapter and offline imports. Only two-point car requests with comparable route settings are supported. The importer validates endpoint proximity but cannot establish which settings the original caller used.

The unofficial [Balad MCP](https://github.com/sepehr071/balad-mcp) and [Neshan MCP](https://github.com/sepehr071/neshan-mcp) expose `bl_route` and `ns_route`, respectively. Source inspection on 2026-12-06 established:

- Balad reports `km` rounded to one decimal place and `minutes` truncated to whole minutes.
- Neshan reports `distance_km` rounded to one decimal place and `duration_min` rounded half up to whole minutes.
- Neither tool returns complete route geometry. Optional steps do not restore it.

The importer preserves the distance resolution and the interval implied by the duration rounding. For example, four reported minutes means 240 to under 300 seconds for Balad, but 210 to under 270 seconds for Neshan. These are rounding intervals, not statistical uncertainty intervals or actual travel times. Zero-valued summaries are rejected because upstream missing values and very short trips cannot be distinguished reliably.

The summary model is deliberately separate from `Route`. It must not be sent to geometry comparison, ranking, route fusion or precise ETA calibration. No endpoint verification or live traffic freshness is implied.

## Offline usage

Save only responses you have permission to obtain and retain under the ignored `data/` directory. Supply the original receipt time, not the import time.

```sh
uv run python -m scripts.import_mcp --source balad --input data/balad.json --received-at 2026-12-06T12:00:00Z
uv run python -m scripts.import_mcp --source neshan-official --input data/neshan.json --received-at 2026-12-06T12:00:00Z --origin 36.84 54.43 --destination 36.85 54.44
```

These examples are illustrative, not live service measurements. The command accepts the tool's returned JSON object, not an entire MCP protocol envelope. It makes no network requests and emits normalized data to stdout. Do not commit the input or output. The official response path can include location geometry.

## Access boundaries

The official MCP requires authorized credentials. The current unofficial repositories use PolyForm Noncommercial; earlier releases may have different code licenses, which do not grant rights to the upstream data. This implementation uses only observed response contracts, not third-party source code, private keys or undocumented request endpoints. No external MCP is installed or registered in the routing API. Live retrieval, geometry export from unofficial services and storage/combination permissions remain unverified. Do not use the importer to bypass those requirements.
