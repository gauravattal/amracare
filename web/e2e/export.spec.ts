// DEV-049 (EC-69): an owner sets the alert mobile, asks for an export with a reason, downloads the watermarked file
// once, and sees every export in the list; the server's refusals are explained.
import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'DATA_EXPORT'] };
const CSV = '\uFEFF# CONFIDENTIAL patient data of Hospital A. Do not share, forward or upload it.\r\n"patient_number","full_name","export_ref"\r\n"SSH1-1","Sunita Patil","K7QM9XDA-1"\r\n';

test('the owner sets the alert mobile, asks for an export with a reason and downloads it once', async ({ page }) => {
  await fakeKeycloak(page, OWNER, 'Omkar Deshmukh');
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  let settings: Record<string, unknown> = { configured: false };
  const saves: unknown[] = [], asks: unknown[] = [];
  const exports: Record<string, unknown>[] = [{
    id: 'old', ref: 'AB23CD45', kind: 'PATIENTS', withContact: true, reason: 'Moving to the new lab system', createdAt: '2026-12-01T05:00:00Z',
    createdName: 'Omkar Deshmukh', expiresAt: '2026-12-01T05:15:00Z', alertPhoneEnd: '1111', downloadedAt: '2026-12-01T05:02:00Z',
    rowCount: 1520, fileSha256: 'ab'.repeat(32), state: 'DOWNLOADED', mine: true,
  }];
  let downloads = 0;
  await page.route(/\/api\/exports(\/|$|\?)/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (path === '/api/exports/settings') {
      if (req.method() === 'GET') return r.fulfill({ json: settings });
      const body = req.postDataJSON() as { alertName: string; alertPhone: string; alertLang: string };
      saves.push(body);
      if (body.alertPhone.length !== 10) return r.fulfill({ status: 422, json: { status: 422, code: 'bad-phone' } });
      settings = { configured: true, alertName: body.alertName, alertPhone: `+91${body.alertPhone}`, alertLang: body.alertLang };
      return r.fulfill({ json: settings });
    }
    if (path.endsWith('/file')) {
      downloads++;
      if (downloads > 1) return r.fulfill({ status: 403, json: { status: 403, code: 'export-downloaded' } });
      exports[0] = { ...exports[0], state: 'DOWNLOADED', rowCount: 1, downloadedAt: '2026-12-21T05:01:00Z' };
      return r.fulfill({ body: CSV, headers: { 'Content-Type': 'text/csv; charset=utf-8' } });
    }
    if (req.method() === 'GET') return r.fulfill({ json: exports });
    const body = req.postDataJSON() as Record<string, unknown>;
    asks.push(body);
    const e = { id: 'new', ref: 'K7QM9XDA', kind: 'PATIENTS', withContact: body.withContact, branchId: body.branchId, branchName: 'Main hospital',
      reason: body.reason, createdAt: '2026-12-21T05:00:00Z', createdName: 'Omkar Deshmukh', expiresAt: '2026-12-21T05:15:00Z',
      alertPhoneEnd: '4567', state: 'READY', mine: true };
    exports.unshift(e);
    return r.fulfill({ json: e });
  });

  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'Export patient data' });
  await expect(section).toContainText('Only owners can do this');
  await expect(section.getByRole('form', { name: 'Ask for the export' })).toHaveCount(0);   // not before the alert mobile is set

  const alert = section.getByRole('form', { name: 'Mobile for export alerts' });
  await alert.getByRole('button', { name: 'Save the alert mobile' }).click();
  await expect(alert.getByRole('alert')).toHaveText('Write whose mobile this is.');
  await alert.getByLabel('Name').fill('Dr Omkar Deshmukh');
  await alert.getByLabel('Mobile number').fill('98220');
  await alert.getByRole('button', { name: 'Save the alert mobile' }).click();
  await expect(alert.getByRole('alert')).toHaveText('Enter a 10-digit Indian mobile number.');
  await alert.getByLabel('Mobile number').fill('9822034567');
  await alert.getByLabel('Language of the alert').selectOption('mr');
  await alert.getByRole('button', { name: 'Save the alert mobile' }).click();
  await expect(section).toContainText('Export alerts go to Dr Omkar Deshmukh, +919822034567.');
  expect(saves.at(-1)).toEqual({ alertName: 'Dr Omkar Deshmukh', alertPhone: '9822034567', alertLang: 'mr' });

  const form = section.getByRole('form', { name: 'Ask for the export' });
  await form.getByRole('button', { name: 'Ask for the export' }).click();
  await expect(form.getByRole('alert')).toHaveText('Write why the data is needed, in at least 10 letters.');
  await form.getByLabel('Which patients').selectOption({ label: 'Registered at Main hospital' });
  await form.getByLabel('Include mobile numbers and locality').check();
  await form.getByLabel(/Why is this needed/).fill('Moving appointments to the new call centre');
  await form.getByRole('button', { name: 'Ask for the export' }).click();
  expect(asks).toHaveLength(1);
  expect(asks[0]).toMatchObject({ kind: 'PATIENTS', withContact: true, reason: 'Moving appointments to the new call centre' });
  expect((asks[0] as { branchId: string }).branchId).toBeTruthy();

  const ready = section.getByRole('region', { name: 'Export K7QM9XDA is ready' });
  await expect(ready).toContainText('An alert has gone to the mobile ending 4567');
  await expectAccessible(page, 'data export');
  const [download] = await Promise.all([page.waitForEvent('download'), ready.getByRole('button', { name: 'Download the file' }).click()]);
  expect(download.suggestedFilename()).toBe('amracare-patients-K7QM9XDA.csv');
  expect(readFileSync((await download.path())!, 'utf8')).toContain('"K7QM9XDA-1"');
  await expect(section.getByRole('region', { name: 'Export K7QM9XDA is ready' })).toHaveCount(0);
  const rows = section.getByRole('table', { name: 'Exports' }).getByRole('row');
  await expect(rows.nth(1)).toContainText('K7QM9XDA');
  await expect(rows.nth(1)).toContainText('Downloaded, 1 rows');
  await expect(rows.nth(2)).toContainText('Downloaded, 1520 rows');
  await expect(rows.nth(2)).toContainText('All branches, with mobile numbers');
});

test('the export panel is for owners only', async ({ page }) => {
  await fakeKeycloak(page, { ...OWNER, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE'] }, 'Ajay Admin');
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Messages to patients' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Export patient data' })).toHaveCount(0);
});
