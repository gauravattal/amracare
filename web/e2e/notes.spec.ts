// DEV-030 visit notes on the doctor's desk, against fake-notes.ts (with fake-clinical.ts and fake-schedules.ts).
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

async function open(page: Page) {
  await fakeKeycloak(page, DOCTOR);
  await fakeSchedules(page);
  await fakeClinical(page);
  const reg = await fakeNotes(page);
  await fakeLab(page);
  await page.goto('/opd');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  return reg;
}
const bodies = (reg: { requests: { url(): string; method(): string; postDataJSON(): unknown }[] }) =>
  reg.requests.filter((r) => r.method() === 'POST' && /\/note$/.test(new URL(r.url()).pathname)).map((r) => r.postDataJSON() as Record<string, unknown>);

test('the doctor writes a draft, signs it, and amends the signed note only with a reason', async ({ page }) => {
  const reg = await open(page);
  const now = page.locator('.now-serving');
  await now.getByRole('button', { name: 'Start consultation' }).click();
  const note = now.getByRole('region', { name: /^Visit note/ });
  await expect(note).toContainText('Not written');
  await expect(note).toContainText('Seen:');
  await note.getByLabel('Chief complaint').fill('Fever for 3 days');
  await note.getByLabel('Diagnosis').fill('Viral fever');
  await note.getByRole('button', { name: 'Save draft' }).click();
  await expect(note).toContainText('Draft');
  await note.getByLabel('Plan and advice').fill('Paracetamol 500 mg, fluids');
  await expectAccessible(page, 'note editor');
  await note.getByRole('button', { name: 'Sign note' }).click();
  await expect(note.locator('h4 .pill')).toHaveText('Signed');
  await expect(note.getByLabel('Diagnosis')).toHaveCount(0);   // read-only now
  await expect(note.locator('.note-view')).toContainText('Viral fever');
  await expect(note).toContainText('Signed:');

  await note.getByRole('button', { name: 'Amend note' }).click();
  await note.getByLabel('Diagnosis').fill('Dengue fever');
  await expect(note.getByRole('button', { name: 'Save draft' })).toHaveCount(0);
  await note.getByRole('button', { name: 'Sign amendment' }).click();
  await expect(note.getByRole('alert')).toHaveText('Give a reason for the change.');
  await note.getByLabel('Reason for the change').fill('NS1 report positive');
  await note.getByRole('button', { name: 'Sign amendment' }).click();
  await expect(note.locator('h4 .pill')).toHaveText('Signed, amended');
  await note.getByText(/^Versions \(3\)/).click();
  await expect(note.locator('.note-versions li')).toHaveCount(3);
  await expect(note.locator('.note-versions li').first()).toContainText('NS1 report positive');
  expect(bodies(reg).map((b) => [b.baseVersion, b.sign])).toEqual([[0, false], [1, true], [2, true]]);
  expect(bodies(reg)[2]).toMatchObject({ reason: 'NS1 report positive', text: { diagnosis: 'Dengue fever' } });

  // the earlier visit opens read-only
  await now.getByText(/^Past visits/).click();
  const past = now.locator('.results li').filter({ hasText: 'Hypertension' });
  await past.getByRole('button', { name: 'Open' }).click();
  await expect(past.locator('.note-view')).toContainText('Amlodipine 5 mg');
  await expect(past.getByRole('button', { name: 'Amend note' })).toHaveCount(0);
});

test('EC-21: an unsigned note from yesterday is listed; signing it now needs a reason and shows both times', async ({ page }) => {
  const reg = await open(page);
  await page.getByText(/^Notes to sign \(1\)/).click();
  const row = page.locator('.unsigned .results li').filter({ hasText: 'Sunil Wankhade' });
  await expect(row).toContainText('Draft');
  await row.getByRole('button', { name: 'Open' }).click();
  const note = row.getByRole('region', { name: /^Visit note/ });
  await expect(note.getByLabel('Chief complaint')).toHaveValue('Cough');
  await expect(note).toContainText('More than 24 hours have passed since the visit');
  await note.getByLabel('Diagnosis').fill('Acute bronchitis');
  await note.getByLabel('Reason for the change').fill('Night emergency duty');
  await note.getByRole('button', { name: 'Sign note' }).click();
  await expect(page.getByText(/^Notes to sign \(0\)/)).toBeVisible();
  expect(bodies(reg)[0]).toMatchObject({ baseVersion: 1, sign: true, reason: 'Night emergency duty' });
});
