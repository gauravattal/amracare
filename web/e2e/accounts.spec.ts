// DEV-042: advances spent on bills (EC-39), a discount after posting as a credit note someone else approves (EC-40),
// refunds in cash with a voucher or by bank transfer with approval (EC-42), the branch's cash refund limit.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeBilling } from './fake-billing';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

const DESK = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_DISCOUNT', 'CLAIM_MANAGE'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'BILL_CANCEL', 'STOCK_READ'] };
const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'BILL_CANCEL', 'BILL_DISCOUNT'] };

async function openAccount(page: Page) {
  await page.getByLabel('Find the patient (name, number or mobile)').fill('sunita');
  await page.getByRole('button', { name: 'Account: Sunita Wankhade' }).click();
  return page.getByRole('region', { name: 'Account: Sunita Wankhade' });
}

test('an advance is taken, then pays a bill from the balance (EC-39)', async ({ page }) => {
  await fakeKeycloak(page, DESK);
  await fakeBilling(page, { user: 'bina', canDiscount: true });
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const acc = await openAccount(page);
  await expect(acc.getByRole('status').first()).toHaveText('Balance ₹0.00 · due on open bills ₹0.00');
  const adv = acc.getByRole('group', { name: 'Take an advance' });
  await adv.getByLabel('Amount (₹)').fill('1000');
  await adv.getByRole('button', { name: 'Take advance' }).click();
  await expect(acc.getByText('Received ₹1000.00. Receipt R/2627/000041.')).toBeVisible();
  await expect(acc.getByRole('status').first()).toHaveText('Balance ₹1000.00 · due on open bills ₹0.00');
  await expect(acc.getByRole('row').filter({ hasText: 'R/2627/000041' })).toContainText('advance');
  await expectAccessible(page, 'patient-account');
  await acc.getByRole('button', { name: 'Back to bills' }).click();

  await page.getByLabel('Find the patient (name, number or mobile)').fill('sunita');
  await page.getByRole('button', { name: 'Bill Sunita Wankhade' }).click();
  const add = page.getByRole('form', { name: 'Add to the bill' });
  await add.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(page.getByRole('status').first()).toContainText('Payable ₹300.00');
  await page.getByRole('button', { name: 'Finalise the bill' }).click();
  const pay = page.getByRole('region', { name: 'Bill B/2627/000008' }).getByRole('region', { name: 'Payments' });
  await expect(pay.getByRole('status').first()).toContainText("patient's balance ₹1000.00");
  await pay.getByRole('button', { name: 'Use balance (₹1000.00)' }).click();
  await expect(pay.getByText('Balance used. Still due ₹0.00.')).toBeVisible();
  await expect(pay.getByRole('status').first()).toHaveText("Payable ₹300.00 · paid ₹300.00 · due ₹0.00 · patient's balance ₹700.00");
});

test('a discount after posting waits for someone else; the owner approves it (EC-40)', async ({ page }) => {
  await fakeKeycloak(page, DESK);
  await fakeBilling(page, { user: 'bina', canDiscount: true });
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open: B/2627/000007 Ramesh Patil' }).click();
  const pay = page.getByRole('region', { name: 'Bill B/2627/000007' }).getByRole('region', { name: 'Payments' });
  const ask = pay.getByRole('group', { name: 'Discount after the bill is final (a credit note someone else approves)' });
  await ask.getByLabel('Amount (₹)').fill('20');
  await ask.getByRole('button', { name: 'Ask for the credit note' }).click();
  await expect(ask.getByRole('alert')).toHaveText('Write a reason.');
  await ask.getByLabel('Reason').fill('Staff family');
  await ask.getByRole('button', { name: 'Ask for the credit note' }).click();
  await expect(pay.getByText('Asked. It waits for someone else to approve.')).toBeVisible();
  const notes = pay.getByRole('list', { name: 'Credit notes on this bill' });
  await expect(notes).toContainText('Discount credit note —: ₹20.00 · Waiting for approval · Staff family');
  await expect(notes.getByRole('button', { name: /Approve/ })).toHaveCount(0);   // not the person who asked
});

test('the owner approves a waiting credit note from the approvals list', async ({ page }) => {
  await fakeKeycloak(page, OWNER);
  await fakeBilling(page, { user: 'omkar', canDiscount: true, seedCredit: true, seedPaid: true });
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const ap = page.getByRole('region', { name: 'Waiting for approval' });
  await expect(ap).toContainText('Bill B/2627/000007: credit ₹20.00 · Staff family · asked by Bina');
  await expectAccessible(page, 'approvals');
  await ap.getByRole('button', { name: 'Approve ₹20.00 credit' }).click();
  await expect(page.getByText('Approved.')).toBeVisible();
  await page.getByRole('button', { name: 'Open: B/2627/000007 Ramesh Patil' }).click();
  const pay = page.getByRole('region', { name: 'Bill B/2627/000007' }).getByRole('region', { name: 'Payments' });
  await expect(pay.getByRole('status').first()).toHaveText("Payable ₹200.00 · paid ₹180.00 · due ₹0.00 · credit notes ₹20.00 · net ₹180.00 · patient's balance ₹20.00");
  await expect(pay.getByRole('list', { name: 'Credit notes on this bill' })).toContainText('Discount credit note BCN/2627/000001: ₹20.00 · Approved');
});

test('refunds: cash with a voucher, a bank transfer asked for and one approved and sent; the cash limit (EC-42)', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  const reg = await fakeBilling(page, { user: 'ajay', seedAdvance: '1000.00', seedRequest: true });
  await page.goto('/billing');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('region', { name: 'Billing settings' }).getByLabel('Cash refund limit (₹)')).toHaveValue('5000.00');
  await expect(page.getByRole('heading', { name: "Find a patient's account" })).toBeVisible();
  const acc = await openAccount(page);
  await expect(acc.getByRole('status').first()).toHaveText('Balance ₹900.00 · due on open bills ₹0.00');   // ₹100 held for the request
  const cash = acc.getByRole('group', { name: 'Give back in cash (up to ₹5000.00; a voucher to sign)' });
  await cash.getByLabel('Amount (₹)').fill('300');
  await cash.getByLabel('Reason').fill('Not admitted');
  await cash.getByRole('button', { name: 'Give back ₹300' }).click();
  await expect(acc.getByText('Gave back ₹300. Refund RF/2627/000003.')).toBeVisible();
  const popup = page.waitForEvent('popup');
  await acc.getByRole('button', { name: 'Print voucher RF/2627/000003' }).click();
  await (await popup).waitForLoadState();
  expect(reg.requests.some((r) => r.url().endsWith('/api/refunds/rf-1/voucher'))).toBe(true);

  const bank = acc.getByRole('group', { name: 'Give back by bank transfer (someone else approves)' });
  await bank.getByLabel('Amount (₹)').fill('500');
  await bank.getByLabel('Account holder').fill('Sunita Wankhade');
  await bank.getByLabel('Account number').fill('12345');
  await bank.getByLabel('IFSC').fill('sbin0001234');
  await bank.getByLabel('Reason').fill('Rest of the advance');
  await bank.getByRole('button', { name: 'Ask for the transfer' }).click();
  await expect(bank.getByRole('alert')).toHaveText('Enter the account holder, a 9 to 18 digit account number and an IFSC like SBIN0001234.');
  await bank.getByLabel('Account number').fill('123456789012');
  await bank.getByRole('button', { name: 'Ask for the transfer' }).click();
  await expect(acc.getByText('Asked. Someone else must approve it before the money is sent.')).toBeVisible();
  expect(reg.requests.find((r) => r.url().endsWith('/refund-requests') && r.method() === 'POST')!.postDataJSON())
    .toEqual({ amount: '500', reason: 'Rest of the advance', accountName: 'Sunita Wankhade', accountNumber: '123456789012', ifsc: 'SBIN0001234' });
  await expect(acc.getByRole('status').first()).toHaveText('Balance ₹100.00 · due on open bills ₹0.00');

  // the owner's request: the admin approves it and marks it sent
  const transfers = acc.getByRole('list', { name: 'Bank-transfer refunds' });
  await expect(transfers.getByRole('button', { name: /Approve/ })).toHaveCount(1);
  await transfers.getByRole('button', { name: 'Approve ₹100.00' }).click();
  await expect(acc.getByText('Approved.')).toBeVisible();
  await transfers.getByLabel('Bank reference (UTR)').fill('UTR998877');
  await transfers.getByRole('button', { name: 'Mark sent' }).click();
  await expect(acc.getByText('Recorded as sent, with a refund number.')).toBeVisible();
  await expect(acc.getByRole('row').filter({ hasText: 'UTR998877' })).toContainText('Refund by bank transfer');
  await expectAccessible(page, 'refunds');

  await acc.getByRole('button', { name: 'Back to bills' }).click();
  const settings = page.getByRole('region', { name: 'Billing settings' });
  await settings.getByLabel('Cash refund limit (₹)').fill('2000');
  await settings.getByRole('button', { name: 'Save' }).click();
  await expect(settings.getByRole('status')).toHaveText('Saved.');
});
