import { createRoot } from "react-dom/client";
import { useMemo, useRef, useState, type FormEvent } from "react";
import { fetchRoutes, parsePoint, RouteError, type Point, type RouteResult, type SelectionReason } from "./api";
import { RouteMap } from "./RouteMap";
import { PlaceSearch } from "./PlaceSearch";
import "./style.css";

const fa = new Intl.NumberFormat("fa-IR", { maximumFractionDigits: 1 });
const integer = new Intl.NumberFormat("fa-IR", { maximumFractionDigits: 0 });
const formatDuration = (seconds: number) => seconds >= 60 ? fa.format(seconds / 60) + " دقیقه" : integer.format(seconds) + " ثانیه";
const statusNames: Record<string, string> = {
  ok: "در دسترس", timeout: "پایان مهلت پاسخ", rate_limited: "محدودیت درخواست",
  unavailable: "خارج از دسترس", invalid_response: "پاسخ نامعتبر", no_route: "مسیر یافت نشد",
};

const selectionReasons: Record<SelectionReason, string> = {
  only_candidate: "تنها مسیر دریافت‌شده",
  input_order_tiebreak: "هزینه‌ها برابر بودند؛ انتخاب به ترتیب ورودی",
  distance_preference_tradeoff: "ترجیح فاصله کمتر با در نظر گرفتن زمان",
  lowest_cost: "کمترین هزینه مقایسه",
};

function App() {
  const [originText, setOriginText] = useState("36.84000, 54.43000");
  const [destinationText, setDestinationText] = useState("36.85000, 54.44000");
  const [pick, setPick] = useState<"origin" | "destination">("origin");
  const [token, setToken] = useState("");
  const [penalty, setPenalty] = useState(0);
  const [result, setResult] = useState<RouteResult | null>(null);
  const [selected, setSelected] = useState(0);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState("");
  const active = useRef<AbortController | null>(null);
  const origin = useMemo(() => parsePoint(originText), [originText]);
  const destination = useMemo(() => parsePoint(destinationText), [destinationText]);

  function clearResult() {
    active.current?.abort();
    active.current = null;
    setPending(false);
    setResult(null);
    setMessage("");
  }

  function changePoint(which: "origin" | "destination", value: string) {
    clearResult();
    if (which === "origin") setOriginText(value);
    else setDestinationText(value);
  }

  function choosePoint(point: Point) {
    changePoint(pick, point.lat.toFixed(5) + ", " + point.lon.toFixed(5));
    setPick(pick === "origin" ? "destination" : "origin");
  }

  function swapEndpoints() {
    clearResult();
    setOriginText(destinationText);
    setDestinationText(originText);
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    clearResult();
    if (!origin || !destination) {
      setMessage("مختصات معتبر مبدا و مقصد را وارد کنید.");
      return;
    }
    if (origin.lat === destination.lat && origin.lon === destination.lon) {
      setMessage("مبدا و مقصد نباید یکسان باشند.");
      return;
    }
    if (!token.trim()) {
      setMessage("توکن دسترسی بک‌اند را وارد کنید.");
      return;
    }
    const controller = new AbortController();
    active.current = controller;
    setPending(true);
    const timeout = window.setTimeout(() => controller.abort(), 15000);
    try {
      const data = await fetchRoutes(origin, destination, token.trim(), penalty, controller.signal);
      if (active.current !== controller) return;
      setResult(data);
      setSelected(data.ranking.scores[0].route_index);
    } catch (error) {
      if (active.current !== controller) return;
      setMessage(error instanceof RouteError && error.status === 401 ? "توکن دسترسی معتبر نیست." :
        error instanceof RouteError && error.noRoute ? "برای این نقاط مسیری پیدا نشد. مبدا و مقصد را نزدیک خیابان‌های نقشه انتخاب کنید." :
        error instanceof RouteError && error.status === 503 ? "موتور مسیریابی در دسترس نیست. دوباره تلاش کنید." :
        controller.signal.aborted ? "زمان دریافت پاسخ به پایان رسید." : "دریافت مسیر ناموفق بود. اتصال بک‌اند را بررسی کنید.");
    } finally {
      window.clearTimeout(timeout);
      if (active.current === controller) { active.current = null; setPending(false); }
    }
  }

  return <main className="layout">
    <aside className="sidebar">
      <header className="brand">
        <div className="brand-mark" aria-hidden="true"><svg viewBox="0 0 32 32"><path d="M7 25 14 7l5 8 6-2-5 12-6-4-7 4Z" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinejoin="round" /></svg></div>
        <div><h1>راه‌وانه</h1><p>مقایسه مسیرهای شهری</p></div>
        <span className="local-tag">نسخه محلی</span>
      </header>
      <section className="planner">
        <h2>برنامه‌ریزی مسیر</h2>
        <p className="muted">مختصات را وارد کنید یا نقطه‌ای روی نقشه بزنید.</p>
        <label htmlFor="token" className="field">توکن بک‌اند
          <input id="token" type="password" dir="ltr" autoComplete="off" value={token} onChange={(e) => { clearResult(); setToken(e.target.value); }} />
        </label>
        <PlaceSearch token={token} target={pick} origin={origin} onChoose={choosePoint} />
        <form onSubmit={submit}>
          <div className="point-row">
            <span className="point-dot start" />
            <label htmlFor="origin">مبدا
              <input id="origin" dir="ltr" value={originText} onChange={(e) => changePoint("origin", e.target.value)} />
            </label>
            <button type="button" className={pick === "origin" ? "pick active" : "pick"} aria-label="انتخاب مبدا روی نقشه" aria-pressed={pick === "origin"} onClick={() => setPick("origin")}>نقشه</button>
          </div>
          <div className="point-row">
            <span className="point-dot end" />
            <label htmlFor="destination">مقصد
              <input id="destination" dir="ltr" value={destinationText} onChange={(e) => changePoint("destination", e.target.value)} />
            </label>
            <button type="button" className={pick === "destination" ? "pick active" : "pick"} aria-label="انتخاب مقصد روی نقشه" aria-pressed={pick === "destination"} onClick={() => setPick("destination")}>نقشه</button>
          </div>
          <button type="button" className="pick" onClick={swapEndpoints}>جابه‌جایی مبدا و مقصد</button>
          <p className="coordinate-hint">ترتیب مختصات: عرض، طول جغرافیایی</p>
          <label htmlFor="preference" className="field">ترجیح مسیر
            <select id="preference" value={penalty} onChange={(e) => { clearResult(); setPenalty(Number(e.target.value)); }}>
              <option value={0}>کمترین زمان اعلام‌شده</option>
              <option value={60}>تعادل زمان و فاصله (۶۰ ثانیه / کیلومتر)</option>
            </select>
          </label>
          <button type="submit" className="primary" disabled={pending}>{pending ? "در حال یافتن مسیر…" : "مقایسه مسیرها"}</button>
        </form>
        {message && <p className="error" role="alert">{message}</p>}
      </section>
      <section className="results" aria-live="polite">
        <div className="section-title"><h2>مسیرهای پیشنهادی</h2>{result && <span>{integer.format(result.routes.length)} مسیر</span>}</div>
        {!result && <p className="empty">{pending ? "در حال دریافت اطلاعات از موتور مسیریابی…" : "مسیرها بعد از دریافت پاسخ واقعی نمایش داده می‌شوند."}</p>}
        {result && <>
          {result.ranking.selection && <p className="muted notice" data-testid="selection-reason">
            دلیل پیشنهاد موتور: {selectionReasons[result.ranking.selection.reason]}
          </p>}
          <div className="route-list">
            {result.ranking.scores.map((score, order) => {
              const route = result.routes[score.route_index];
              return <button key={score.route_index} className={"route-card " + (selected === score.route_index ? "selected" : "")}
                aria-pressed={selected === score.route_index} onClick={() => setSelected(score.route_index)}>
                <span className="route-top"><strong>{formatDuration(route.duration_s)}</strong><span>{order === 0 ? "پیشنهاد موتور" : "جایگزین " + integer.format(order)}</span></span>
                <span className="route-meta">{fa.format(route.distance_m / 1000)} کیلومتر <bdi>{route.provider}</bdi></span>
                <span className="score">هزینه مقایسه: {formatDuration(score.cost_s)}{penalty > 0 ? " (شامل جریمه فاصله)" : ""}</span>
              </button>;
            })}
          </div>
          <p className="muted notice">زمان‌ها تخمین اعلام‌شده هستند. ترافیک زنده و محدودیت معابر تأیید نشده‌اند.</p>
          <h3>وضعیت منابع</h3>
          {result.providers.map((provider, i) => <div className="provider" key={i}>
            <bdi>{provider.provider}</bdi><span>{statusNames[provider.status] || "نامشخص"}</span><small>{integer.format(provider.latency_ms)} ms</small>
          </div>)}
        </>}
      </section>
      <footer>داده مسیر: موتور مستقل و OpenStreetMap</footer>
    </aside>
    <RouteMap origin={origin} destination={destination} routes={result?.routes ?? []} selected={selected} onPick={choosePoint} />
  </main>;
}

createRoot(document.getElementById("root")!).render(<App />);
