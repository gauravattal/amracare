// DEV-029 triage and the doctor's desk in the browser, against fake-clinical.ts and fake-schedules.ts.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak, NURSE } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

async function open(page: Page, user: typeof NURSE, path: string) {
  await fakeKeycloak(page, user);
  await fakeSchedules(page);
  const reg = await fakeClinical(page);
  await fakeNotes(page);
  await fakeLab(page);
  await page.goto(path);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  return reg;
}

test('the nurse records vitals in °F; the server gets °C; flags show at once; a wrong reading is marked in error', async ({ page }) => {
  const reg = await open(page, NURSE, '/triage');
  await expect(page.getByRole('navigation', { name: 'Menu' }).getByRole('link')).toHaveText(['Home', 'Triage (vitals)', 'Doctor schedules', 'In-patients', 'Ward & nursing', 'Lab & investigations']);
  const list = page.getByRole('list', { name: 'Waiting' });
  const vandana = list.getByRole('listitem').filter({ hasText: 'Vandana Gulhane' });
  await expect(vandana).toContainText('54 y, Female (about)');
  await expect(vandana).toContainText('SpO₂ 86 % · Very low');
  await expect(list.getByRole('listitem').filter({ hasText: 'Aarav Gulhane' })).toContainText('8 m, Male');

  const prakash = list.getByRole('listitem').filter({ hasText: 'Prakash Gulhane' });
  await prakash.getByRole('button', { name: 'Record vitals Prakash Gulhane' }).click();
  const form = page.getByRole('form', { name: 'Record vitals: Prakash Gulhane' });
  await form.getByLabel('Temperature').fill('98.6');
  await form.getByLabel('BP upper (systolic)').fill('150');
  await form.getByRole('button', { name: 'Save vitals' }).click();
  await expect(form.getByText('Give both blood pressure numbers.').first()).toBeVisible();
  await form.getByLabel('BP lower (diastolic)').fill('95');
  await form.getByLabel('Temperature').fill('102');
  await expectAccessible(page, 'vitals form');
  await form.getByRole('button', { name: 'Save vitals' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Vitals saved for Prakash Gulhane.' })).toBeVisible();
  const body = reg.requests.find((r) => new URL(r.url()).pathname === '/api/vitals')!.postDataJSON();
  expect(body).toMatchObject({ patientId: 'p-1', tokenId: 'tok-1', temperatureC: 38.9, systolic: 150, diastolic: 95 });
  await expect(prakash).toContainText('Temperature 38.9 °C · High');
  await expect(prakash).toContainText('BP upper 150 mmHg · High');

  await vandana.getByRole('button', { name: 'Record vitals Vandana Gulhane' }).click();
  await vandana.getByRole('button', { name: 'Entered in error' }).click();
  const wrong = vandana.getByRole('form', { name: 'Entered in error' });
  await wrong.getByLabel('What was wrong?').fill('Probe on wrong finger');
  await wrong.getByRole('button', { name: 'Entered in error' }).click();
  await expect(vandana).toContainText('No vitals yet');
});

test('the doctor sees the patient with allergies and flagged values, who needs attention, and calls the next', async ({ page }) => {
  const reg = await open(page, DOCTOR, '/opd');
  const now = page.locator('.now-serving');
  await expect(now).toContainText('Prakash Gulhane');
  await expect(now).toContainText('Allergies: Penicillin');
  await expect(now).toContainText('No vitals yet');
  await now.getByText(/^Earlier readings/).click();
  await expect(now.getByRole('table').first()).toContainText('150 mmHg');
  const waiting = page.getByRole('list', { name: /^Waiting/ });
  const vandana = waiting.getByRole('listitem').filter({ hasText: 'Vandana Gulhane' });
  await expect(vandana).toContainText('Needs attention');
  await expect(vandana).toHaveClass(/attention/);
  await expectAccessible(page, 'doctor desk');
  await now.getByRole('button', { name: 'Record vitals' }).click();
  await now.getByLabel('SpO₂ (%)').fill('97');
  await now.getByRole('button', { name: 'Save vitals' }).click();
  await page.getByRole('button', { name: 'Call next' }).click();
  const next = reg.requests.find((r) => new URL(r.url()).pathname === '/api/queue/next')!;
  expect(next.postDataJSON()).toMatchObject({ version: 3 });
});
