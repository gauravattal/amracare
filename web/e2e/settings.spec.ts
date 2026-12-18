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

test('an admin creates a waiting-room display link, copies it once, and stops it', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (route) => route.fulfill({ json: { fallback: 'NONE' } }));
  const displays: Record<string, unknown>[] = [];
  const posts: unknown[] = [];
  await page.route(/\/api\/displays(\/|$)/, async (route) => {
    const req = route.request();
    const path = new URL(req.url()).pathname;
    if (req.method() === 'GET') return route.fulfill({ json: displays });
    if (path === '/api/displays') {
      posts.push(req.postDataJSON());
      const d = { id: 'd-1', facilityId: 'f-1', facilityName: 'Main hospital', name: req.postDataJSON().name, language: req.postDataJSON().language,
        announce: req.postDataJSON().announce, createdAt: '2027-01-04T04:00:00Z', createdBy: 'ajay' };
      displays.push(d);
      return route.fulfill({ status: 201, json: { display: d, code: 'C'.repeat(43) } });
    }
    displays[0] = { ...displays[0], revokedAt: '2027-01-04T05:00:00Z' };
    return route.fulfill({ json: displays[0] });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const form = page.getByRole('form', { name: 'Create display link' });
  await form.getByRole('button', { name: 'Create display link' }).click();
  await expect(form.getByRole('alert')).toHaveText('Give the display a name.');
  await form.getByLabel(/^Name/).fill('Ground floor TV');
  await form.getByLabel('Language on the TV').selectOption('mr');
  await form.getByRole('button', { name: 'Create display link' }).click();
  expect(posts).toEqual([{ name: 'Ground floor TV', language: 'mr', announce: true }]);
  const link = page.getByRole('region', { name: 'Ground floor TV' });
  await expect(link.getByLabel('Display link')).toHaveValue(new RegExp(`/display/${'C'.repeat(43)}$`));
  await expect(link).toContainText('shown only once');
  await link.getByRole('button', { name: 'Copy link' }).click();
  await expect(link.getByRole('status')).toHaveText('Copied.');
  await expectAccessible(page, 'display link');
  const list = page.getByRole('list', { name: 'Waiting-room displays' });
  await expect(list).toContainText('Not opened yet');
  await list.getByRole('button', { name: 'Stop this link Ground floor TV' }).click();
  await list.getByRole('button', { name: 'Yes, stop it Ground floor TV' }).click();
  await expect(list).toContainText('Stopped');
});
