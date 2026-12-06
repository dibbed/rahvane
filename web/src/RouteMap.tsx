import { useEffect, useRef, useState } from "react";
import * as maplibregl from "maplibre-gl";
import type { GeoJSONSource, StyleSpecification } from "maplibre-gl";
import type { FeatureCollection } from "geojson";
import type { Point, Route } from "./api";
import "maplibre-gl/dist/maplibre-gl.css";
import workerUrl from "maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url";

maplibregl.setWorkerUrl(workerUrl);

const empty: FeatureCollection = { type: "FeatureCollection", features: [] };
const roadsUrl = import.meta.env.VITE_LOCAL_ROADS_URL as string | undefined;
const customStyle = import.meta.env.VITE_MAP_STYLE_URL as string | undefined;
const localStyle: StyleSpecification = {
  version: 8,
  sources: roadsUrl ? { roads: { type: "geojson", data: roadsUrl, attribution: "© OpenStreetMap contributors" } } : {},
  layers: [
    { id: "background", type: "background", paint: { "background-color": "#e9eee7" } },
    ...(roadsUrl ? [
      { id: "roads-outline", type: "line" as const, source: "roads", paint: { "line-color": "#c6d0c4", "line-width": 3.5 } },
      { id: "roads-fill", type: "line" as const, source: "roads", paint: { "line-color": "#fffef9", "line-width": 2 } },
    ] : []),
  ],
};

type Props = {
  origin: Point | null;
  destination: Point | null;
  routes: Route[];
  selected: number;
  onPick: (point: Point) => void;
};

export function RouteMap({ origin, destination, routes, selected, onPick }: Props) {
  const container = useRef<HTMLDivElement>(null);
  const map = useRef<maplibregl.Map | null>(null);
  const routeBounds = useRef<maplibregl.LngLatBounds | null>(null);
  const picker = useRef(onPick);
  const [ready, setReady] = useState(false);
  const [error, setError] = useState(false);
  useEffect(() => { picker.current = onPick; }, [onPick]);

  useEffect(() => {
    if (!container.current) return;
    let instance: maplibregl.Map;
    try {
      instance = new maplibregl.Map({
        container: container.current,
        style: customStyle || localStyle,
        center: [54.435, 36.845],
        zoom: 13,
        attributionControl: { customAttribution: '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>' },
      });
    } catch {
      setError(true);
      return;
    }
    map.current = instance;
    instance.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-left");
    instance.on("error", () => setError(true));
    instance.on("load", () => {
      instance.addSource("rahvane-routes", { type: "geojson", data: empty });
      instance.addLayer({
        id: "rahvane-other-routes", type: "line", source: "rahvane-routes",
        filter: ["==", ["get", "selected"], false],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#718aaa", "line-width": 5, "line-opacity": 0.75 },
      });
      instance.addLayer({
        id: "rahvane-selected-route", type: "line", source: "rahvane-routes",
        filter: ["==", ["get", "selected"], true],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#196b50", "line-width": 7 },
      });
      instance.addSource("rahvane-points", { type: "geojson", data: empty });
      instance.addLayer({
        id: "rahvane-points", type: "circle", source: "rahvane-points",
        paint: {
          "circle-radius": 8, "circle-stroke-width": 3, "circle-stroke-color": "#ffffff",
          "circle-color": ["case", ["==", ["get", "origin"], true], "#196b50", "#a94939"],
        },
      });
      setReady(true);
    });
    instance.on("click", (event) => picker.current({
      lat: event.lngLat.lat,
      lon: ((event.lngLat.lng + 180) % 360 + 360) % 360 - 180,
    }));
    const observer = new ResizeObserver(() => {
      instance.resize();
      if (routeBounds.current) instance.fitBounds(routeBounds.current, { padding: 48, maxZoom: 16, duration: 0 });
    });
    observer.observe(container.current);
    return () => { observer.disconnect(); instance.remove(); map.current = null; };
  }, []);

  useEffect(() => {
    if (!ready || !map.current) return;
    const source = map.current.getSource("rahvane-routes") as GeoJSONSource;
    void source.setData({
      type: "FeatureCollection",
      features: routes.map((route, index) => ({
        type: "Feature", properties: { selected: index === selected },
        geometry: { type: "LineString", coordinates: route.geometry },
      })),
    });
  }, [ready, routes, selected]);

  useEffect(() => {
    if (!ready || !map.current) return;
    const source = map.current.getSource("rahvane-points") as GeoJSONSource;
    const features: FeatureCollection["features"] = [];
    if (origin) features.push({ type: "Feature", properties: { origin: true }, geometry: { type: "Point", coordinates: [origin.lon, origin.lat] } });
    if (destination) features.push({ type: "Feature", properties: { origin: false }, geometry: { type: "Point", coordinates: [destination.lon, destination.lat] } });
    void source.setData({ type: "FeatureCollection", features });
  }, [ready, origin, destination]);

  useEffect(() => {
    routeBounds.current = null;
    if (!ready || !map.current || !routes.length) return;
    const bounds = new maplibregl.LngLatBounds();
    for (const route of routes) for (const point of route.geometry) bounds.extend(point);
    routeBounds.current = bounds;
    map.current.fitBounds(bounds, { padding: 48, maxZoom: 16, duration: 0 });
  }, [ready, routes]);

  return <section className="map-panel" aria-label="نقشه مسیرها">
    <div ref={container} className="map-canvas" data-testid="map" data-ready={ready} />
    <div className="map-note" role="status">
      {error ? "نمایش بخشی از نقشه ممکن نیست؛ مختصات را دستی وارد کنید." :
        customStyle || roadsUrl ? "مبدا یا مقصد را روی نقشه انتخاب کنید" : "نقشه پایه تنظیم نشده است؛ فقط هندسه مسیر نمایش داده می‌شود."}
    </div>
    <div className="map-key"><span className="legend-dot start" /> مبدا <span className="legend-dot end" /> مقصد</div>
  </section>;
}
