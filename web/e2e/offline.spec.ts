// DEV-043: the offline counter. Online it keeps charges and today's sessions; with the network cut it registers a
// patient, gives a token, makes a bill with the device's own number and takes cash (printed at once), corrects
// details; back online it sends everything in order, once each. Rejected work is shown; a supervisor settles
// patient differences (EC-57).
import { expect, test, type Page, type Request } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const DESK = { ...RECEPTION, permissions: [...RECEPTION.permissions, 'BILL_CREATE'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'PATIENT_MERGE', 'SETTINGS_MANAGE'] };
const CRED = '01a29381-4d61-7673-8e65-b8cc22909f74.' + 'S'.repeat(43);
const charges = [
  { id: 'c-1', code: 'OPD-CONSULT', name: 'OPD consultation', kind: 'CONSULTATION', price: '300.00', taxCategory: 'EXEMPT', active: true, version: 1 },
  { id: 'c-2', code: 'OTH-COPY', name: 'Copy of medical records (per page)', kind: 'OTHER', price: '10.00', sacCode: '998431', taxCategory: 'GST_18', active: true, version: 1 },
];
const sessions = [{ key: 'R:r1:2026-12-21', doctorId: 'd1', doctorName: 'Dr. Meera Deshmukh', date: '2026-12-21', start: '09:00', end: '13:00', facilityId: 'f',
  facilityName: 'Main hospital', changed: false, extra: false }];

async function counter(page: Page, reject = false) {
  await page.addInitScript((c) => localStorage.setItem('amracare.device', c), CRED);
  await fakeKeycloak(page, DESK);
  await page.route('**/api/devices/me', (r) => r.fulfill({ json: { state: 'ACTIVE', deviceId: 'x', name: 'Front desk PC 1', required: false, wipe: false, seriesCode: '07' } }));
  await page.route('**/api/sync/state', (r) => r.fulfill({ json: { deviceId: 'x', seriesCode: '07', lastSeq: 0, financialYear: '2026-27', lastBill: 0, lastReceipt: 0 } }));
  await page.route('**/api/charge-items**', (r) => r.fulfill({ json: charges }));
  await page.route('**/api/sessions**', (r) => r.fulfill({ json: sessions }));
  await page.route('**/api/patients?**', (r) => r.fulfill({ json: [] }));
  const syncs: Request[] = [];
  await page.route('**/api/sync', async (r) => {
    syncs.push(r.request());
    const cmds = r.request().postDataJSON().commands as { commandId: string; seq: number; type: string; bill?: { billNumber: string; receiptNumber?: string } }[];
    await r.fulfill({ json: { lastSeq: cmds.at(-1)?.seq ?? 0, results: cmds.map((c, i) => reject && i === 1
      ? { commandId: c.commandId, seq: c.seq, status: 'REJECTED', errorCode: 'session-ended', error: 'The doctor’s session has ended.' }
      : { commandId: c.commandId, seq: c.seq, status: 'APPLIED', patientNumber: 'AMR1/2627/000777', tokenNumber: c.type === 'QUEUE_CHECKIN' ? 4 : undefined,
          billNumber: c.bill?.billNumber, receiptNumber: c.bill?.receiptNumber }) } });
  });
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Offline counter' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Online. Everything is synced.' })).toBeVisible();
  return syncs;
}

test('a counter works through an outage and sends its work in order when the internet is back (EC-56, EC-59, EC-60)', async ({ page, context }) => {
  const syncs = await counter(page);
  await context.setOffline(true);
  await expect(page.getByText('Offline. Work goes on here and is sent when the connection is back.')).toBeVisible();

  const reg = page.getByRole('group', { name: 'Register a new patient' });
  await reg.getByRole('button', { name: 'Register' }).click();
  await expect(reg.getByRole('alert')).toHaveText('Enter the name and the age in years.');
  await reg.getByLabel('Name').fill('Asha Patil');
  await reg.getByLabel('Age (years)').fill('34');
  await reg.getByLabel('Mobile').fill('9822012345');
  await reg.getByRole('button', { name: 'Register' }).click();
  await expect(page.getByText('Asha Patil registered. The patient number comes when it syncs.')).toBeVisible();
  await expect(page.getByText('Offline: 1 actions waiting to sync')).toBeVisible();

  const chosen = page.getByRole('region', { name: 'Asha Patil · number after sync' });
  const token = chosen.getByRole('group', { name: 'Token' });
  await token.getByLabel('Doctor').selectOption({ label: 'Dr. Meera Deshmukh · 09:00–13:00' });
  await token.getByRole('button', { name: 'Give a token' }).click();
  await expect(page.getByText('Offline: 2 actions waiting to sync')).toBeVisible();

  const bill = chosen.getByRole('group', { name: 'OPD bill and cash' });
  await bill.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await bill.getByRole('button', { name: 'Add' }).click();
  await bill.getByLabel('Charge').selectOption({ label: 'Copy of medical records (per page) · ₹10.00 · GST 18%' });
  await bill.getByLabel('Qty').fill('7');
  await bill.getByRole('button', { name: 'Add' }).click();
  await expect(bill.getByRole('status')).toHaveText('Total ₹370.00 · Round off ₹0.00 · Payable ₹370.00');
  await expect(bill.getByText('Offline, only cash can be taken.', { exact: false })).toBeVisible();
  const popup = page.waitForEvent('popup');
  await bill.getByRole('button', { name: 'Save bill and print' }).click();
  await popup;   // printed at once, from the device
  const saved = page.getByRole('region', { name: /^Bill B07\/\d{4}\/000001 saved$/ });
  await expect(saved).toContainText('₹370.00, ₹370.00 in cash, receipt R07/');
  await expect(saved.getByRole('link', { name: 'Send a copy on WhatsApp' })).toHaveAttribute('href', /^https:\/\/wa\.me\/919822012345\?text=/);
  await expect(saved.getByRole('button', { name: 'Print again' })).toBeVisible();

  const edit = chosen.getByRole('group', { name: 'Correct details' });
  await edit.getByLabel('Locality').fill('Badnera');
  await edit.getByRole('button', { name: 'Save details' }).click();
  await expect(page.getByText('Offline: 4 actions waiting to sync')).toBeVisible();
  await expect(page.getByRole('list', { name: 'Waiting to sync' })).toContainText('1. Register Asha Patil');
  await expectAccessible(page, 'offline counter');
  expect(syncs).toHaveLength(0);
  // what is kept on the device is not readable
  const raw = await page.evaluate(() => new Promise<string>((ok) => {
    const r = indexedDB.open('amracare-offline');
    r.onsuccess = () => { const g = r.result.transaction('commands').objectStore('commands').getAll(); g.onsuccess = () => ok(JSON.stringify(g.result.map((x: { data: ArrayBuffer }) => [...new Uint8Array(x.data)]))); };
  }));
  expect(raw).not.toContain(JSON.stringify([...new TextEncoder().encode('Asha')]).slice(1, -1));

  await context.setOffline(false);
  await expect(page.getByText('Synced: 4 done.')).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText('Online. Everything is synced.')).toBeVisible();
  const sent = syncs[0].postDataJSON().commands as Record<string, unknown>[];
  expect(sent.map((c) => [c.seq, c.type])).toEqual([[1, 'PATIENT_REGISTER'], [2, 'QUEUE_CHECKIN'], [3, 'BILL_CASH'], [4, 'PATIENT_UPDATE']]);
  const b = sent[2].bill as { billNumber: string; receiptNumber: string; cash: string; lines: { taxRate: string; qty: number }[] };
  expect(b.billNumber).toMatch(/^B07\/\d{4}\/000001$/);
  expect(b.receiptNumber).toMatch(/^R07\/\d{4}\/000001$/);
  expect(b.cash).toBe('370.00');
  expect(b.lines.map((l) => [l.qty, l.taxRate])).toEqual([[1, '0'], [7, '18']]);
  expect((sent[3].change as { changes: unknown }).changes).toEqual({ locality: { from: '', to: 'Badnera' } });
  expect(sent[0].label).toBeUndefined();
});

test('work the server does not accept is shown, and the rest goes through', async ({ page, context }) => {
  await counter(page, true);
  await context.setOffline(true);
  const reg = page.getByRole('group', { name: 'Register a new patient' });
  await reg.getByLabel('Name').fill('Ravi Kale');
  await reg.getByLabel('Age (years)').fill('51');
  await reg.getByRole('button', { name: 'Register' }).click();
  const token = page.getByRole('region', { name: 'Ravi Kale · number after sync' }).getByRole('group', { name: 'Token' });
  await token.getByLabel('Doctor').selectOption({ label: 'Dr. Meera Deshmukh · 09:00–13:00' });
  await token.getByRole('button', { name: 'Give a token' }).click();
  await context.setOffline(false);
  await expect(page.getByText('Synced: 1 done, 1 not accepted (see below).')).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole('list', { name: 'Not accepted by the server' })).toContainText('Token for Ravi Kale with Dr. Meera Deshmukh');
});

test('a supervisor settles a patient difference left by a counter (EC-57)', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  let open = [{ id: 'k1', patientId: 'p1', patientName: 'Asha Patil', patientNumber: 'AMR1/2627/000777', kind: 'FIELD', field: 'locality', serverValue: 'Camp',
    deviceValue: 'Sai Nagar', deviceName: 'Desk 2', doneByName: 'Rita', doneAt: '2026-12-21T04:00:00Z', status: 'OPEN' }];
  const chosen: unknown[] = [];
  await page.route('**/api/sync/conflicts**', async (r) => {
    if (r.request().method() === 'POST') { chosen.push(r.request().postDataJSON()); open = []; }
    await r.fulfill({ json: open });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Differences from offline counters' });
  await expect(panel).toContainText('Locality: here "Camp", on the counter "Sai Nagar"');
  await expectAccessible(page, 'conflicts');
  await panel.getByRole('button', { name: 'Use "Sai Nagar"' }).click();
  await expect(panel).toHaveCount(0);
  expect(chosen).toEqual([{ choice: 'USE_DEVICE' }]);
});
