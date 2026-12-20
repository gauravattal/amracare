// DEV-046: an admin gives a device code, a desk registers its browser with it, a removed device wipes what AmraCare
// keeps in it and signs out within a minute, and a hospital can require registered devices.
import { expect, test, type Page, type Request } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'STAFF_MANAGE', 'DEVICE_MANAGE'] };
const CRED = '01a29381-4d61-7673-8e65-b8cc22909f74.' + 'S'.repeat(43);

/** The pretend server's devices: `me` answers this browser's check; the rest is the admin's list. */
async function fakeDevices(page: Page, me: () => object) {
  const reqs: Request[] = [];
  let required = false;
  const devices = [{ id: 'd-1', facilityId: 'f', name: 'Front desk PC 1', kind: 'COUNTER', state: 'ACTIVE', registeredAt: '2027-03-01T05:00:00Z', registeredName: 'Ajay',
    lastSeenAt: '2027-03-10T05:00:00Z', lastSeenName: 'Rita' }];
  await page.route(/\/api\/devices(\/|$)/, async (route) => {
    const req = route.request();
    reqs.push(req);
    const path = new URL(req.url()).pathname;
    if (path === '/api/devices/me') return route.fulfill({ json: me() });
    if (path === '/api/devices/me/wiped') return route.fulfill({ json: { state: 'REVOKED', required: false, wipe: false } });
    if (path === '/api/devices/register') {
      if (req.postDataJSON().code !== 'ABCDEFGH') return route.fulfill({ status: 422, json: { status: 422, code: 'device-code-wrong' } });
      return route.fulfill({ json: { deviceId: CRED.split('.')[0], credential: CRED, name: 'Front desk PC 2', kind: 'COUNTER', facilityId: 'f' } });
    }
    if (path === '/api/devices/codes') return route.fulfill({ json: { code: 'ABCD-EFGH', expiresAt: '2027-03-10T05:10:00Z', name: req.postDataJSON().name, kind: 'COUNTER' } });
    if (path === '/api/devices/settings') { if (req.method() === 'PUT') required = req.postDataJSON().required; return route.fulfill({ json: { required } }); }
    if (path === '/api/devices/d-1/revoke') {
      Object.assign(devices[0], { state: 'REVOKED', revokedAt: '2027-03-10T06:00:00Z', revokedName: 'Ajay', revokeReason: req.postDataJSON().reason });
      return route.fulfill({ json: devices[0] });
    }
    return route.fulfill({ json: devices });
  });
  return reqs;
}

test('the admin gives a code, removes a device and requires registered devices', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (route) => route.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (route) => route.fulfill({ json: [] }));
  const reqs = await fakeDevices(page, () => ({ state: 'NONE', required: false, wipe: false }));
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Devices' });
  const add = panel.getByRole('group', { name: 'Register a new device' });
  await add.getByRole('button', { name: 'Get a code' }).click();
  await expect(panel.getByRole('alert')).toHaveText('Give the device a name, like Front desk PC 1.');
  await add.getByLabel('Name').fill('Front desk PC 2');
  await add.getByLabel('Kind').selectOption('Counter computer');
  await add.getByRole('button', { name: 'Get a code' }).click();
  await expect(add.getByRole('status')).toContainText('ABCD-EFGH');
  expect(reqs.find((r) => r.url().endsWith('/api/devices/codes'))!.postDataJSON()).toEqual({ name: 'Front desk PC 2', kind: 'COUNTER' });
  await expectAccessible(page, 'devices');

  const list = panel.getByRole('list', { name: 'Registered devices' });
  await expect(list).toContainText('Front desk PC 1 · Counter computer · last used');
  await list.getByRole('button', { name: 'Remove and wipe Front desk PC 1' }).click();
  await expect(list.getByRole('alert')).toHaveText('Write a reason.');
  await list.getByLabel('Why remove').fill('Stolen');
  await list.getByRole('button', { name: 'Remove and wipe Front desk PC 1' }).click();
  await expect(panel.getByText('Front desk PC 1 was removed.', { exact: false })).toBeVisible();
  await expect(list).toContainText('(Stolen); wipes when it next goes online');

  await panel.getByRole('checkbox', { name: 'Staff may use AmraCare only on registered devices' }).check();
  await expect.poll(() => reqs.some((r) => r.method() === 'PUT' && r.postDataJSON()?.required === true)).toBe(true);
});

test('a desk registers its browser with the code; later calls carry the device', async ({ page }) => {
  await fakeKeycloak(page);
  let state = 'NONE';
  const reqs = await fakeDevices(page, () => (state === 'NONE' ? { state, required: false, wipe: false } : { state, deviceId: 'x', name: 'Front desk PC 2', required: false, wipe: false }));
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'This device' });
  await panel.getByLabel('Device code').fill('abc');
  await panel.getByRole('button', { name: 'Register this device' }).click();
  await expect(panel.getByRole('alert')).toHaveText('Type the 8-letter code, like ABCD-EFGH.');
  await panel.getByLabel('Device code').fill('zzzz-zzzz');
  await panel.getByRole('button', { name: 'Register this device' }).click();
  await expect(panel.getByRole('alert')).toHaveText('That code is not right. Ask the admin for a new one.');
  state = 'ACTIVE';
  await panel.getByLabel('Device code').fill('abcd efgh');
  await panel.getByRole('button', { name: 'Register this device' }).click();
  await expect(page.getByText('This device is registered as Front desk PC 2.')).toBeVisible();
  expect(await page.evaluate(() => localStorage.getItem('amracare.device'))).toBe(CRED);
  const after = reqs.filter((r) => r.url().endsWith('/api/devices/me')).at(-1)!;
  expect(await after.headerValue('X-Device')).toBe(CRED);
  await expectAccessible(page, 'this device');
});

test('a removed device wipes its data and signs out within a minute', async ({ page }) => {
  await page.clock.install();
  await page.addInitScript((c) => {
    if (!sessionStorage.getItem('seeded')) { localStorage.setItem('amracare.device', c); localStorage.setItem('offline-note', 'kept offline'); sessionStorage.setItem('seeded', '1'); }
  }, CRED);
  await fakeKeycloak(page);
  let removed = false;
  const reqs = await fakeDevices(page, () => (removed ? { state: 'REVOKED', deviceId: 'x', name: 'Front desk PC 2', required: false, wipe: true }
    : { state: 'ACTIVE', deviceId: 'x', name: 'Front desk PC 2', required: false, wipe: false }));
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('This device is registered as Front desk PC 2.')).toBeVisible();
  await page.evaluate(() => new Promise<void>((done) => { const r = indexedDB.open('amracare-offline'); r.onsuccess = () => { r.result.close(); done(); }; }));
  removed = true;   // the admin removes it
  await page.clock.fastForward(31_000);
  await expect(page.getByText("This device was removed by the hospital. AmraCare's data on it has been deleted and you were signed out.")).toBeVisible();
  expect(reqs.some((r) => r.url().endsWith('/api/devices/me/wiped'))).toBe(true);
  expect(await page.evaluate(() => [localStorage.getItem('amracare.device'), localStorage.getItem('offline-note')])).toEqual([null, null]);
  expect(await page.evaluate(async () => (await indexedDB.databases()).map((d) => d.name))).not.toContain('amracare-offline');
});

test('when the hospital requires registered devices, an unregistered browser sees only the registration', async ({ page }) => {
  await fakeKeycloak(page);
  await fakeDevices(page, () => ({ state: 'NONE', required: true, wipe: false }));
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'This device' });
  await expect(panel).toContainText('This hospital lets staff use AmraCare only on registered devices.');
  await expect(page.locator('.tiles')).toHaveCount(0);
  await expectAccessible(page, 'registration required');
});
