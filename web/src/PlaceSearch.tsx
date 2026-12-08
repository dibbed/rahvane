import { useEffect, useRef, useState, type FormEvent } from "react";
import { fetchPlaces, RouteError, type Place, type Point } from "./api";

type Props = {
  token: string;
  target: "origin" | "destination";
  origin: Point | null;
  onChoose: (point: Point) => void;
};

export function PlaceSearch({ token, target, origin, onChoose }: Props) {
  const [query, setQuery] = useState("");
  const [preferNearby, setPreferNearby] = useState(false);
  const [places, setPlaces] = useState<Place[]>([]);
  const [message, setMessage] = useState("");
  const [pending, setPending] = useState(false);
  const active = useRef<AbortController | null>(null);

  function reset() {
    active.current?.abort();
    active.current = null;
    setPending(false);
    setPlaces([]);
    setMessage("");
  }

  useEffect(() => {
    reset();
    return () => { active.current?.abort(); active.current = null; };
  }, [token, target, origin, preferNearby]);

  async function search(event: FormEvent) {
    event.preventDefault();
    reset();
    if (query.trim().length < 2) {
      setMessage("حداقل دو حرف وارد کنید.");
      return;
    }
    if (!token.trim()) {
      setMessage("ابتدا توکن بک‌اند را وارد کنید.");
      return;
    }
    const controller = new AbortController();
    active.current = controller;
    setPending(true);
    const timeout = window.setTimeout(() => controller.abort(), 10000);
    try {
      const results = await fetchPlaces(query.trim(), token.trim(), controller.signal, preferNearby ? origin : null);
      if (active.current !== controller) return;
      setPlaces(results);
      if (!results.length) setMessage("در داده‌های محلی نتیجه‌ای پیدا نشد.");
    } catch (error) {
      if (active.current !== controller) return;
      setMessage(error instanceof RouteError && error.status === 503
        ? "جستجوی محلی هنوز فعال نشده است."
        : error instanceof RouteError && error.status === 401
          ? "توکن دسترسی معتبر نیست."
          : "جستجو ناموفق بود. دوباره تلاش کنید.");
    } finally {
      window.clearTimeout(timeout);
      if (active.current === controller) { active.current = null; setPending(false); }
    }
  }

  return <section className="place-search" aria-label="جستجوی مکان در نقشه محلی">
    <form onSubmit={search}>
      <label htmlFor="place-query">جستجوی مکان</label>
      <p className="muted">انتخاب برای {target === "origin" ? "مبدا" : "مقصد"} · داده OSM محلی</p>
      <label className="muted"><input type="checkbox" checked={preferNearby && origin !== null}
        disabled={origin === null} onChange={(event) => setPreferNearby(event.target.checked)} /> مرتب‌سازی بر اساس نزدیکی به مبدا</label>
      <div className="search-row">
        <input id="place-query" value={query} maxLength={120} placeholder="نام خیابان یا مکان"
          onChange={(event) => { reset(); setQuery(event.target.value); }} />
        <button type="submit" className="pick" disabled={pending}>{pending ? "در حال جستجو…" : "جستجو"}</button>
      </div>
    </form>
    {message && <p className="search-message" role="status">{message}</p>}
    {places.length > 0 && <div className="search-results">
      {places.map((place, i) => <button key={i} type="button" className="place-result"
        onClick={() => { reset(); setQuery(""); onChoose(place.point); }}>
        <strong>{place.name}</strong>
        <span>{place.kind === "road" ? "نقطه‌ای روی معبر" : place.kind === "address" ? "پلاک ثبت‌شده؛ ورودی تأیید نشده" : "مکان ثبت‌شده"} · <bdi>{place.point.lat.toFixed(5)}, {place.point.lon.toFixed(5)}</bdi></span>
      </button>)}
    </div>}
  </section>;
}
