// DEV-026 on the real stack: the desk books a demo patient into Dr. Anjali Deshmukh's session a week or more ahead,
// the patient gets the "booked" message, then the appointment is deleted with a reason: it leaves the list, stays in
// the history, and the patient gets the "cancelled" message. (Waitlist offers and arrival grace: AppointmentsIT.)
import { expect, test } from '@playwright/test';
import { messagesTo, seed, signIn } from './env';

const ist = (offsetDays: number) => new Date(Date.now() + 5.5 * 3600_000 + offsetDays * 86400_000).toISOString().slice(0, 10);
const weekday = (date: string) => ((new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7) + 1;

test('the desk books, the patient is told; delete keeps it in the history and tells them too', async ({ page }) => {
  let monday = ist(8);
  for (let i = 8; weekday(monday) !== 1; i++) monday = ist(i);
  const s = seed();
  const loginPhones = new Set(s.patientLoginPhones);
  const patient = s.people.find((p) => p.phone && !p.minor && !p.unknown && p.script === 'LATIN' && !loginPhones.has(p.phone))!;

  // the doctor's login also books (APPOINTMENT_MANAGE); it keeps reception under its 5 login codes an hour per run
  await signIn(page, 'doctor');
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Appointments' }).click();
  await page.getByLabel('Branch', { exact: true }).selectOption({ label: 'Main hospital, Rajapeth' });
  await page.getByLabel('Date', { exact: true }).fill(monday);
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  const slots = page.getByRole('list', { name: 'Slots' });
  await slots.getByRole('button', { name: 'Book 10:10' }).click();
  const form = page.getByRole('form', { name: 'Book this slot 10:10' });
  await form.getByRole('searchbox', { name: 'Find the patient' }).fill(patient.phone!.replace(/^\+91/, ''));
  await form.getByRole('button', { name: `Choose ${patient.fullName}` }).first().click();
  await form.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(page.getByText('Appointment booked.')).toBeVisible();
  const row = slots.locator(':scope > li').filter({ hasText: patient.fullName });
  await expect(row).toContainText('Booked');
  await expect.poll(() => messagesTo(page.request, patient.phone!), { timeout: 20_000 }).toContain('amracare_appointment_booked');

  await row.getByRole('button', { name: /^Delete appointment/ }).click();
  await page.getByLabel(/^Why is it being deleted/).fill('e2e: patient going out of town');
  await page.getByRole('form', { name: /^Delete appointment/ }).getByRole('button', { name: 'Delete appointment' }).click();
  await expect(page.getByText('Appointment deleted. It stays in the history.')).toBeVisible();
  await expect(slots).not.toContainText(patient.fullName);
  await page.getByRole('checkbox', { name: 'Show deleted appointments' }).check();
  await expect(page.getByRole('region', { name: 'Deleted appointments' })).toContainText('e2e: patient going out of town');
  await expect.poll(() => messagesTo(page.request, patient.phone!), { timeout: 20_000 }).toContain('amracare_appointment_cancelled');
});
