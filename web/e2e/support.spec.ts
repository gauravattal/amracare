// DEV-048 (EC-68): the owner lets AmraCare support in for a few hours and sees what it looked at; support enters the
// owner's code on its console and looks, read-only, until the access ends.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'SUPPORT_GRANT', 'REPORTS_VIEW'] };
const OPS = { ...RECEPTION, userId: 'olga', roles: ['platform-ops'], permissions: ['OPS_MANAGE'], facilityIds: [], facilities: [] };

test('the owner gives support a time-limited code, sees what it looked at, and ends it', async ({ page }) => {
  await fakeKeycloak(page, OWNER, 'Omkar Deshmukh');
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  const grants: Record<string, unknown>[] = [{
    id: 'old', reason: 'SMS not going', scope: 'SYSTEM', createdAt: '2026-12-10T05:00:00Z', createdName: 'Omkar Deshmukh',
    endsAt: '2026-12-10T09:00:00Z', claimedAt: '2026-12-10T05:05:00Z', claimedName: 'Olga (AmraCare)', lastUsedAt: '2026-12-10T05:20:00Z', state: 'ENDED',
  }];
  const posts: unknown[] = [];
  await page.route(/\/api\/support\/grants(\/|$)/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (path.endsWith('/activity')) return r.fulfill({ json: [
      { at: '2026-12-10T05:20:00Z', engineer: 'Olga (AmraCare)', action: 'support.viewed_patients', details: { grant: 'old', query: 'TA1-0042' } },
      { at: '2026-12-10T05:06:00Z', engineer: 'Olga (AmraCare)', action: 'support.viewed_messages', details: { grant: 'old' } },
      { at: '2026-12-10T05:05:00Z', engineer: 'Olga (AmraCare)', action: 'support.session_started', details: { grant: 'old' } },
    ] });
    if (req.method() === 'GET') return r.fulfill({ json: grants });
    if (path === '/api/support/grants') {
      const body = req.postDataJSON() as { reason: string; scope: string; hours: number };
      posts.push(body);
      const g = { id: 'new', reason: body.reason, scope: body.scope, createdAt: '2026-12-21T05:00:00Z', createdName: 'Omkar Deshmukh', endsAt: '2026-12-21T13:00:00Z', state: 'ACTIVE' };
      grants.unshift(g);
      return r.fulfill({ json: { grant: g, code: 'K7QM-9XDA-3H5P' } });
    }
    grants[0] = { ...grants[0], revokedAt: '2026-12-21T05:30:00Z', state: 'REVOKED' };
    return r.fulfill({ json: grants[0] });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'AmraCare support access' });
  await expect(section).toContainText('They can only look');

  // what support did last time, as the hospital's log has it
  const list = section.getByRole('list', { name: 'AmraCare support access' });
  await list.getByRole('button', { name: 'What support looked at SMS not going' }).click();
  const seen = list.getByRole('table', { name: 'What support looked at: SMS not going' });
  await expect(seen.getByRole('row')).toHaveCount(4);
  await expect(seen).toContainText('Searched for a patient — “TA1-0042”');
  await expect(seen).toContainText('Olga (AmraCare)');

  const form = page.getByRole('form', { name: 'Give support access' });
  await form.getByRole('button', { name: 'Give support access' }).click();
  await expect(form.getByRole('alert')).toContainText('Write the problem in a few words');
  await form.getByLabel('What should support fix? (the problem or ticket)').fill('Bills print twice at Rajapeth');
  await form.getByLabel('For how long').selectOption('8');
  await form.getByRole('radio', { name: /Also look patients up/ }).check();
  await form.getByRole('button', { name: 'Give support access' }).click();
  expect(posts).toEqual([{ reason: 'Bills print twice at Rajapeth', hours: 8, scope: 'PATIENTS' }]);
  const code = page.getByRole('region', { name: 'Code for AmraCare support' });
  await expect(code.getByLabel('Code')).toHaveValue('K7QM-9XDA-3H5P');
  await expect(code).toContainText('it is shown only once');
  await expect(page.getByRole('form', { name: 'Give support access' })).toHaveCount(0);   // one access at a time
  await expectAccessible(page, 'support access');

  await expect(list.getByRole('listitem').first()).toContainText('waiting for support');
  await list.getByRole('button', { name: 'End access Bills print twice at Rajapeth' }).click();
  await list.getByRole('button', { name: 'Yes, end it now Bills print twice at Rajapeth' }).click();
  await expect(list.getByRole('listitem').first()).toContainText('Ended by you');
  await expect(page.getByRole('region', { name: 'Code for AmraCare support' })).toHaveCount(0);
  await expect(page.getByRole('form', { name: 'Give support access' })).toBeVisible();
});

test('support enters the code and looks read-only until the access ends', async ({ page }) => {
  await fakeKeycloak(page, OPS, 'Olga Pinto');
  const session = { grantId: 'g1', hospital: 'Hospital A', reason: 'Bills print twice', scope: 'SYSTEM', endsAt: '2026-12-21T13:00:00Z' };
  let claimed = false, ended = false;
  const claims: unknown[] = [];
  await page.route('**/api/platform/login-deletions', (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/support\/console\//, async (r) => {
    const path = new URL(r.request().url()).pathname;
    if (path.endsWith('/claim')) {
      claims.push(r.request().postDataJSON());
      const { code } = r.request().postDataJSON() as { code: string };
      if (code !== 'k7qm 9xda 3h5p') return r.fulfill({ status: 403, json: { status: 403, code: 'support-code-wrong', title: 'Refused' } });
      claimed = true; return r.fulfill({ json: session });
    }
    if (path.endsWith('/sessions')) return r.fulfill({ json: claimed ? [session] : [] });
    if (ended) return r.fulfill({ status: 403, json: { status: 403, code: 'support-ended', title: 'Refused' } });
    if (path.endsWith('/overview')) return r.fulfill({ json: {
      hospital: 'Hospital A', branches: ['Main', 'Rajapeth'], patients: 1520, devices: [{ name: 'ACTIVE', count: 4 }], tokensToday: 37,
      appointmentsNext7Days: 64, billsLast7Days: 410, numberSeries: [{ name: 'bill (TB1)', count: 2210 }],
      settings: { messagesWithoutApp: 'SMS', registeredDevicesRequired: 'true' } } });
    if (path.endsWith('/messages')) return r.fulfill({ json: {
      byStatus: [{ name: 'sent', count: 300 }, { name: 'failed', count: 2 }],
      recentFailures: [{ at: '2026-12-21T04:00:00Z', template: 'opd.token_live', status: 'failed', channel: 'SMS', error: 'DLT template not approved', phoneEnd: '…1112' }] } });
    return r.fulfill({ json: [] });
  });
  await page.goto('/ops');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Support console' })).toBeVisible();
  await expect(page.getByText('None. Enter a code from a hospital owner.')).toBeVisible();
  const form = page.getByRole('form', { name: 'Open with code' });
  await form.getByLabel("Code from the hospital's owner").fill('AAAA-BBBB-CCCC');
  await form.getByRole('button', { name: 'Open with code' }).click();
  await expect(form.getByRole('alert')).toHaveText('That code is not right. It has 12 letters and digits.');
  await form.getByLabel("Code from the hospital's owner").fill('k7qm 9xda 3h5p');
  await form.getByRole('button', { name: 'Open with code' }).click();

  await expect(page.getByRole('heading', { name: 'Hospital A' })).toBeVisible();
  await expect(page.getByText("Everything you open is written in this hospital's log")).toBeVisible();
  const facts = page.getByRole('definition');
  await expect(facts.filter({ hasText: '1520' })).toHaveCount(1);
  await expect(page.getByRole('button', { name: 'Find a patient' })).toHaveCount(0);       // the owner did not allow patient lookup
  await expectAccessible(page, 'support console');
  await page.getByRole('button', { name: 'Messages' }).click();
  await expect(page.getByRole('table', { name: 'Messages that did not go, last 7 days' })).toContainText('DLT template not approved');

  // the owner ends it: the next view says so and shows nothing
  ended = true;
  await page.getByRole('button', { name: 'Recent actions' }).click();
  await expect(page.getByRole('alert')).toContainText("The hospital's approval has ended.");
  await expect(page.getByRole('table')).toHaveCount(0);
  expect(claims).toHaveLength(2);
});

test('DEV-090: operations see patients asking to delete their login and mark one done', async ({ page }) => {
  await fakeKeycloak(page, OPS, 'Olga Ops');
  let rows = [{ id: 'd1', phone: '+919807212345', reason: 'I changed my number', requestedAt: '2026-12-20T04:30:00Z' }];
  let marked: unknown = null;
  await page.route('**/api/support/console/sessions', (r) => r.fulfill({ json: [] }));
  await page.route('**/api/platform/login-deletions', (r) => r.fulfill({ json: rows }));
  await page.route('**/api/platform/login-deletions/d1/done', (r) => {
    marked = r.request().postDataJSON();
    rows = [{ ...rows[0], doneAt: '2026-12-21T04:30:00Z', doneName: 'Olga Ops' } as never];
    return r.fulfill({ json: rows[0] });
  });
  await page.goto('/ops');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const list = page.getByRole('list', { name: 'Patients asking to delete their login' });
  await expect(list).toContainText('+919807212345');
  await expect(list).toContainText('I changed my number');
  await expectAccessible(page, 'login deletions');
  await list.getByRole('button', { name: 'Login deleted: mark done +919807212345' }).click();
  await expect(page.getByText('No open requests.')).toBeVisible();
  expect(marked).toEqual({ note: 'Keycloak user deleted' });
});
