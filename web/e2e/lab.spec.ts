// DEV-033 lab and investigations in the browser: the doctor orders and reviews on the desk; the lab desk uploads;
// the admin keeps the test list. Against fake-lab.ts (with the clinical, notes, prescription and schedules fakes).
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeClinical } from './fake-clinical';
import { DOCTOR, fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakeLab } from './fake-lab';
import { fakeNotes } from './fake-notes';
import { fakeRx } from './fake-rx';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'DRUG_MANAGE', 'LAB_MANAGE'] };

async function signIn(page: Page, user: typeof RECEPTION, path: string) {
  await fakeKeycloak(page, user);
  const reg = await fakeLab(page);
  await page.goto(path);
  await page.getByRole('button', { name: 'Sign in' }).click();
  return reg;
}

test('the doctor orders tests on the visit, cancels one, and reviews a waiting result', async ({ page }) => {
  await fakeSchedules(page);
  await fakeClinical(page);
  await fakeNotes(page);
  await fakeRx(page);
  const reg = await signIn(page, DOCTOR, '/opd');
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  await page.locator('.now-serving').getByRole('button', { name: 'Start consultation' }).click();
  const lab = page.getByRole('region', { name: 'Investigations' });
  await expect(lab).toContainText('No tests ordered for this visit.');
  await lab.getByRole('button', { name: 'Order tests' }).click();
  for (const [q, name] of [['cbc', 'Complete blood count (CBC) (CBC)'], ['dengue', 'Dengue NS1 antigen (DENGUE-NS1)']]) {
    await lab.getByLabel('Add a test').fill(q);
    await lab.getByRole('button', { name }).click();
  }
  await lab.getByLabel('Urgent').check();
  await lab.getByLabel('Note for the lab').fill('Fever 4 days');
  await expectAccessible(page, 'lab order form');
  await lab.getByRole('button', { name: 'Order tests' }).click();
  await expect(lab.locator('.lab-order')).toContainText('Urgent');
  await expect(lab.getByRole('listitem').filter({ hasText: 'Dengue NS1 antigen' })).toContainText('Waiting for result');
  const body = reg.requests.find((r) => r.method() === 'POST' && /\/lab-orders$/.test(new URL(r.url()).pathname))!.postDataJSON();
  expect(body).toEqual({ testIds: ['t-cbc', 't-ns1'], urgency: 'URGENT', note: 'Fever 4 days' });

  const cbc = lab.getByRole('listitem').filter({ hasText: 'Complete blood count' });
  await cbc.getByRole('button', { name: 'Cancel test' }).click();
  await cbc.getByLabel('Why cancel?').fill('Done last week elsewhere');
  await cbc.getByRole('button', { name: 'Cancel test' }).click();
  await expect(cbc).toContainText('Cancelled');
  await expect(cbc).toContainText('Done last week elsewhere');

  await page.getByText(/^Results to review \(1\)/).click();
  const reviewList = page.locator('details').filter({ has: page.getByText(/^Results to review/) });
  const row = reviewList.locator('.results li').filter({ hasText: 'Sunil Wankhade' });
  await expect(row).toContainText('Abnormal');
  const popup = page.waitForEvent('popup');
  await row.getByRole('button', { name: 'Open report: Sunil Wankhade, Complete blood count (CBC)' }).click();
  await (await popup).close();
  await row.getByRole('button', { name: 'Mark reviewed: Sunil Wankhade, Complete blood count (CBC)' }).click();
  await expect(page.getByText(/^Results to review \(0\)/)).toBeVisible();
});

test('the lab desk uploads a result as a file; a missing file is refused on the screen', async ({ page }) => {
  const reg = await signIn(page, RECEPTION, '/lab');
  const list = page.getByRole('list', { name: /^Tests waiting for results/ });
  await expect(list.getByRole('listitem')).toHaveCount(2);
  await expect(list.getByRole('listitem').first()).toContainText('Meena Raut');   // urgent first
  const meena = list.getByRole('listitem').filter({ hasText: 'Meena Raut' });
  await meena.getByRole('button', { name: 'Upload result' }).click();
  const form = page.getByRole('form', { name: 'Upload result: Meena Raut, Dengue NS1 antigen' });
  await form.getByRole('button', { name: 'Upload result' }).click();
  await expect(form.getByRole('alert')).toHaveText('Choose the report file.');
  await form.getByLabel('Report file (PDF or photo, up to 10 MB)').setInputFiles({ name: 'ns1.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4 x') });
  await form.getByLabel('Summary (optional)').fill('NS1 positive');
  await form.getByLabel('The report shows abnormal values').check();
  await expectAccessible(page, 'lab upload form');
  await form.getByRole('button', { name: 'Upload result' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Result saved for Dengue NS1 antigen, Meena Raut.' })).toBeVisible();
  await expect(list.getByRole('listitem')).toHaveCount(1);
  const up = reg.requests.find((r) => /\/lab-items\/i-2\/result/.test(r.url()))!;
  const q = new URL(up.url()).searchParams;
  expect(q.get('uploadId')).toMatch(/^up-[a-f0-9]{24}$/);
  expect(q.get('summary')).toBe('NS1 positive');
  expect(q.get('abnormal')).toBe('true');
  expect(up.headers()['content-type']).toMatch(/^multipart\/form-data; boundary=/);
});

test('the admin keeps the test list: starter list, add, switch off', async ({ page }) => {
  await signIn(page, ADMIN, '/lab');
  await expect(page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Lab & investigations' })).toBeVisible();
  await page.getByRole('button', { name: /starter list/ }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Added 29; 3 were already in the list.' })).toBeVisible();
  await page.getByRole('button', { name: 'Add a test' }).click();
  const form = page.getByRole('form', { name: 'Add a test' });
  await form.getByLabel('Code (e.g. CBC)').fill('b12');
  await form.getByLabel('Name').fill('Vitamin B12');
  await form.getByRole('button', { name: 'Save changes' }).click();
  const tests = page.getByRole('list', { name: 'Test list' });
  await expect(tests).toContainText('Vitamin B12');
  await tests.getByRole('button', { name: 'Switch off: X-ray chest PA view' }).click();
  await expect(tests.getByRole('listitem').filter({ hasText: 'X-ray chest' })).toContainText('Switched off');
  await expect(page.getByText('Tests waiting for results')).toHaveCount(0);   // admins keep the list; they do not upload
});
