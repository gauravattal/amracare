// DEV-092 in the browser (handbook 9bi): the doctor sees the patient's home BP and sugar trend at the consultation.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeRx } from './fake-rx';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });
const now = Date.now();
const ago = (d: number) => new Date(now - d * 86_400_000).toISOString();
const bp = (id: string, s: number, d: number, days: number, level = 'OK') => ({ id, kind: 'BP', systolic: s, diastolic: d, pulse: 80, measuredAt: ago(days), level });
const trend = { days: 30, bpCount7: 2, bpAverage7: '148/95', bpAverage30: '139/89', bpHigh30: 2, fastingAverage30: '125', sugarHigh30: 1, lastAt: ago(1),
  readings: [bp('r1', 150, 96, 1, 'HIGH'), { id: 'r2', kind: 'SUGAR', glucoseMgDl: 140, glucoseWhen: 'FASTING', measuredAt: ago(2), level: 'HIGH', note: 'after a wedding' },
    bp('r3', 146, 94, 3, 'HIGH'), bp('r4', 130, 84, 10), bp('r5', 128, 82, 12)] };

test('the doctor sees the home BP and sugar trend at the consultation', async ({ page }) => {
  await fakeSchedules(page);
  await fakeClinical(page);
  await fakeNotes(page);
  await fakeRx(page);
  await fakeLab(page);
  await fakeKeycloak(page, DOCTOR);
  await page.route(/\/api\/patients\/[^/]+\/home-readings/, (r) => r.fulfill({ json: trend }));
  await page.goto('/opd');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  const panel = page.getByRole('region', { name: 'Home BP and sugar (from the patient app)' });
  await expect(panel).toContainText('BP average 148/95 over the last 7 days (2 readings) · 139/89 over 30 days, 2 high · fasting sugar average 125 mg/dL, 1 high');
  await expect(panel.getByRole('img', { name: 'BP at home, last 30 days (mmHg; dashed: 140/90)' })).toBeVisible();
  await expect(panel.getByRole('img', { name: 'Sugar at home, last 30 days (mg/dL; dashed: 126)' })).toBeVisible();
  await panel.getByText('All home readings (5)').click();
  await expect(panel.getByRole('table').getByRole('row').nth(1)).toContainText('BP 150/96 · Pulse 80 · high');
  await expect(panel.getByRole('table').getByRole('row').nth(2)).toContainText('Sugar 140 mg/dL · fasting · high');
  await expect(panel.getByRole('table').getByRole('row').nth(2)).toContainText('after a wedding');
  await expectAccessible(page, 'home trend');
});
