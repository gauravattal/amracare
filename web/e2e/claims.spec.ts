// DEV-073 the claim tracker in the browser (handbook 9ax): a final bill becomes a claim, the clerk marks it sent,
// records the payer's query with its deadline (EC-47) and the answer, records a part settlement with TDS and a
// deduction line (EC-48), moves part of the rest to the patient and asks to write off the remainder; the owner
// approves it. A rejection keeps its reason and the report counts reasons per payer (EC-49).
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const BILLING = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'CLAIM_MANAGE'] };
const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'CLAIM_MANAGE', 'CLAIM_WRITE_OFF'] };
let seq = 0;
const ev = (kind: string, over: Json = {}): Json => ({ id: `e${++seq}`, kind, seq, deductions: [], occurredOn: '2027-10-03', recordedAt: '2027-10-03T05:00:00Z',
  recordedBy: 'Bina Bhagat', closed: false, ...over });
const base = (over: Json = {}): Json => ({ id: 'c1', admissionId: 'a1', admissionNumber: 'IP-27-0041', billId: 'b1', billNumber: 'FB-27-0019', patientId: 'p1',
  patientName: 'Mohan Ingle', payerId: 'py1', payerName: 'Star Health', claimed: '4000.00', settled: '0.00', tds: '0.00', deducted: '0.00',
  movedToPatient: '0.00', writtenOff: '0.00', outstanding: '4000.00', status: 'TO_SUBMIT', createdAt: '2027-10-03T05:00:00Z', createdBy: 'Bina Bhagat',
  events: [], documents: [], ...over });

async function fakeClaims(page: import('@playwright/test').Page, start: Json | null) {
  let c: Json | null = start;
  const sent: { path: string; body: Json }[] = [];
  await page.route('**/api/claims/to-file', (r) => r.fulfill({ json: c ? [] : [{ billId: 'b1', admissionId: 'a1', billNumber: 'FB-27-0019', patientName: 'Mohan Ingle',
    payerName: 'Star Health', payerShare: '4000.00', finalisedAt: '2027-10-03T05:00:00Z' }] }));
  await page.route('**/api/claims/queries-due', (r) => {
    const q = c && (c.events as Json[]).find((e) => e.kind === 'QUERY' && !e.closed);
    return r.fulfill({ json: q ? [{ claimId: 'c1', queryId: q.id, claimNumber: 'CL-778', payerName: 'Star Health', patientName: 'Mohan Ingle',
      question: q.text, dueOn: q.dueOn, daysLeft: 2 }] : [] });
  });
  await page.route('**/api/claims/settings', (r) => r.fulfill({ json: { remindDays: 2, reminderLang: 'en', version: 0 } }));
  await page.route(/\/api\/claims\/rejections\?.*/, (r) => r.fulfill({ json: [{ payerName: 'MJPJAY', reason: 'WAITING_PERIOD', count: 3, amount: '41000.00' },
    { payerName: 'Star Health', reason: 'DOCUMENTS_INCOMPLETE', count: 1, amount: '4000.00' }] }));
  await page.route(/\/api\/claims(\?.*)?$/, (r) => {
    if (r.request().method() === 'POST') { c = base(); sent.push({ path: '/api/claims', body: r.request().postDataJSON() as Json }); return r.fulfill({ json: c }); }
    return r.fulfill({ json: c ? [{ id: 'c1', billNumber: 'FB-27-0019', patientName: 'Mohan Ingle', payerName: 'Star Health', claimNumber: c.claimNumber,
      claimed: c.claimed, settled: c.settled, outstanding: c.outstanding, status: c.status, createdAt: c.createdAt }] : [] });
  });
  await page.route(/\/api\/claims\/c1(\/.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() === 'GET') return r.fulfill({ json: c });
    const body = r.request().postDataJSON() as Json; sent.push({ path, body });
    const events = c!.events as Json[];
    if (path.endsWith('/submit')) c = { ...c, status: 'SUBMITTED', claimNumber: body.claimNumber, events: [...events, ev('SUBMITTED', { claimNumber: body.claimNumber })] };
    else if (path.endsWith('/queries')) c = { ...c, status: 'QUERY', events: [...events, ev('QUERY', { text: body.question, dueOn: body.dueOn })] };
    else if (path.endsWith('/answer')) c = { ...c, status: 'SUBMITTED', events: [...events.map((e) => e.kind === 'QUERY' ? { ...e, closed: true } : e), ev('QUERY_ANSWERED', { text: body.answer })] };
    else if (path.endsWith('/settlements')) c = { ...c, status: 'PARTLY_SETTLED', settled: '3500.00', tds: '100.00', deducted: '400.00', outstanding: '400.00',
      events: [...events, ev('SETTLED', { amount: '3500.00', reference: body.utr, deductions: body.deductions })] };
    else if (path.endsWith('/to-patient')) c = { ...c, movedToPatient: '200.00', outstanding: '200.00', events: [...events, ev('TO_PATIENT', { amount: '200.00', text: body.note })] };
    else if (path.endsWith('/write-off')) c = { ...c, writeOffWaiting: true, events: [...events, ev('WRITE_OFF_ASKED', { amount: '200.00', text: body.note })] };
    else if (path.includes('/decide')) c = { ...c, writeOffWaiting: false, status: 'CLOSED', writtenOff: '200.00', outstanding: '0.00',
      events: [...events.map((e) => e.kind === 'WRITE_OFF_ASKED' ? { ...e, closed: true } : e), ev('WRITE_OFF_APPROVED', { recordedBy: 'Omkar Deshmukh' })] };
    return r.fulfill({ json: c });
  });
  return { sent, claim: () => c };
}

test('a claim goes from the final bill through a query and a part settlement to a write-off asked for', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-10-04T06:00:00Z'));
  await fakeKeycloak(page, BILLING);
  const fake = await fakeClaims(page, null);
  await page.goto('/claims');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Insurance claims', level: 1 }).first()).toBeVisible();
  await expect(page.getByRole('list', { name: 'Final bills to claim' })).toContainText('FB-27-0019 · Mohan Ingle · Star Health · ₹4000.00');
  await expectAccessible(page, 'claims list');
  await page.getByRole('button', { name: 'Make the claim for Mohan Ingle' }).click();
  await expect(page.getByRole('status')).toHaveText('The claim is made. Mark it sent when it goes to the payer.');
  expect(fake.sent[0].body).toEqual({ billId: 'b1' });

  // sent, with the payer's claim number
  let form = page.getByRole('form', { name: 'Mark sent' });
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('alert')).toHaveText("Write the payer's claim number.");
  await form.getByLabel('Claim number').fill('CL-778');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('The claim is marked sent.');
  expect(fake.sent[1].body).toEqual({ claimNumber: 'CL-778', submittedOn: '2027-10-04' });

  // EC-47: the payer's query with a deadline
  form = page.getByRole('form', { name: 'Record a query' });
  await form.getByLabel("The payer's question").fill('Send the indoor case papers');
  await form.getByLabel('Answer by').fill('2027-10-06');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('The query is recorded.');
  await expect(page.getByRole('heading', { level: 2 })).toContainText('Query open');
  expect(fake.sent[2].body).toEqual({ question: 'Send the indoor case papers', receivedOn: '2027-10-04', dueOn: '2027-10-06' });
  await page.getByRole('button', { name: 'Back to all claims' }).click();
  await expect(page.getByRole('list', { name: 'Queries to answer' })).toContainText('Due in 2 days · 2027-10-06 · Star Health · CL-778 · Mohan Ingle — Send the indoor case papers');
  await page.getByRole('list', { name: 'Queries to answer' }).getByRole('button', { name: 'Open the claim of Mohan Ingle' }).click();
  form = page.getByRole('form', { name: 'Answer the query' });
  await form.getByLabel('Answer sent').fill('Case papers sent by courier');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('The answer is recorded.');
  expect(fake.sent[3].path).toMatch(/\/api\/claims\/c1\/queries\/e\d+\/answer$/);

  // EC-48: part settlement with TDS and a deduction line
  await page.getByRole('button', { name: 'Record money received' }).click();
  form = page.getByRole('form', { name: 'Record money received' });
  await form.getByLabel('Paid (₹)').fill('3,500');
  await form.getByRole('button', { name: 'Add a deduction line' }).click();
  await form.getByLabel('Line 1 amount (₹)').fill('100');
  await form.getByRole('button', { name: 'Add a deduction line' }).click();
  await form.getByLabel('Line 2 reason').selectOption({ label: 'Non-payable items' });
  await form.getByLabel('Line 2 amount (₹)').fill('400');
  await form.getByLabel('Line 2 note').fill('Gloves, diet');
  await form.getByLabel('Bank reference (UTR)').fill('UTR991');
  await expectAccessible(page, 'settlement form');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('The settlement is recorded.');
  expect(fake.sent[4].body).toEqual({ paid: '3500', paidOn: '2027-10-04', utr: 'UTR991',
    deductions: [{ reason: 'TDS', amount: '100' }, { reason: 'NON_PAYABLE_ITEMS', amount: '400', note: 'Gloves, diet' }] });
  const figures = page.getByRole('definition');
  await expect(figures).toHaveText(['₹4000.00', '₹3500.00', '₹100.00', '₹400.00', '₹0.00', '₹0.00', '₹400.00']);
  await expect(page.getByRole('list', { name: 'What has happened' })).toContainText('Money received · 2027-10-03 · ₹3500.00 · UTR991 (TDS ₹100; Non-payable items ₹400 Gloves, diet)');

  // the rest: part to the patient, part written off
  await page.getByRole('button', { name: 'Move to the patient' }).click();
  form = page.getByRole('form', { name: 'Move to the patient' });
  await form.getByLabel('Amount (₹)').fill('200');
  await form.getByLabel('Why').fill('Non-payable items, patient told');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText("Moved to the patient's account.");
  await page.getByRole('button', { name: 'Ask to write off' }).click();
  form = page.getByRole('form', { name: 'Ask to write off' });
  await form.getByLabel('Amount (₹)').fill('200');
  await form.getByLabel('Why').fill('Goodwill');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('The write-off waits for approval.');
  await expect(page.getByRole('note')).toHaveText("A write-off waits for the owner's decision.");
  await expect(page.getByRole('button', { name: 'Decide the write-off' })).toHaveCount(0);
  expect(fake.sent.at(-1)!.body).toEqual({ amount: '200', note: 'Goodwill' });
});

test('the owner approves a write-off another person asked for', async ({ page }) => {
  await fakeKeycloak(page, OWNER);
  const fake = await fakeClaims(page, base({ status: 'PARTLY_SETTLED', claimNumber: 'CL-778', settled: '3500.00', tds: '100.00', deducted: '400.00',
    movedToPatient: '200.00', outstanding: '200.00', writeOffWaiting: true,
    events: [ev('SUBMITTED', { claimNumber: 'CL-778' }), ev('SETTLED', { amount: '3500.00' }), ev('WRITE_OFF_ASKED', { amount: '200.00', text: 'Goodwill' })] }));
  await page.goto('/claims');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open the claim of Mohan Ingle' }).click();
  await expect(page.getByRole('note')).toHaveText('A write-off waits for your decision.');
  const form = page.getByRole('form', { name: 'Decide the write-off' });
  await form.getByRole('button', { name: 'Refuse the write-off' }).click();
  await expect(page.getByRole('alert')).toHaveText('Write a short note.');
  await form.getByRole('button', { name: 'Approve the write-off' }).click();
  await expect(page.getByRole('status')).toHaveText('The write-off is approved.');
  await expect(page.getByRole('heading', { level: 2 })).toContainText('Closed');
  await expect(page.getByRole('group', { name: 'Record what the payer did' })).toHaveCount(0);
  expect(fake.sent.at(-1)!.path).toMatch(/\/write-off\/e\d+\/decide$/);
  expect(fake.sent.at(-1)!.body).toEqual({ approve: true });
});

test('the rejection report counts reasons per payer (EC-49)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-10-20T06:00:00Z'));
  await fakeKeycloak(page, BILLING);
  await fakeClaims(page, base({ status: 'REJECTED', claimNumber: 'CL-9', events: [ev('SUBMITTED', { claimNumber: 'CL-9' }),
    ev('REJECTED', { reason: 'DOCUMENTS_INCOMPLETE', text: 'ICU notes missing' })] }));
  await page.goto('/claims');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const report = page.getByRole('region', { name: 'Rejections by payer and reason' });
  await expect(report.getByLabel('From')).toHaveValue('2027-10-01');
  await report.getByRole('button', { name: 'Show the report' }).click();
  await expect(report.getByRole('row')).toHaveText(['PayerReasonClaimsClaimed', 'MJPJAYWaiting period3₹41000.00', 'Star HealthPapers incomplete1₹4000.00']);
  await expectAccessible(page, 'rejection report');
  await page.getByRole('button', { name: 'Open the claim of Mohan Ingle' }).click();
  await expect(page.getByRole('list', { name: 'What has happened' })).toContainText('Rejected · 2027-10-03 · Papers incomplete — ICU notes missing');
  await expect(page.getByRole('group', { name: 'Record what the payer did' }).getByRole('button')).toHaveText(['Record an appeal', 'Move to the patient', 'Ask to write off']);
});

test('receivables by payer and age, as of a date, with a CSV download (DEV-074)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-12-20T06:00:00Z'));
  await fakeKeycloak(page, BILLING);
  await fakeClaims(page, base({ status: 'PARTLY_SETTLED', claimNumber: 'CH-1', events: [ev('SUBMITTED', { claimNumber: 'CH-1' })] }));
  const asked: string[] = [];
  const row = (over: Json) => ({ claims: 0, notSent: '0.00', d0to30: '0.00', d31to60: '0.00', d61to90: '0.00', d91to180: '0.00', over180: '0.00', total: '0.00', ...over });
  await page.route(/\/api\/claims\/receivables\?.*/, (r) => {
    asked.push(new URL(r.request().url()).searchParams.get('asOf') ?? '');
    return r.fulfill({ json: { asOf: asked.at(-1), payers: [row({ payerId: 'py1', payerName: 'Star Health', claims: 2, notSent: '4500.00', d61to90: '3000.00', total: '7500.00' }),
      row({ payerId: 'py2', payerName: 'MJPJAY', claims: 1, over180: '12000.00', total: '12000.00' })],
    total: row({ payerName: 'Total', claims: 3, notSent: '4500.00', d61to90: '3000.00', over180: '12000.00', total: '19500.00' }),
    claims: [{ claimId: 'c1', payerName: 'Star Health', patientName: 'Mohan Ingle', billNumber: 'FB-27-0019', claimNumber: 'CH-1', sentOn: '2027-10-03', ageDays: 78,
      bucket: 'D61_90', status: 'PARTLY_SETTLED', outstanding: '3000.00' }] } });
  });
  await page.goto('/claims');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'Claim receivables' });
  await expect(section.getByLabel('As of')).toHaveValue('2027-12-20');
  await section.getByLabel('As of').fill('2027-12-19');
  await section.getByRole('button', { name: 'Show the report' }).click();
  expect(asked).toEqual(['2027-12-19']);
  const table = section.getByRole('table', { name: 'Owed by payer on 2027-12-19' });
  await expect(table.getByRole('row')).toHaveText([
    'PayerClaimsNot sent0–30 days31–60 days61–90 days91–180 daysOver 180 daysTotal',
    'Star Health2₹4500.00₹0.00₹0.00₹3000.00₹0.00₹0.00₹7500.00',
    'MJPJAY1₹0.00₹0.00₹0.00₹0.00₹0.00₹12000.00₹12000.00',
    'Total3₹4500.00₹0.00₹0.00₹3000.00₹0.00₹12000.00₹19500.00']);
  await expect(section.getByRole('table', { name: 'Claims with money to come' }).getByRole('row').nth(1)).toHaveText(
    'Star HealthMohan IngleCH-12027-10-0361–90 days (78 days)₹3000.00Open the claim of Mohan Ingle');
  await expectAccessible(page, 'receivables');
  const [download] = await Promise.all([page.waitForEvent('download'), section.getByRole('button', { name: 'Download CSV' }).click()]);
  expect(download.suggestedFilename()).toBe('claim-receivables-2027-12-19.csv');
  const csv = await (await download.createReadStream()).toArray().then((b) => Buffer.concat(b).toString('utf8'));
  expect(csv).toContain('"Total","3","4500.00","0.00","0.00","3000.00","0.00","12000.00","19500.00"');
  await section.getByRole('button', { name: 'Open the claim of Mohan Ingle' }).click();
  await expect(page.getByRole('heading', { level: 2 })).toContainText('Mohan Ingle');
});
