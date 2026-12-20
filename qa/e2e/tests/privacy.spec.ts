// DEV-045 on the real stack: the request workflow demo behind docs/legal/dpdp-checklist.md. The admin sets the
// privacy contact and publishes the notice in three languages; the desk gives the notice, records consent,
// withdraws service messages and takes an access request; the admin answers it after an identity check.
import { expect, test } from '@playwright/test';
import { seed, signIn, WEB } from './env';

test('DEV-045: notice, consent, withdrawal and a data-rights request answered on the real stack', async ({ browser, page }) => {
  test.setTimeout(180_000);
  const admin = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signIn(admin, 'admin');
  await admin.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Privacy' }).click();
  const form = admin.getByRole('region', { name: 'Privacy contact and records' });
  await form.getByLabel('Grievance officer').fill('Dr. Kavita Joshi');
  await form.getByLabel("Officer's mobile").fill('98220 00111');
  await form.getByLabel("Officer's email").fill('privacy@demo-hospital.example');
  await form.getByLabel('Service providers who handle patient data').fill('AmraCare (software and hosting), WhatsApp, SMS provider, Cashfree payments');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form.getByRole('status')).toHaveText('Saved.');
  const notice = admin.getByRole('region', { name: 'Privacy notice' });
  await expect(notice.getByLabel('English')).toHaveValue(/Grievance officer: Dr. Kavita Joshi, \+919822000111/);
  await expect(notice.getByLabel('Marathi')).toHaveValue(/गोपनीयता सूचना/);
  await notice.getByRole('button', { name: 'Publish as a new version' }).click();
  await expect(notice.getByRole('status').last()).toHaveText(/^Version \d+ published\.$/);

  // the desk: a seeded patient gets the notice, consents, withdraws messages and asks for a summary
  const patient = seed().people.filter((p) => p.phone)[7];
  await signIn(page, 'reception');
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Reception' }).click();
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill(patient.fullName);
  await page.getByRole('button', { name: `Open ${patient.fullName}` }).first().click();
  const panel = page.getByRole('region', { name: 'Privacy and consent' });
  await expect(panel).toContainText('The current privacy notice has not been given to this patient.');
  await expect(panel.getByLabel('The patient also agrees to receive health camps and offers')).not.toBeChecked();
  await panel.getByRole('button', { name: 'Notice given: record consent' }).click();
  await expect(panel.getByRole('status')).toHaveText('Consent recorded.');
  await expect(panel).toContainText(/Privacy notice given in (English|Marathi|Hindi) \(version \d+\)\./);
  await panel.getByRole('button', { name: 'Withdraw Service messages' }).click();
  await expect(panel.getByRole('row', { name: /Service messages/ })).toContainText('Withdrawn');
  await panel.getByRole('button', { name: 'Record a request or complaint' }).click();
  const req = panel.getByRole('group', { name: 'Record a request or complaint' });
  await req.getByLabel('Details').fill(`Summary for ${patient.fullName}`);
  await req.getByRole('button', { name: 'Save the request' }).click();
  await expect(panel.getByRole('status')).toHaveText('Request recorded. It must be answered within 90 days.');
  await expect(panel).toContainText('Due in 90 days');

  // the admin answers it, but not before writing how identity was checked
  await admin.reload();
  const card = admin.getByRole('region', { name: 'Data-rights requests and complaints' })
    .getByRole('article').filter({ hasText: `Summary for ${patient.fullName}` }).first();
  await expect(card).toContainText('Due in 90 days');
  await card.getByLabel('What the person is told').fill('Printed summary handed over at the desk.');
  await card.getByRole('button', { name: 'Done' }).click();
  await expect(card.getByRole('alert')).toHaveText("Write how the person's identity was checked.");
  await card.getByLabel('How identity was checked').fill('Aadhaar card seen');
  await card.getByRole('button', { name: 'Done' }).click();
  await expect(admin.getByRole('region', { name: 'Data-rights requests and complaints' }).getByRole('article')
    .filter({ hasText: `Summary for ${patient.fullName}` })).toHaveCount(0);            // no longer open
});
