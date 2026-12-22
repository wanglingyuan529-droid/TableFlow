import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests',
  workers: 1,
  timeout: 60_000,
  use: {
    channel: 'chrome',
    actionTimeout: 7_000,
    baseURL: process.env.TABLEFLOW_E2E_ORIGIN ?? 'http://127.0.0.1:8080',
    trace: 'retain-on-failure',
  },
})
