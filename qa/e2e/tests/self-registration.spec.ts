// DEV-024 done-when on the real stack: "a patient self-registers by QR on a basic Android phone in under 2 minutes;
// ABHA fields stored for later". A clinic of its own (signed up through the API: the demo staff's sign-in codes are
// near their hourly limit in this suite); its owner makes the branch's QR in Settings; a Galaxy S5 (Android 5) with
// JavaScript off over slow 3G (400 ms, 400 kbit/s) opens it, fills the form with an ABHA address, confirms with the
// code sent to the mobile and gets a patient number; the record carries the ABHA details for later.
import { devices, expect, test, type Page } from '@playwright/test';
import { signInAs, staffToken, waitForTemplate, WEB } from './env';

/** Opens a page on the slow phone; checks it arrives within 6 seconds and weighs under 16 KB. */
async function open(phone: Page, go: () => Promise<unknown>) {
  const started = Date.now();
  const [res] = await Promise.all([phone.waitForResponse((r) => r.request().isNavigationRequest()), go()]);
  await phone.waitForLoadState('load');
  expect(Date.now() - started, 'page on 3G').toBeLessThan(6000);
  expect((await res.body()).length, 'page weight').toBeLessThan(16 * 1024);
  expect(res.headers()['content-security-policy']).toContain("default-src 'none'");
}

test('DEV-024: a patient registers on the clinic QR from a basic phone over 3G in under 2 minutes, ABHA kept', async ({ browser, page }) => {
  test.setTimeout(240_000);
  const short = `qr${Date.now().toString(36)}`, ownerMobile = `8${String(Date.now() + 3).slice(-9)}`;
  const start = await page.request.post(`${WEB}/api/signup/start`, { data: { hospitalName: `QR Clinic ${short}`, kind: 'CLINIC', city: 'Amravati',
    branchName: 'Camp clinic', ownerName: 'Dr. Neha Rao', ownerPhone: ownerMobile, code: short, loginName: 'neha', lang: 'en' } });
  expect(start.status(), await start.text()).toBe(200);
  const signupCode = (await waitForTemplate(page.request, `+91${ownerMobile}`, 'amracare_signup_code'))[0];
  const finish = await page.request.post(`${WEB}/api/signup/${(await start.json()).signupId}/finish`, { data: { code: signupCode, password: 'Owner-Pass-2026' } });
  expect(finish.status(), await finish.text()).toBe(200);
  await signInAs(page, `${short}.neha`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
  // messages reach patients without the app (a step of the setup checklist; a new clinic starts with none)
  await page.getByRole('radio', { name: /^WhatsApp/ }).check();
  await page.getByRole('button', { name: 'Save changes' }).first().click();
  await expect(page.getByRole('status').filter({ hasText: 'Saved.' }).first()).toBeVisible();
  const section = page.getByRole('region', { name: 'Patient self-registration QR' });
  await section.getByLabel('Where it will be put up (for your list)').fill(`QR e2e ${Date.now()}`);
  await section.getByRole('button', { name: 'Make a QR' }).click();
  await expect(section.getByRole('img', { name: /QR code to register as a patient/ })).toBeVisible();
  const url = await section.getByLabel('Form address').inputValue();
  expect(url).toMatch(/\/api\/r\/[A-Za-z0-9_-]{16}$/);

  // the patient's own phone: a Galaxy S5 with JavaScript off, over slow 3G
  const phoneCtx = await browser.newContext({ ...devices['Galaxy S5'], javaScriptEnabled: false, ignoreHTTPSErrors: true });
  const phone = await phoneCtx.newPage();
  const cdp = await phoneCtx.newCDPSession(phone);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 400, downloadThroughput: (400 * 1024) / 8, uploadThroughput: (400 * 1024) / 8 });
  const mobile = `9${String(Date.now()).slice(-9)}`;
  const name = `Savita QR ${Date.now().toString(36)}`;

  const started = Date.now();
  await open(phone, () => phone.goto(url));
  await expect(phone.getByRole('heading', { name: 'रुग्ण म्हणून नोंदणी करा' })).toBeVisible();
  await phone.getByLabel('पूर्ण नाव').fill(name);
  await phone.getByLabel('मोबाइल नंबर').fill(mobile);
  await phone.getByLabel('वय (वर्षे)').fill('29');
  await phone.getByRole('radio', { name: 'स्त्री' }).check();
  await phone.getByLabel(/ABHA पत्ता/).fill('savita.qr');
  await phone.getByRole('checkbox').check();
  await open(phone, () => phone.getByRole('button', { name: 'मला कोड पाठवा' }).click());
  const code = (await waitForTemplate(page.request, `+91${mobile}`, 'amracare_selfreg_code'))[0];
  await phone.getByLabel('कोड').fill(code);
  await open(phone, () => phone.getByRole('button', { name: 'माझी नोंदणी करा' }).click());
  await expect(phone.getByRole('heading', { name: 'तुमची नोंदणी झाली' })).toBeVisible();
  const number = (await phone.locator('.number').innerText()).trim();
  expect(number).toMatch(/^QR[A-Z]1\//);   // the clinic's own patient numbers
  expect(Date.now() - started, 'registered in under 2 minutes').toBeLessThan(120_000);
  // the number also reaches the mobile
  expect((await waitForTemplate(page.request, `+91${mobile}`, 'amracare_selfreg_done'))).toContain(number);

  // the record, as the desk reads it: registered by QR, the ABHA address kept for later (not yet verified)
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const h = { Authorization: `Bearer ${token}`, 'X-Facility-Id': (me.facilities as { id: string }[])[0].id };
  const found = await (await page.request.get(`${WEB}/api/patients?q=${encodeURIComponent(name)}`, { headers: h })).json();
  const id = (found as { id: string; number: string }[]).find((p) => p.number === number)!.id;
  const record = await (await page.request.get(`${WEB}/api/patients/${id}`, { headers: h })).json();
  expect(record).toMatchObject({ fullName: name, registeredVia: 'SELF_QR', abhaAddress: 'savita.qr@abdm', abhaStatus: 'SELF_DECLARED', preferredLanguage: 'mr' });
});
