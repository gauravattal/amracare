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

test('DEV-051: a receptionist admits a patient to a free bed and moves her; the old bed goes to cleaning (EC-32, EC-33, EC-35)', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `aq${Date.now().toString(36)}`;
  const ownerMobile = `8${String(Date.now() + 5).slice(-9)}`, ritaMobile = `7${String(Date.now() + 11).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);

  // the owner sets up beds and a doctor (the APIs behind Ward & nursing and Set up)
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string, k: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${k.replace(/[^A-Za-z0-9_-]/g, '')}-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const post = async (t: string, path: string, data: unknown) => {
    const r = await page.request.post(`${WEB}${path}`, { headers: h(t, path), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await post(token, '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await post(token, '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await post(token, '/api/wards', { name: 'Female ward', kind: 'GENERAL' });
  const beds = (await post(token, `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['F1', 'F2', 'F3'] })).beds as { id: string; code: string }[];
  const bedId = (code: string) => beds.find((b) => b.code === code)!.id;
  await post(token, '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Medicine' });

  // she invites a receptionist, who chooses her password on the link and signs in for real
  await menu(page).filter({ hasText: 'Staff & roles' }).click();
  await page.getByRole('button', { name: 'Invite staff' }).click();
  const invite = page.getByRole('form', { name: 'Invite staff' });
  await invite.getByLabel('Full name').fill('Rita Wankhede');
  await invite.getByLabel(/Their own mobile/).fill(ritaMobile);
  await invite.getByLabel('Your login name').fill('rita');
  await invite.getByRole('checkbox', { name: 'Reception' }).check();
  await invite.getByRole('button', { name: 'Send the invitation' }).click();
  const link = (await waitForTemplate(page.request, `+91${ritaMobile}`, 'amracare_staff_invite')).at(-1)!;
  const phone = await (await browser.newContext({ ignoreHTTPSErrors: true, javaScriptEnabled: false })).newPage();
  await phone.goto(link);
  await phone.getByLabel('Choose a password').fill('Rita-Pass-2026');
  await phone.getByLabel('Type it again').fill('Rita-Pass-2026');
  await phone.getByRole('button', { name: 'Save my password' }).click();
  const desk = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signInAs(desk, `${short}.rita`, 'Rita-Pass-2026', `+91${ritaMobile}`);
  const rita = await staffToken(desk);
  await post(rita, '/api/patients', { fullName: 'Sunanda Wankhede', sex: 'FEMALE', ageYears: 52, phone: `9${String(Date.now()).slice(-9)}`, confirmedNew: true });

  await menu(desk).filter({ hasText: 'In-patients' }).click();
  const panel = desk.getByRole('region', { name: 'Admit a patient' });
  await panel.getByLabel('Find a patient').fill('Sunanda');
  await panel.getByRole('button', { name: 'Admit Sunanda Wankhede' }).click();
  const form = panel.getByRole('form', { name: 'Admit Sunanda Wankhede' });
  await form.getByLabel('Bed').selectOption({ label: 'F1 · General · ₹1200.00/day' });
  await form.getByLabel('Treating doctor').selectOption({ label: 'Dr. Asha Kale' });
  await form.getByLabel('Reason for admission').fill('Dengue, platelets falling');
  await form.getByRole('button', { name: 'Admit' }).click();
  await expect(desk.getByRole('status').first()).toContainText(/Sunanda Wankhede admitted \(IP\/\d{4}\/000001\), bed F1\./);

  // EC-32: the same bed cannot be given again, even straight through the API
  const second = await desk.request.post(`${WEB}/api/patients`, { headers: h(rita, 'p2'), data: { fullName: 'Kavita Raut', sex: 'FEMALE', ageYears: 30, phone: `9${String(Date.now() + 1).slice(-9)}`, confirmedNew: true } });
  const again = await desk.request.post(`${WEB}/api/admissions`, { headers: h(rita, 'a2'), data: { patientId: (await second.json()).id, bedId: bedId('F1'), doctorId: (await (await desk.request.get(`${WEB}/api/doctors`, { headers: h(rita, 'd') })).json())[0].id, reason: 'Fever' } });
  expect(again.status()).toBe(422);
  expect(await again.text()).toContain('bed-taken');

  // EC-33: she moves the patient to F2; one bed ends and the next starts at the same minute; F1 goes to cleaning
  const row = desk.getByRole('listitem', { name: /Sunanda Wankhede, IP/ });
  await row.getByRole('button', { name: 'Move Sunanda Wankhede to another bed' }).click();
  await row.getByLabel('New bed').selectOption({ label: 'F2 · General · ₹1200.00/day' });
  await row.getByRole('button', { name: 'Move', exact: true }).click();
  await expect(desk.getByRole('status').first()).toHaveText('Sunanda Wankhede moved from bed F1 to F2.');
  const list = await (await desk.request.get(`${WEB}/api/admissions`, { headers: h(rita, 'l') })).json();
  const stays = list[0].stays as { bedCode: string; startedAt: string; endedAt?: string; endReason?: string }[];
  expect(stays.map((s) => s.bedCode)).toEqual(['F1', 'F2']);
  expect(stays[0].endReason).toBe('TRANSFER');
  expect(stays[1].startedAt).toBe(stays[0].endedAt);
  const board = await (await desk.request.get(`${WEB}/api/bed-board`, { headers: h(rita, 'b') })).json();
  const state = (code: string) => board.wards[0].beds.find((b: { code: string }) => b.code === code).status;
  expect([state('F1'), state('F2'), state('F3')]).toEqual(['CLEANING', 'OCCUPIED', 'FREE']);
  // DEV-052: F1 waits on the housekeeping list for being moved out of
  const hk = await (await desk.request.get(`${WEB}/api/housekeeping`, { headers: h(rita, 'hk') })).json();
  expect(hk.open.map((t: { bedCode: string; reason: string }) => `${t.bedCode} ${t.reason}`)).toEqual(['F1 TRANSFER']);
  // EC-35: the bed being cleaned is not offered for the next admission
  await panel.getByLabel('Find a patient').fill('Kavita');
  await panel.getByRole('button', { name: 'Admit Kavita Raut' }).click();
  await expect(panel.getByLabel('Bed').locator('option')).toHaveText(['Choose…', 'F3 · General · ₹1200.00/day']);
});
