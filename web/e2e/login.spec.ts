// DEV-014: sign in through (pretend) Keycloak, menu from /api/me, branch switch, languages, sign out.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeStock } from './fake-stock';
import { BRANCH_MAIN, BRANCH_RAJAPETH, fakeKeycloak, PHARMACIST, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' }); // installability has its own test (pwa.spec.ts)

test('sign-in page is accessible in all three languages', async ({ page }) => {
  await fakeKeycloak(page);
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();
  await expectAccessible(page, 'sign-in (English)');
  await page.getByLabel('Language').selectOption('mr');
  await expect(page.getByRole('heading', { name: 'कर्मचारी साइन इन' })).toBeVisible();
  await expect(page.locator('html')).toHaveAttribute('lang', 'mr');
  await expectAccessible(page, 'sign-in (Marathi)');
  await page.getByLabel('भाषा').selectOption('hi');
  await expect(page.getByRole('button', { name: 'साइन इन करें' })).toBeVisible();
  await expect(page.locator('html')).toHaveAttribute('lang', 'hi');
  await expectAccessible(page, 'sign-in (Hindi)');
  await page.reload();
  await expect(page.getByRole('heading', { name: 'स्टाफ साइन इन' })).toBeVisible(); // choice kept
});

test('reception signs in and sees only their desks', async ({ page }) => {
  const kc = await fakeKeycloak(page, RECEPTION, 'Rita Wankhede');
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();

  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
  await expect(page).toHaveURL('/');
  const auth = kc.authorizeUrls[0];
  expect(auth.searchParams.get('client_id')).toBe('amracare-web');
  expect(auth.searchParams.get('response_type')).toBe('code');
  expect(auth.searchParams.get('code_challenge_method')).toBe('S256');
  expect(auth.searchParams.get('ui_locales')).toBe('en');
  expect(auth.searchParams.get('redirect_uri')).toBe('http://localhost:4173/callback');
  expect(kc.meRequests[0].headers()['authorization']).toMatch(/^Bearer ey/);

  const menu = page.getByRole('navigation', { name: 'Menu' });
  await expect(menu.getByRole('link')).toHaveText(['Home', 'Reception', 'Appointments', 'OPD queue', 'Doctor schedules', 'In-patients', 'Lab & investigations', 'Billing']);
  await expect(page.getByText('Rita Wankhede')).toBeVisible();
  await expect(page.getByLabel('Branch')).toHaveValue(BRANCH_MAIN.id);
  await expectAccessible(page, 'home (reception)');

  await menu.getByRole('link', { name: 'Billing' }).click();
  await expect(page).toHaveURL('/billing');
  await expect(page.getByRole('heading', { name: 'Billing' })).toBeFocused();
  await expect(menu.getByRole('link', { name: 'Billing' })).toHaveAttribute('aria-current', 'page');
  await expectAccessible(page, 'billing placeholder');

  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
  await expect(page.evaluate(() => JSON.stringify(localStorage))).resolves.not.toContain('access_token'); // tokens never in localStorage
});

test('branch choice is kept after reload, per user', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByLabel('Branch').selectOption(BRANCH_RAJAPETH.id);
  await expect(page.getByText(`Branch: ${BRANCH_RAJAPETH.name}`)).toBeVisible();
  await page.reload();
  await expect(page.getByLabel('Branch')).toHaveValue(BRANCH_RAJAPETH.id);
  expect(await page.evaluate(() => localStorage.getItem('amracare.branch.rita'))).toBe(BRANCH_RAJAPETH.id);
});

test('a deep link survives the login, and a screen without permission is refused', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST, 'Pankaj Ingle');
  await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL('/pharmacy');
  await expect(page.getByRole('heading', { name: 'Pharmacy & store' })).toBeVisible();
  await expect(page.getByLabel('Branch', { exact: true })).toHaveCount(1);

  await page.goto('/billing');
  await expect(page.getByRole('heading', { name: 'You do not have access to this screen.' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Menu' }).getByRole('link')).toHaveText(['Home', 'Pharmacy & store', 'Medicines']);
});

test('language switch inside the app (Hindi) and the login page gets the language', async ({ page }) => {
  const kc = await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByLabel('Language').selectOption('mr');
  await page.getByRole('button', { name: 'साइन इन करा' }).click();
  await expect(page.getByRole('heading', { name: 'मुख्यपृष्ठ' })).toBeVisible();
  expect(kc.authorizeUrls[0].searchParams.get('ui_locales')).toBe('mr');
  await page.getByLabel('भाषा').selectOption('hi');
  await expect(page.getByRole('navigation', { name: 'मेनू' }).getByRole('link')).toHaveText(['होम', 'रिसेप्शन', 'अपॉइंटमेंट', 'ओपीडी कतार', 'डॉक्टरों की समय-सारणी', 'भर्ती मरीज़', 'लैब और जाँचें', 'बिलिंग']);
  await expect(page.locator('html')).toHaveAttribute('lang', 'hi');
  await expectAccessible(page, 'home (Hindi)');
});

test('sign out ends the Keycloak session and clears the tab', async ({ page }) => {
  const kc = await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();
  const out = kc.logoutUrls[0];
  expect(out.searchParams.get('post_logout_redirect_uri')).toBe('http://localhost:4173/');
  expect(out.searchParams.get('id_token_hint')).toMatch(/^ey/);
  expect(await page.evaluate(() => Object.keys(sessionStorage).filter((k) => k.startsWith('oidc.user')))).toEqual([]);
});

test('a token the server refuses sends the user back to sign in', async ({ page }) => {
  const kc = await fakeKeycloak(page, RECEPTION);
  kc.meStatus = 401;
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('alert')).toHaveText('Your session ended. Please sign in again.');
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
});

test('the server being down shows a retry, which works', async ({ page }) => {
  const kc = await fakeKeycloak(page, RECEPTION);
  kc.meStatus = 503;
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('alert')).toContainText('Could not load your account');
  await expectAccessible(page, 'load failed');
  kc.meStatus = 200;
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
});

test('keyboard: the first Tab reaches the skip link, which jumps to the screen', async ({ page, isMobile }) => {
  test.skip(isMobile, 'phones have no Tab key');
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: 'Skip to main content' });
  await expect(skip).toBeFocused();
  await expect(skip).toBeInViewport();
  await page.keyboard.press('Enter');
  await expect(page.locator('#main')).toBeFocused();
});

test('every control is at least 44 px tall (touch target)', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
  const small = await page.$$eval('button, select, nav a, .tile', (els) =>
    els.filter((e) => e.getBoundingClientRect().height < 44).map((e) => e.outerHTML.slice(0, 80)));
  expect(small).toEqual([]);
});
