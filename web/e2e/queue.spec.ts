// DEV-027 OPD queue in the browser: give tokens (emergency first), call next, undo, call by number, a missed turn put
// back, move, remove, restart numbering, doctor late, live updates from another desk, and the two-desks refusal.
// Against fake-queue.ts, fake-schedules.ts and fake-patients.ts.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_RAJAPETH, fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';
import { fakeQueue } from './fake-queue';
import { fakeSchedules } from './fake-schedules';

test.use({ serviceWorkers: 'block' });

async function open(page: Page) {
  await fakeKeycloak(page, RECEPTION);
  const sched = await fakeSchedules(page);
  await fakePatients(page);
  const reg = await fakeQueue(page);
  await page.goto('/queue');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const today = await page.locator('#queue-date').inputValue();
  await page.getByRole('radio', { name: /10:00–13:00 · Dr. Anjali Deshmukh/ }).check();
  return { reg, sched, key: `R:r-1:${today}` };
}
const waiting = (page: Page) => page.getByRole('list', { name: /^Waiting/ });

test('give tokens, call next, undo, emergency first, missed turn, remove', async ({ page }) => {
  const { reg } = await open(page);
  await expect(waiting(page).locator(':scope > li')).toHaveCount(2);
  await expect(page.getByText('Nobody has been called yet.')).toBeVisible();

  const form = page.getByRole('form', { name: 'Give a token' });
  await form.getByRole('searchbox', { name: 'Find the patient' }).fill('Prakash');
  await form.getByRole('button', { name: 'Choose Prakash Gulhane' }).click();
  await form.getByRole('checkbox', { name: /^Emergency/ }).check();
  await expectAccessible(page, 'queue with token form');
  await form.getByRole('button', { name: 'Give token' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Token 3 given.' })).toBeVisible();
  const post = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/queue/tokens')!;
  expect(post.postDataJSON()).toMatchObject({ patientId: 'p-1', emergency: true, tellPatient: true });
  await expect(waiting(page).locator(':scope > li').first()).toContainText('Prakash Gulhane');
  await expect(waiting(page).locator(':scope > li').first()).toContainText('Emergency');

  await page.getByRole('button', { name: 'Call next' }).click();
  const now = page.locator('.now-serving');
  await expect(now).toContainText('Prakash Gulhane');
  const next = reg.requests.filter((r) => new URL(r.url()).pathname === '/api/queue/next').at(-1)!;
  expect(next.postDataJSON()).toMatchObject({ version: expect.any(Number) });
  await page.getByRole('button', { name: 'Call next' }).click();
  await expect(now).toContainText('Vandana Gulhane');
  await page.getByRole('button', { name: 'Back: undo last call' }).click();
  await expect(now).toContainText('Prakash Gulhane');

  await page.getByRole('button', { name: 'Patient not here' }).click();
  await expect(now).toContainText('Vandana Gulhane');
  await expect(waiting(page)).toContainText('Missed turn, put back');

  await page.getByRole('button', { name: 'Remove from queue Token 2' }).click();
  const rm = page.getByRole('form', { name: 'Remove from queue Token 2' });
  await rm.getByRole('button', { name: 'Remove from queue' }).click();
  await expect(rm.getByRole('alert')).toHaveText('Give a reason.');
  await rm.getByLabel(/^Why\?/).fill('Went home');
  await rm.getByRole('button', { name: 'Remove from queue' }).click();
  await expect(waiting(page)).not.toContainText('Sunanda Wankhede');
});

test('call by number, restart numbering, doctor late', async ({ page }) => {
  const { reg } = await open(page);
  await page.getByText(/^More: call by number/).click();
  const jump = page.getByRole('form', { name: 'Call token number' });
  await jump.getByLabel('Call token number').fill('abc');
  await jump.getByRole('button', { name: 'Call this token' }).click();
  await expect(jump.getByRole('alert')).toHaveText('Enter a number from 1 to 9999.');
  await jump.getByLabel('Call token number').fill('2');
  await jump.getByRole('button', { name: 'Call this token' }).click();
  await expect(page.locator('.now-serving')).toContainText('Sunanda Wankhede');

  const restart = page.getByRole('form', { name: 'Restart token numbers from' });
  await restart.getByLabel('Restart token numbers from').fill('1');
  await restart.getByRole('button', { name: 'Restart numbering' }).click();
  await expect(page.getByRole('alert')).toHaveText('That number was already given in this session. Choose another.');
  await restart.getByLabel('Restart token numbers from').fill('100');
  await restart.getByRole('button', { name: 'Restart numbering' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Next token number: 100' })).toBeVisible();
  await expect(page.getByText(/Next token number: 100 ·/)).toBeVisible();

  const late = page.getByRole('form', { name: 'Doctor running late by (minutes)' });
  await late.getByLabel('Doctor running late by (minutes)').fill('30');
  await late.getByRole('button', { name: 'Save delay' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Delay saved. Patients told: 1.' })).toBeVisible();
  await expect(page.getByRole('note')).toHaveText('Doctor running about 30 minutes late.');
  const body = reg.requests.find((r) => new URL(r.url()).pathname === '/api/queue/late')!.postDataJSON();
  expect(body).toMatchObject({ minutes: 30, tellPatients: true });
  await expectAccessible(page, 'queue more actions');
});

test('another desk calls the next patient: the screen follows live; a stale press is refused and refreshed', async ({ page }) => {
  const { reg, key } = await open(page);
  await expect(page.getByText('Nobody has been called yet.')).toBeVisible();
  reg.bump(key);                                       // another desk calls Vandana
  await expect(page.locator('.now-serving')).toContainText('Vandana Gulhane', { timeout: 10_000 });
  // a press based on an old version is refused and the queue reloads
  await page.route('**/api/queue/next', (route) => route.fulfill({ status: 422, contentType: 'application/problem+json',
    json: { status: 422, code: 'queue-changed', detail: 'changed', title: 'Cannot do this' } }));
  await page.getByRole('button', { name: 'Call next' }).click();
  await expect(page.getByRole('alert')).toHaveText(/changed on another screen/);
});

test('the queue screen is accessible in Marathi', async ({ page }) => {
  await open(page);
  await page.getByLabel('Language').selectOption('mr');
  await expect(page.getByRole('button', { name: 'पुढच्याला बोलवा' })).toBeVisible();
  await expectAccessible(page, 'queue in Marathi');
});

test('after a branch switch the very first request already carries the new branch', async ({ page }) => {
  const { sched } = await open(page);
  const before = sched.requests.length;
  await page.getByLabel('Branch', { exact: true }).selectOption({ label: BRANCH_RAJAPETH.name });
  await expect.poll(() => sched.requests.length).toBeGreaterThan(before);
  const first = sched.requests.slice(before).find((r) => new URL(r.url()).pathname === '/api/sessions')!;
  expect(first.headers()['x-facility-id']).toBe(BRANCH_RAJAPETH.id);
});
