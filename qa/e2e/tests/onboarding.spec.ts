// DEV-020 done-when on the real stack: "a new clinic is set up in under 30 minutes without our help". A clinic signs
// up on the public page (the code reaches the owner's fake WhatsApp), the owner signs in to the real Keycloak with the
// password and the sign-in code, and works through "Set up your hospital" until it says the hospital is ready.
import { expect, test } from '@playwright/test';
import { signInAs, staffToken, waitForTemplate, WEB } from './env';

test('DEV-020: a new clinic signs up and sets itself up, without help, in minutes', async ({ page }) => {
  test.setTimeout(300_000);
  const started = Date.now();
  const short = `qa${Date.now().toString(36)}`;
  const mobile = `9${String(Date.now()).slice(-9)}`;
  const password = 'Qa-Clinic-Pass-2026';

  await page.goto('/signup');
  const one = page.getByRole('form', { name: 'Your clinic and you' });
  await one.getByLabel('Name of the clinic or hospital').fill(`QA Clinic ${short}`);
  await one.getByLabel('Name of the first branch').fill('Camp clinic');
  await one.getByLabel("Owner's full name").fill('Dr. Asha Kale');
  await one.getByLabel(/Owner's mobile/).fill(mobile);
  await one.getByLabel(/Short name of the clinic/).fill(short);
  await one.getByLabel('Your login name').fill('asha');
  await one.getByRole('button', { name: 'Send the code' }).click();
  const code = (await waitForTemplate(page.request, `+91${mobile}`, 'amracare_signup_code'))[0];
  const two = page.getByRole('form', { name: 'Confirm with the code' });
  await two.getByLabel('Code from the message').fill(code);
  await two.getByLabel('Choose a password').fill(password);
  await two.getByLabel('Type the password again').fill(password);
  await two.getByRole('button', { name: 'Set up my clinic' }).click();
  const done = page.getByRole('region', { name: `QA Clinic ${short} is ready` });
  await expect(done.getByLabel('Login name')).toHaveText(`${short}.asha`);
  // the welcome message names the login
  expect(await waitForTemplate(page.request, `+91${mobile}`, 'amracare_signup_welcome')).toContain(`${short}.asha`);

  // the owner signs in with the real Keycloak: password, then the code sent to their mobile
  await signInAs(page, `${short}.asha`, password, `+91${mobile}`);
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Set up' }).click();
  const progress = page.getByRole('status').filter({ hasText: 'steps done' });
  await expect(progress).toHaveText('0 of 6 steps done');

  const hospital = page.getByRole('form', { name: 'Hospital and branches' });
  await hospital.getByLabel('Hospital phone').fill('0721 2662233');
  await hospital.getByRole('button', { name: 'Save hospital details' }).click();
  const branch = page.getByRole('form', { name: 'Details of Camp clinic' });
  await branch.getByLabel('Address').fill('Camp Road, Amravati');
  await branch.getByLabel('Branch phone').fill(mobile);
  await branch.getByRole('button', { name: 'Save branch' }).click();
  await expect(progress).toHaveText('1 of 6 steps done');
  const dept = page.getByRole('form', { name: 'Add department' });
  await dept.getByLabel('Department name').fill('General Medicine');
  await dept.getByRole('button', { name: 'Add department' }).click();
  await expect(progress).toHaveText('2 of 6 steps done');
  const next = page.getByRole('region', { name: 'Next steps' });
  await next.getByRole('button', { name: 'Add the starter list Fees and price list' }).click();
  await expect(progress).toHaveText('3 of 6 steps done');

  // a doctor in the department with a weekly OPD (through the API the Schedules screen uses)
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (k: string) => ({ Authorization: `Bearer ${token}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${k}-${Date.now()}` });
  const depts = await (await page.request.get(`${WEB}/api/departments`, { headers: h('d') })).json();
  const doctor = await page.request.post(`${WEB}/api/doctors`, { headers: h('doc'),
    data: { fullName: 'Dr. Asha Kale', specialty: 'General Medicine', departmentId: depts[0].id } });
  expect(doctor.status(), await doctor.text()).toBe(201);
  const rule = await page.request.post(`${WEB}/api/schedule-rules`, { headers: h('rule'),
    data: { doctorId: (await doctor.json()).id, facilityId: branchId, weekday: 1, start: '10:00', end: '13:00', slotMinutes: 10 } });
  expect(rule.status(), await rule.text()).toBe(201);

  // messages to patients without the app
  await next.getByRole('button', { name: 'Open Messages to patients' }).click();
  await page.getByRole('radio', { name: /^SMS/ }).check();
  await page.getByRole('button', { name: 'Save changes' }).first().click();
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Set up' }).click();
  await expect(progress).toContainText('6 of 6 steps done');
  await expect(page.getByText('Ready to see patients.')).toBeVisible();
  expect(Date.now() - started, 'set up in under 30 minutes').toBeLessThan(30 * 60_000);
});
