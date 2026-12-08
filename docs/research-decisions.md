# Research decisions and pilot acceptance

Reviewed on 2026-12-08. This is a decision record, not a claim of field
accuracy or a license grant. The independent graph remains the supported
baseline while the commercial provider gates in
[feasibility.md](feasibility.md) are unresolved.

## What to reuse, and what to defer

| Approach | Evidence and limitation | Rahvane decision |
| --- | --- | --- |
| Interchangeable providers | [AnyRouting](https://github.com/marucjmar/any-routing) separates a configured provider, projector and plugins. [MapLibre GL Directions](https://github.com/maplibre/maplibre-gl-directions) supports OSRM/Mapbox-compatible backends. Neither README establishes a statistically validated ensemble. | Retain the Python provider contract; do not adopt a UI plugin as the ranking engine. |
| HMM map matching | [Newson and Krumm (2009)](https://www.microsoft.com/en-us/research/publication/hidden-markov-map-matching-noise-sparseness/) and [Valhalla Meili](https://valhalla.github.io/valhalla/meili/algorithms/) use a sequence model, rather than snapping each position independently. Sparse/noisy observations still introduce ambiguity. | Use the existing engine matcher with explicit consent and quality gates; retain the uncertain state. Do not write a second HMM before measuring the native one. |
| Time-dependent shortest paths | [2024 review](https://doi.org/10.1016/j.ejor.2024.06.016) describes methods and the FIFO assumption. Static travel times cannot model rush hour. | Preserve source timestamps and graph versions. Validate arrival-time functions and legal directed transitions before enabling dynamic weights. Do not assume time-dependent Dijkstra works for arbitrary non-FIFO costs. |
| Multi-source traffic estimation | [Iterative Bayesian link travel-time estimation](https://pmc.ncbi.nlm.nih.gov/articles/PMC4928960/) and [sensor-fusion evaluation on the A9](https://doi.org/10.3389/ffutr.2021.766951) study measured traffic using complementary sensors. Their empirical setting does not establish accuracy on Iranian roads. | Match observations to the same directed edge and time window. Preserve coverage, age and uncertainty; do not treat independent provider ETAs as independent sensors or average different routes. Compare a simple bias correction and bounded weighted baseline before complex models. |
| Risk-aware routing | [Fan, Kalaba and Moore (2005)](https://doi.org/10.1007/s10957-005-7498-5) maximize on-time arrival probability under stochastic travel-time distributions. [Robust-routing research](https://www.sciencedirect.com/science/article/pii/S0377221718309214) describes a tradeoff between robustness and time. | Compare expected-time ranking with a user-selected uncertainty cost only after distribution calibration. Do not add edge quantiles as if independent or imply a guaranteed arrival time. |
| Uncertainty calibration | [Conformal prediction beyond exchangeability](https://doi.org/10.1214/23-AOS2276) addresses drift that can invalidate ordinary exchangeability-based coverage. | Existing split residual intervals remain research output. Measure coverage and width on later trips and held-out regions; revert to the uncalibrated baseline when evidence is stale. |

Personalized route recommendation research using
[collaborative filtering of GPS trajectories](https://doi.org/10.1080/17538947.2017.1326535)
and an [empirical shortest-path study](https://doi.org/10.1371/journal.pone.0134322)
suggest that predicted fastest paths do not necessarily describe actual
driver preferences. Neither supports learning individual preferences
without consent or a comparable holdout. Adaptive sensor weighting
[ABAFT](https://doi.org/10.1080/15472450.2023.2228198) is a further
research lead, not permission to combine proprietary feeds or evidence
that the same improvement transfers to Iran.

A route fusion experiment must first align permitted provider geometries to
one versioned directed graph, validate connectivity, turn/access restrictions
and the entire candidate with the independent engine, then evaluate the
result on a separate holdout. Stitching polylines where they intersect is
not routing. If legal graph evidence is unavailable, compare whole routes
and abstain from fusion. Personalization begins with explicit distance
preferences; learned preferences require consent and a separate evaluation,
not identity-based assumptions.

## Dataset review

The following findings are from repository README files and root inventories,
not validation of individual records. No datasets or notebooks were executed
or imported.

| Candidate | What the repository describes | Decision |
| --- | --- | --- |
| [Tehran Network GPS Dataset](https://github.com/mghatee/Tehran-Network-GPS-Dataset) | A spreadsheet describing 13,743 links, 7,784 nodes, coordinates, link lengths and intermediate points. The description does not establish timestamped GPS trips or measured travel times. | Historical topology reference only; license and graph age unresolved. Not an ETA training set. |
| [Tehran Traffic Sensors Analysis](https://github.com/rezaneo7/Tehran-s-Traffic-Sensors-Analysis) | Spark notebooks for frequent paths, clustering, PageRank and recommendations; the instructions require a separate CSV. | Dataset provenance, access, anonymization and license unverified. Do not ingest. |
| [Tehran Smart Route Planner](https://github.com/VahhabBM/tehran-smart-route-planner) | OSM graph and Gaussian traffic simulation, A* and simulated closures. | Useful synthetic test design, not empirical traffic evidence. No reuse license established. |
| [EDS3 Neshan project](https://github.com/Parinaz11/EDS3_ICDS_Neshan_Project) | Course notebooks describe predicting edge costs with weather, holidays and speed, then using Dijkstra. No training CSV is listed in the root. | Research lead only; no verified independent holdout, dataset permission or reproducible accuracy. |
| [Iran Public Transport](https://github.com/MohammadAmin-Andy/iran-public-transport) | Tehran BRT data with an ODbL notice; contribution instructions recommend copying station coordinates and addresses from Neshan. | Downstream notice does not establish upstream redistribution rights. Do not import until provenance and permission are reviewed. Not a driving-time dataset. |

Prioritize the pinned Geofabrik OSM extract for topology, qualified local
routes for protocol tests, independently reviewed public test scenarios for
legality, and newly consented observations for actual travel-time evaluation.
Separate synthetic, public fixture and real observation evidence in every
report. Do not collect vehicle identifiers, raw personal trajectories or
third-party data by default.

## Proposed acceptance targets

These are engineering starting points, not established industry standards
or measured outcomes. The owner must approve the comparative pilot protocol
and any external-service budget before data collection. Set targets before
evaluating the corresponding unseen holdout; do not retrofit them to the
three-case benchmark.

| Gate | Proposed target and denominator |
| --- | --- |
| Regression and fixture feasibility | 100% of pinned in-coverage expected-route requests pass schema, endpoint and numeric validation; all pinned expected-no-route cases fail explicitly; zero fabricated routes or confirmed illegal maneuvers. |
| Local alpha responsiveness | Warm p95 <= 250 ms for the normalized loopback route API at concurrency 8 on a recorded reference runner, with all attempted requests accounted for; record p99 and error rate. This is not a mobile or internet SLA. |
| Expanded route coverage | At least 300 distinct eligible public cases across route lengths, road classes, one-way roads, restrictions, boundary and parallel-road cases; report success separately for expected-route and expected-no-route. Target >= 99% valid responses on expected-route cases and zero confirmed illegal routes. Repeated requests do not increase the count of distinct safety cases. |
| ETA accuracy | On a previously unseen, paired, same-driven-route holdout, target >= 10% lower MAE than the best eligible preselected single-provider baseline, with the lower bound of a paired 95% confidence interval for improvement above zero. Report median, RMSE, bias and p90; no claim if comparable observations are missing. |
| Tail error | Target p90 absolute ETA error no more than 5% worse than the frozen baseline; report confidence intervals and strata rather than hiding regressions in averages. |
| ETA interval calibration | Nominal 90% interval; provisional empirical coverage 85-95%, with binomial or clustered confidence intervals and mean width. Do not promote if the lower uncertainty bound or meaningful subgroup results show undercoverage. |
| Map matching | On independently labeled traces, target >= 95% correct directed-edge identification among accepted samples, <= 1% confidently wrong edges, and >= 80% accepted coverage; report uncertain cases, all-sample accuracy and per-condition results. This is a research gate, not authority to give unsafe turn instructions. |
| Mobile resource budget | Measure on named physical devices, same screen/network/GPS settings, paired route sessions; no resource regression above 10% on agreed RAM, battery and reroute-latency baselines without owner review. Absolute budgets remain device-dependent. |
| External access and cost | Zero unauthorized calls or retained provider data; no paid call until a per-service rate and spending cap is approved. Record chargeable requests and cost per eligible trip. |

The initial ETA pilot should contain at least 100 distinct paired holdout
trips, but that is a floor, not a power calculation. Estimate paired error
variability from a separate pilot; calculate sample size for the chosen
minimum meaningful effect and cluster by driver/route/day when necessary.
Hold out later dates and at least one separate region. Avoid leaking
alternative predictions from a trip between training and testing. The
existing paired evaluator requires the same measured journey; for different
route choices use a separate controlled repeated-trip design and safety
review. A small or biased sample cannot establish superiority.

Keep the deployment decision separate from research success. Real driving,
background GPS, speech, battery, native dependency security, user privacy,
release signing, approved provider agreements and operational support are
additional release gates.
