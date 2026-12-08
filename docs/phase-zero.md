# Phase zero decision record

2026-12-08. Scope: the independent alpha and its research plan, not
approval of a commercial service, a field-navigation release or an
accuracy claim. The original roadmap requires public research and
feasibility work before implementation, and explicitly permits continuing
with independent routing when official provider access is unavailable.

| Roadmap requirement | Evidence / decision |
| --- | --- |
| API research | Public interface and authentication comparison, access and commercial-use gaps recorded in [feasibility](feasibility.md). No live provider access claimed. |
| Similar projects | [Research decisions](research-decisions.md) records related work, applicability, dataset provenance limits and the intended experiments. No novelty or superiority claim. |
| GitHub research | All originally named repositories and organizations checked; extra references and license evidence recorded in feasibility. |
| License review | Engine and map library licenses identified; OSM data obligations and unlicensed/noncommercial sources distinguished. No unapproved upstream data or code imported. Unresolved provider terms are an activation blocker. |
| Name | Retain Rahvane. GitHub repository-name search on this date found only dibbed/rahvane. This is not a trademark clearance or guarantee of availability outside GitHub. |
| Independent engine | Select Valhalla for this alpha, using the existing qualified graph and Android integration. Three actual server benchmarks and the pgRouting proof are documented in [engine benchmark](engine-benchmark.md). |
| Repository | Existing dibbed/rahvane, default main, development and feature branches present. The repository is public by the owner's later visibility decision, rather than the original private requirement. No visibility change made. |
| Success criteria | Explicit, provisional measurable gates in [research decisions](research-decisions.md). Freeze owner-approved targets and a powered study protocol before collecting or evaluating field data. |

The independent-engine research is sufficient to proceed with the
existing modular monolith; there is no evidence to justify moving the
application to a new engine or adding a database routing service. OSRM
has a measured speed advantage on the small fixture. Valhalla provides
the existing routing, country qualification, matching and offline mobile
implementation. Neither result proves better route accuracy.

## Boundaries for subsequent phases

- Keep Neshan and Balad disabled. The API currently constructs only the
  configured Valhalla adapter. The Neshan directions and Balad place-search
  adapters are contract-tested, not evidence of live service access.
  Obtain documented permissions, allowed retention, attribution, display
  on other maps, derived statistics and training rights, current rates,
  quotas, SLA and bounded live compatibility checks before activation.
  Balad directions require an official contract. Do not guess its endpoint
  or use unofficial MCPs to circumvent restrictions.
- Research use of existing public sources does not grant distribution or
  training rights. The repository has no root software license as of this
  review; public visibility is not an open-source license. The owner must
  choose any future software license separately. Do not introduce one
  implicitly. Review pinned third-party licenses before distribution.
- Expand labelled route legality, expected-no-route and long-distance
  coverage during route validation. The 300-case exploratory sample is
  not a substitute for that study. Collect consented field observations
  before enabling statistical ETA corrections, traffic fusion or learned
  preferences. Evaluate against frozen baselines and holdouts.
- Keep production deployment and real-device navigation readiness as
  later gates. No physical-device accuracy, commercial API permission or
  nationwide coverage was established by phase zero.

Decision: close the independent research/design workstream after review
of this change. External-provider clearance and final pilot approval
remain conditional prerequisites of their respective features, not a
reason to stop independent development. This record does not waive the
repository's CI and review gates.
