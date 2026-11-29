import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// The production build lands in the jar (META-INF/resources), served by Spring Boot at "/".
// In development (`npm run dev`), API calls are proxied to the Spring Boot application.
const backend = process.env.MAESTRO_BACKEND ?? "http://localhost:8080";

export default defineConfig({
  plugins: [react(), tailwindcss()],
  build: {
    outDir: "target/classes/META-INF/resources",
    emptyOutDir: true,
    // Internal tool: ~190 kB gzipped (React + React Flow), served from the same host. No need to split.
    chunkSizeWarningLimit: 700,
    rolldownOptions: {
      onwarn(warning, warn) {
        // "use no memo" in React Flow's compiler runtime: harmless once bundled.
        if (warning.code === "MODULE_LEVEL_DIRECTIVE") return;
        warn(warning);
      },
    },
  },
  server: {
    proxy: {
      "/api": { target: backend, changeOrigin: true },
      "/simulators": { target: backend, changeOrigin: true },
    },
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["src/test-setup.ts"],
  },
});
