import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: 'e2e',
  outputDir: 'e2e/output/results',
  workers: 1,
  timeout: 90_000,
  reporter: 'line',
  use: { baseURL: 'http://127.0.0.1:5000', actionTimeout: 10_000 },
});
