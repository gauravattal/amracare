// DEV-017: end-to-end tests against the real stack (infra/ci-env/run.sh). Nothing is faked here except
// WhatsApp/SMS delivery: real Traefik, web app, Keycloak (password + WhatsApp code), backend and PostgreSQL.
// app.<DOMAIN>, api.<DOMAIN> and login.<DOMAIN> must resolve to 127.0.0.1 (run.sh hosts).
import { defineConfig, devices } from '@playwright/test';

const domain = process.env.DOMAIN ?? 'amracare.in';
export default defineConfig({
  testDir: 'tests',
  timeout: 90_000,
  expect: { timeout: 15_000 },
  fullyParallel: true,
  workers: 2,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }]] : 'list',
  use: {
    baseURL: `https://app.${domain}`,
    ignoreHTTPSErrors: true,            // the test environment uses Traefik's own certificate
    channel: 'chromium',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], channel: 'chromium' } }],
});
