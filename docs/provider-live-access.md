# Official provider live-test boundary

Reviewed 2026-12-09. Both commercial providers remain disabled in the
application. Do not confuse an API key with permission for this project.

## Observed network and contract results

On 2026-12-08 a local HTTPS client with certificate verification enabled
received Neshan HTTP 480 (missing or invalid key) for the documented
directions endpoint and the tested MCP URL. Balad's documented search,
geocoding and reverse-geocoding endpoints returned HTTP 401 for a missing
key. The public Balad documentation returned HTTP 200. No authenticated
route, place result, MCP protocol exchange or traffic observation was
obtained. The Windows curl client initially had TLS errors; the subsequent
HTTPX requests succeeded at the transport layer.

The isolated adapter suite passed 35 tests. The official Neshan routing
demo was reachable but required user-provided service and map keys.
The [Balad catalog](https://services.balad.ir/llms.txt) did not list a
public driving-directions API. Its existence must not be inferred from
consumer navigation or an unofficial wrapper.

## Current access and terms

Neshan's official site now redirects to [li.neshan.org](https://li.neshan.org/).
The [login panel](https://li.neshan.org/panel/login) offers account login,
mobile OTP and Google sign-in. Trial credit for development up to three
months is advertised; the account's actual allocation was not verified.

The [Neshan terms](https://li.neshan.org/tos), marked updated 1405/09/02,
explicitly restrict competitor development (4-1-4), model training
(4-1-7), automated scraping/aggregation (4-1-8), bulk extraction (4-1-9)
and unauthorized caching (4-1-18). Clause 3-1-4 requires written agreement
for use of proprietary material outside the terms. The proposed competing
navigator and its learning/fusion features therefore require specific
written clearance before any authenticated project probe, even if an
ordinary trial key is available. This is a conservative project decision,
not a legal opinion.

The [Balad pricing page](https://services.balad.ir/pricing) displayed
advertised monthly allowances of 1,000 successful requests for each of
search, geocoding and reverse geocoding, 2 million vector tile requests,
and 20,000 raster/static requests. Search's first paid tier displayed
40 toman/request before tax. These are public advertised prices, not
verified organization quotas or a spending authorization. The
[registration page](https://services.balad.ir/dashboard/signup) requires
a mobile number and verification. The [consumer terms](https://balad.ir/about/terms)
restrict automated access and third-party service use. Request the
applicable API agreement and specific permission for Rahvane, including
an official driving-directions contract if one is offered.

Do not reuse demo keys, extract consumer tokens, reverse engineer
undocumented endpoints or bypass the permission gate using an MCP.
No registration, SMS request, payment or authenticated service call was
made during this review.

## Manual smoke test after written clearance

Use a private service key restricted to the required service and an
approved budget. Confirm the applicable agreement, scope and cost first.
Set the appropriate environment variable locally without putting its
value in command history, source files, screenshots or GitHub:

- RAHVANE_NESHAN_API_KEY
- RAHVANE_BALAD_API_KEY

Run one provider at a time:

    uv run python -m scripts.provider_probe neshan --allow-live-request
    uv run python -m scripts.provider_probe balad --allow-live-request

The flag explicitly acknowledges permission and possible charges. With
no key, the probe reports missing_key and makes zero requests. The probe
uses one fixed public Gorgan fixture and the existing contract adapters,
with ordinary TLS verification, bounded timeouts and no redirects or
retries. It prints only provider, result status and candidate counts.
It does not retain geometry, place names, raw bodies or keys. No live
calls are part of CI. A success would establish a single authenticated
contract sample, not field accuracy, all supported services, or the right
to activate routing, compare providers or train models.

Balad search success is not a driving route success. Any future paid
or expanded validation needs separate permission, cost and retention
controls. Keep both services unregistered until those gates are met.
