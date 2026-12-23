import { defineConfig, mergeConfig } from "vitest/config";
import viteConfig from "./vite.config";

// Component tests run in jsdom; the backend is never called (each test answers fetch itself).
export default defineConfig((configEnv) => mergeConfig(viteConfig(configEnv), defineConfig({
  test: { environment: "jsdom", setupFiles: ["src/test/setup.ts"], include: ["src/**/*.test.{ts,tsx}"], restoreMocks: true },
})));
