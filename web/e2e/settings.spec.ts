// DEV-026A Settings → Messages to patients: an admin chooses what patients without the app receive.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'],
  permissions: ['PATIENT_READ', 'PATIENT_MERGE', 'SCHEDULE_READ', 'SCHEDULE_MANAGE', 'APPOINTMENT_MANAGE', 'SETTINGS_MANAGE', 'STAFF_MANAGE'] };

test('an admin changes what patients without the app get', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  let fallback = 'NONE';
  const puts: unknown[] = [];
  await page.route('**/api/settings/notifications', async (route) => {
    const req = route.request();
    if (req.method() === 'PUT') { puts.push(req.postDataJSON()); fallback = req.postDataJSON().fallback; }
    await route.fulfill({ json: { fallback, updatedBy: req.method() === 'PUT' ? 'ajay' : undefined } });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Messages to patients' })).toBeVisible();
  const group = page.getByRole('group', { name: 'Patients without the app' });
  await expect(group.getByRole('radio', { name: /^No message \(free\)/ })).toBeChecked();
  const save = page.getByRole('button', { name: 'Save changes' });
  await expect(save).toBeDisabled();                         // nothing changed yet
  await expect(page.getByText(/Login codes always go by WhatsApp or SMS/)).toBeVisible();
  await expectAccessible(page, 'message settings');

  await group.getByRole('radio', { name: /^WhatsApp, else SMS/ }).check();
  await save.click();
  await expect(page.getByRole('status')).toHaveText('Saved.');
  expect(puts).toEqual([{ fallback: 'WHATSAPP_SMS' }]);
  await expect(save).toBeDisabled();
});

test('reception has no Settings', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Messages to patients' })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Settings' })).toHaveCount(0);
});
