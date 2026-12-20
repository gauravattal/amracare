// DEV-046 on the real stack: the admin gives a device code, registers this browser with it, removes the device, and
// the browser wipes its AmraCare data and signs out at its next check (the done-when: within 1 minute).
import { expect, test } from '@playwright/test';
import { signIn } from './env';

test('a removed device loses access and wipes itself within a minute', async ({ page }) => {
  test.setTimeout(120_000);
  await signIn(page, 'admin');
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
  const devices = page.getByRole('region', { name: 'Devices' });
  const name = `E2E counter ${Date.now() % 100000}`;
  const add = devices.getByRole('group', { name: 'Register a new device' });
  await add.getByLabel('Name').fill(name);
  await add.getByRole('button', { name: 'Get a code' }).click();
  const code = (await add.locator('.device-code').textContent())!;
  expect(code).toMatch(/^[A-Z2-9]{4}-[A-Z2-9]{4}$/);

  await page.getByRole('link', { name: 'Home' }).first().click();
  const panel = page.getByRole('region', { name: 'This device' });
  await panel.getByLabel('Device code').fill(code);
  await panel.getByRole('button', { name: 'Register this device' }).click();
  await expect(page.getByText(`This device is registered as ${name}.`)).toBeVisible();
  expect(await page.evaluate(() => localStorage.getItem('amracare.device'))).toMatch(/^[0-9a-f-]{36}\./);

  // remove it from the same browser (the admin's own device): the next request is refused and the browser wipes itself
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
  const row = devices.getByRole('listitem').filter({ hasText: name });
  await row.getByLabel('Why remove').fill('End-to-end test');
  const started = Date.now();
  await row.getByRole('button', { name: `Remove and wipe ${name}` }).click();
  await expect(page.getByText("This device was removed by the hospital. AmraCare's data on it has been deleted and you were signed out."))
    .toBeVisible({ timeout: 60_000 });
  expect(Date.now() - started).toBeLessThan(60_000);
  expect(await page.evaluate(() => localStorage.getItem('amracare.device'))).toBeNull();
});
