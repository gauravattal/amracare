// DEV-014 browser tests. The app is built with .env.e2e (login server at http://kc.test, which does not exist):
// e2e/fake-keycloak.ts answers it and /api inside the browser, so no Keycloak or backend is needed.
// Local runs without a Playwright download: PLAYWRIGHT_BROWSERS_PATH=/opt/pw-browsers (docs/DEVELOPMENT.md 12).
import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: 'e2e',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }]] : 'list',
  use: {
    baseURL: 'http://localhost:4173',
    channel: 'chromium', // full Chromium in new headless mode: needed for the install checks
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], channel: 'chromium' } },
    { name: 'phone', use: { ...devices['Pixel 7'], channel: 'chromium' } },
  ],
  webServer: {
    command: 'pnpm build:e2e && pnpm preview',
    url: 'http://localhost:4173',
    reuseExistingServer: !process.env.CI,
    timeout: 180_000,
  },
});
