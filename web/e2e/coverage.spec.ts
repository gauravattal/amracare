// DEV-070 coverage in the browser: at registration the desk adds the patient's insurance with its plan, sees whose
// cover it is and its limits, ends a lapsed one with a reason; the cover is shown when admitting.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const DESK = { ...RECEPTION, permissions: [...RECEPTION.permissions, 'BED_MANAGE'] };
const cover = (over: Json): Json => ({ id: 'c1', patientId: 'p-2', payerId: 'py1', payerName: 'Star Health', payerKind: 'INSURER', memberNumber: 'SH-88',
  relation: 'SELF', state: 'CURRENT', createdAt: '2027-11-10T04:30:00Z', createdBy: 'Rita Patil', ...over });

test('the desk adds and ends covers at registration, and sees them when admitting', async ({ page }) => {
  await fakeKeycloak(page, DESK);
  await fakePatients(page);
  let covers: Json[] = [cover({ id: 'c0', payerName: 'Old Insurer', memberNumber: 'OLD-1', validTo: '2027-03-31', state: 'EXPIRED' })];
  const sent: { path: string; body: Json }[] = [];
  await page.route('**/api/payers', (r) => r.fulfill({ json: [{ id: 'py1', name: 'Star Health', kind: 'INSURER', active: true }, { id: 'py2', name: 'MJPJAY', kind: 'SCHEME', active: true }] }));
  await page.route('**/api/payers/py1/plans', (r) => r.fulfill({ json: [{ id: 'pl1', payerId: 'py1', name: 'Comprehensive', roomRentLimit: '3000.00', copayPercent: 10, active: true }] }));
  await page.route(/\/api\/patients\/p-2\/coverage(\/.*)?(\?.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() === 'GET') return r.fulfill({ json: covers.filter((c) => c.state !== 'ENDED' || r.request().url().includes('all=true')) });
    const body = r.request().postDataJSON() as Json; sent.push({ path, body });
    if (path.endsWith('/end')) { covers = covers.map((c) => c.id === 'c0' ? { ...c, state: 'ENDED', endedReason: body.reason, endedBy: 'Rita Patil' } : c); return r.fulfill({ json: covers[0] }); }
    const c = cover({ planId: 'pl1', planName: 'Comprehensive', roomRentLimit: '3000.00', copayPercent: 10, relation: body.relation, holderName: body.holderName,
      validTo: body.validTo, sumInsured: '500000.00' });
    covers = [c, ...covers];
    return r.fulfill({ json: c });
  });
  await page.goto('/reception');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('98000 22001');
  await page.getByRole('button', { name: 'Open Vandana Gulhane' }).click();
  const panel = page.getByRole('region', { name: 'Insurance and schemes' });
  await expect(panel.getByRole('listitem')).toContainText(['Old Insurer · Member no. OLD-1 · … – 2027-03-31 Expired']);

  await panel.getByRole('button', { name: 'Add insurance or a scheme' }).click();
  const form = panel.getByRole('form', { name: 'Add insurance or a scheme' });
  await form.getByRole('button', { name: 'Save the cover' }).click();
  await expect(form.getByRole('alert')).toHaveText('Choose the payer and enter the member number.');
  await form.getByLabel('Payer').selectOption({ label: 'Star Health · Insurer' });
  await form.getByLabel('Plan').selectOption({ label: 'Comprehensive' });
  await form.getByLabel('Member, policy or card number').fill('SH-88');
  await form.getByLabel('Whose cover').selectOption({ label: "The spouse's" });
  await form.getByLabel('Valid until').fill('2028-03-31');
  await form.getByLabel('Sum insured in rupees (if known)').fill('5,00,000');
  await form.getByRole('button', { name: 'Save the cover' }).click();
  await expect(form.getByRole('alert')).toHaveText('Enter the name of the person whose cover this is.');
  await form.getByLabel('Name of the card holder').fill('Prakash Gulhane');
  await expectAccessible(page, 'coverage form');
  await form.getByRole('button', { name: 'Save the cover' }).click();
  await expect(panel.getByRole('status')).toHaveText('The cover is added.');
  await expect(panel.getByRole('listitem').first()).toContainText('Star Health · Comprehensive · Member no. SH-88 · Cover of Prakash Gulhane (spouse)');
  await expect(panel.getByRole('listitem').first()).toContainText('Room rent up to ₹3000.00 a day · Patient pays 10%');
  expect(sent[0].body).toEqual({ payerId: 'py1', planId: 'pl1', memberNumber: 'SH-88', relation: 'SPOUSE', holderName: 'Prakash Gulhane', validTo: '2028-03-31', sumInsuredRupees: '500000' });

  await panel.getByRole('button', { name: 'End the Old Insurer cover' }).click();
  const end = panel.getByRole('form', { name: 'End the Old Insurer cover' });
  await end.getByLabel('Why it ends (for example: lapsed, entered wrongly)').fill('Policy lapsed');
  await end.getByRole('button', { name: 'End the Old Insurer cover' }).click();
  await expect(panel.getByRole('status')).toHaveText('The cover is ended.');
  await expect(panel.getByRole('listitem')).toHaveCount(1);
  await panel.getByRole('button', { name: 'Show ended covers' }).click();
  await expect(panel.getByRole('listitem').nth(1)).toContainText('ended by Rita Patil: Policy lapsed');
  expect(sent[1]).toEqual({ path: '/api/patients/p-2/coverage/c0/end', body: { reason: 'Policy lapsed' } });
});
