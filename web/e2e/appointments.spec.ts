// DEV-026 Appointments desk in the browser: book a slot, mark arrival (EC-14), delete with a reason kept in the
// history, and the waitlist with an offer (EC-15). Against fake-appointments.ts, fake-schedules.ts and fake-patients.ts.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeAppointments } from './fake-appointments';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

async function open(page: Page, opts: { full?: boolean } = {}) {
  await fakeKeycloak(page, RECEPTION);
  await fakeSchedules(page);
  await fakePatients(page);
  const reg = await fakeAppointments(page, opts);
  await page.goto('/appointments');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Appointments', level: 1 })).toBeVisible();
  await expect(page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ })).toBeChecked();   // the first open session
  return reg;
}
const slots = (page: Page) => page.getByRole('list', { name: 'Slots' });

test('book a slot by phone, then the patient arrives', async ({ page }) => {
  const reg = await open(page);
  await expect(page.getByRole('heading', { name: /Dr. Anjali Deshmukh/ })).toBeVisible();
  await expect(page.getByText('1 booked · 17 free')).toBeVisible();
  await slots(page).getByRole('button', { name: 'Book 10:10' }).click();
  const form = page.getByRole('form', { name: 'Book this slot 10:10' });
  await form.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(form.getByRole('alert')).toHaveText('Choose the patient first.');
  await form.getByRole('searchbox', { name: 'Find the patient' }).fill('Prakash');
  await form.getByRole('button', { name: 'Choose Prakash Gulhane' }).click();
  const tell = form.getByRole('checkbox', { name: /^Send the patient a message/ });
  await expect(tell).not.toBeChecked();                      // DEV-026A: at the desk the patient needs no message
  await form.getByRole('radio', { name: 'By phone' }).check();
  await expect(tell).toBeChecked();
  await expectAccessible(page, 'booking form');
  await form.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(page.getByText('Appointment booked.')).toBeVisible();
  const post = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/appointments')!;
  expect(post.postDataJSON()).toMatchObject({ slotStart: expect.stringMatching(/T10:10:00$/), patientId: 'p-1', source: 'PHONE', tellPatient: true });

  const row = slots(page).locator(':scope > li').filter({ hasText: 'Prakash Gulhane' });
  await expect(row).toContainText('Booked');
  await row.getByRole('button', { name: /^Patient arrived/ }).click();
  await expect(row).toContainText('Arrived on time: keeps the slot');
  await expectAccessible(page, 'session with appointments');
});

test('delete an appointment: a reason is needed and it stays in the history', async ({ page }) => {
  const reg = await open(page);
  const row = slots(page).locator(':scope > li').filter({ hasText: 'Vandana Gulhane' });
  await row.getByRole('button', { name: /^Delete appointment/ }).click();
  const form = page.getByRole('form', { name: /^Delete appointment 10:00 Vandana Gulhane/ });
  await expect(form).toContainText('The hospital keeps it in the history');
  await form.getByRole('button', { name: 'Delete appointment' }).click();
  await expect(form.getByRole('alert')).toHaveText('Give a reason.');
  await form.getByLabel(/^Why is it being deleted/).fill('Patient going out of town');
  await form.getByRole('checkbox', { name: 'Tell the patient' }).uncheck();
  await form.getByRole('button', { name: 'Delete appointment' }).click();
  await expect(page.getByText('Appointment deleted. It stays in the history.')).toBeVisible();
  await expect(slots(page)).not.toContainText('Vandana Gulhane');
  await expect(slots(page).getByRole('button', { name: 'Book 10:00' })).toBeVisible();
  const cancel = reg.requests.find((r) => r.url().endsWith('/cancel'))!;
  expect(cancel.postDataJSON()).toEqual({ reason: 'Patient going out of town', tellPatient: false });

  await page.getByRole('checkbox', { name: 'Show deleted appointments' }).check();
  const history = page.getByRole('region', { name: 'Deleted appointments' });
  await expect(history).toContainText('Vandana Gulhane');
  await expect(history).toContainText('Patient going out of town');
});

test('EC-15: a held slot is offered to the waitlist; the patient says yes; more join a full session', async ({ page }) => {
  const reg = await open(page, { full: true });
  await expect(page.getByText('Full', { exact: true })).toBeVisible();
  await expect(slots(page).locator(':scope > li').filter({ hasText: '10:10' })).toContainText('Offered to Sunanda Wankhede until 10:10');
  const wait = page.getByRole('region', { name: 'Waitlist' });
  await expect(wait).toContainText('for 10 minutes');
  await expect(wait.locator('li').first()).toContainText('1. Sunanda Wankhede');
  await expect(wait.locator('li').first()).toContainText('Offered a slot');
  await expectAccessible(page, 'waitlist with an offer');

  await wait.getByRole('button', { name: 'Patient said yes: book Sunanda Wankhede' }).click();
  await expect(page.getByText('Appointment booked.')).toBeVisible();
  expect(reg.requests.some((r) => r.url().endsWith('/api/waitlist/w-1/accept'))).toBe(true);
  await expect(slots(page).locator(':scope > li').filter({ hasText: 'Sunanda Wankhede' })).toContainText('Booked');

  await wait.getByRole('button', { name: 'Add to the waitlist' }).click();
  const form = page.getByRole('form', { name: 'Add to the waitlist' });
  await form.getByRole('searchbox', { name: 'Find the patient' }).fill('Aarav');
  await form.getByRole('button', { name: 'Choose Aarav Gulhane' }).click();
  await form.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(wait).toContainText('Aarav Gulhane');
  const join = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/waitlist')!;
  expect(join.postDataJSON()).toMatchObject({ patientId: 'p-3' });
});

test('the appointments desk is accessible in Hindi', async ({ page }) => {
  await open(page, { full: true });
  await page.getByLabel('Language').selectOption('hi');
  await expect(page.getByRole('heading', { name: 'प्रतीक्षा सूची' })).toBeVisible();
  await expectAccessible(page, 'appointments (Hindi)');
});
