// DEV-056 the bed-day rule in Settings: the admin chooses how bed days are counted; the minimum stay asks for its hours.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE'] };

test('the admin sets how bed days are counted', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  let saved = { bedDayRule: 'CALENDAR_DAY', minStayHours: 6, version: 1 };
  const sent: unknown[] = [];
  await page.route('**/api/ipd-settings', (r) => {
    if (r.request().method() === 'PUT') { const b = r.request().postDataJSON(); sent.push(b); saved = { ...b, version: saved.version + 1 }; }
    return r.fulfill({ json: saved });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'In-patient bed days' });
  const rules = section.getByRole('group', { name: 'Count bed days by' });
  await expect(rules.getByRole('radio', { name: /Calendar day/ })).toBeChecked();
  await expect(rules).toContainText('In at 10:30 pm, out at 9 am: 2 days.');
  await expect(section.getByRole('button', { name: 'Save the bed-day rule' })).toBeDisabled();
  await rules.getByRole('radio', { name: /24 hours, with a minimum stay/ }).check();
  await section.getByLabel('Minimum hours for the last part').fill('30');
  await section.getByRole('button', { name: 'Save the bed-day rule' }).click();
  await expect(section.getByRole('alert')).toHaveText('Give a number of hours from 1 to 23.');
  await section.getByLabel('Minimum hours for the last part').fill('4');
  await section.getByRole('button', { name: 'Save the bed-day rule' }).click();
  await expect(section.getByRole('status')).toHaveText('Saved. New admissions are counted this way.');
  expect(sent).toEqual([{ bedDayRule: 'MINIMUM_STAY', minStayHours: 4, version: 1, lowDeposit: '5000' }]);
  await expect(section).toContainText('Patients already admitted keep the rule they came in with.');
  // DEV-057: the low-deposit level, in rupees
  await section.getByLabel('Warn when the deposit left falls below (₹)').fill('two thousand');
  await section.getByRole('button', { name: 'Save the bed-day rule' }).click();
  await expect(section.getByRole('alert')).toHaveText('Give an amount in rupees, like 5000.');
  await section.getByLabel('Warn when the deposit left falls below (₹)').fill('2000');
  await section.getByRole('button', { name: 'Save the bed-day rule' }).click();
  await expect(section.getByRole('status')).toHaveText('Saved. New admissions are counted this way.');
  expect(sent[1]).toEqual({ bedDayRule: 'MINIMUM_STAY', minStayHours: 4, version: 2, lowDeposit: '2000' });
  await expectAccessible(page, 'bed days setting');
});
