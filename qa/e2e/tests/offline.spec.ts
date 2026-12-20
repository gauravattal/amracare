// DEV-043 on the real stack: a registered counter loses the internet, registers a patient and makes a cash bill with
// its own bill and receipt numbers, and when the connection comes back the server takes both, in order, once.
import { expect, test } from '@playwright/test';
import { signIn, WEB } from './env';

test('a counter keeps working offline and syncs when the internet is back', async ({ browser, page }) => {
  test.setTimeout(180_000);
  const adminCtx = await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true });
  const admin = await adminCtx.newPage();
  await signIn(admin, 'admin');
  await admin.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
  const add = admin.getByRole('region', { name: 'Devices' }).getByRole('group', { name: 'Register a new device' });
  await add.getByLabel('Name').fill(`Offline desk ${Date.now() % 100000}`);
  await add.getByRole('button', { name: 'Get a code' }).click();
  const code = (await add.locator('.device-code').textContent())!;
  await adminCtx.close();

  const ctx = page.context();
  await signIn(page, 'reception');
  const panel = page.getByRole('region', { name: 'This device' });
  await panel.getByLabel('Device code').fill(code);
  await panel.getByRole('button', { name: 'Register this device' }).click();
  await expect(page.getByText('This device is registered as', { exact: false })).toBeVisible();
  await page.reload();   // the menu now offers the offline counter
  const kept = page.waitForResponse((r) => r.url().includes('/api/sync/state') && r.ok());   // fetched after charges and sessions
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Offline counter' }).click();
  await kept;
  await expect(page.getByText('Online. Everything is synced.')).toBeVisible();

  await ctx.setOffline(true);
  const n = Date.now();
  const name = `Offline Patil${String.fromCharCode(65 + (n % 26))}${String.fromCharCode(97 + (Math.floor(n / 26) % 26))}`;
  const reg = page.getByRole('group', { name: 'Register a new patient' });
  await reg.getByLabel('Name').fill(name);
  await reg.getByLabel('Age (years)').fill('40');
  await reg.getByRole('button', { name: 'Register' }).click();
  const bill = page.getByRole('region', { name: `${name} · number after sync` }).getByRole('group', { name: 'OPD bill and cash' });
  await bill.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await bill.getByRole('button', { name: 'Add' }).click();
  const popup = page.waitForEvent('popup');
  await bill.getByRole('button', { name: 'Save bill and print' }).click();
  await (await popup).close();
  const saved = page.getByRole('region', { name: /^Bill B[0-9A-Z]{2}\/\d{4}\/\d{6} saved$/ });
  await expect(saved).toBeVisible();
  const billNo = (await saved.getByRole('heading').textContent())!.replace(/^Bill | saved$/g, '');
  // (Chromium may report "online" once the print window opens; either way the two actions wait on the device)
  await expect(page.getByText(/^(Offline: )?2 actions waiting to sync/)).toBeVisible();

  await ctx.setOffline(false);
  await page.getByRole('button', { name: 'Sync now' }).click();
  await expect(page.getByText('Synced: 2 done.')).toBeVisible({ timeout: 30_000 });

  // the server has the patient, with a real patient number
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Billing' }).click();
  await page.getByLabel('Find the patient (name, number or mobile)').fill(name);
  await expect(page.getByRole('button', { name: `Bill ${name}` }).first()).toBeVisible({ timeout: 15_000 });
  expect(billNo).toMatch(/\/000001$|\/0000\d\d$/);
});
