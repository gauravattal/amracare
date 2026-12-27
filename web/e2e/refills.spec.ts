// DEV-091 refills in the browser (handbook 9bh): the doctor approves a refill asked for in the patient app, or
// declines one with a reason; the pharmacy marks the approved one ready, then collected.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak, PHARMACIST } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeRx } from './fake-rx';
import { fakeSchedules } from './fake-schedules';
import { fakeStock } from './fake-stock';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const base = { version: 1, hospital: 'Shree Sai Hospital', branch: 'Main', doctorName: 'Dr. Anjali Deshmukh', prescribedAt: '2026-12-01T05:00:00Z',
  requestedAt: '2026-12-20T04:00:00Z', steps: [] };
const shalini = { ...base, id: 'rf1', prescriptionId: 'rx1', patientName: 'Shalini Thakre', patientNumber: 'SSH1/000412', medicines: ['Amlodipine 5 mg tablet'],
  note: 'Tablets finish on Friday', state: 'REQUESTED' };
const ganesh = { ...base, id: 'rf2', prescriptionId: 'rx2', patientName: 'Ganesh Ingle', patientNumber: 'SSH1/000415', medicines: ['Metformin 500 mg tablet'], state: 'REQUESTED' };

async function refills(page: import('@playwright/test').Page, start: Json[]) {
  let list = start;
  const sent: { path: string; body: Json | null }[] = [];
  await page.route(/\/api\/refills(\?|$)/, (r) => {
    const state = new URL(r.request().url()).searchParams.get('state');
    return r.fulfill({ json: list.filter((x) => x.state === state) });
  });
  await page.route(/\/api\/refills\/[^/]+\/(approve|decline|ready|collected)$/, (r) => {
    const [, , , id, action] = new URL(r.request().url()).pathname.split('/');
    sent.push({ path: `${id}/${action}`, body: r.request().postData() ? r.request().postDataJSON() as Json : null });
    const next = { approve: 'APPROVED', decline: 'DECLINED', ready: 'READY', collected: 'COLLECTED' }[action as 'approve'];
    list = list.map((x) => (x.id === id ? { ...x, state: next } : x));
    return r.fulfill({ json: list.find((x) => x.id === id) });
  });
  return sent;
}

test('the doctor approves one refill and declines another with a reason', async ({ page }) => {
  await fakeSchedules(page);
  await fakeClinical(page);
  await fakeNotes(page);
  await fakeRx(page);
  await fakeLab(page);
  await fakeKeycloak(page, DOCTOR);
  const sent = await refills(page, [shalini, ganesh]);
  await page.goto('/opd');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Refill requests (2)' });
  const list = panel.getByRole('list', { name: 'Refill requests waiting for a doctor' });
  await expect(list.getByRole('listitem').first()).toContainText('Shalini Thakre');
  await expect(list.getByRole('listitem').first()).toContainText('Amlodipine 5 mg tablet');
  await expect(list.getByRole('listitem').first()).toContainText('Patient: “Tablets finish on Friday”');
  await expectAccessible(page, 'refill requests');
  await list.getByRole('button', { name: 'Approve refill Shalini Thakre' }).click();
  await expect(page.getByRole('region', { name: 'Refill requests (1)' })).toBeVisible();
  await page.getByRole('button', { name: 'Decline Ganesh Ingle' }).click();
  const form = page.getByRole('form', { name: 'Decline the refill for Ganesh Ingle' });
  await form.getByLabel('Why (the patient is told)').fill('Sugar test due first');
  await form.getByRole('button', { name: 'Decline' }).click();
  await expect(page.getByRole('region', { name: /Refill requests/ })).toHaveCount(0);
  expect(sent).toEqual([{ path: 'rf1/approve', body: {} }, { path: 'rf2/decline', body: { reason: 'Sugar test due first' } }]);
});

test('the pharmacy marks an approved refill ready, then collected', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  await fakeStock(page);
  const sent = await refills(page, [{ ...shalini, state: 'APPROVED' }]);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Refills' });
  await expect(panel.getByRole('list', { name: 'To prepare' })).toContainText('Shalini Thakre');
  await expectAccessible(page, 'pharmacy refills');
  await panel.getByRole('button', { name: 'Mark ready Shalini Thakre' }).click();
  await expect(panel.getByRole('status')).toHaveText('Shalini Thakre has been told the refill is ready.');
  await expect(panel.getByRole('list', { name: 'Ready, waiting to be collected' })).toContainText('Shalini Thakre');
  await panel.getByRole('button', { name: 'Collected Shalini Thakre' }).click();
  await expect(panel.getByRole('status')).toHaveText('Shalini Thakre collected the refill.');
  await expect(panel.getByText('No refills to prepare.')).toBeVisible();
  expect(sent.map((s) => s.path)).toEqual(['rf1/ready', 'rf1/collected']);
});
