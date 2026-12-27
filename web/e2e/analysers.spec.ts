// DEV-096 lab analysers in the browser (handbook 9bl): the admin adds an analyser and copies its key once; the lab
// desk sees each test's sample id, and attaches a result whose sample id matched nothing.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakeLab } from './fake-lab';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'DRUG_MANAGE', 'LAB_MANAGE'] };

test('the admin adds a Mindray analyser and sees its key once', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await fakeLab(page);
  let list: Json[] = [];
  let sent: Json | null = null;
  await page.route('**/api/lab-analysers', (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: list });
    sent = r.request().postDataJSON() as Json;
    const a = { id: 'an1', ...sent, active: true, createdAt: '2026-12-27T05:00:00Z', createdName: 'Ajay Admin' };
    list = [a];
    return r.fulfill({ json: { analyser: a, key: 'an_abcdefghijklmnopqrstuvwxyz012345' } });
  });
  await page.route('**/api/lab-analysers/an1/off', (r) => { list = [{ ...list[0], active: false }]; return r.fulfill({ json: list[0] }); });
  await page.goto('/lab');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const form = page.getByRole('form', { name: 'Add an analyser' });
  await form.getByLabel('Name').fill('Haematology');
  await form.getByLabel('Make and model').fill('Mindray BC-5150');
  await form.getByLabel('Sends by').selectOption('HL7');
  await form.getByRole('button', { name: 'Add an analyser' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Key for Haematology' })).toContainText('an_abcdefghijklmnopqrstuvwxyz012345');
  expect(sent).toEqual({ name: 'Haematology', model: 'Mindray BC-5150', protocol: 'HL7' });
  const analysers = page.getByRole('list', { name: 'Analysers' });
  await expect(analysers).toContainText('Haematology · Mindray BC-5150 · HL7');
  await expect(analysers).toContainText('nothing received yet');
  await expectAccessible(page, 'analysers');
  await analysers.getByRole('button', { name: 'Switch off Haematology' }).click();
  await expect(analysers).toContainText('switched off');
});

test('the lab desk sees sample ids and attaches a result that matched nothing', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await fakeLab(page);
  let waiting: Json[] = [{ id: 's1', analyser: 'Haematology', receivedAt: '2026-12-27T05:10:00Z', sampleId: 'FFFFFFFFFF',
    values: [{ code: 'HGB', name: 'HGB', value: '10.2', units: 'g/dL', range: '12-16', flag: 'L' }, { code: 'WBC', name: 'WBC', value: '7.1', units: '10*3/uL', flag: '' }] }];
  let attached: Json | null = null;
  await page.route('**/api/lab-analysers/unmatched', (r) => r.fulfill({ json: waiting }));
  await page.route('**/api/lab-analysers/unmatched/s1/attach', (r) => {
    attached = r.request().postDataJSON() as Json;
    if (attached.sampleId !== 'b2c3d4e5f6') return r.fulfill({ status: 422, json: { status: 422, code: 'sample-not-found', detail: 'x' } });
    waiting = [];
    return r.fulfill({ json: {} });
  });
  await page.goto('/lab');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('list', { name: /^Tests waiting for results/ })).toContainText('Sample id B2C3D4E5F6');
  const panel = page.getByRole('region', { name: 'Results from analysers to attach (1)' });
  await expect(panel).toContainText('Sample id sent: FFFFFFFFFF');
  await expect(panel).toContainText('HGB 10.2 g/dL (L); WBC 7.1 10*3/uL');
  await panel.getByRole('button', { name: 'Attach FFFFFFFFFF' }).click();
  const form = page.getByRole('form', { name: 'Attach the result sent as FFFFFFFFFF' });
  await form.getByLabel('Sample id of the right test').fill('ABABABABAB');
  await form.getByRole('button', { name: 'Attach' }).click();
  await expect(form.getByRole('alert')).toHaveText('No open test at this branch has that sample id.');
  await expectAccessible(page, 'unmatched results');
  await form.getByLabel('Sample id of the right test').fill('b2c3d4e5f6');
  await form.getByRole('button', { name: 'Attach' }).click();
  await expect(page.getByText('Attached to the test with sample id B2C3D4E5F6. The doctor reviews it as usual.')).toBeVisible();
});
