// DEV-082 Tally export in the browser (handbook 9bf): check a period, export it, download the masters and vouchers
// files; a period already exported needs "Export again anyway"; ledger names are saved.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const BILLING = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'TALLY_EXPORT'] };
const counts = [
  { type: 'Sales', vouchers: 412, amount: '518340.00' }, { type: 'Credit Note', vouchers: 6, amount: '2210.00' },
  { type: 'Receipt', vouchers: 398, amount: '497120.00' }, { type: 'Payment', vouchers: 2, amount: '800.00' }, { type: 'Purchase', vouchers: 14, amount: '182400.50' },
];
const done = { id: 'x1', from: '2029-01-01', to: '2029-01-31', vouchers: 832, ledgers: 27, sales: '518340.00', receipts: '497120.00', purchases: '182400.50',
  createdName: 'Bina More', createdAt: '2029-02-01T05:00:00Z' };
const ledgers = { patients: 'Patients', cash: 'Cash', card: 'Card collections', upi: 'UPI collections', bank: 'Bank', tdsReceivable: 'TDS receivable', roundOff: 'Round off',
  consultation: 'Consultation fees', procedure: 'Procedure charges', lab: 'Laboratory charges', room: 'Room charges', other: 'Other hospital charges',
  pharmacy: 'Pharmacy sales', inpatient: 'In-patient charges', discounts: 'Bill discounts and cancellations', pharmacyReturns: 'Pharmacy returns',
  purchases: 'Purchases', outputCgst: 'Output CGST', outputSgst: 'Output SGST', inputCgst: 'Input CGST', inputSgst: 'Input SGST', inputIgst: 'Input IGST' };

async function fake(page: import('@playwright/test').Page) {
  const sent: { path: string; body: Json | null }[] = [];
  let exports: Json[] = [];
  await page.route(/\/api\/tally\/preview/, (r) => r.fulfill({ json: { from: '2029-01-01', to: '2029-01-31', counts, ledgers: 27, problems: [], earlier: exports } }));
  await page.route('**/api/tally/exports', (r) => {
    if (r.request().method() === 'POST') {
      const body = r.request().postDataJSON() as Json;
      sent.push({ path: 'export', body });
      if (exports.length > 0 && !body.again) return r.fulfill({ status: 422, json: { status: 422, code: 'tally-overlap', detail: 'overlap' } });
      exports = [done];
      return r.fulfill({ json: done });
    }
    return r.fulfill({ json: exports });
  });
  await page.route('**/api/tally/exports/x1/*', (r) => { sent.push({ path: new URL(r.request().url()).pathname, body: null });
    return r.fulfill({ contentType: 'application/xml', body: '<ENVELOPE/>' }); });
  await page.route('**/api/tally/settings', (r) => {
    if (r.request().method() === 'PUT') { const b = r.request().postDataJSON() as Json; sent.push({ path: 'settings', body: b }); return r.fulfill({ json: { ...b, version: 2 } }); }
    return r.fulfill({ json: { ledgers, version: 0 } });
  });
  return sent;
}

test('billing checks last month, exports it and downloads both files; the same month again needs a tick', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2029-02-01T05:00:00Z'));
  await fakeKeycloak(page, BILLING, 'Bina More');
  const sent = await fake(page);
  await page.goto('/tally');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const period = page.getByRole('form', { name: 'Period to export' });
  await expect(period.getByLabel('From')).toHaveValue('2029-01-01');   // last month by default
  await expect(period.getByLabel('To')).toHaveValue('2029-01-31');
  await period.getByRole('button', { name: 'Check the period' }).click();
  const table = page.getByRole('table', { name: 'Vouchers in the period' });
  await expect(table.getByRole('row').nth(1)).toHaveText('Sales (bills)412₹518340.00');
  await expect(table.getByRole('row').nth(5)).toHaveText('Purchases14₹182400.50');
  await expect(page.getByText('27 ledgers in the masters file.')).toBeVisible();
  await expectAccessible(page, 'tally preview');
  await page.getByRole('button', { name: 'Export for Tally' }).click();
  await expect(page.getByRole('status')).toHaveText('Exported: 832 vouchers. Download the masters file, then the vouchers file.');
  expect(sent.find((s) => s.path === 'export')!.body).toEqual({ from: '2029-01-01', to: '2029-01-31', again: false });
  const list = page.getByRole('list', { name: 'Exports' });
  await expect(list).toContainText('2029-01-01 to 2029-01-31 · 832 vouchers · sales ₹518340.00 · receipts ₹497120.00 · purchases ₹182400.50');
  const download = page.waitForEvent('download');
  await list.getByRole('button', { name: 'Masters file, 2029-01-01 to 2029-01-31' }).click();
  expect((await download).suggestedFilename()).toBe('amracare-tally-masters-2029-01-01-to-2029-01-31.xml');
  const second = page.waitForEvent('download');
  await list.getByRole('button', { name: 'Vouchers file, 2029-01-01 to 2029-01-31' }).click();
  expect((await second).suggestedFilename()).toBe('amracare-tally-vouchers-2029-01-01-to-2029-01-31.xml');
  expect(sent.map((s) => s.path)).toContain('/api/tally/exports/x1/vouchers');

  // the same month again
  await period.getByRole('button', { name: 'Check the period' }).click();
  await expect(page.getByText('Part of this period was exported before.')).toBeVisible();
  const exportBtn = page.getByRole('button', { name: 'Export for Tally' });
  await expect(exportBtn).toBeDisabled();
  await page.getByLabel('Export again anyway').check();
  await expect(exportBtn).toBeEnabled();
});

test('ledger names as in the hospital\'s Tally company', async ({ page }) => {
  await fakeKeycloak(page, BILLING, 'Bina More');
  const sent = await fake(page);
  await page.goto('/tally');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByText('Ledger names in Tally').click();
  const form = page.getByRole('form', { name: 'Ledger names in Tally' });
  await form.getByLabel('Tally company (empty: the one open in Tally)').fill('Shree Sai Hospital 2029');
  await form.getByLabel('Cash', { exact: true }).fill('Cash at OPD counter');
  await expectAccessible(page, 'tally ledger names');
  await form.getByRole('button', { name: 'Save ledger names' }).click();
  await expect(form.getByRole('status')).toHaveText('Ledger names saved.');
  const body = sent.find((s) => s.path === 'settings')!.body as { company: string; ledgers: Record<string, string> };
  expect(body.company).toBe('Shree Sai Hospital 2029');
  expect(body.ledgers.cash).toBe('Cash at OPD counter');
  expect(body.ledgers.inputIgst).toBe('Input IGST');
});
