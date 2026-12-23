import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import path from "node:path";

export default defineConfig(({ mode }) => ({
  base: "/",
  plugins: [react(), tailwindcss()],
  resolve: { alias: { "@": path.resolve(import.meta.dirname, "src") } },
  // Dev only: the browser talks to one origin (5173) and Vite forwards /api to the backend, so the session cookie
  // needs no CORS. The app never names the backend's address itself.
  // VITE_DEV_API_TARGET (frontend/.env.example) changes where /api goes; read here only, never in app code.
  // ws: the terminal's WebSocket (/api/v1/terminal/ws) goes the same way; the browser's Origin is passed on unchanged.
  server: {
    proxy: {
      "/api": { target: loadEnv(mode, import.meta.dirname, "VITE_").VITE_DEV_API_TARGET || "http://localhost:8080", ws: true },
    },
  },
}));
