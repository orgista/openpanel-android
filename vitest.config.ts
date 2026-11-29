import { defineConfig } from "vitest/config";

// The app UI is native (android/); only the config builder and script checks are tested here.
export default defineConfig({
  test: {
    include: ["scripts/**/*.test.mjs", "config-builder/**/*.test.ts"],
  },
});
