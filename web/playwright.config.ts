import { defineConfig } from "@playwright/test";

const preview = process.env.RAHVANE_WEB_PREVIEW === "1";
const url = preview ? "http://127.0.0.1:4173" : "http://127.0.0.1:15173";

export default defineConfig({
  testDir: "./tests",
  fullyParallel: false,
  workers: 1,
  timeout: 30000,
  use: {
    baseURL: url,
    channel: process.env.PLAYWRIGHT_CHANNEL || undefined,
    launchOptions: { args: ["--enable-unsafe-swiftshader"] },
    viewport: { width: 1440, height: 900 },
  },
  webServer: {
    command: preview ? "npm run preview" : "npm run dev",
    url,
    reuseExistingServer: false,
    timeout: 30000,
  },
});
