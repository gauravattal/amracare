// DEV-031 prescriptions on the doctor's desk and the Medicines screen, against fake-rx.ts (with the notes, clinical
// and schedules fakes).
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak, PHARMACIST } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeRx } from './fake-rx';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

const saves = (reg: { requests: { url(): string; method(): string; postDataJSON(): unknown }[] }) =>
  reg.requests.filter((r) => r.method() === 'POST' && /\/prescription$/.test(new URL(r.url()).pathname)).map((r) => r.postDataJSON() as Record<string, unknown>);

async function doctorDesk(page: Page) {
  await fakeKeycloak(page, DOCTOR);
  await fakeSchedules(page);
  await fakeClinical(page);
  await fakeNotes(page);
  await fakeLab(page);
  const reg = await fakeRx(page);
  await page.goto('/opd');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  await page.locator('.now-serving').getByRole('button', { name: 'Start consultation' }).click();
  return reg;
}

test('EC-17: an allergy stop needs a reason before signing; EC-19: a change is a new signed version with a reason', async ({ page }) => {
  const reg = await doctorDesk(page);
  const rx = page.getByRole('region', { name: /^Prescription/ });
  await expect(rx).toContainText('No prescription for this visit.');
  await rx.getByRole('button', { name: 'Write prescription' }).click();
  await rx.getByLabel('Add medicine').fill('amox');
  await rx.getByRole('button', { name: 'Amoxicillin 250 mg/5 ml syrup' }).click();
  const line = rx.locator('.rx-line').first();
  await line.getByLabel('Dose (ml)').fill('5');
  await line.getByLabel('How often').selectOption('TDS');
  await expect(line.locator('.flag.critical')).toHaveText('Allergy to Penicillin: this medicine is in that group.');
  await expect(rx).toContainText('Weight used for dose checks: 12 kg');
  await expect(rx).toContainText('1 medicine(s) need a reason to override before signing.');
  await rx.getByRole('button', { name: 'Sign prescription' }).click();
  await expect(rx.getByRole('alert')).toContainText('safety stop');
  await line.getByLabel('Reason to override (needed to sign)').fill('Had amoxicillin last year, no reaction');

  await rx.getByLabel('Add medicine').fill('para');
  await rx.getByRole('button', { name: 'Paracetamol 650 mg tablet' }).click();
  await rx.getByRole('button', { name: 'Paracetamol 120 mg/5 ml syrup' }).count();   // the list closed after a pick
  const second = rx.locator('.rx-line').nth(1);
  await second.getByLabel('Dose (tablet(s))').fill('1');
  await second.getByLabel('How often').selectOption('SOS');
  await second.getByLabel('Days (empty: until told)').fill('3');
  await expectAccessible(page, 'prescription editor');
  await rx.getByRole('button', { name: 'Sign prescription' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Signed');
  const table = rx.getByRole('table');
  await expect(table).toContainText('Overridden: Had amoxicillin last year, no reaction');
  await expect(table).toContainText('5 ml · Three times a day (TDS) · 5 days · After food');
  await expect(table).toContainText('1 tablet(s) · When needed (SOS) · 3 days · After food');

  await rx.getByRole('button', { name: 'Change prescription' }).click();
  await rx.locator('.rx-line').nth(1).getByLabel('How often').selectOption('TDS');
  await rx.getByRole('button', { name: 'Sign new version' }).click();
  await expect(rx.getByRole('alert')).toHaveText('Give a reason for the change.');
  await rx.getByLabel('Reason for the change (the pharmacy sees it)').fill('Fever every 6 hours');
  await rx.getByRole('button', { name: 'Sign new version' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Signed, changed');
  await expect(rx).toContainText('Reason for the change: Fever every 6 hours');
  await rx.getByText(/^Versions \(2\)/).click();
  const bodies = saves(reg);
  expect(bodies.map((b) => [b.baseVersion, b.sign, b.reason ?? null])).toEqual([[0, true, null], [1, true, 'Fever every 6 hours']]);
  expect(bodies[0].items).toMatchObject([{ drugId: 'd-amox', dose: 5, frequency: 'TDS', durationDays: 5, timing: 'AFTER_FOOD',
    overrideReason: 'Had amoxicillin last year, no reaction' }, { drugId: 'd-dolo', dose: 1, frequency: 'SOS', durationDays: 3 }]);
});

test('DEV-032: the signed prescription prints as a PDF and can be sent to the patient again', async ({ page }) => {
  const reg = await doctorDesk(page);
  const rx = page.getByRole('region', { name: /^Prescription/ });
  await rx.getByRole('button', { name: 'Write prescription' }).click();
  await rx.getByLabel('Add medicine').fill('cet');
  await rx.getByRole('button', { name: 'Cetirizine 10 mg tablet' }).click();
  await rx.getByLabel('Dose (tablet(s))').fill('1');
  await rx.getByRole('button', { name: 'Sign prescription' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Signed');
  const sent = rx.locator('.rx-shares li');
  await expect(sent).toHaveCount(1);
  await expect(sent.first()).toContainText('version 1 · मराठी · not sent: no app, and the hospital sends no SMS or WhatsApp · automatically');

  await rx.getByLabel('PDF language').selectOption('en');
  const popup = page.waitForEvent('popup');
  await rx.getByRole('button', { name: 'Print or save PDF' }).click();
  await (await popup).waitForLoadState();
  const pdfCall = reg.requests.find((r) => new URL(r.url()).pathname.endsWith('/prescription/pdf'))!;
  expect(new URL(pdfCall.url()).searchParams.get('lang')).toBe('en');
  expect(pdfCall.headers()['authorization']).toMatch(/^Bearer /);

  await rx.getByRole('button', { name: 'Send to patient again' }).click();
  await expect(rx.getByRole('status').filter({ hasText: 'Sent. The patient gets a link' })).toBeVisible();
  await expect(sent).toHaveCount(2);
  await expect(sent.first()).toContainText('waiting to send');
  await expectAccessible(page, 'prescription sharing');
});

test('EC-20: the same ingredient twice is a warning that does not block a draft', async ({ page }) => {
  const reg = await doctorDesk(page);
  const rx = page.getByRole('region', { name: /^Prescription/ });
  await rx.getByRole('button', { name: 'Write prescription' }).click();
  for (const name of ['Paracetamol 650 mg tablet', 'Paracetamol 120 mg/5 ml syrup']) {
    await rx.getByLabel('Add medicine').fill('para');
    await rx.getByRole('button', { name }).click();
  }
  await rx.locator('.rx-line').nth(0).getByLabel('Dose (tablet(s))').fill('1');
  await rx.locator('.rx-line').nth(1).getByLabel('Dose (ml)').fill('5');
  await expect(rx.locator('.rx-line').nth(1).locator('.flag.warn')).toHaveText('Same ingredient as Paracetamol 650 mg tablet above.');
  await rx.locator('.rx-line').nth(1).getByRole('button', { name: /^Remove/ }).click();
  await expect(rx).toContainText('No safety problems found.');
  await rx.getByRole('button', { name: 'Save draft' }).click();
  await expect(rx.locator('h4 .pill')).toHaveText('Draft');
  expect(saves(reg)[0]).toMatchObject({ sign: false, baseVersion: 0 });
});

test('the pharmacist keeps the medicine list: starter list, add, switch off', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeRx(page);
  await page.goto('/medicines');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Medicines' }).first()).toBeVisible();
  await expect(page.getByRole('list', { name: 'Medicines' }).getByRole('listitem')).toHaveCount(4);
  await page.getByRole('button', { name: /starter list/ }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Added 37; 4 were already in the list.' })).toBeVisible();

  await page.getByRole('button', { name: 'Add a medicine' }).click();
  const form = page.getByRole('form', { name: 'Add a medicine' });
  await form.getByLabel('Generic name').fill('Ranitidine');
  await form.getByLabel('Strength (as printed, e.g. 250 mg/5 ml)').fill('150 mg');
  await form.getByLabel('mg in one dose unit (e.g. 50 for 250 mg/5 ml)').fill('150');
  await form.getByLabel('Drug groups for allergy checks (e.g. penicillin)').fill('H2 blocker');
  await form.getByLabel('Child: lowest mg per kg a day').fill('2');
  await form.getByRole('button', { name: 'Save changes' }).click();
  await expect(form.getByRole('alert')).toHaveText('Give both the lowest and highest child dose per kg, or neither.');
  await form.getByLabel('Child: lowest mg per kg a day').fill('');
  await form.getByLabel('Most mg in a day (anyone)').fill('300');
  await expectAccessible(page, 'medicine form');
  await form.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Saved Ranitidine 150 mg tablet.' })).toBeVisible();
  const added = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/drugs')!.postDataJSON();
  expect(added).toMatchObject({ genericName: 'Ranitidine', form: 'TABLET', doseUnit: 'TABLET', mgPerUnit: 150, classes: ['H2 blocker'], adultMaxMgDay: 300 });

  await page.getByRole('button', { name: 'Change: Cetirizine 10 mg tablet' }).click();
  await page.getByLabel('In use (untick to switch off; it is never deleted)').uncheck();
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('list', { name: 'Medicines' })).not.toContainText('Cetirizine');
  await page.getByLabel('Show switched-off medicines').check();
  await expect(page.getByRole('list', { name: 'Medicines' }).getByRole('listitem').filter({ hasText: 'Cetirizine' })).toContainText('Switched off');
});
