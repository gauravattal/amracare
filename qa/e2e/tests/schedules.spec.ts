// DEV-025 on the real stack: the demo doctors' timetable shows as sessions (night clinic past midnight, EC-16), the
// seeded leave shows on its days, and an admin's new leave is reflected at once ("leave and session changes reflected
// in slots"). Data: backend devdata DemoHospital.DOCTORS.
import { expect, test, type Page } from '@playwright/test';
import { signIn } from './env';

const ist = (offsetDays: number) => {
  const d = new Date(Date.now() + 5.5 * 3600_000 + offsetDays * 86400_000);
  return d.toISOString().slice(0, 10);
};
const weekday = (date: string) => ((new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7) + 1;   // ISO 1..7
/** The first date from `from` days ahead that falls on one of the weekdays. */
const nextOn = (from: number, days: number[]) => {
  for (let i = from; i < from + 14; i++) if (days.includes(weekday(ist(i)))) return ist(i);
  throw new Error('no such day');
};

async function openSchedules(page: Page, role: string) {
  await signIn(page, role);
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Doctor schedules' }).click();
  await page.getByLabel('Branch', { exact: true }).selectOption({ label: 'Main hospital, Rajapeth' });   // the demo timetable is mostly there
  await expect(page.getByRole('heading', { name: 'OPD sessions' })).toBeVisible();
}
const day = (page: Page, date: string) => page.getByLabel('Date').fill(date);
const row = (page: Page, doctor: string) =>
  page.getByRole('list', { name: 'OPD sessions' }).locator(':scope > li').filter({ hasText: doctor });

test('reception sees the timetable as sessions, the night clinic and the seeded leave', async ({ page }) => {
  await openSchedules(page, 'reception');
  const monday = nextOn(1, [1]);
  await day(page, monday);
  await expect(row(page, 'Dr. Anjali Deshmukh')).toContainText('10:00–13:00');
  await expect(row(page, 'Dr. Anjali Deshmukh')).toContainText('18 slots of 10 min');
  await expect(row(page, 'Dr. Imran Shaikh')).toContainText('21:00–01:00 (next day)');
  // Dr. Sneha Kale (Tue, Thu, Sat) is on leave from 7 to 9 days after the seed day
  const leaveDay = nextOn(7, [2, 4, 6]);
  if (leaveDay <= ist(9)) {
    await day(page, leaveDay);
    await expect(row(page, 'Dr. Sneha Kale')).toContainText('On leave');
    await expect(row(page, 'Dr. Sneha Kale')).toContainText('Medical conference (demo)');
  }
});

test("an admin's leave is reflected in the sessions at once", async ({ page }) => {
  await openSchedules(page, 'admin');
  const monday = nextOn(14, [1]);
  await page.getByRole('button', { name: 'Doctors' }).click();
  await page.getByRole('button', { name: 'Timetable and leave Dr. Rahul Wankhade' }).click();
  await page.getByRole('button', { name: 'Add leave' }).click();
  await page.getByLabel(/^From/).fill(monday);
  await page.getByLabel(/^To/).fill(monday);
  await page.getByLabel(/^Reason/).fill('e2e: training day');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(/Sessions affected: 1/)).toBeVisible();

  await page.getByRole('button', { name: 'OPD sessions' }).click();
  await day(page, monday);
  await expect(row(page, 'Dr. Rahul Wankhade')).toContainText('On leave');
  await expect(row(page, 'Dr. Rahul Wankhade')).not.toContainText('slots of');
  await expect(row(page, 'Dr. Anjali Deshmukh')).toContainText('18 slots of 10 min');
});
