// DEV-027 on the real stack: an admin adds a one-off session for a new doctor covering the current time; the doctor's
// login gives two demo patients tokens, calls the first, and the screen follows live (server-sent events through
// Traefik) when another desk calls the next one over the API; a missed turn is put back and a call undone.
// DEV-028: the admin also makes a waiting-room display link; a fresh browser with no sign-in shows the numbers.
// DEV-029: on the OPD / Doctor desk the doctor records vitals in °F and sees the flags.
// DEV-030: the doctor starts the consultation, signs the visit note, and an amendment needs a reason.
// DEV-031: the doctor prescribes from the seeded medicine list and signs; a change is a new version with a reason.
// DEV-032: each signed version is sent to the patient automatically, and prints as a real PDF from Gotenberg.
// DEV-033: the doctor orders a CBC; a result is uploaded (multipart, through Traefik); the desk shows it and the doctor reviews it.
import { expect, test } from '@playwright/test';
import { seed, signIn, staffToken, WEB } from './env';

/** India's date and time now plus some minutes, as "2027-01-04" and "21:05" (minutes floored to 5). */
function ist(plusMinutes: number) {
  const d = new Date(Date.now() + 5.5 * 3600_000 + plusMinutes * 60_000);
  const iso = d.toISOString();
  const m = Math.floor(d.getUTCMinutes() / 5) * 5;
  return { date: iso.slice(0, 10), time: `${iso.slice(11, 13)}:${String(m).padStart(2, '0')}` };
}

test('the doctor runs a queue that updates live; another desk calling next shows at once', async ({ page }) => {
  const s = seed();
  const loginPhones = new Set(s.patientLoginPhones);
  const [p1, p2] = s.people.filter((p) => p.phone && !p.minor && !p.unknown && p.script === 'LATIN' && !loginPhones.has(p.phone))
    .filter((p, i, all) => all.findIndex((q) => q.phone === p.phone) === i).slice(10, 12);
  const doctorName = `Dr. Queue E2E ${Date.now().toString(36)}`;

  // admin: a new doctor and a one-off session from half an hour ago for three hours
  await signIn(page, 'admin');
  const admin = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${admin}` } })).json();
  const branch = (me.facilities as { id: string; name: string }[]).find((f) => f.name === 'Main hospital, Rajapeth')!.id;
  const h = { Authorization: `Bearer ${admin}`, 'X-Facility-Id': branch, 'Idempotency-Key': `e2e-${Date.now()}` };
  const doc = await page.request.post(`${WEB}/api/doctors`, { headers: h, data: { fullName: doctorName, specialty: 'General Medicine' } });
  expect(doc.status(), await doc.text()).toBe(201);
  const nowIst = ist(0);
  let from = ist(-30);
  if (from.date !== nowIst.date) from = { date: nowIst.date, time: '00:00' };   // just after midnight: start today
  const to = ist(150);
  const extra = await page.request.post(`${WEB}/api/sessions/extra`, { headers: { ...h, 'Idempotency-Key': `e2e-x-${Date.now()}` },
    data: { doctorId: (await doc.json()).id, facilityId: branch, date: from.date, start: from.time, end: to.time, slotMinutes: 10,
      room: 'OPD 9', reason: 'e2e queue test' } });
  expect(extra.status(), await extra.text()).toBe(201);
  // DEV-028: a waiting-room display link for this branch
  const display = await page.request.post(`${WEB}/api/displays`, { headers: { ...h, 'Idempotency-Key': `e2e-d-${Date.now()}` },
    data: { name: 'E2E hall TV', language: 'en', announce: false } });
  expect(display.status(), await display.text()).toBe(201);
  const displayCode = (await display.json()).code as string;
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();

  // doctor: the queue screen
  await signIn(page, 'doctor');
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'OPD queue' }).click();
  await page.getByLabel('Branch', { exact: true }).selectOption({ label: 'Main hospital, Rajapeth' });
  await page.getByRole('radio', { name: new RegExp(doctorName) }).check();
  const now = page.locator('.now-serving');
  await expect(now).toContainText('Nobody has been called yet.');
  for (const p of [p1, p2]) {
    const form = page.getByRole('form', { name: 'Give a token' });
    await form.getByRole('searchbox', { name: 'Find the patient' }).fill(p.phone!.replace(/^\+91/, ''));
    await form.getByRole('button', { name: `Choose ${p.fullName}` }).first().click();
    await form.getByRole('button', { name: 'Give token' }).click();
    await expect(page.getByRole('status').filter({ hasText: /^Token \d+ given\.$/ })).toBeVisible();
  }
  const waiting = page.getByRole('list', { name: /^Waiting/ });
  await expect(waiting.locator(':scope > li')).toHaveCount(2);
  await page.getByRole('button', { name: 'Call next' }).click();
  await expect(now).toContainText(p1.fullName);

  // DEV-028: the TV in the waiting room, with no sign-in, shows the numbers and never the names
  const tvContext = await page.context().browser()!.newContext();
  const tv = await tvContext.newPage();
  await tv.goto(`${WEB}/display/${displayCode}`);
  const card = tv.getByRole('listitem').filter({ hasText: doctorName });
  await expect(card.locator('.board-number')).toHaveText('1');
  await expect(card).toContainText('2');
  await expect(tv.locator('body')).not.toContainText(p1.fullName);
  await tvContext.close();

  // another desk calls the next patient through the API: the screen follows without a reload
  const doctor = await staffToken(page);
  const sessionKey = await (async () => {
    const r = await page.request.get(`${WEB}/api/sessions?from=${from.date}&days=1`, { headers: { Authorization: `Bearer ${doctor}`, 'X-Facility-Id': branch } });
    return ((await r.json()) as { key: string; doctorName: string }[]).find((x) => x.doctorName === doctorName)!.key;
  })();
  const q = await (await page.request.get(`${WEB}/api/queue?sessionKey=${encodeURIComponent(sessionKey)}`,
    { headers: { Authorization: `Bearer ${doctor}`, 'X-Facility-Id': branch } })).json();
  const other = await page.request.post(`${WEB}/api/queue/next`, { headers: { Authorization: `Bearer ${doctor}`, 'X-Facility-Id': branch,
    'Idempotency-Key': `e2e-n-${Date.now()}` }, data: { sessionKey, version: q.version } });
  expect(other.status(), await other.text()).toBe(200);
  await expect(now).toContainText(p2.fullName, { timeout: 10_000 });   // live event, well before the 30-second reload

  // missed turn: back in line; then undo brings the first patient back
  await page.getByRole('button', { name: 'Patient not here' }).click();
  await expect(waiting).toContainText('Missed turn, put back');
  await page.getByRole('button', { name: 'Back: undo last call' }).click();
  await expect(now).toContainText(p1.fullName);

  // DEV-029: on the doctor's desk the doctor takes vitals; out-of-range values are flagged
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'OPD / Doctor' }).click();
  await page.getByRole('radio', { name: new RegExp(doctorName) }).check();
  const desk = page.locator('.now-serving');
  await expect(desk).toContainText(p1.fullName);
  await expect(desk).toContainText('No vitals yet');
  await desk.getByRole('button', { name: 'Record vitals' }).click();
  await desk.getByRole('radio', { name: '°F' }).check();
  await desk.getByLabel('Temperature').fill('102');
  await desk.getByLabel('SpO₂ (%)').fill('88');
  await desk.getByLabel('Pulse (per minute)').fill('80');
  await desk.getByRole('button', { name: 'Save vitals' }).click();
  const table = desk.getByRole('table');
  await expect(table.getByRole('row').filter({ hasText: 'Temperature' })).toContainText('38.9 °C (102.0 °F)');
  await expect(table.getByRole('row').filter({ hasText: 'Temperature' })).toContainText('High');
  await expect(table.getByRole('row').filter({ hasText: 'SpO₂' })).toContainText('Very low');
  await expect(table.getByRole('row').filter({ hasText: 'Pulse' })).toContainText('Normal');

  // DEV-030: the visit note; once signed it is read-only, and a change is a signed amendment with a reason
  await desk.getByRole('button', { name: 'Start consultation' }).click();
  const note = desk.getByRole('region', { name: /^Visit note/ });
  await note.getByLabel('Chief complaint').fill('Fever for 2 days');
  await note.getByLabel('Diagnosis').fill('Viral fever');
  await note.getByRole('button', { name: 'Save draft' }).click();
  await expect(note.locator('h4 .pill')).toHaveText('Draft');
  await note.getByRole('button', { name: 'Sign note' }).click();
  await expect(note.locator('h4 .pill')).toHaveText('Signed');
  await expect(note.locator('.note-view')).toContainText('Viral fever');
  await note.getByRole('button', { name: 'Amend note' }).click();
  await note.getByLabel('Diagnosis').fill('Dengue fever');
  await note.getByRole('button', { name: 'Sign amendment' }).click();
  await expect(note.getByRole('alert')).toHaveText('Give a reason for the change.');
  await note.getByLabel('Reason for the change').fill('NS1 positive');
  await note.getByRole('button', { name: 'Sign amendment' }).click();
  await expect(note.locator('h4 .pill')).toHaveText('Signed, amended');
  await note.getByText(/^Versions \(3\)/).click();
  await expect(note.locator('.note-versions li').nth(1)).toContainText('Viral fever');

  // DEV-031: a prescription from the demo hospital's starter medicine list; the checks run on the server
  const rx = desk.getByRole('region', { name: /^Prescription/ });
  await rx.getByRole('button', { name: 'Write prescription' }).click();
  await rx.getByLabel('Add medicine').fill('paracetamol');
  await rx.getByRole('button', { name: 'Paracetamol 650 mg tablet' }).click();
  await rx.getByLabel('Dose (tablet(s))').fill('2');
  await rx.getByLabel('How often').selectOption('QID');
  await expect(rx.locator('.flag.critical')).toContainText('Above the most anyone may take: 5200 mg a day, highest 4000 mg.');
  await rx.getByLabel('Dose (tablet(s))').fill('1');
  await rx.getByLabel('How often').selectOption('TDS');
  await expect(rx.locator('.flag.critical')).toHaveCount(0);
  await rx.getByRole('button', { name: 'Sign prescription' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Signed');
  await expect(rx.getByRole('table')).toContainText('1 tablet(s) · Three times a day (TDS) · 5 days · After food');
  await rx.getByRole('button', { name: 'Change prescription' }).click();
  await rx.getByLabel('Days (empty: until told)').fill('3');
  await rx.getByLabel('Reason for the change (the pharmacy sees it)').fill('Shorter course');
  await rx.getByRole('button', { name: 'Sign new version' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Signed, changed');

  // DEV-032: both signed versions were sent to the patient (no app and no paid channel: the status says so)
  await expect(rx.locator('.rx-shares li').filter({ hasText: 'version 2' })).toContainText('automatically', { timeout: 35_000 });
  const pdf = page.waitForResponse((r) => r.url().includes('/prescription/pdf'));
  const popup = page.waitForEvent('popup');
  await rx.getByRole('button', { name: 'Print or save PDF' }).click();
  const shown = await pdf;
  expect(shown.status()).toBe(200);
  // the page turned that answer into a blob for the new tab, so fetch the same PDF again with the doctor's sign-in
  const sent = shown.request().headers();
  const res = await page.request.get(shown.url(), { headers: { authorization: sent['authorization'], 'x-facility-id': sent['x-facility-id'] ?? '' } });
  expect(res.status()).toBe(200);
  expect(res.headers()['content-type']).toContain('application/pdf');
  const body = await res.body();
  expect(body.subarray(0, 5).toString()).toBe('%PDF-');
  expect(body.length).toBeGreaterThan(10_000);
  await (await popup).close();

  // DEV-033: order → result → the visit's record
  const lab = desk.getByRole('region', { name: 'Investigations' });
  await lab.getByRole('button', { name: 'Order tests' }).click();
  await lab.getByLabel('Add a test').fill('cbc');
  await lab.getByRole('button', { name: 'Complete blood count (CBC) (CBC)' }).click();
  const ordered = page.waitForResponse((r) => r.url().endsWith('/lab-orders') && r.request().method() === 'POST');
  await lab.getByRole('button', { name: 'Order tests' }).click();
  const order = await (await ordered).json();
  expect(order.items[0].status).toBe('ORDERED');
  await expect(lab.getByRole('listitem').filter({ hasText: 'Complete blood count' })).toContainText('Waiting for result');
  const auth = (await ordered).request().headers();
  const uploaded = await page.request.post(`/api/lab-items/${order.items[0].id}/result?uploadId=e2e-${Date.now()}&summary=Hb%2011.2&abnormal=true`, {
    headers: { authorization: auth['authorization'], 'x-facility-id': auth['x-facility-id'] ?? '' },
    multipart: { file: { name: 'cbc.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%%EOF') } },
  });
  expect(uploaded.status(), await uploaded.text()).toBe(200);
  await page.reload();
  await page.getByText(/^Results to review/).click();
  const review = page.locator('details').filter({ has: page.getByText(/^Results to review/) }).locator('.results li').filter({ hasText: p1.fullName });
  await expect(review).toContainText('Hb 11.2');
  await review.getByRole('button', { name: /^Mark reviewed/ }).click();
  await expect(review).toHaveCount(0);
});
