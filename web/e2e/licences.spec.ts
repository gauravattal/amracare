// DEV-080 staff licences in the browser (handbook 9be, EC-55): the owner sees who is due or expired with the role
// paused, records a renewal that lifts the pause; a pharmacist whose licence ended is told so on every screen.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'STAFF_MANAGE'] };
const PHARMACIST = { ...RECEPTION, userId: 'pooja', roles: [], permissions: [] };
const pooja = { id: 'l1', staffId: 's1', staffName: 'Pooja Raut', kind: 'PHARMACY_COUNCIL', role: 'pharmacist', number: 'MSPC-1234',
  council: 'Maharashtra State Pharmacy Council', validUntil: '2029-03-02', daysLeft: -1, state: 'EXPIRED', roleHeld: true };
const nikita = { id: 'l2', staffId: 's2', staffName: 'Nikita Wankhade', kind: 'NURSING_COUNCIL', role: 'nurse', number: 'MNC-77',
  council: 'Maharashtra Nursing Council', validUntil: '2029-03-15', daysLeft: 12, state: 'DUE_15', roleHeld: false };
const ravi = { staffId: 's3', staffName: 'Ravi Kadu', kind: 'MEDICAL_COUNCIL', role: 'doctor', state: 'MISSING', roleHeld: false };

test('the owner sees licences due and expired, and a renewal lifts the paused role (EC-55)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2029-03-03T04:30:00Z'));
  await fakeKeycloak(page, OWNER, 'Omkar Deshmukh');
  let list: Json[] = [pooja, nikita, ravi];
  let sent: Json | null = null;
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/staff(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route('**/api/me/licences', (r) => r.fulfill({ json: { licences: [], heldRoles: [] } }));
  await page.route('**/api/staff-licences', (r) => r.fulfill({ json: list }));
  await page.route('**/api/staff/s1/licences', (r) => {
    sent = r.request().postDataJSON() as Json;
    list = [{ ...pooja, validUntil: '2034-03-02', daysLeft: 1825, state: 'VALID', roleHeld: false }, nikita, ravi];
    return r.fulfill({ json: list });
  });
  await page.goto('/staff');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const table = page.getByRole('table', { name: 'Licences' });
  await expect(table.getByRole('row').nth(1)).toContainText('Pooja RautPharmacy council licenceMSPC-1234');
  await expect(table.getByRole('row').nth(1)).toContainText('Expired · role paused');
  await expect(table.getByRole('row').nth(2)).toContainText('Ends in 12 days');
  await expect(table.getByRole('row').nth(3)).toContainText('Ravi KaduMedical council registration——Not on file');
  await expectAccessible(page, 'staff licences');
  await table.getByRole('button', { name: 'Record renewal: Pooja Raut' }).click();
  const form = page.getByRole('form', { name: 'Record licence for Pooja Raut' });
  await expect(form.getByLabel('Council')).toHaveValue('Maharashtra State Pharmacy Council');
  await form.getByLabel('Valid until').fill('2034-03-02');
  await form.getByRole('button', { name: 'Save licence' }).click();
  await expect(table.getByRole('row').nth(1)).toContainText('In date');
  await expect(table.getByRole('row').nth(1)).not.toContainText('role paused');
  expect(sent).toEqual({ kind: 'PHARMACY_COUNCIL', number: 'MSPC-1234', council: 'Maharashtra State Pharmacy Council', validUntil: '2034-03-02' });
});

test('a pharmacist whose licence ended is told her work is paused', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2029-03-03T04:30:00Z'));
  await fakeKeycloak(page, PHARMACIST, 'Pooja Raut');
  await page.route('**/api/me/licences', (r) => r.fulfill({ json: { licences: [pooja], heldRoles: ['pharmacist'] } }));
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const notice = page.getByRole('status').filter({ hasText: 'Pharmacy council licence' });
  await expect(notice).toContainText('Your Pharmacy council licence ended on 2 Mar 2029.');
  await expect(notice).toContainText('The work that needs it is paused until the office records your renewal.');
  await expectAccessible(page, 'licence notice');
});
