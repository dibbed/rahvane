import { expect, test } from "@playwright/test";

// Synthetic provider response, not a measured trip.
const routes = [
  { provider: "valhalla", distance_m: 2944, duration_s: 283,
    geometry: [[54.43,36.84],[54.435,36.843],[54.44,36.85]],
    traffic_status: "unknown", restrictions_status: "unknown" },
  { provider: "valhalla", distance_m: 3757, duration_s: 347,
    geometry: [[54.43,36.84],[54.439,36.843],[54.44,36.85]],
    traffic_status: "unknown", restrictions_status: "unknown" },
];
const result = {
  routes,
  providers: [{ provider: "valhalla", status: "ok", latency_ms: 10 }],
  ranking: { scores: routes.map((route, route_index) => ({
    route_index, reported_eta_s: route.duration_s, distance_penalty_s: 0, cost_s: route.duration_s,
  })) },
};

test("renders ranked routes, switches selection, and invalidates stale results", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/v1/routes", async (route) => {
    expect(route.request().headers().authorization).toBe("Bearer test-token");
    expect(route.request().postDataJSON().origin).toEqual({ lat: 36.84, lon: 54.43 });
    await route.fulfill({ json: result });
  });
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.locator(".route-card")).toHaveCount(2);
  await expect(page.locator(".route-card").first()).toHaveAttribute("aria-pressed", "true");
  await page.locator(".route-card").last().click();
  await expect(page.locator(".route-card").last()).toHaveAttribute("aria-pressed", "true");
  await expect(page.locator(".maplibregl-canvas")).toBeVisible();
  await expect(page.getByTestId("map")).toHaveAttribute("data-ready", "true");
  expect(await page.evaluate(() => localStorage.length)).toBe(0);
  await page.getByLabel("مقصد", { exact: true }).fill("36.86, 54.44");
  await expect(page.locator(".route-card")).toHaveCount(0);
  expect(errors).toEqual([]);
});

test("handles authorization errors and invalid coordinates on a narrow viewport", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route("**/v1/routes", (route) => route.fulfill({ status: 401, json: {} }));
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("invalid");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.getByRole("alert")).toHaveText("توکن دسترسی معتبر نیست.");
  await page.getByLabel("مبدا", { exact: true }).fill("100, 54");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.getByRole("alert")).toHaveText("مختصات معتبر مبدا و مقصد را وارد کنید.");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test("selects a point on the map and advances to the destination", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("map")).toHaveAttribute("data-ready", "true");
  await page.getByRole("button", { name: "انتخاب مبدا روی نقشه" }).click();
  const old = await page.getByLabel("مبدا", { exact: true }).inputValue();
  await page.locator(".maplibregl-canvas").click({ position: { x: 300, y: 200 } });
  await expect(page.getByLabel("مبدا", { exact: true })).not.toHaveValue(old);
  await expect(page.getByRole("button", { name: "انتخاب مقصد روی نقشه" })).toHaveAttribute("aria-pressed", "true");
});

test("live Gorgan route via the local API", async ({ page }) => {
  test.skip(!process.env.RAHVANE_WEB_TEST_TOKEN, "Local live test requires an operator-managed API");
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const mapErrors: string[] = [];
  page.on("console", (message) => { if (message.type() === "error") mapErrors.push(message.text() + " at " + message.location().url); });
  const roadsResponse = page.waitForResponse((response) => response.url().endsWith("/local-roads.geojson"));
  await page.goto("/");
  expect((await roadsResponse).ok()).toBe(true);
  await page.getByLabel("توکن بک‌اند").fill(process.env.RAHVANE_WEB_TEST_TOKEN!);
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect.poll(() => page.locator(".route-card").count(), { timeout: 20000 }).toBeGreaterThanOrEqual(2);
  await expect(page.locator(".provider")).toContainText("valhalla");
  await expect(page.locator(".maplibregl-canvas")).toBeVisible();
  await expect(page.getByTestId("map")).toHaveAttribute("data-ready", "true");
  await expect(page.locator(".map-note")).toHaveText("مبدا یا مقصد را روی نقشه انتخاب کنید");
  await page.waitForTimeout(1000);
  if (process.env.RAHVANE_WEB_SCREENSHOT) {
    await page.screenshot({ path: "test-results/live-desktop.png" });
    await page.setViewportSize({ width: 390, height: 844 });
    await page.waitForTimeout(500);
    await page.screenshot({ path: "test-results/live-mobile.png", fullPage: true });
  }
  expect(errors).toEqual([]);
  expect(mapErrors).toEqual([]);
});


test("selects a Persian place result on a phone-sized screen", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route("**/v1/places/search", async (route) => {
    expect(route.request().headers().authorization).toBe("Bearer test-token");
    expect(route.request().postDataJSON().query).toBe("پارک شهر");
    await route.fulfill({ json: { source: "openstreetmap", places: [
      { name: "پارک شهر", aliases: [], kind: "point", point: { lat: 36.85, lon: 54.44 } },
    ] } });
  });
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByLabel("جستجوی مکان", { exact: true }).fill("پارک شهر");
  await page.getByRole("button", { name: "جستجو", exact: true }).click();
  await page.getByRole("button", { name: /پارک شهر/ }).click();
  await expect(page.getByLabel("مبدا", { exact: true })).toHaveValue("36.85000, 54.44000");
  await expect(page.getByRole("button", { name: "انتخاب مقصد روی نقشه" })).toHaveAttribute("aria-pressed", "true");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});


test("live Persian place search and route on a phone viewport", async ({ page }) => {
  test.skip(!process.env.RAHVANE_WEB_TEST_TOKEN, "Local Gorgan index and backend required");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill(process.env.RAHVANE_WEB_TEST_TOKEN!);
  await page.getByRole("button", { name: "انتخاب مقصد روی نقشه" }).click();
  await page.getByLabel("جستجوی مکان", { exact: true }).fill("خيابان جامي");
  await page.getByRole("button", { name: "جستجو", exact: true }).click();
  await expect(page.locator(".place-result").first()).toContainText("خیابان جامی");
  await page.locator(".place-result").first().click();
  await expect(page.getByLabel("مقصد", { exact: true })).toHaveValue("36.85316, 54.44147");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect.poll(() => page.locator(".route-card").count(), { timeout: 15000 }).toBeGreaterThanOrEqual(1);
  await expect(page.locator(".provider")).toContainText("valhalla");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  if (process.env.RAHVANE_WEB_SCREENSHOT) {
    await page.screenshot({ path: "test-results/live-place-mobile.png", fullPage: true });
  }
});

test("swaps endpoints and clears the previous route comparison", async ({ page }) => {
  const submitted: unknown[] = [];
  await page.route("**/v1/routes", async (route) => {
    submitted.push(route.request().postDataJSON().origin);
    await route.fulfill({ json: result });
  });
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.locator(".route-card")).toHaveCount(2);

  const swap = page.getByRole("button", { name: "جابه‌جایی مبدا و مقصد" });
  await expect(swap).toBeVisible({ timeout: 3000 });
  await swap.click();
  await expect(page.getByLabel("مبدا", { exact: true })).toHaveValue("36.85000, 54.44000");
  await expect(page.getByLabel("مقصد", { exact: true })).toHaveValue("36.84000, 54.43000");
  await expect(page.locator(".route-card")).toHaveCount(0);

  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.locator(".route-card")).toHaveCount(2);
  expect(submitted).toEqual([{ lat: 36.84, lon: 54.43 }, { lat: 36.85, lon: 54.44 }]);
});


test("distinguishes no route from an unavailable routing engine", async ({ page }) => {
  let statuses = ["no_route"];
  await page.route("**/v1/routes", (route) => route.fulfill({
    status: 503,
    json: { detail: { providers: statuses.map((status) => ({ status })) } },
  }));
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  const submit = page.getByRole("button", { name: "مقایسه مسیرها" });
  await submit.click();
  await expect(page.getByRole("alert")).toContainText("برای این نقاط مسیری پیدا نشد.");
  await expect(page.locator(".route-card")).toHaveCount(0);
  statuses = ["no_route", "unavailable"];
  await submit.click();
  await expect(page.getByRole("alert")).toHaveText("موتور مسیریابی در دسترس نیست. دوباره تلاش کنید.");
  await expect(page.locator(".route-card")).toHaveCount(0);
});


test("sends a reference point only when proximity search is selected", async ({ page }) => {
  const submitted: unknown[] = [];
  await page.route("**/v1/places/search", async (route) => {
    submitted.push(route.request().postDataJSON().near);
    await route.fulfill({ json: { source: "openstreetmap", places: [] } });
  });
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByLabel("جستجوی مکان", { exact: true }).fill("پارک شهر");
  const search = page.getByRole("button", { name: "جستجو", exact: true });
  await search.click();
  await expect(page.locator(".search-message")).toContainText("نتیجه‌ای پیدا نشد");
  await page.getByRole("checkbox", { name: "مرتب‌سازی بر اساس نزدیکی به مبدا" }).check();
  await search.click();
  await expect(page.locator(".search-message")).toContainText("نتیجه‌ای پیدا نشد");
  expect(submitted).toEqual([undefined, { lat: 36.84, lon: 54.43 }]);
});

test("shows the reason for the recommended route without implying measured accuracy", async ({ page }) => {
  await page.route("**/v1/routes", (route) => route.fulfill({ json: {
    ...result,
    ranking: { ...result.ranking, selection: {
      route_index: 0, runner_up_index: 1, cost_margin_s: 64, reason: "lowest_cost",
    } },
  } }));
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.getByTestId("selection-reason")).toContainText("کمترین هزینه");
  await page.locator(".route-card").last().click();
  await expect(page.getByTestId("selection-reason")).toContainText("کمترین هزینه");
});

test("rejects a selection explanation that contradicts the reported scores", async ({ page }) => {
  await page.route("**/v1/routes", (route) => route.fulfill({ json: {
    ...result,
    ranking: { ...result.ranking, selection: {
      route_index: 1, runner_up_index: 0, cost_margin_s: 64, reason: "lowest_cost",
    } },
  } }));
  await page.goto("/");
  await page.getByLabel("توکن بک‌اند").fill("test-token");
  await page.getByRole("button", { name: "مقایسه مسیرها" }).click();
  await expect(page.getByRole("alert")).toBeVisible();
  await expect(page.locator(".route-card")).toHaveCount(0);
});
