// DEV-020: an owner works through "Set up your hospital": hospital details, a branch's address, a new branch,
// departments, and the steps on other screens with their starter lists.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_MAIN, fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'SCHEDULE_READ', 'SCHEDULE_MANAGE', 'STAFF_MANAGE'],
  facilityIds: [BRANCH_MAIN.id], facilities: [BRANCH_MAIN] };

test('the owner sets up the hospital from the checklist', async ({ page }) => {
  await fakeKeycloak(page, OWNER, 'Omkar Deshmukh');
  const state = { hospital: false, departments: [] as { id: string; name: string; active: boolean; doctors: number }[], charges: 0 };
  const branches: Record<string, unknown>[] = [{ id: BRANCH_MAIN.id, name: 'Main hospital', beds: 0, active: true, mrnPrefix: 'SAI1' }];
  const sent: Record<string, unknown> = {};
  await page.route('**/api/setup', (r) => r.fulfill({ json: {
    hospital: 'Shree Sai Clinic', code: 'shreesai', required: 6,
    done: [state.hospital, state.departments.length > 0, state.charges > 0].filter(Boolean).length,
    steps: [
      { key: 'hospital', done: state.hospital, count: branches.length, optional: false },
      { key: 'departments', done: state.departments.length > 0, count: state.departments.length, optional: false },
      { key: 'doctors', done: false, count: 0, optional: false }, { key: 'schedules', done: false, count: 0, optional: false },
      { key: 'prices', done: state.charges > 0, count: state.charges, optional: false }, { key: 'messages', done: false, count: 0, optional: false },
      { key: 'staff', done: false, count: 1, optional: true }, { key: 'medicines', done: false, count: 0, optional: true },
      { key: 'lab', done: false, count: 0, optional: true }, { key: 'privacy', done: false, count: 0, optional: true },
    ] } }));
  await page.route('**/api/setup/hospital', (r) => {
    if (r.request().method() === 'PUT') sent.hospital = r.request().postDataJSON();
    return r.fulfill({ json: { name: 'Shree Sai Clinic', code: 'shreesai', city: 'Amravati', kind: 'CLINIC', phone: sent.hospital ? '+917212551234' : null } });
  });
  await page.route(/\/api\/setup\/branches(\/|$)/, async (r) => {
    const req = r.request();
    if (req.method() === 'GET') return r.fulfill({ json: branches });
    const body = req.postDataJSON() as Record<string, unknown>;
    if (req.method() === 'PUT') {
      sent.branch = body;
      if (body.gstin === '123') return r.fulfill({ status: 422, json: { status: 422, code: 'bad-gstin' } });
      Object.assign(branches[0], body); state.hospital = true;
      return r.fulfill({ json: branches[0] });
    }
    sent.newBranch = body;
    if (body.mrnPrefix === 'SAI1') return r.fulfill({ status: 422, json: { status: 422, code: 'prefix-in-use' } });
    const b = { id: 'b2', name: body.name, address: body.address, beds: body.beds, active: true, mrnPrefix: body.mrnPrefix };
    branches.push(b);
    return r.fulfill({ json: { branch: b, loginsUpdated: 1 } });
  });
  await page.route(/\/api\/departments(\/|$)/, async (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: state.departments });
    const d = { id: `d${state.departments.length + 1}`, name: (r.request().postDataJSON() as { name: string }).name, active: true, doctors: 0 };
    state.departments.push(d);
    return r.fulfill({ json: d });
  });
  await page.route('**/api/charge-items/starter', (r) => { state.charges = 12; return r.fulfill({ json: { added: 12, skipped: 0 } }); });

  await page.goto('/setup');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Set up your hospital' })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'steps done' })).toHaveText('0 of 6 steps done');
  await expect(page.getByText('Short name: shreesai')).toBeVisible();

  const hospital = page.getByRole('form', { name: 'Hospital and branches' });
  await hospital.getByLabel('Kind').selectOption('NURSING_HOME');
  await hospital.getByLabel('Hospital phone').fill('0721 2551234');
  await hospital.getByRole('button', { name: 'Save hospital details' }).click();
  await expect(hospital.getByRole('status')).toHaveText('Saved.');
  expect(sent.hospital).toEqual({ name: 'Shree Sai Clinic', city: 'Amravati', kind: 'NURSING_HOME', phone: '0721 2551234' });

  // the branch without an address opens by itself
  const branch = page.getByRole('form', { name: 'Details of Main hospital' });
  await branch.getByLabel('Address').fill('Near Rajkamal Chowk, Amravati');
  await branch.getByLabel('Branch phone').fill('9822012345');
  await branch.getByLabel('GSTIN (if registered)').fill('123');
  await branch.getByRole('button', { name: 'Save branch' }).click();
  await expect(branch.getByRole('alert')).toContainText('A GSTIN is 15 letters and digits');
  await branch.getByLabel('GSTIN (if registered)').fill('');
  await branch.getByRole('button', { name: 'Save branch' }).click();
  await expect(page.getByRole('list', { name: 'Branches' })).toContainText('Near Rajkamal Chowk');
  await expect(page.getByRole('status').filter({ hasText: 'steps done' })).toHaveText('1 of 6 steps done');

  await page.getByRole('button', { name: 'Add a branch' }).click();
  const add = page.getByRole('form', { name: 'Add a branch' });
  await add.getByLabel('Branch name').fill('Badnera clinic');
  await add.getByLabel('Patient-number prefix').fill('sai1');
  await add.getByRole('button', { name: 'Add a branch' }).click();
  await expect(add.getByRole('alert')).toHaveText('Another branch uses this prefix. Choose another.');
  await add.getByLabel('Patient-number prefix').fill('sai2');
  await add.getByRole('button', { name: 'Add a branch' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Branch added' })).toContainText('after signing in again');
  expect(sent.newBranch).toMatchObject({ name: 'Badnera clinic', mrnPrefix: 'SAI2' });
  await expect(page.getByRole('list', { name: 'Branches' })).toContainText('patient numbers SAI2/');

  const dept = page.getByRole('form', { name: 'Add department' });
  await dept.getByLabel('Department name').fill('General Medicine');
  await dept.getByRole('button', { name: 'Add department' }).click();
  await expect(page.getByRole('list', { name: 'Departments' })).toContainText('General Medicine');

  const next = page.getByRole('region', { name: 'Next steps' });
  await next.getByRole('button', { name: 'Add the starter list Fees and price list' }).click();
  await expect(next.getByRole('listitem').filter({ hasText: 'Fees and price list' })).toContainText('12 so far');
  await expect(page.getByRole('status').filter({ hasText: 'steps done' })).toHaveText('3 of 6 steps done');
  await expectAccessible(page, 'setup');
  await next.getByRole('button', { name: 'Open OPD timings' }).click();
  await expect(page).toHaveURL(/\/schedules$/);
});
