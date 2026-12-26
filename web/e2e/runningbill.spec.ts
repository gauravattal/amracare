// DEV-057 the running bill at the desk: the low-deposit list, the figures against the deposit, and the family's link.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
const DESK = { ...RECEPTION, permissions: [...new Set([...RECEPTION.permissions, 'PAYMENT_COLLECT', 'BILL_CREATE'])] };
const stay = { id: 's1', bedId: 'bed-R1', bedCode: 'R1', wardName: 'Male ward', bedClassName: 'General', dailyRate: '1500.00', startedAt: '2027-07-05T04:30:00Z' };
const admission = { id: 'a1', number: 'IP/2627/000009', patientId: 'p-9', patientName: 'Kamal Bhagat', patientMrn: 'SSH1/2627/000031', patientSex: 'MALE', patientAge: 58,
  doctorId: 'd1', doctorName: 'Dr. Asha Kale', reason: 'Fever', admittedAt: '2027-07-05T04:30:00Z', status: 'ADMITTED', version: 1, currentStay: stay, stays: [stay] };
const bill = { admissionId: 'a1', admissionNumber: 'IP/2627/000009', patientId: 'p-9', patientName: 'Kamal Bhagat', wardName: 'Male ward', bedCode: 'R1',
  admittedAt: '2027-07-05T04:30:00Z', bedDays: 3, bedCharges: '4500.00', consumables: '27.00', total: '4527.00', held: '5000.00', left: '473.00', toPay: '0.00',
  low: true, noDeposit: false, lowLevel: '2000.00', asOf: '2027-07-07T03:00:00Z',
  deposits: [{ paymentId: 'pay1', receipt: 'RC1/2627/000004', method: 'CASH', amount: '5000.00', paidAt: '2027-07-05T05:00:00Z', takenBy: 'Bina Shah' }] };

test('the desk sees whose deposit is low, the bill so far, and sends the family a link', async ({ page }) => {
  await fakeKeycloak(page, DESK, 'Rita Patil');
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-07-07', counts: { free: 0, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [admission] }));
  await page.route('**/api/ipd/low-deposits', (r) => r.fulfill({ json: [{ admissionId: 'a1', admissionNumber: 'IP/2627/000009', patientName: 'Kamal Bhagat', bedCode: 'R1',
    left: '473.00', lowLevel: '2000.00', since: '2027-07-06T18:31:00Z' }] }));
  await page.route('**/api/admissions/a1/running-bill', (r) => r.fulfill({ json: bill }));
  let links: Record<string, unknown>[] = [];
  const sent: unknown[] = [];
  await page.route(/\/api\/admissions\/a1\/family-links(\/.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() === 'GET') return r.fulfill({ json: links });
    if (path.endsWith('/stop')) { links = links.map((l) => ({ ...l, active: false })); return r.fulfill({ json: links[0] }); }
    sent.push(r.request().postDataJSON());
    links = [{ id: 'fl1', phone: '+91 98xxxxx210', language: 'mr', createdAt: '2027-07-07T03:05:00Z', createdBy: 'Rita Patil', expiresAt: '2027-08-06T03:05:00Z', active: true }];
    return r.fulfill({ json: links[0] });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('status', { name: 'Deposits running low' })).toContainText('IP/2627/000009 · Kamal Bhagat · bed R1: ₹473.00 left');

  await page.getByRole('button', { name: 'Bill so far for Kamal Bhagat' }).click();
  await expect(page.getByRole('heading', { name: 'Bill so far: Kamal Bhagat' })).toBeVisible();
  const figures = page.getByRole('definition');
  await expect(figures).toHaveText(['₹4500.00', '₹27.00', '₹4527.00', '₹5000.00', '₹473.00']);
  await expect(page.getByRole('term')).toHaveText(['Bed charges (3 days)', 'Consumables', 'Total so far', 'Deposit held', 'Deposit left']);
  await expect(page.getByRole('alert')).toHaveText('The deposit is low: less than ₹2000.00 left. Ask the family to pay.');
  await expect(page.getByRole('list', { name: 'Deposits taken' })).toContainText('RC1/2627/000004 · CASH · ₹5000.00');
  await expect(page.getByRole('button', { name: 'Take a deposit' })).toBeVisible();
  await expectAccessible(page, 'running bill');

  const form = page.getByRole('form', { name: 'Send the link' });
  await form.getByLabel('Family member’s mobile').fill('12345');
  await form.getByRole('button', { name: 'Send the link' }).click();
  await expect(page.getByRole('region', { name: 'The family’s link' }).getByRole('alert')).toHaveText('Give a 10-digit Indian mobile number.');
  await form.getByLabel('Family member’s mobile').fill('98765 43210');
  await form.getByRole('button', { name: 'Send the link' }).click();
  await expect(page.getByRole('region', { name: 'The family’s link' }).getByRole('status')).toHaveText('Link sent to +91 98xxxxx210.');
  expect(sent).toEqual([{ phone: '9876543210', language: 'en' }]);
  await page.getByRole('button', { name: 'Stop the link to +91 98xxxxx210' }).click();
  await expect(page.getByRole('list', { name: 'Links sent' })).toContainText('stopped');

  await page.getByRole('button', { name: 'Back to in-patients' }).click();
  await expect(page.getByRole('button', { name: 'Bill so far for Kamal Bhagat' })).toBeVisible();
});
