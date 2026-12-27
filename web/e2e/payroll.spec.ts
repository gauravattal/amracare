// DEV-079 payroll in the browser (handbook 9bd): a joiner mid-month paid for her days (EC-53), deductions per
// payslip, the owner approving (payslips go on WhatsApp), and a person's details and salary.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'PAYROLL_VIEW', 'PAYROLL_APPROVE', 'ROSTER_VIEW'] };
const slip = { id: 'ps1', staffId: 's1', name: 'Neha Gawande', month: '2028-03', daysInMonth: 31, divisor: 31, payableDays: 22, workedMinutes: 0, basic: '8516.13',
  hra: '3406.45', other: '851.61', gross: '12774.19', pf: '1022.00', esi: '96.00', pt: '0.00', tds: '0.00', net: '11656.19', status: 'DRAFT' };

async function fake(page: import('@playwright/test').Page) {
  const sent: { path: string; body: Json | null }[] = [];
  let status = 'DRAFT';
  const run = () => ({ id: 'r1', month: '2028-03', status, proration: 'CALENDAR', gross: '12774.19', net: '11656.19', createdName: 'Ajay Admin', createdAt: '2028-04-01T04:30:00Z',
    decidedName: status === 'APPROVED' ? 'Omkar Deshmukh' : undefined, skipped: ['Ravi Kadu'], payslips: [{ ...slip, status }] });
  await page.route('**/api/payroll/runs', (r) => {
    if (r.request().method() === 'POST') sent.push({ path: 'prepare', body: r.request().postDataJSON() as Json });
    return r.fulfill({ json: r.request().method() === 'POST' ? run() : [run()] });
  });
  await page.route('**/api/payroll/runs/r1/approve', (r) => { sent.push({ path: 'approve', body: null }); status = 'APPROVED'; return r.fulfill({ json: run() }); });
  await page.route('**/api/payroll/staff', (r) => r.fulfill({ json: [{ staffId: 's1', name: 'Neha Gawande', sex: 'FEMALE', joinedOn: '2028-03-10', version: 1, basic: '12000.00',
    hra: '4800.00', other: '1200.00', salaryFrom: '2028-03-01' }, { staffId: 's2', name: 'Ravi Kadu', version: 0 }] }));
  await page.route('**/api/payroll/staff/s2', (r) => { sent.push({ path: 'staff', body: r.request().postDataJSON() as Json }); return r.fulfill({ json: [] }); });
  await page.route('**/api/payroll/staff/s2/salaries', (r) => { sent.push({ path: 'salary', body: r.request().postDataJSON() as Json }); return r.fulfill({ json: [] }); });
  await page.route('**/api/payroll/settings', (r) => r.fulfill({ json: { proration: 'CALENDAR', pf: true, esi: true, pt: true, tds: true, version: 1 } }));
  return sent;
}

test('the owner checks a joiner prorated by days and approves; payslips go on WhatsApp (EC-53)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-04-01T04:30:00Z'));
  await fakeKeycloak(page, OWNER);
  const sent = await fake(page);
  await page.goto('/payroll');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const runs = page.getByRole('region', { name: 'Monthly payroll' });
  await expect(runs.getByLabel('Month')).toHaveValue('2028-03');
  const march = page.getByRole('region', { name: 'Payroll for March 2028' });
  await expect(march).toContainText('March 2028 · Draft · gross ₹12774.19, net ₹11656.19 · Part months by days in the month');
  await expect(march).toContainText('Left out (no payroll details or salary): Ravi Kadu');
  await expect(march.getByRole('table', { name: 'Payslips for March 2028' }).getByRole('row').nth(1))
    .toHaveText('Neha Gawande22/31₹12774.19₹1022.00₹96.00₹0.00₹0.00₹11656.19');
  await expectAccessible(page, 'payroll');
  await march.getByRole('button', { name: 'Approve March 2028 and send payslips' }).click();
  await expect(page.getByRole('status')).toHaveText('March 2028 approved. Payslips are going out on WhatsApp.');
  expect(sent.at(-1)!.path).toBe('approve');
  await expect(march).toContainText('Approved');
  await expect(march.getByRole('button', { name: /^Approve/ })).toHaveCount(0);
});

test('payroll details and a salary for a person left out', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-04-01T04:30:00Z'));
  await fakeKeycloak(page, OWNER);
  const sent = await fake(page);
  await page.goto('/payroll');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const people = page.getByRole('list', { name: 'Staff and salaries' });
  await expect(people).toContainText('Neha Gawande · joined 2028-03-10 · basic ₹12000.00, HRA ₹4800.00, other ₹1200.00');
  await people.getByRole('button', { name: 'Edit Ravi Kadu' }).click();
  const details = page.getByRole('form', { name: 'Payroll details of Ravi Kadu' });
  await details.getByLabel('Sex (for professional tax)').selectOption({ label: 'Man' });
  await details.getByLabel('Joined on').fill('2028-03-20');
  await details.getByLabel('PAN').fill('abcde1234f');
  await details.getByRole('button', { name: 'Save the details' }).click();
  expect(sent.at(-1)).toEqual({ path: 'staff', body: { sex: 'MALE', joinedOn: '2028-03-20', pan: 'ABCDE1234F', version: 0 } });
  const salary = page.getByRole('form', { name: 'New salary of Ravi Kadu' });
  await salary.getByLabel('From the month').fill('2028-03');
  await salary.getByLabel('Basic (₹ a month)').fill('15,000');
  await salary.getByLabel('HRA (₹ a month)').fill('6000');
  await salary.getByRole('button', { name: 'Save the salary' }).click();
  await expect(page.getByRole('status')).toHaveText('The salary is saved.');
  expect(sent.at(-1)).toEqual({ path: 'salary', body: { from: '2028-03', basic: '15000', hra: '6000', other: '0' } });
  await expectAccessible(page, 'payroll people');
});
