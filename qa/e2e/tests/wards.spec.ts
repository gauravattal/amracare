// DEV-050 done-when on the real stack: "bed board shows occupied, discharge-due, cleaning, free". A clinic of its own
// (signed up through the API); its owner adds a Room charge (the daily rate), then on Ward & nursing a bed class, a
// ward and a range of beds, and the bed board shows them free. Occupied, discharge-due and cleaning beds come from
// admissions and discharges (DEV-051, DEV-059), which their own tests drive.
import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { signInAs, staffToken, waitForTemplate, WEB } from './env';

const menu = (page: Page) => page.getByRole('navigation', { name: 'Menu' }).getByRole('link');

async function newClinic(request: APIRequestContext, short: string, mobile: string, password: string) {
  const start = await request.post(`${WEB}/api/signup/start`, { data: { hospitalName: `Ward QA ${short}`, kind: 'HOSPITAL', city: 'Amravati',
    branchName: 'Main hospital', ownerName: 'Dr. Meera Patil', ownerPhone: mobile, code: short, loginName: 'meera', lang: 'en' } });
  expect(start.status(), await start.text()).toBe(200);
  const { signupId } = await start.json();
  const code = (await waitForTemplate(request, `+91${mobile}`, 'amracare_signup_code'))[0];
  const finish = await request.post(`${WEB}/api/signup/${signupId}/finish`, { data: { code, password } });
  expect(finish.status(), await finish.text()).toBe(200);
}

test('DEV-050: the owner sets up a bed class, a ward and beds; the bed board shows them', async ({ page }) => {
  test.setTimeout(240_000);
  const short = `wq${Date.now().toString(36)}`;
  const mobile = `8${String(Date.now() + 3).slice(-9)}`;
  await newClinic(page.request, short, mobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${mobile}`);

  // the daily rate is a Room charge in the charge master (the Billing screen's API)
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const room = await page.request.post(`${WEB}/api/charge-items`, { headers: { Authorization: `Bearer ${token}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-room-${Date.now()}` },
    data: { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' } });
  expect(room.status(), await room.text()).toBe(201);

  await menu(page).filter({ hasText: 'Ward & nursing' }).click();
  const setup = page.getByRole('region', { name: 'Wards and beds setup' });
  const cls = setup.getByRole('form', { name: 'Add bed class' });
  await cls.getByLabel('Class name (e.g. General, ICU)').fill('General');
  await cls.getByLabel('Daily rate (Room charge)').selectOption({ label: 'General ward bed · ₹1200.00' });
  await cls.getByRole('button', { name: 'Add bed class' }).click();
  await expect(setup.getByRole('status')).toHaveText('Bed class General added.');

  const ward = setup.getByRole('form', { name: 'Add ward' });
  await ward.getByLabel('Ward name').fill('Male ward');
  await ward.getByLabel('Floor (optional)').fill('First');
  await ward.getByRole('button', { name: 'Add ward' }).click();
  await expect(setup.getByRole('status')).toHaveText('Ward Male ward added.');

  const beds = setup.getByRole('form', { name: 'Add beds' });
  await beds.getByLabel('Ward', { exact: true }).selectOption({ label: 'Male ward' });
  await beds.getByLabel('Bed class').selectOption({ label: 'General' });
  await beds.getByLabel('Bed numbers').fill('M1-M4');
  await beds.getByRole('button', { name: 'Add beds' }).click();
  await expect(setup.getByRole('status')).toHaveText('4 beds added.');

  const board = page.getByRole('region', { name: 'Bed board' });
  await expect(board.getByRole('list', { name: 'Beds by state' })).toContainText('Free: 4');
  const list = board.getByRole('list', { name: /Male ward/ });
  await expect(list.getByRole('listitem')).toHaveCount(4);
  await expect(list.getByRole('listitem', { name: 'Bed M1: Free' })).toContainText('General · ₹1200.00/day');
  // the owner sets up but does not move beds (no BED_MANAGE): that is the nurses' and admins' work
  await expect(list.getByRole('button', { name: 'Block bed' })).toHaveCount(0);
});
