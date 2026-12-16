// DEV-014: the app can be installed (Chrome's own installability check) and opens offline.
// Lighthouse 12 removed its PWA category, so this test asks Chromium directly (DevTools protocol).
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { chromium, expect, test } from '@playwright/test';
import { fakeKeycloak } from './fake-keycloak';

// Chrome never offers to install from a private (incognito) window, and Playwright's normal pages are private,
// so this test opens a browser with an ordinary profile.
test('Chrome reports no installability errors and a complete manifest', async ({ baseURL, viewport, userAgent }) => {
  const dir = mkdtempSync(join(tmpdir(), 'amracare-pwa-'));
  const context = await chromium.launchPersistentContext(dir, { channel: 'chromium', baseURL, viewport, userAgent });
  try {
    const page = context.pages()[0] ?? await context.newPage();
    await check(page);
  } finally {
    await context.close();
    rmSync(dir, { recursive: true, force: true });
  }
});

async function check(page: import('@playwright/test').Page): Promise<void> {
  await fakeKeycloak(page);
  await page.goto('/');
  await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
  await page.reload(); // the service worker now controls the page
  expect(await page.evaluate(() => !!navigator.serviceWorker.controller)).toBe(true);

  const cdp = await page.context().newCDPSession(page);
  const manifest = await cdp.send('Page.getAppManifest');
  expect(manifest.errors).toEqual([]);
  const { installabilityErrors } = await cdp.send('Page.getInstallabilityErrors');
  expect(installabilityErrors).toEqual([]);

  const m = JSON.parse(manifest.data ?? '{}');
  expect(m).toMatchObject({ name: 'AmraCare', display: 'standalone', start_url: '/', theme_color: '#1f2b4d' });
  const sizes = m.icons.map((i: { sizes: string; purpose: string }) => `${i.sizes}/${i.purpose}`);
  expect(sizes).toEqual(expect.arrayContaining(['192x192/any', '512x512/any', '512x512/maskable']));
  for (const icon of m.icons) expect((await page.request.get(icon.src)).ok(), icon.src).toBe(true);
}

test('opens offline once installed, without caching any API answer', async ({ page, context }) => {
  await fakeKeycloak(page);
  await page.goto('/');
  await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
  await page.reload();
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();
  await expect(page.getByRole('status')).toContainText('You are offline');
  await context.setOffline(false);
  const cached = await page.evaluate(async () => {
    const urls: string[] = [];
    for (const name of await caches.keys()) for (const r of await (await caches.open(name)).keys()) urls.push(new URL(r.url).pathname);
    return urls;
  });
  expect(cached).toContain('/index.html');
  expect(cached.filter((u) => u.startsWith('/api/'))).toEqual([]);
});
