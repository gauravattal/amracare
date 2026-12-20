// DEV-041: taking cash (with change), card and UPI on a final bill; while UPI waits nothing else is taken (EC-37), the
// screen finds the payment by itself or with "Check payment" (EC-38); credit notes; receipts; the admin's refunds.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeBilling } from './fake-billing';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

const DESK = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_DISCOUNT', 'CLAIM_MANAGE'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'BILL_CANCEL', 'STOCK_READ'] };

async function finalBill(page: Page) {
  await page.getByLabel('Find the patient (name, number or mobile)').fill('sunita');
  await page.getByRole('button', { name: 'Bill Sunita Wankhade' }).click();
  const add = page.getByRole('form', { name: 'Add to the bill' });
  await add.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(page.getByRole('row').filter({ hasText: 'OPD consultation' })).toBeVisible();
  await add.getByLabel('Charge').selectOption({ label: 'Copy of medical records (per page) · ₹10.00 · GST 18%' });
  await add.getByLabel('Qty').fill('7');
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(page.getByRole('status').first()).toContainText('Payable ₹370.00');
  await page.getByRole('button', { name: 'Finalise the bill' }).click();
  return page.getByRole('region', { name: 'Bill B/2627/000008' });
}

test('the desk takes cash with change, a card, then UPI; nothing else while UPI waits; the receipt prints', async ({ page }) => {
  await fakeKeycloak(page, DESK);
  const reg = await fakeBilling(page);
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const bill = await finalBill(page);
  const pay = bill.getByRole('region', { name: 'Payments' });
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹370.00 · paid ₹0.00 · due ₹370.00');

  const take = pay.getByRole('group', { name: 'Take payment (₹370.00 due)' });
  await take.getByLabel('Amount (₹)').fill('100');
  await take.getByLabel('Cash handed over (₹)').fill('500');
  await expect(take.getByRole('status')).toHaveText('Give back ₹400.00');
  await take.getByRole('button', { name: 'Take payment' }).click();
  await expect(pay.getByText('Received ₹100.00. Receipt R/2627/000041.')).toBeVisible();
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹370.00 · paid ₹100.00 · due ₹270.00');

  const take2 = pay.getByRole('group', { name: 'Take payment (₹270.00 due)' });
  await take2.getByLabel('Card').check();
  await take2.getByLabel('Amount (₹)').fill('70');
  await take2.getByRole('button', { name: 'Take payment' }).click();
  await expect(take2.getByRole('alert')).toHaveText("Enter the card machine's approval number.");
  await take2.getByLabel('Card machine approval number').fill('AP123456');
  await take2.getByRole('button', { name: 'Take payment' }).click();
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹370.00 · paid ₹170.00 · due ₹200.00');
  expect(reg.requests.find((r) => r.url().endsWith('/payments/card'))!.postDataJSON()).toEqual({ amount: '70', cardReference: 'AP123456' });

  // UPI: the QR waits; no other payment can be started (EC-37)
  const take3 = pay.getByRole('group', { name: 'Take payment (₹200.00 due)' });
  await take3.getByLabel('UPI').check();
  await take3.getByRole('button', { name: 'Show UPI QR' }).click();
  await expect(pay).toContainText('Waiting for UPI payment of ₹200.00');
  await expect(pay.getByRole('group', { name: /Take payment/ })).toHaveCount(0);
  await expectAccessible(page, 'upi-waiting');
  await pay.getByRole('button', { name: 'Check payment' }).click();
  await expect(pay.getByText('Not paid yet. Still waiting.')).toBeVisible();
  // EC-38: the patient pays at the bank; the screen finds it by itself within seconds
  reg.gatewayPays('b-1');
  await expect(pay.getByText('Received ₹200.00. Receipt R/2627/000043.')).toBeVisible({ timeout: 15_000 });
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹370.00 · paid ₹370.00 · due ₹0.00');
  await expect(pay.getByRole('row').filter({ hasText: 'R/2627/000043' })).toContainText('UPI200.00Paid');

  const popup = page.waitForEvent('popup');
  await pay.getByRole('button', { name: 'Print receipt R/2627/000041' }).click();
  await (await popup).waitForLoadState();
  expect(reg.requests.some((r) => r.url().endsWith('/api/payments/py-1/receipt'))).toBe(true);
});

test('stopping a UPI payment, a credit note, and the pretend gateway', async ({ page }) => {
  await fakeKeycloak(page, DESK);
  const reg = await fakeBilling(page);
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const bill = await finalBill(page);
  const pay = bill.getByRole('region', { name: 'Payments' });
  await pay.getByRole('button', { name: 'Use CN/2627/000004' }).click();
  await expect(pay.getByText('Received ₹50.00. Receipt R/2627/000041.')).toBeVisible();
  await expect(pay.getByRole('list', { name: "The patient's credit notes" })).toHaveCount(0);

  const take = pay.getByRole('group', { name: 'Take payment (₹320.00 due)' });
  await take.getByLabel('UPI').check();
  await take.getByRole('button', { name: 'Show UPI QR' }).click();
  await pay.getByRole('button', { name: 'Stop waiting' }).click();
  await expect(pay.getByRole('alert')).toHaveText('Write a reason.');
  await pay.getByLabel('Why stop').fill('Phone battery died');
  await pay.getByRole('button', { name: 'Stop waiting' }).click();
  await expect(pay.getByText('Stopped. If the money still arrives it will show as to give back.')).toBeVisible();
  await expect(pay.getByRole('row').filter({ hasText: 'Phone battery died' })).toContainText('Stopped');

  await pay.getByRole('group', { name: 'Take payment (₹320.00 due)' }).getByLabel('UPI').check();
  await pay.getByRole('button', { name: 'Show UPI QR' }).click();
  await pay.getByRole('button', { name: 'Mark paid (pretend)' }).click();
  await pay.getByRole('button', { name: 'Check payment' }).click();
  await expect(pay.getByText(/Received ₹320.00\. Receipt R\/2627\/0000\d\d\./)).toBeVisible();
  expect(reg.requests.some((r) => r.url().endsWith('/fake-pay'))).toBe(true);
});

test('the admin gives back the money on a cancelled bill, and a credit note in cash', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await fakeBilling(page, { seedPaid: true });
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open: B/2627/000007 Ramesh Patil' }).click();
  const bill = page.getByRole('region', { name: 'Bill B/2627/000007' });
  const pay = bill.getByRole('region', { name: 'Payments' });
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹200.00 · paid ₹200.00 · due ₹0.00');
  await expect(pay.getByRole('group', { name: /Take payment/ })).toHaveCount(0);   // the admin does not collect
  await bill.getByLabel('Reason to cancel').fill('Wrong patient');
  await bill.getByRole('button', { name: 'Cancel bill B/2627/000007' }).click();
  await expect(pay).toContainText("patient's balance ₹200.00");
  const back = pay.getByRole('group', { name: "Give back from the patient's balance" });
  await back.getByLabel('Amount (₹)').fill('250');
  await back.getByRole('button', { name: 'Give back ₹250' }).click();
  await expect(back.getByRole('alert')).toHaveText('Enter an amount up to ₹200.00.');
  await back.getByLabel('Amount (₹)').fill('200');
  await back.getByLabel('Reason').fill('Bill cancelled');
  await back.getByRole('button', { name: 'Give back ₹200' }).click();
  await expect(pay.getByText('Gave back ₹200. Refund RF/2627/000003.')).toBeVisible();
  await expect(pay.getByRole('status').first()).toHaveText('Payable ₹200.00 · paid ₹0.00 · due ₹0.00 · credit notes ₹200.00 · net ₹0.00');   // EC-43
  await expect(pay.getByRole('list', { name: 'Credit notes on this bill' })).toContainText('Cancellation credit note BCN/2627/000001: ₹200.00 · Approved');
  await expect(pay.getByRole('row').filter({ hasText: 'RF/2627/000003' })).toContainText('Bill cancelled');

  const note = pay.getByRole('group', { name: 'Give credit note CN/2627/000005 back in cash' });
  await note.getByLabel('Reason').fill('Wants cash');
  await note.getByRole('button', { name: 'Give back ₹30.00' }).click();
  await expect(pay.getByText('Gave back ₹30.00. Refund RF/2627/000004.')).toBeVisible();
  await expect(pay.getByRole('group', { name: /Give credit note/ })).toHaveCount(0);
  await expectAccessible(page, 'refund');
});
