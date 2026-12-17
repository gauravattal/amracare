// DEV-025 Doctor schedules in the browser: the day's sessions (leave, night clinic past midnight, slots), and an admin
// cancelling a session, adding a doctor, leave and a weekly session. Against e2e/fake-schedules.ts.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_MAIN, fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'],
  permissions: ['PATIENT_READ', 'PATIENT_MERGE', 'SCHEDULE_READ', 'SCHEDULE_MANAGE', 'REPORTS_VIEW', 'AUDIT_VIEW', 'STAFF_MANAGE'] };

async function open(page: Page, me: unknown = RECEPTION) {
  await fakeKeycloak(page, me);
  const reg = await fakeSchedules(page);
  await page.goto('/schedules');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'OPD sessions' })).toBeVisible();
  return reg;
}

test("reception sees the day's sessions: leave, night clinic, slots", async ({ page }) => {
  const reg = await open(page);
  const list = page.getByRole('list', { name: 'OPD sessions' });
  await expect(list.locator(':scope > li')).toHaveCount(3);
  const kale = list.locator(':scope > li').filter({ hasText: 'Dr. Sneha Kale' });
  await expect(kale).toContainText('On leave');
  await expect(kale).toContainText('Medical conference');
  const night = list.locator(':scope > li').filter({ hasText: 'Dr. Imran Shaikh' });
  await expect(night).toContainText('21:00–01:00 (next day)');
  await expect(night).toContainText('24 slots of 10 min');
  await expect(page.getByRole('button', { name: /^Cancel this session/ })).toHaveCount(0);   // reading only

  await list.locator(':scope > li').filter({ hasText: 'Dr. Anjali Deshmukh' }).getByRole('button', { name: /^Show slots/ }).click();
  await expect(page.getByRole('list', { name: /^Show slots 10:00–13:00 Dr. Anjali Deshmukh/ }).locator('li')).toHaveCount(18);
  await expectAccessible(page, 'day of sessions');

  await page.getByRole('button', { name: 'Next day', exact: true }).click();
  const last = new URL(reg.requests.filter((r) => new URL(r.url()).pathname === '/api/sessions').at(-1)!.url());
  expect(last.searchParams.get('days')).toBe('1');
  expect(reg.requests.at(-1)!.headers()['x-facility-id']).toBe(BRANCH_MAIN.id);
  await expect(page.getByRole('button', { name: 'Today' })).toBeEnabled();
});

test('an admin cancels a session and manages a doctor', async ({ page }) => {
  const reg = await open(page, ADMIN);
  const anjali = page.getByRole('list', { name: 'OPD sessions' }).locator(':scope > li').filter({ hasText: 'Dr. Anjali Deshmukh' });
  await anjali.getByRole('button', { name: /^Cancel this session/ }).click();
  await anjali.getByRole('button', { name: 'Save' }).click();
  await expect(anjali.getByRole('alert')).toHaveText('Give a reason.');
  await anjali.getByLabel(/^Reason/).fill('Doctor in surgery');
  await anjali.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Saved.')).toBeVisible();
  await expect(anjali).toContainText('Cancelled');
  const cancel = reg.requests.find((r) => r.url().endsWith('/api/sessions/cancel'))!;
  expect(cancel.postDataJSON()).toMatchObject({ ruleId: 'r-1', reason: 'Doctor in surgery' });

  await page.getByRole('button', { name: 'Doctors' }).click();
  await page.getByRole('button', { name: 'Add a doctor' }).click();
  await page.getByLabel(/^Doctor's name/).fill('Dr. Rahul Wankhade');
  await page.getByLabel(/^Specialty/).fill('Paediatrics');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Doctor added.')).toBeVisible();
  await expect(page.getByRole('list', { name: 'Doctors' })).toContainText('Dr. Rahul Wankhade');

  await page.getByRole('button', { name: 'Timetable and leave Dr. Anjali Deshmukh' }).click();
  await expect(page.getByRole('heading', { name: 'Dr. Anjali Deshmukh · General Medicine' })).toBeFocused();
  await expect(page.getByRole('region', { name: 'Weekly timetable' })).toContainText('Monday');
  await expectAccessible(page, 'doctor timetable');

  await page.getByRole('button', { name: 'Add leave' }).click();
  await page.getByLabel(/^Reason/).fill('Family wedding');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Saved. Sessions affected: 2')).toBeVisible();
  await expect(page.getByRole('region', { name: 'Leave and one-day changes' })).toContainText('Family wedding');

  await page.getByRole('button', { name: 'Add a weekly session' }).click();
  await page.getByLabel('Day of the week').selectOption('3');
  await page.getByLabel(/^Starts at/).fill('21:00');
  await page.getByLabel(/^Ends at/).fill('01:00');
  await page.getByLabel(/^Room/).fill('OPD 5');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('region', { name: 'Weekly timetable' })).toContainText('21:00–01:00 (next day)');
  const rule = reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/schedule-rules'))!;
  expect(rule.postDataJSON()).toMatchObject({ doctorId: 'd-1', weekday: 3, start: '21:00:00', end: '01:00:00', room: 'OPD 5', slotMinutes: 10 });
});

test('the schedules screen is accessible in Marathi', async ({ page }) => {
  await open(page, ADMIN);
  await page.getByLabel('Language').selectOption('mr');
  await expect(page.getByRole('heading', { name: 'ओपीडी सत्रे' })).toBeVisible();
  await expect(page.getByText('रजेवर')).toBeVisible();
  await expectAccessible(page, 'schedules (Marathi)');
});
