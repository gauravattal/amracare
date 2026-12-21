// DEV-047 on the real stack. Done-when: "works on a basic Android browser over 3G". A Galaxy S5 (Android 5, a
// 360-pixel screen) with JavaScript switched off and the network slowed to 3G (400 ms round trips, 400 kbit/s):
// the patient books on the branch's public link with a code sent to their mobile, then follows their token live.
import { devices, expect, test, type Page } from '@playwright/test';
import { signIn, staffToken, waitForTemplate, WEB } from './env';

function ist(plusMinutes: number) {
  const d = new Date(Date.now() + 5.5 * 3600_000 + plusMinutes * 60_000);
  const iso = d.toISOString();
  const m = Math.floor(d.getUTCMinutes() / 5) * 5;
  return { date: iso.slice(0, 10), time: `${iso.slice(11, 13)}:${String(m).padStart(2, '0')}` };
}

/** Opens a page on the slow phone; checks it arrives within 6 seconds and weighs under 16 KB. */
async function open(phone: Page, go: () => Promise<unknown>) {
  const started = Date.now();
  const [res] = await Promise.all([phone.waitForResponse((r) => r.request().isNavigationRequest()), go()]);
  await phone.waitForLoadState('load');
  const ms = Date.now() - started;
  const bytes = (await res.body()).length;
  expect(ms, `page took ${ms} ms on 3G`).toBeLessThan(6000);
  expect(bytes, `page weighs ${bytes} bytes`).toBeLessThan(16 * 1024);
  expect(res.headers()['content-security-policy']).toContain("default-src 'none'");
}

async function lastParams(page: Page, phone: string, template: string): Promise<string[]> {
  return waitForTemplate(page.request, phone, template);   // delivery happens after the request: wait for it
}

test('DEV-047: a patient books and follows their token on a basic Android phone over 3G, without JavaScript', async ({ browser, page }) => {
  test.setTimeout(240_000);
  const doctorName = `Dr. Web E2E ${Date.now().toString(36)}`;
  // the owner sets up (admins' login codes are near the hourly limit in this suite); the doctor gives the token
  await signIn(page, 'owner');
  const admin = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${admin}` } })).json();
  const branch = (me.facilities as { id: string; name: string }[]).find((f) => f.name === 'Main hospital, Rajapeth')!.id;
  const h = (k: string) => ({ Authorization: `Bearer ${admin}`, 'X-Facility-Id': branch, 'Idempotency-Key': `e2e-${k}-${Date.now()}` });
  // messages reach patients without the app (do not rely on another test having chosen this)
  const fallback = await page.request.put(`${WEB}/api/settings/notifications`, { headers: h('fallback'), data: { fallback: 'WHATSAPP_SMS' } });
  expect(fallback.status(), await fallback.text()).toBe(200);
  const doc = await page.request.post(`${WEB}/api/doctors`, { headers: h('doc'), data: { fullName: doctorName, specialty: 'General Medicine' } });
  expect(doc.status(), await doc.text()).toBe(201);
  const nowIst = ist(0);
  let from = ist(-30);
  if (from.date !== nowIst.date) from = { date: nowIst.date, time: '00:00' };
  const extra = await page.request.post(`${WEB}/api/sessions/extra`, { headers: h('x'),
    data: { doctorId: (await doc.json()).id, facilityId: branch, date: from.date, start: from.time, end: ist(150).time, slotMinutes: 10, room: 'OPD 3', reason: 'e2e web booking' } });
  expect(extra.status(), await extra.text()).toBe(201);
  const sessionKey = (await extra.json()).sessionKey as string ?? null;

  // the owner makes the branch's booking link in Settings
  await page.getByLabel('Branch', { exact: true }).selectOption({ label: 'Main hospital, Rajapeth' }).catch(() => undefined);
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
  const links = page.getByRole('region', { name: 'Booking links for patients' }).or(page.locator('section[aria-labelledby="booking-links-h"]'));
  await links.getByRole('form', { name: 'Make a booking link' }).getByLabel('Where it will be shared (for your list)').fill('E2E poster');
  await links.getByRole('button', { name: 'Make a booking link' }).click();
  const url = await page.getByLabel('Booking link', { exact: true }).inputValue();
  expect(url).toMatch(/\/api\/book\/[A-Za-z0-9_-]{16}$/);
  const bookPath = new URL(url).pathname;

  // the phone
  const phoneCtx = await browser.newContext({ ...devices['Galaxy S5'], javaScriptEnabled: false, ignoreHTTPSErrors: true });
  const phone = await phoneCtx.newPage();
  const cdp = await phoneCtx.newCDPSession(phone);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 400, downloadThroughput: (400 * 1024) / 8, uploadThroughput: (400 * 1024) / 8 });

  await open(phone, () => phone.goto(`${WEB}${bookPath}?lang=en`));
  await expect(phone.getByRole('heading', { name: 'Book an appointment' })).toBeVisible();
  const card = phone.getByRole('listitem').filter({ hasText: doctorName });
  await open(phone, () => card.getByRole('link', { name: /times free/ }).click());
  await expect(phone.getByRole('heading', { name: 'Choose a time' })).toBeVisible();
  await phone.screenshot({ path: test.info().outputPath('phone-slots.png'), fullPage: true });
  await open(phone, () => phone.locator('.slots a').first().click());
  const mobile = `+9197${String(Date.now()).slice(-8)}`;
  const name = `Web Booker ${String.fromCharCode(65 + (Date.now() % 26))}${String.fromCharCode(97 + (Math.floor(Date.now() / 26) % 26))}`;
  await phone.getByLabel("Patient's full name").fill(name);
  await phone.getByLabel('Mobile number (a code will be sent to it)').fill(mobile.slice(3));
  await phone.getByLabel('Age in years').fill('34');
  await phone.getByLabel('Sex').selectOption({ label: 'Female' });
  await open(phone, () => phone.getByRole('button', { name: 'Send me the code' }).click());
  await expect(phone.getByText(`Enter the 6-digit code sent to +91 •••••• ${mobile.slice(-4)}`)).toBeVisible();
  const [code] = await lastParams(page, mobile, 'amracare_booking_code');
  expect(code).toMatch(/^\d{6}$/);
  await phone.getByLabel(/Enter the 6-digit code/).fill(code);
  await open(phone, () => phone.getByRole('button', { name: 'Confirm the booking' }).click());
  await expect(phone.getByRole('heading', { name: 'Booked' })).toBeVisible();
  await expect(phone.getByRole('status')).toContainText(`${name}, your appointment is booked.`);
  await expect(phone.locator('body')).toContainText(doctorName);
  await phone.screenshot({ path: test.info().outputPath('phone-booked.png'), fullPage: true });

  // the desk sees the web booking, and gives the patient a token: its message links to the live status page
  const key = sessionKey ?? (await (await page.request.get(`${WEB}/api/sessions?facilityId=${branch}&from=${from.date}&days=1`, { headers: h('s') })).json() as { key: string; doctorName: string }[])
    .find((s) => s.doctorName === doctorName)!.key;
  const book = await (await page.request.get(`${WEB}/api/session-book?key=${encodeURIComponent(key)}`, { headers: h('b') })).json();
  const appt = (book.appointments as { patientName: string; patientId: string; source: string }[]).find((a) => a.patientName === name)!;
  expect(appt.source).toBe('WEB');
  const doctorPage = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signIn(doctorPage, 'doctor');
  const doctorToken = await staffToken(doctorPage);
  const tok = await page.request.post(`${WEB}/api/queue/tokens`, {
    headers: { Authorization: `Bearer ${doctorToken}`, 'X-Facility-Id': branch, 'Idempotency-Key': `e2e-t-${Date.now()}` },
    data: { sessionKey: key, patientId: appt.patientId } });
  expect(tok.status(), await tok.text()).toBe(201);
  const number = (await tok.json()).number as number;
  const params = await lastParams(page, mobile, 'amracare_token_live');
  const tokenPath = new URL(params[3]).pathname;
  expect(tokenPath).toMatch(/^\/api\/t\/[A-Za-z0-9_-]{22}$/);
  await open(phone, () => phone.goto(`${WEB}${tokenPath}?lang=en`));
  await expect(phone.locator('.big').first()).toHaveText(String(number));
  await expect(phone.getByRole('status')).toHaveText(/You are next|Please wait/);
  await expect(phone.locator('body')).not.toContainText(name);                      // never the name on the page
  await phone.goto(`${WEB}${tokenPath}?lang=mr`);
  await phone.screenshot({ path: test.info().outputPath('phone-token-mr.png'), fullPage: true });
  await phoneCtx.close();
});
