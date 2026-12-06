import { defineConfig } from "vite";

const proxy = { "/v1": "http://127.0.0.1:8000", "/health": "http://127.0.0.1:8000" };

export default defineConfig({
  server: { host: "127.0.0.1", port: 15173, strictPort: true, proxy },
  preview: { host: "127.0.0.1", port: 4173, strictPort: true, proxy },
});
