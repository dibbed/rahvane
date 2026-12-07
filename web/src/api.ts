export type Coordinate = [number, number];
export type Point = { lat: number; lon: number };
export type Route = {
  provider: string;
  distance_m: number;
  duration_s: number;
  geometry: Coordinate[];
  traffic_status: string;
  restrictions_status: string;
};
export type ProviderStatus = { provider: string; status: string; latency_ms: number };
export type Score = { route_index: number; reported_eta_s: number; distance_penalty_s: number; cost_s: number };
export type SelectionReason = "only_candidate" | "input_order_tiebreak" | "distance_preference_tradeoff" | "lowest_cost";
export type RouteSelection = {
  route_index: number;
  runner_up_index: number | null;
  cost_margin_s: number | null;
  reason: SelectionReason;
};
export type RouteResult = {
  routes: Route[];
  providers: ProviderStatus[];
  ranking: { scores: Score[]; selection?: RouteSelection | null };
};

export function parsePoint(text: string): Point | null {
  const digits = "۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩";
  const normalized = text.replace(/[۰-۹٠-٩]/g, (digit) => String(digits.indexOf(digit) % 10))
    .replace(/،/g, ",").replace(/٫/g, ".");
  const parts = normalized.split(",").map((part) => part.trim());
  if (parts.length !== 2 || parts.some((part) => !/^[+-]?(?:\d+(?:\.\d+)?|\.\d+)$/.test(part))) return null;
  const [lat, lon] = parts.map(Number);
  return Math.abs(lat) <= 90 && Math.abs(lon) <= 180 ? { lat, lon } : null;
}

function positive(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value > 0;
}

function validCoordinate(value: unknown): boolean {
  return Array.isArray(value) && value.length === 2 &&
    value.every((part) => typeof part === "number" && Number.isFinite(part)) &&
    Math.abs(value[0]) <= 180 && Math.abs(value[1]) <= 90;
}

function validResult(value: unknown): value is RouteResult {
  if (!value || typeof value !== "object") return false;
  const result = value as RouteResult;
  return Array.isArray(result.routes) && result.routes.length > 0 && result.routes.length <= 9 &&
    result.routes.every((route) => route && typeof route.provider === "string" &&
      positive(route.duration_s) && positive(route.distance_m) &&
      Array.isArray(route.geometry) && route.geometry.length >= 2 &&
      route.geometry.length <= 100000 && route.geometry.every(validCoordinate)) &&
    Array.isArray(result.providers) && result.providers.every((provider) =>
      provider && typeof provider.provider === "string" && typeof provider.status === "string" &&
      typeof provider.latency_ms === "number" && Number.isFinite(provider.latency_ms) && provider.latency_ms >= 0) &&
    Array.isArray(result.ranking?.scores) && result.ranking.scores.length === result.routes.length &&
    new Set(result.ranking.scores.map((score) => score?.route_index)).size === result.routes.length &&
    result.ranking.scores.every((score) => score && Number.isInteger(score.route_index) &&
      score.route_index >= 0 && score.route_index < result.routes.length &&
      positive(score.reported_eta_s) && positive(score.cost_s) &&
      typeof score.distance_penalty_s === "number" && Number.isFinite(score.distance_penalty_s) &&
      score.distance_penalty_s >= 0) &&
    validSelection(result.ranking.selection, result.ranking.scores);
}

function validSelection(selection: RouteSelection | null | undefined, scores: Score[]): boolean {
  // Older alpha servers do not return a selection explanation.
  if (selection == null) return true;
  if (selection.route_index !== scores[0].route_index) return false;
  const winner = scores[0];
  const next = scores[1];
  if (!next) return selection.reason === "only_candidate" &&
    selection.runner_up_index === null && selection.cost_margin_s === null;
  const reason = winner.cost_s === next.cost_s ? "input_order_tiebreak" :
    scores.some((score) => score.reported_eta_s < winner.reported_eta_s) ?
      "distance_preference_tradeoff" : "lowest_cost";
  return selection.reason === reason && selection.runner_up_index === next.route_index &&
    selection.cost_margin_s === next.cost_s - winner.cost_s &&
    selection.cost_margin_s >= 0;
}

export class RouteError extends Error {
  constructor(public readonly status: number, public readonly noRoute = false) {
    super("Route request failed");
  }
}

export async function fetchRoutes(
  origin: Point, destination: Point, token: string, penalty: number, signal: AbortSignal,
): Promise<RouteResult> {
  const response = await fetch("/v1/routes", {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: "Bearer " + token },
    body: JSON.stringify({ origin, destination, alternates: 2, distance_penalty_s_per_km: penalty }),
    credentials: "omit", cache: "no-store", redirect: "error", signal,
  });
  if (!response.ok) {
    const body = response.status === 503 ? await response.json().catch(() => null) : null;
    const providers: unknown = body?.detail?.providers;
    const noRoute = Array.isArray(providers) && providers.length > 0 &&
      providers.every((provider) => provider?.status === "no_route");
    throw new RouteError(response.status, noRoute);
  }
  const data: unknown = await response.json();
  if (!validResult(data)) throw new RouteError(502);
  return data;
}


export type Place = { name: string; kind: "point" | "road" | "address"; point: Point };

export async function fetchPlaces(query: string, token: string, signal: AbortSignal, near: Point | null = null): Promise<Place[]> {
  const response = await fetch("/v1/places/search", {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: "Bearer " + token },
    body: JSON.stringify({ query, limit: 8, ...(near ? { near } : {}) }),
    credentials: "omit", cache: "no-store", redirect: "error", signal,
  });
  if (!response.ok) throw new RouteError(response.status);
  const data = await response.json();
  if (data?.source !== "openstreetmap" || !Array.isArray(data.places) || data.places.length > 8 ||
      !data.places.every((p: Place) => p && typeof p.name === "string" && p.name.length > 0 &&
        p.name.length <= 200 && (p.kind === "point" || p.kind === "road" || p.kind === "address") &&
        p.point && validCoordinate([p.point.lon, p.point.lat]))) {
    throw new RouteError(502);
  }
  return data.places;
}
