import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import path from "node:path";

export default defineConfig({
  base: "/",
  plugins: [react(), tailwindcss()],
  resolve: { alias: { "@": path.resolve(import.meta.dirname, "src") } },
  // Dev only: the browser talks to one origin (5173) and Vite forwards /api to the backend, so the session cookie
  // needs no CORS. The app never names the backend's address itself.
  server: { proxy: { "/api": "http://localhost:8080" } },
});
