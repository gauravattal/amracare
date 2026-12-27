// DEV-040: a bill for a patient with exempt and taxed lines and a medicine, its GST summary and round-off, finalising
// and printing; the admin keeps the charge master and cancels a final bill.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeBilling } from './fake-billing';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

const BILLING = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_DISCOUNT', 'CLAIM_MANAGE'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'BILL_CANCEL', 'STOCK_READ'] };

test('the billing desk bills a patient: GST per rate, one round-off, a medicine, finalised and printed', async ({ page }) => {
  await fakeKeycloak(page, BILLING);
  const reg = await fakeBilling(page);
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByLabel('Find the patient (name, number or mobile)').fill('sunita');
  await page.getByRole('button', { name: 'Bill Sunita Wankhade' }).click();
  const bill = page.getByRole('region', { name: 'Draft bill' });
  await expect(bill).toContainText('No lines yet.');

  const add = bill.getByRole('form', { name: 'Add to the bill' });
  await add.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await add.getByLabel('Doctor who earns it').selectOption({ label: 'Dr Sneha Kale' });   // DEV-075: for her payout
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(bill.getByRole('row').filter({ hasText: 'OPD consultation' })).toContainText('300.00');
  await expect(bill.getByRole('row').filter({ hasText: 'OPD consultation' })).toContainText('OPD consultation · Dr Sneha Kale');
  await expect(add.getByLabel('Doctor who earns it')).toHaveValue('');
  expect(reg.requests.filter((r) => r.url().endsWith('/charges'))[0].postDataJSON()).toEqual({ chargeItemId: 'c-opd', qty: 1, version: 1, doctorId: 'dr-1' });
  await add.getByLabel('Charge').selectOption({ label: 'Copy of medical records (per page) · ₹10.00 · GST 18%' });
  await add.getByLabel('Qty').fill('7');
  await add.getByLabel('Discount (₹)').fill('0.53');
  await expect(add).toContainText('This line: ₹69.47');
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  const summary = bill.getByRole('table', { name: 'GST by rate (prices include GST)' });
  await expect(summary.getByRole('row').filter({ hasText: '18%' })).toContainText('58.875.305.3069.47');
  await expect(bill.getByRole('status')).toHaveText('Total ₹369.47 · Round off ₹-0.47 · Payable ₹369.00');
  expect(reg.requests.filter((r) => r.url().endsWith('/charges'))[1].postDataJSON()).toEqual({ chargeItemId: 'c-copy', qty: 7, discount: '0.53', version: 2 });

  await bill.getByLabel(/Amoxicillin 500 mg capsule · AM9 · 15 capsule · ₹105.00 · GST 12%/).check();
  await bill.getByRole('button', { name: 'Add the ticked medicines' }).click();
  await expect(bill.getByRole('status')).toHaveText('Total ₹474.47 · Round off ₹-0.47 · Payable ₹474.00');
  await expect(summary.getByRole('row')).toHaveCount(4);
  await expectAccessible(page, 'bill');
  await bill.getByRole('button', { name: 'Remove: OPD consultation' }).click();
  await expect(bill.getByRole('status')).toHaveText('Total ₹174.47 · Round off ₹-0.47 · Payable ₹174.00');

  await bill.getByRole('button', { name: 'Finalise the bill' }).click();
  const fin = page.getByRole('region', { name: 'Bill B/2627/000008' });
  await expect(fin).toContainText('Final');
  await expect(fin.getByRole('button', { name: 'Remove: Amoxicillin' , exact: false })).toHaveCount(0);
  await expect(fin.getByRole('form', { name: 'Add to the bill' })).toHaveCount(0);
  const popup = page.waitForEvent('popup');
  await fin.getByRole('button', { name: 'Print' }).click();
  await (await popup).waitForLoadState();
  expect(reg.requests.some((r) => r.url().endsWith('/api/bills/b-1/print'))).toBe(true);
  await fin.getByRole('button', { name: 'Back to bills' }).click();
  await expect(page.getByRole('region', { name: 'Recent bills' })).toContainText('B/2627/000008 · Sunita Wankhade · ₹174.00 Final');
});

test('the admin adds a charge and cancels a final bill with a reason', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  const reg = await fakeBilling(page);
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('region', { name: 'New bill' })).toHaveCount(0);
  const ch = page.getByRole('region', { name: 'Charges' });
  const form = ch.getByRole('form', { name: 'Add a charge' });
  await form.getByLabel('Code').fill('proc-suture');
  await form.getByLabel('Name').fill('Suturing');
  await form.getByLabel('Price with GST (₹)').fill('400');
  await form.getByRole('button', { name: 'Add a charge' }).click();
  await expect(ch.getByRole('listitem').filter({ hasText: 'Suturing' })).toContainText('PROC-SUTURE · Procedure · ₹400.00 · GST exempt');
  expect(reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/charge-items'))!.postDataJSON())
    .toEqual({ code: 'proc-suture', name: 'Suturing', kind: 'PROCEDURE', price: '400', taxCategory: 'EXEMPT' });
  await expectAccessible(page, 'charges');

  await page.getByRole('button', { name: 'Open: B/2627/000007 Ramesh Patil' }).click();
  const bill = page.getByRole('region', { name: 'Bill B/2627/000007' });
  await bill.getByRole('button', { name: 'Cancel bill B/2627/000007' }).click();
  await expect(bill.getByRole('alert')).toHaveText('Write a reason.');
  await bill.getByLabel('Reason to cancel').fill('Wrong patient');
  await bill.getByRole('button', { name: 'Cancel bill B/2627/000007' }).click();
  await expect(bill).toContainText('Cancelled · Wrong patient');
});
