// DEV-051 In-patients: reception admits a patient to a free bed; a bed another desk took a moment earlier is refused
// with the server's sentence (EC-32); a nurse moves a patient to another bed (EC-33) and the doctor sets the discharge.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, NURSE, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';

test.use({ serviceWorkers: 'block' });

const bed = (code: string, status: string, cls = 'General', rate = '1500.00') => ({ id: `bed-${code}`, wardId: 'w1', code, bedClassId: 'c', bedClassName: cls,
  dailyRate: rate, status, boardState: status, active: true, version: 1 });

async function fakeIpd(page: Page, admissions: Record<string, unknown>[] = []) {
  const beds = [bed('B1', 'FREE'), bed('B2', 'FREE'), bed('B3', 'OCCUPIED'), bed('I1', 'FREE', 'ICU', '6000.00')];
  const sent: { path: string; body: unknown }[] = [];
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-03-08', counts: { free: 3, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 },
    wards: [{ id: 'w1', name: 'Male ward', kind: 'GENERAL', active: true, version: 1, beds }] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [{ id: 'd1', fullName: 'Dr. Asha Kale', specialty: 'Medicine', active: true, hasLogin: false, slotMinutes: 10 }] }));
  await page.route(/\/api\/admissions(\/.*)?(\?.*)?$/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (req.method() === 'GET') return r.fulfill({ json: admissions });
    sent.push({ path, body: req.postDataJSON() });
    return r.fulfill({ status: 201, json: { ...(admissions[0] ?? {}), id: 'a-new', number: 'IP/2627/000007', patientName: 'Prakash Gulhane', currentStay: { bedCode: 'B2' } } });
  });
  return { beds, sent };
}

const stay = (code: string, cls: string, startedAt: string, extra: Record<string, unknown> = {}) => ({ id: `s-${code}`, bedId: `bed-${code}`, bedCode: code, wardName: 'Male ward',
  bedClassName: cls, dailyRate: '1500.00', startedAt, ...extra });
const admitted = { id: 'a1', number: 'IP/2627/000006', patientId: 'p-4', patientName: 'Sunanda Wankhede', patientMrn: 'SSH1/2627/000014', patientSex: 'FEMALE', patientAge: 52,
  doctorId: 'd1', doctorName: 'Dr. Asha Kale', reason: 'Dengue, platelets falling', admittedAt: '2027-03-06T03:35:00Z', expectedDischargeOn: '2027-03-10',
  status: 'ADMITTED', version: 1, currentStay: stay('B3', 'General', '2027-03-06T03:35:00Z'), stays: [stay('B3', 'General', '2027-03-06T03:35:00Z')] };

test('reception admits a patient to a free bed; a bed just taken by another desk is refused clearly', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await fakePatients(page);
  const { sent } = await fakeIpd(page);
  let first = true;
  await page.route('**/api/admissions', async (r) => {
    if (r.request().method() !== 'POST') return r.fallback();
    sent.push({ path: '/api/admissions', body: r.request().postDataJSON() });
    if (first) { first = false; return r.fulfill({ status: 422, json: { code: 'bed-taken', status: 422, detail: 'Bed B1 was just given to another patient. Choose another bed.' } }); }
    return r.fulfill({ status: 201, json: { ...admitted, id: 'a-new', number: 'IP/2627/000007', patientName: 'Prakash Gulhane', currentStay: { ...admitted.currentStay, bedCode: 'B2' } } });
  });
  await page.route(/\/api\/patients\/[^/]+\/coverage$/, (r) => r.fulfill({ json: [{ id: 'c1', patientId: 'p-1', payerId: 'py2', payerName: 'MJPJAY',
    payerKind: 'SCHEME', planName: 'General', memberNumber: 'MJ-4410', relation: 'SELF', state: 'CURRENT', createdAt: '2027-03-01T04:30:00Z', createdBy: 'Rita Patil' }] }));
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Admit a patient' });
  await panel.getByLabel('Find a patient').fill('Prakash');
  await panel.getByRole('button', { name: 'Admit Prakash Gulhane' }).click();
  const form = panel.getByRole('form', { name: 'Admit Prakash Gulhane' });
  // DEV-070: the patient's cover is shown when admitting
  await expect(form.getByRole('region', { name: 'Insurance and schemes' })).toContainText('MJPJAY · General · Member no. MJ-4410 Valid');
  await form.getByRole('button', { name: 'Admit' }).click();
  await expect(form.getByRole('alert')).toHaveText('Choose the bed and the doctor, and write the reason for admission.');
  await expect(form.getByLabel('Bed').locator('option')).toHaveText(['Choose…', 'B1 · General · ₹1500.00/day', 'B2 · General · ₹1500.00/day', 'I1 · ICU · ₹6000.00/day']);   // free beds only
  await form.getByLabel('Bed').selectOption('bed-B1');
  await form.getByLabel('Treating doctor').selectOption('d1');
  await form.getByLabel('Reason for admission').fill('Fever for five days');
  await form.getByRole('button', { name: 'Admit' }).click();
  await expect(form.getByRole('alert')).toHaveText('Bed B1 was just given to another patient. Choose another bed.');
  await expectAccessible(page, 'admit');
  await form.getByLabel('Bed').selectOption('bed-B2');
  await form.getByLabel('Expected discharge (optional)').fill('2099-03-12');
  await form.getByRole('button', { name: 'Admit' }).click();
  await expect(page.getByRole('status').first()).toHaveText('Prakash Gulhane admitted (IP/2627/000007), bed B2.');
  expect(sent.map((s) => s.body)).toEqual([
    { patientId: 'p-1', bedId: 'bed-B1', doctorId: 'd1', reason: 'Fever for five days' },
    { patientId: 'p-1', bedId: 'bed-B2', doctorId: 'd1', reason: 'Fever for five days', expectedDischargeOn: '2099-03-12' },
  ]);
});

test('a nurse moves a patient to the ICU and changes the expected discharge', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nina Deshmukh');
  const { sent } = await fakeIpd(page, [admitted]);
  await page.route(/\/api\/admissions\/a1(\/transfer)?$/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    sent.push({ path, body: req.postDataJSON() });
    if (path.endsWith('/transfer')) return r.fulfill({ json: { ...admitted, version: 2, currentStay: stay('I1', 'ICU', '2027-03-08T09:07:00Z'),
      stays: [stay('B3', 'General', '2027-03-06T03:35:00Z', { endedAt: '2027-03-08T09:07:00Z', endReason: 'TRANSFER' }), stay('I1', 'ICU', '2027-03-08T09:07:00Z')] } });
    return r.fulfill({ json: { ...admitted, version: 2 } });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const list = page.getByRole('region', { name: 'Admitted now (1)' });
  const row = list.getByRole('listitem', { name: 'Sunanda Wankhede, IP/2627/000006' });
  await expect(row).toContainText('Male ward · Bed B3 (General) · Dr. Asha Kale');
  await expect(row).toContainText('Expected discharge 2027-03-10');
  await row.getByRole('button', { name: 'Move Sunanda Wankhede to another bed' }).click();
  const move = row.getByRole('form', { name: 'Move Sunanda Wankhede to another bed' });
  await move.getByLabel('New bed').selectOption('bed-I1');
  await move.getByLabel('Why (optional)').fill('Needs monitoring');
  await move.getByRole('button', { name: 'Move' }).click();
  await expect(page.getByRole('status').first()).toHaveText('Sunanda Wankhede moved from bed B3 to I1.');
  await expectAccessible(page, 'in-patients');

  await row.getByRole('button', { name: 'Change doctor or discharge date for Sunanda Wankhede' }).click();
  const ch = row.getByRole('form', { name: 'Change doctor or discharge date for Sunanda Wankhede' });
  await ch.getByLabel('Expected discharge (optional)').fill('2099-03-09');
  await ch.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('status').first()).toHaveText('Changes saved.');
  expect(sent).toEqual([
    { path: '/api/admissions/a1/transfer', body: { bedId: 'bed-I1', note: 'Needs monitoring', version: 1 } },
    { path: '/api/admissions/a1', body: { doctorId: 'd1', expectedDischargeOn: '2099-03-09', version: 1 } },
  ]);
  await expect(page.getByRole('region', { name: 'Admit a patient' })).toBeVisible();   // nurses admit too (BED_MANAGE)
});
