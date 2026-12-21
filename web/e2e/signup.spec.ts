// DEV-020: a new clinic sets itself up on the public signup page: its details, a code to the owner's mobile, a password.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';

test.use({ serviceWorkers: 'block' });

test('a clinic signs up: details, the code to the owner, a password, then the login name', async ({ page }) => {
  const starts: Record<string, unknown>[] = [], finishes: Record<string, unknown>[] = [];
  await page.route('**/api/signup/start', async (r) => {
    const body = r.request().postDataJSON() as Record<string, unknown>;
    starts.push(body);
    if (body.code === 'taken') return r.fulfill({ status: 422, json: { status: 422, code: 'code-taken' } });
    return r.fulfill({ json: { signupId: 's1', username: `${body.code}.${body.loginName}`, phoneEnd: '4567', expiresAt: '2026-12-21T06:15:00Z' } });
  });
  await page.route('**/api/signup/s1/finish', async (r) => {
    const body = r.request().postDataJSON() as { code: string; password: string };
    finishes.push(body);
    if (body.code !== '246810') return r.fulfill({ status: 422, json: { status: 422, code: 'signup-code-wrong' } });
    return r.fulfill({ json: { username: 'shreesaiclinic.omkar', hospital: 'Shree Sai Clinic', signInUrl: 'https://app.example.in' } });
  });
  await page.goto('/');
  await page.getByRole('link', { name: 'New clinic or hospital? Set up AmraCare' }).click();
  await expect(page.getByRole('heading', { name: 'Set up AmraCare for your clinic' })).toBeVisible();
  const one = page.getByRole('form', { name: 'Your clinic and you' });
  await one.getByRole('button', { name: 'Send the code' }).click();
  await expect(one.getByRole('alert')).toHaveText('Fill in every field.');
  await one.getByLabel('Name of the clinic or hospital').fill('Shree Sai Clinic');
  await expect(one.getByLabel(/Short name of the clinic/)).toHaveValue('shreesaiclinic');   // suggested from the name
  await one.getByLabel('Kind').selectOption('NURSING_HOME');
  await one.getByLabel('Name of the first branch').fill('Rajapeth');
  await one.getByLabel("Owner's full name").fill('Dr. Omkar Deshmukh');
  await one.getByLabel(/Owner's mobile/).fill('9822034567');
  await one.getByLabel('Your login name').fill('Omkar');
  await expect(one).toContainText('You will sign in as shreesaiclinic.omkar');
  await expectAccessible(page, 'signup');
  await one.getByLabel(/Short name of the clinic/).fill('taken');
  await one.getByRole('button', { name: 'Send the code' }).click();
  await expect(one.getByRole('alert')).toHaveText('Another clinic already uses this short name. Choose another.');
  await one.getByLabel(/Short name of the clinic/).fill('shreesaiclinic');
  await one.getByRole('button', { name: 'Send the code' }).click();
  expect(starts.at(-1)).toEqual({ hospitalName: 'Shree Sai Clinic', kind: 'NURSING_HOME', city: 'Amravati', branchName: 'Rajapeth',
    ownerName: 'Dr. Omkar Deshmukh', ownerPhone: '9822034567', loginName: 'omkar', code: 'shreesaiclinic', lang: 'en' });

  const two = page.getByRole('form', { name: 'Confirm with the code' });
  await expect(two).toContainText('the mobile ending 4567');
  await two.getByLabel('Code from the message').fill('123456');
  await two.getByLabel('Choose a password').fill('Strong-Pass-2026');
  await two.getByLabel('Type the password again').fill('Strong-Pass-2027');
  await two.getByRole('button', { name: 'Set up my clinic' }).click();
  await expect(two.getByRole('alert')).toHaveText('The two passwords are not the same.');
  await two.getByLabel('Type the password again').fill('Strong-Pass-2026');
  await two.getByRole('button', { name: 'Set up my clinic' }).click();
  await expect(two.getByRole('alert')).toHaveText('That code is not right. Check the message and try again.');
  await two.getByLabel('Code from the message').fill('246810');
  await two.getByRole('button', { name: 'Set up my clinic' }).click();
  expect(finishes.at(-1)).toEqual({ code: '246810', password: 'Strong-Pass-2026' });
  const done = page.getByRole('region', { name: 'Shree Sai Clinic is ready' });
  await expect(done.getByLabel('Login name')).toHaveText('shreesaiclinic.omkar');
  await expect(done.getByRole('link', { name: 'Sign in now' })).toHaveAttribute('href', '/');
  await expectAccessible(page, 'signup done');
});

test('the signup page works in Marathi', async ({ page }) => {
  await page.goto('/signup');
  await page.getByLabel('Language').selectOption('mr');
  await expect(page.getByRole('heading', { name: 'तुमच्या क्लिनिकसाठी AmraCare सुरू करा' })).toBeVisible();
  await expectAccessible(page, 'signup in Marathi');
});
