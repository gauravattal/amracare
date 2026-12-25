// DEV-050 Ward & nursing: the bed board shows free, occupied, discharge-due, cleaning and blocked beds; a nurse marks
// a cleaned bed free and blocks a bed with a reason; an admin adds a bed class, a ward and a range of beds.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, NURSE, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

type Bed = Record<string, unknown> & { id: string; code: string; status: string; boardState: string; version: number };
function bed(code: string, status: string, boardState = status, extra: Record<string, unknown> = {}): Bed {
  return { id: `bed-${code}`, wardId: 'w1', code, bedClassId: 'c1', bedClassName: 'General', dailyRate: '1500.00', status, boardState, active: true, version: 1, ...extra };
}

async function fakeBoard(page: import('@playwright/test').Page) {
  const beds: Bed[] = [
    bed('B1', 'OCCUPIED', 'DISCHARGE_DUE', { expectedDischargeOn: '2027-02-15', occupiedSince: '2027-02-12T10:00:00+05:30' }),
    bed('B2', 'OCCUPIED', 'OCCUPIED', { expectedDischargeOn: '2027-02-18', occupiedSince: '2027-02-14T10:00:00+05:30' }),
    bed('B3', 'CLEANING'), bed('B4', 'FREE'), bed('B5', 'BLOCKED', 'BLOCKED', { blockedReason: 'Broken rail' }),
  ];
  const posts: { path: string; body: unknown }[] = [];
  const board = () => {
    const n = (s: string) => beds.filter((b) => b.boardState === s).length;
    return { today: '2027-02-15', counts: { free: n('FREE'), occupied: n('OCCUPIED'), dischargeDue: n('DISCHARGE_DUE'), cleaning: n('CLEANING'), blocked: n('BLOCKED') },
      wards: [{ id: 'w1', name: 'Male ward', floor: 'First', kind: 'GENERAL', active: true, version: 1, beds }] };
  };
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: board() }));
  await page.route(/\/api\/beds\/[^/]+\/status$/, async (r) => {
    const id = new URL(r.request().url()).pathname.split('/')[3];
    const body = r.request().postDataJSON() as { status: string; reason?: string };
    posts.push({ path: id, body });
    const b = beds.find((x) => x.id === id)!;
    Object.assign(b, { status: body.status, boardState: body.status, blockedReason: body.reason, version: b.version + 1 });
    return r.fulfill({ json: b });
  });
  return { beds, posts };
}

test('a nurse reads the bed board, frees a cleaned bed and blocks one with a reason', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nina Deshmukh');
  const { posts } = await fakeBoard(page);
  await page.goto('/ward');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const board = page.getByRole('region', { name: 'Bed board' });
  const counts = board.getByRole('list', { name: 'Beds by state' });
  for (const c of ['Discharge due: 1', 'Cleaning: 1', 'Free: 1', 'Occupied: 1', 'Blocked: 1']) await expect(counts).toContainText(c);
  const beds = board.getByRole('list', { name: /Male ward/ });
  await expect(beds.getByRole('listitem', { name: 'Bed B1: Discharge due' })).toContainText('Expected discharge 2027-02-15');
  await expect(beds.getByRole('listitem', { name: 'Bed B5: Blocked' })).toContainText('Broken rail');
  await expectAccessible(page, 'bed board');

  // only cleaning beds show "mark free"; only beds of that state show when a count is chosen
  await counts.getByRole('button', { name: 'Cleaning: 1' }).click();
  await expect(beds.getByRole('listitem')).toHaveCount(1);
  await beds.getByRole('listitem', { name: 'Bed B3: Cleaning' }).getByRole('button', { name: 'Cleaned: mark free' }).click();
  await expect(board.getByRole('status')).toHaveText('Bed B3 is free.');
  await counts.getByRole('button', { name: /Cleaning/ }).click();

  const b4 = beds.getByRole('listitem', { name: 'Bed B4: Free' });
  await b4.getByRole('button', { name: 'Block bed' }).click();
  await b4.getByLabel('Why is it blocked?').fill('Oxygen point leaking');
  await b4.getByRole('button', { name: 'Block bed' }).click();
  await expect(board.getByRole('status')).toHaveText('Bed B4 is blocked.');
  expect(posts).toEqual([
    { path: 'bed-B3', body: { status: 'FREE', version: 1 } },
    { path: 'bed-B4', body: { status: 'BLOCKED', reason: 'Oxygen point leaking', version: 1 } },
  ]);
  await expect(page.getByRole('region', { name: 'Wards and beds setup' })).toHaveCount(0);
});

test('reception has no Ward & nursing item (no BED_MANAGE or SETTINGS_MANAGE)', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('link', { name: 'Reception' }).first()).toBeVisible();
  await expect(page.getByRole('link', { name: 'Ward & nursing' })).toHaveCount(0);
});

test('an admin adds a bed class, a ward and a range of beds', async ({ page }) => {
  const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'BED_MANAGE'] };
  await fakeKeycloak(page, ADMIN, 'Ajay Kale');
  await fakeBoard(page);
  const sent: { path: string; body: unknown }[] = [];
  await page.route('**/api/charge-items*', (r) => r.fulfill({ json: [
    { id: 'ch-gen', code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1500.00', taxCategory: 'EXEMPT', active: true, version: 1 },
    { id: 'ch-ecg', code: 'PROC-ECG', name: 'ECG', kind: 'PROCEDURE', price: '250.00', taxCategory: 'EXEMPT', active: true, version: 1 }] }));
  const classes = [{ id: 'c1', name: 'General', chargeItemId: 'ch-gen', chargeName: 'General ward bed', dailyRate: '1500.00', active: true, version: 1 }];
  await page.route('**/api/bed-classes', async (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: classes });
    sent.push({ path: 'class', body: r.request().postDataJSON() });
    return r.fulfill({ status: 201, json: { ...classes[0], id: 'c2', name: 'Semi-private' } });
  });
  await page.route('**/api/wards', async (r) => { sent.push({ path: 'ward', body: r.request().postDataJSON() }); return r.fulfill({ status: 201, json: { id: 'w2', name: 'Female ward', kind: 'GENERAL', active: true, version: 1, beds: [] } }); });
  await page.route('**/api/wards/w1/beds', async (r) => { sent.push({ path: 'beds', body: r.request().postDataJSON() }); return r.fulfill({ json: { id: 'w1', name: 'Male ward', kind: 'GENERAL', active: true, version: 1, beds: [] } }); });
  await page.goto('/ward');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const setup = page.getByRole('region', { name: 'Wards and beds setup' });
  await expect(setup).toContainText('General · ₹1500.00/day');

  const cls = setup.getByRole('form', { name: 'Add bed class' });
  await expect(cls.getByLabel('Daily rate (Room charge)').locator('option')).toHaveText(['Choose…', 'General ward bed · ₹1500.00']);   // Room charges only
  await cls.getByLabel('Class name (e.g. General, ICU)').fill('Semi-private');
  await cls.getByLabel('Daily rate (Room charge)').selectOption('ch-gen');
  await cls.getByRole('button', { name: 'Add bed class' }).click();
  await expect(setup.getByRole('status')).toHaveText('Bed class Semi-private added.');

  const ward = setup.getByRole('form', { name: 'Add ward' });
  await ward.getByLabel('Ward name').fill('Female ward');
  await ward.getByLabel('Kind').selectOption('MATERNITY');
  await ward.getByRole('button', { name: 'Add ward' }).click();
  await expect(setup.getByRole('status')).toHaveText('Ward Female ward added.');

  const beds = setup.getByRole('form', { name: 'Add beds' });
  await beds.getByLabel('Ward', { exact: true }).selectOption('w1');
  await beds.getByLabel('Bed class').selectOption('c1');
  await beds.getByLabel('Bed numbers').fill('B6-B9, b12');
  await beds.getByRole('button', { name: 'Add beds' }).click();
  await expect(setup.getByRole('status')).toHaveText('5 beds added.');
  expect(sent).toEqual([
    { path: 'class', body: { name: 'Semi-private', chargeItemId: 'ch-gen' } },
    { path: 'ward', body: { name: 'Female ward', kind: 'MATERNITY' } },
    { path: 'beds', body: { bedClassId: 'c1', codes: ['B6', 'B7', 'B8', 'B9', 'B12'] } },
  ]);
  await expectAccessible(page, 'ward setup');
});

test('DEV-052: beds to clean, longest waiting first; a nurse marks one ready', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nina Deshmukh');
  await fakeBoard(page);
  const done: string[] = [];
  const tasks = [
    { id: 't1', bedId: 'bed-B3', bedCode: 'B3', wardName: 'Male ward', reason: 'TRANSFER', requestedAt: '2027-02-15T03:30:00Z', minutes: 75, bedVersion: 1 },
    { id: 't2', bedId: 'bed-B6', bedCode: 'B6', wardName: 'Male ward', reason: 'DISCHARGE', requestedAt: '2027-02-15T04:30:00Z', minutes: 15, bedVersion: 1 },
  ];
  await page.route('**/api/housekeeping', (r) => r.fulfill({ json: { open: tasks.filter((t) => !done.includes(t.id)),
    doneToday: done.length ? [{ ...tasks[0], doneAt: '2027-02-15T04:50:00Z', minutes: 80 }] : [], averageMinutesToday: done.length ? 80 : null } }));
  await page.route(/\/api\/housekeeping\/[^/]+\/done$/, (r) => { done.push(new URL(r.request().url()).pathname.split('/')[3]); return r.fulfill({ json: bed('B3', 'FREE') }); });
  await page.goto('/ward');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Beds to clean (2)' });
  await expect(panel.getByRole('listitem')).toHaveText([/Bed B3.*waiting 75 min.*patient moved/, /Bed B6.*waiting 15 min.*patient discharged/]);
  await expectAccessible(page, 'beds to clean');
  await panel.getByRole('listitem', { name: 'Bed B3' }).getByRole('button', { name: 'Cleaned: mark free' }).click();
  const after = page.getByRole('region', { name: 'Beds to clean (1)' });
  await expect(after.getByRole('status')).toHaveText('Bed B3 is free.');
  await expect(after).toContainText('Today 1 beds cleaned, on average 80 min from release to ready.');
  expect(done).toEqual(['t1']);
});
