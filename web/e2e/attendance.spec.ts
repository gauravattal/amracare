// DEV-078 attendance from the phone (handbook 9bc): a nurse checks in with the phone's location and a selfie; a
// supervisor confirms a flagged day (EC-52) and sets the branch's place.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block', permissions: ['geolocation'], geolocation: { latitude: 20.9329, longitude: 77.7523, accuracy: 15 } });
type Json = Record<string, unknown>;
const NURSE = { ...RECEPTION, userId: 'asha', roles: ['nurse'], permissions: ['PATIENT_READ', 'ROSTER_VIEW'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'ROSTER_VIEW', 'ROSTER_MANAGE'] };
const JPEG = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0]);
const day = (over: Json): Json => ({ id: 'a1', staffId: 's-asha', staffName: 'Asha Kamble', day: '2028-04-03', dutyText: 'M 07:00–15:00', inAt: '2028-04-03T01:25:00Z',
  expectedEnd: '2028-04-03T09:30:00Z', status: 'OPEN', minutes: 0, punches: [{ id: 'p1', kind: 'IN', at: '2028-04-03T01:25:00Z', distanceM: 100, accuracyM: 15, selfie: true }], ...over });

test('a nurse checks in with her location and a selfie, then out', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-04-03T01:25:00Z'));
  await fakeKeycloak(page, NURSE);
  let open: Json | null = null;
  const sent: { url: URL; body: string }[] = [];
  await page.route('**/api/attendance/me', (r) => r.fulfill({ json: { onStaff: true, selfieRequired: true, placeSet: true, open, recent: open ? [open] : [] } }));
  await page.route(/\/api\/attendance\/punch\?.*/, (r) => {
    const url = new URL(r.request().url()); sent.push({ url, body: r.request().postDataBuffer()?.toString('latin1') ?? '' });
    open = url.searchParams.get('kind') === 'IN' ? day({}) : null;
    return r.fulfill({ json: { onStaff: true, selfieRequired: true, placeSet: true, open, recent: [day(open ? {} : { status: 'CLOSED', outAt: '2028-04-03T09:40:00Z', minutes: 495 })] } });
  });
  await page.goto('/attendance');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const mine = page.getByRole('region', { name: 'My attendance' });
  await expect(mine).toContainText('You are not checked in.');
  await mine.getByRole('button', { name: 'Check in' }).click();
  await expect(page.getByRole('alert')).toHaveText('This branch asks for a selfie. Take one first.');
  await mine.getByLabel('Selfie').setInputFiles({ name: 'me.jpg', mimeType: 'image/jpeg', buffer: JPEG });
  await mine.getByRole('button', { name: 'Check in' }).click();
  await expect(page.getByRole('status')).toHaveText('Checked in.');
  expect(sent[0].url.searchParams.get('kind')).toBe('IN');
  expect(Number(sent[0].url.searchParams.get('latitude'))).toBeCloseTo(20.9329, 4);
  expect(sent[0].url.searchParams.get('accuracyM')).toBe('15');
  expect(sent[0].url.searchParams.get('uploadId')).toMatch(/^pu[0-9a-f]{18}$/);
  expect(sent[0].body).toContain('name="selfie"');
  await expect(mine).toContainText('In since 06:55 · M 07:00–15:00 Checked in');
  await expectAccessible(page, 'attendance');
  await mine.getByLabel('Selfie').setInputFiles({ name: 'me.jpg', mimeType: 'image/jpeg', buffer: JPEG });
  await mine.getByRole('button', { name: 'Check out' }).click();
  await expect(page.getByRole('status')).toHaveText('Checked out.');
  expect(sent[1].url.searchParams.get('kind')).toBe('OUT');
  expect(sent[1].url.searchParams.get('uploadId')).not.toBe(sent[0].url.searchParams.get('uploadId'));
  await expect(page.getByRole('list', { name: 'My last 14 days' })).toContainText('2028-04-03 · 06:55–15:10 · 8 h 15 min · Done');
});

test('the supervisor confirms a missing check-out and sets the branch place (EC-52)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-04-04T03:00:00Z'));
  await fakeKeycloak(page, ADMIN);
  let flagged = [day({ status: 'FLAGGED', flaggedAt: '2028-04-04T02:30:00Z' })];
  const sent: { path: string; body: Json }[] = [];
  await page.route('**/api/attendance/me', (r) => r.fulfill({ json: { onStaff: false, selfieRequired: true, placeSet: false, recent: [] } }));
  await page.route('**/api/attendance/flagged', (r) => r.fulfill({ json: flagged }));
  await page.route(/\/api\/attendance\?day=.*/, (r) => r.fulfill({ json: [day({ status: 'CONFIRMED', outAt: '2028-04-03T09:40:00Z', minutes: 495, confirmNote: 'Left after handover' })] }));
  await page.route('**/api/attendance/a1/confirm', (r) => {
    sent.push({ path: 'confirm', body: r.request().postDataJSON() as Json }); flagged = [];
    return r.fulfill({ json: day({ status: 'CONFIRMED', outAt: '2028-04-03T09:40:00Z', minutes: 495 }) });
  });
  await page.route('**/api/attendance/settings', (r) => {
    if (r.request().method() === 'PUT') { sent.push({ path: 'settings', body: r.request().postDataJSON() as Json }); }
    return r.fulfill({ json: { radiusM: 150, maxAccuracyM: 100, selfieRequired: true, version: r.request().method() === 'PUT' ? 1 : 0,
      ...(r.request().method() === 'PUT' ? { latitude: '20.9329', longitude: '77.7523' } : {}) } });
  });
  await page.goto('/attendance');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const form = page.getByRole('form', { name: 'Confirm the hours of Asha Kamble on 2028-04-03' });
  await expect(form).toContainText('Asha Kamble · 2028-04-03 · M 07:00–15:00 · In since 06:55 · no check-out');
  await expect(form.getByLabel('Left at')).toHaveValue('2028-04-03T15:00');   // the duty's end to start from
  await form.getByLabel('Left at').fill('2028-04-03T15:10');
  await form.getByRole('button', { name: 'Confirm the hours of Asha Kamble' }).click();
  await expect(page.getByRole('alert')).toHaveText('Write a short reason.');
  await form.getByLabel('How you know').fill('Left after handover');
  await form.getByRole('button', { name: 'Confirm the hours of Asha Kamble' }).click();
  await expect(page.getByRole('status').first()).toHaveText('Hours of Asha Kamble confirmed.');
  expect(sent[0]).toEqual({ path: 'confirm', body: { outAt: '2028-04-03T09:40:00.000Z', note: 'Left after handover' } });
  await expect(page.getByRole('region', { name: 'Missing check-outs' })).toContainText('No missing check-outs.');
  await expect(page.getByRole('table', { name: "The day's attendance" }).getByRole('row').nth(1)).toHaveText('Asha KambleM 07:00–15:0006:55 (100 m away)15:108 h 15 minConfirmed Left after handover');

  const place = page.getByRole('form', { name: 'Branch place for attendance' });
  await place.getByRole('button', { name: "Use this phone's location" }).click();
  await expect(place.getByLabel('Latitude')).toHaveValue('20.932900');
  await place.getByRole('button', { name: 'Save the place' }).click();
  expect(sent.at(-1)).toEqual({ path: 'settings', body: { latitude: 20.9329, longitude: 77.7523, radiusM: 150, maxAccuracyM: 100, selfieRequired: true, version: 0 } });
  await expectAccessible(page, 'supervisor');
});
