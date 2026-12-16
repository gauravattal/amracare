// Staff sign in to the web app through the real Keycloak: password, then the code sent on WhatsApp.
import { expect, test, type Page } from '@playwright/test';
import { codeCount, nextCode, seed, STAFF_PASSWORD, staffPhone, WEB } from './env';

async function signIn(page: Page, role: string) {
  const phone = staffPhone(role);
  const before = await codeCount(page.request, phone);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
  await page.locator('#username').fill(`demo.${role}`);
  await page.locator('#password').fill(STAFF_PASSWORD);
  await page.locator('#kc-login').click();
  await expect(page.locator('#kc-otp-form')).toBeVisible();
  await page.locator('#otp').fill(await nextCode(page.request, phone, before));
  await page.locator('#kc-otp-form #kc-login').click();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
}

const menu = (page: Page) => page.getByRole('navigation', { name: 'Menu' }).getByRole('link');

test('reception: password + WhatsApp code, own desks, both branches, sign out', async ({ page }) => {
  await signIn(page, 'reception');
  await expect(menu(page)).toHaveText(['Home', 'Reception', 'Billing']);
  await expect(page.getByLabel('Branch').locator('option')).toHaveText(seed().branches.map((b) => b.name).sort());
  await expect(page.getByText('Demo Reception')).toBeVisible();

  // The API answers with the signed-in user (token from the real Keycloak, checked by the backend).
  const token = await page.evaluate(() => {
    const key = Object.keys(sessionStorage).find((k) => k.startsWith('oidc.user:'))!;
    return JSON.parse(sessionStorage.getItem(key)!).access_token as string;
  });
  const me = await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } });
  expect(me.status()).toBe(200);
  const body = await me.json();
  expect(body.tenantId).toBe(seed().tenantId);
  expect(body.roles).toEqual(['reception']);
  expect(body.facilities.map((f: { name: string }) => f.name)).toEqual(['Badnera clinic', 'Main hospital, Rajapeth']);

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();
  // The Keycloak session is over too: signing in again asks for the password.
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
});

test('doctor sees the OPD desk only', async ({ page }) => {
  await signIn(page, 'doctor');
  await expect(menu(page)).toHaveText(['Home', 'OPD / Doctor']);
});

test('owner sees the management screens', async ({ page }) => {
  await signIn(page, 'owner');
  for (const item of ['Reports', 'Audit log', 'Staff & roles']) await expect(menu(page).filter({ hasText: item })).toHaveCount(1);
});

test('a wrong password never reaches the code step', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.locator('#username').fill('demo.nurse');
  await page.locator('#password').fill('not-the-password');
  await page.locator('#kc-login').click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
  await expect(page.locator('#kc-otp-form')).toHaveCount(0);
});

test('a deep link survives the real login', async ({ page }) => {
  const phone = staffPhone('pharmacist');
  const before = await codeCount(page.request, phone);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.locator('#username').fill('demo.pharmacist');
  await page.locator('#password').fill(STAFF_PASSWORD);
  await page.locator('#kc-login').click();
  await page.locator('#otp').fill(await nextCode(page.request, phone, before));
  await page.locator('#kc-otp-form #kc-login').click();
  await expect(page).toHaveURL(`${WEB}/pharmacy`);
  await expect(page.getByRole('heading', { name: 'Pharmacy & store' })).toBeVisible();
});
