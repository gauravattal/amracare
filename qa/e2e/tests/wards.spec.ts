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

/** The owner invites someone; they choose a password on the link (phone, no JavaScript) and sign in for real. */
async function invite(owner: Page, browser: import('@playwright/test').Browser, short: string, p: { name: string; mobile: string; login: string; roles: string[]; doctor?: string }) {
  await menu(owner).filter({ hasText: 'Staff & roles' }).click();
  await owner.getByRole('button', { name: 'Invite staff' }).click();
  const form = owner.getByRole('form', { name: 'Invite staff' });
  await form.getByLabel('Full name').fill(p.name);
  await form.getByLabel(/Their own mobile/).fill(p.mobile);
  await form.getByLabel('Your login name').fill(p.login);
  for (const r of p.roles) await form.getByRole('checkbox', { name: r }).check();
  if (p.doctor) await form.getByLabel('Which doctor is this?').selectOption({ label: p.doctor });
  await form.getByRole('button', { name: 'Send the invitation' }).click();
  const link = (await waitForTemplate(owner.request, `+91${p.mobile}`, 'amracare_staff_invite')).at(-1)!;
  const phone = await (await browser.newContext({ ignoreHTTPSErrors: true, javaScriptEnabled: false })).newPage();
  await phone.goto(link);
  await phone.getByLabel('Choose a password').fill(`${p.login}-Pass-2026`);
  await phone.getByLabel('Type it again').fill(`${p.login}-Pass-2026`);
  await phone.getByRole('button', { name: 'Save my password' }).click();
  const page = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signInAs(page, `${short}.${p.login}`, `${p.login}-Pass-2026`, `+91${p.mobile}`);
  return page;
}

test('DEV-053: the doctor orders, the nurse scans the wristband; another patient\'s wristband is refused (EC-22)', async ({ browser, page }) => {
  test.setTimeout(360_000);
  const short = `mq${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 7).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const post = async (t: string, path: string, data: unknown) => {
    const r = await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await post(token, '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await post(token, '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await post(token, '/api/wards', { name: 'Female ward', kind: 'GENERAL' });
  const beds = (await post(token, `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['F1', 'F2'] })).beds as { id: string; code: string }[];
  const doctor = await post(token, '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Medicine' });

  const asha = await invite(page, browser, short, { name: 'Dr. Asha Kale', mobile: `7${String(base + 13).slice(-9)}`, login: 'asha', roles: ['Doctor'], doctor: 'Dr. Asha Kale' });
  const nisha = await invite(page, browser, short, { name: 'Nisha Pawar', mobile: `7${String(base + 17).slice(-9)}`, login: 'nisha', roles: ['Reception', 'Nurse'] });
  const nt = await staffToken(nisha);
  const p1 = await post(nt, '/api/patients', { fullName: 'Sunanda Wankhede', sex: 'FEMALE', ageYears: 52, phone: `9${String(base + 19).slice(-9)}`, confirmedNew: true });
  const p2 = await post(nt, '/api/patients', { fullName: 'Kavita Raut', sex: 'FEMALE', ageYears: 30, phone: `9${String(base + 23).slice(-9)}`, confirmedNew: true });
  const a1 = await post(nt, '/api/admissions', { patientId: p1.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Pneumonia' });
  const a2 = await post(nt, '/api/admissions', { patientId: p2.id, bedId: beds[1].id, doctorId: doctor.id, reason: 'Dengue' });

  // the doctor orders a STAT injection on Sunanda's chart
  await menu(asha).filter({ hasText: 'In-patients' }).click();
  await asha.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  await expect(asha.getByRole('region', { name: 'Patient' })).toContainText(`UHID ${p1.number}`);
  const order = asha.getByRole('form', { name: 'Order a medicine' });
  await order.getByLabel('Medicine and strength').fill('Ceftriaxone 1 g injection');
  await order.getByLabel('Dose').fill('1 g');
  await order.getByLabel('Route').selectOption('IV');
  await order.getByLabel('How often').selectOption('STAT');
  await order.getByRole('button', { name: 'Order' }).click();
  await expect(asha.getByRole('region', { name: 'Medicine round' }).getByRole('status')).toHaveText('Ceftriaxone 1 g injection ordered.');

  // the nurse scans Kavita's wristband by mistake: refused, naming both; then Sunanda's
  await menu(nisha).filter({ hasText: 'In-patients' }).click();
  await nisha.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  await nisha.getByRole('list', { name: 'Dose times for Ceftriaxone 1 g injection' }).getByRole('button').click();
  const dose = nisha.getByRole('form', { name: /Ceftriaxone 1 g injection at .* for Sunanda Wankhede/ });
  const scan = dose.getByLabel("Scan the patient's wristband");
  await scan.fill(`AMRW1:${a2.number}`);
  await scan.press('Enter');
  await expect(dose.getByRole('alert')).toHaveText(`This wristband is Kavita Raut (${a2.number})'s, not Sunanda Wankhede's. Do not give the medicine; check the patient.`);
  await scan.fill(`AMRW1:${a1.number}`);
  await scan.press('Enter');
  await expect(nisha.getByRole('region', { name: 'Medicine round' }).getByRole('status')).toContainText('Ceftriaxone 1 g injection');
  await expect(nisha.getByRole('list', { name: 'Dose times for Ceftriaxone 1 g injection' }).getByRole('listitem')).toContainText('given ✓');
});

test('DEV-054: a nurse scans a consumable at the bedside; the ward store goes down and the patient is charged together', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `mc${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 29).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Female ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['F1'] })).beds as { id: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Medicine' });
  const store = await call(token, 'POST', '/api/stock-locations', { name: 'Female ward store', kind: 'WARD' });
  const barcode = `8907${String(base).slice(-6)}`;
  const gloves = await call(token, 'POST', '/api/stock-items', { name: 'Examination gloves', kind: 'CONSUMABLE', baseUnit: 'PAIR', allowLoose: true, gstRate: 12, hsnCode: '4015',
    packs: [{ name: 'Pair', units: 1, barcode }, { name: 'Box', units: 50 }] });
  const box = (gloves.packs as { id: string; name: string }[]).find((p) => p.name === 'Box')!.id;
  const withBatch = await call(token, 'POST', `/api/stock-items/${gloves.id}/batches`, { batchNo: 'GL2701', expiry: '2028-06', mrp: '250', mrpPackId: box });
  const batch = (withBatch.batches as { id: string }[])[0].id;
  const pankaj = await invite(page, browser, short, { name: 'Pankaj Dhote', mobile: `7${String(base + 41).slice(-9)}`, login: 'pankaj', roles: ['Pharmacist'] });
  const pt = await staffToken(pankaj);
  await call(pt, 'POST', '/api/stock/receive', { locationId: store.id, batchId: batch, qty: 10, unitCost: '3.50', reason: 'Ward stock' });

  const nisha = await invite(page, browser, short, { name: 'Nisha Pawar', mobile: `7${String(base + 31).slice(-9)}`, login: 'nisha', roles: ['Reception', 'Nurse'] });
  const nt = await staffToken(nisha);
  const p = await call(nt, 'POST', '/api/patients', { fullName: 'Sunanda Wankhede', sex: 'FEMALE', ageYears: 52, phone: `9${String(base + 37).slice(-9)}`, confirmedNew: true });
  const a = await call(nt, 'POST', '/api/admissions', { patientId: p.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Pneumonia' });

  await menu(nisha).filter({ hasText: 'In-patients' }).click();
  await nisha.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  const panel = nisha.getByRole('region', { name: 'Consumables used' });
  const form = panel.getByRole('form', { name: 'Consumables for Sunanda Wankhede' });
  await expect(form.getByLabel('Take from')).toHaveValue(store.id);
  await form.getByLabel('Scan the barcode').fill(barcode);
  await form.getByLabel('How many packs').fill('4');
  await form.getByLabel('Scan the barcode').press('Enter');
  await expect(panel.getByRole('status')).toHaveText('Examination gloves added: ₹20.00.');
  await expect(panel).toContainText('Consumables total ₹20.00');
  await expect(nisha.getByRole('region', { name: 'Bed days charged' })).toContainText('· General · bed F1 · ₹1200.00');   // DEV-056: day 1 at admission

  // the store and the charges agree, read back from the server
  const balances = await call(token, 'GET', `/api/stock/balances?itemId=${gloves.id}&locationId=${store.id}`);
  expect((balances as { qty: number }[]).reduce((t, b) => t + b.qty, 0)).toBe(6);
  const charges = await call(nt, 'GET', `/api/admissions/${a.id}/charges`);
  expect(charges.total).toBe('1220.00');                                            // day 1 of the ₹1200 bed (DEV-056) and the gloves
  expect((charges.lines as { kind: string }[]).filter((l) => l.kind === 'CONSUMABLE')).toHaveLength(1);

  // more than is left is refused and nothing changes
  await form.getByLabel('Scan the barcode').fill(barcode);
  await form.getByLabel('How many packs').fill('7');
  await form.getByRole('button', { name: 'Add to patient' }).click();
  await expect(panel.getByRole('alert')).toContainText('Only 6 left here');
  expect((await call(nt, 'GET', `/api/admissions/${a.id}/charges`)).total).toBe('1220.00');
});

test('DEV-055: a bedside scan takes the ward store below par; the indent appears by itself and the store issues it', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `mi${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 43).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) })
      : method === 'PUT' ? await page.request.put(`${WEB}${path}`, { headers: h(t), data }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Female ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['F1'] })).beds as { id: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Medicine' });
  const wardStore = await call(token, 'POST', '/api/stock-locations', { name: 'Female ward store', kind: 'WARD' });
  const mainStore = await call(token, 'POST', '/api/stock-locations', { name: 'Main store', kind: 'STORE' });
  const barcode = `8906${String(base).slice(-6)}`;
  const gloves = await call(token, 'POST', '/api/stock-items', { name: 'Examination gloves', kind: 'CONSUMABLE', baseUnit: 'PAIR', allowLoose: true, gstRate: 12, hsnCode: '4015',
    packs: [{ name: 'Pair', units: 1, barcode }, { name: 'Box', units: 50 }] });
  const box = (gloves.packs as { id: string; name: string }[]).find((p) => p.name === 'Box')!.id;
  const batch = ((await call(token, 'POST', `/api/stock-items/${gloves.id}/batches`, { batchNo: 'GL2702', expiry: '2028-06', mrp: '250', mrpPackId: box })).batches as { id: string }[])[0].id;

  const pankaj = await invite(page, browser, short, { name: 'Pankaj Dhote', mobile: `7${String(base + 47).slice(-9)}`, login: 'pankaj', roles: ['Pharmacist'] });
  const pt = await staffToken(pankaj);
  await call(pt, 'POST', '/api/stock/receive', { locationId: mainStore.id, batchId: batch, qty: 100, unitCost: '3.50', reason: 'Opening stock' });
  await call(pt, 'POST', '/api/stock/receive', { locationId: wardStore.id, batchId: batch, qty: 12, unitCost: '3.50', reason: 'Opening stock' });
  await call(pt, 'PUT', '/api/par-levels', { locationId: wardStore.id, itemId: gloves.id, supplyLocationId: mainStore.id, minUnits: 10, parUnits: 30 });
  expect(await call(pt, 'GET', '/api/indents')).toHaveLength(0);

  const nisha = await invite(page, browser, short, { name: 'Nisha Pawar', mobile: `7${String(base + 53).slice(-9)}`, login: 'nisha', roles: ['Reception', 'Nurse'] });
  const nt = await staffToken(nisha);
  const p = await call(nt, 'POST', '/api/patients', { fullName: 'Sunanda Wankhede', sex: 'FEMALE', ageYears: 52, phone: `9${String(base + 59).slice(-9)}`, confirmedNew: true });
  const a = await call(nt, 'POST', '/api/admissions', { patientId: p.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Pneumonia' });
  await call(nt, 'POST', `/api/admissions/${a.id}/consumables`, { locationId: wardStore.id, barcode, qty: 4 });   // 8 left, below 10

  // the nurse sees the indent on Ward & nursing without asking for it
  await menu(nisha).filter({ hasText: 'Ward & nursing' }).click();
  const panel = nisha.getByRole('region', { name: 'Ward store indents' });
  const row = panel.getByRole('listitem', { name: /^Indent IND\// });
  await expect(row).toContainText('Main store to Female ward store · raised by the par level');
  await expect(row.getByRole('row', { name: /Examination gloves/ })).toContainText('22');

  // the store issues it from Pharmacy & store
  await menu(pankaj).filter({ hasText: 'Pharmacy' }).click();
  const store = pankaj.getByRole('region', { name: 'Ward store indents' });
  const form = store.getByRole('form', { name: /^Issue IND\// });
  await expect(form.getByLabel('Give how many Examination gloves')).toHaveValue('22');
  await form.getByRole('button', { name: /^Issue IND\// }).click();
  await expect(store.getByRole('status')).toContainText('issued to Female ward store');
  const balances = await call(pt, 'GET', `/api/stock/balances?itemId=${gloves.id}&locationId=${wardStore.id}`);
  expect((balances as { qty: number }[]).reduce((t, b) => t + b.qty, 0)).toBe(30);
  expect(await call(pt, 'GET', '/api/indents')).toHaveLength(0);
});

test('DEV-057: the family sees the same total as the desk, on a basic phone without JavaScript', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `mf${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 61).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const put = await page.request.put(`${WEB}/api/settings/notifications`, { headers: h(token), data: { fallback: 'WHATSAPP_SMS' } });   // the owner pays for messages
  expect(put.status(), await put.text()).toBeLessThan(300);
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Male ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['M1'] })).beds as { id: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Medicine' });

  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 67).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const rt = await staffToken(rita);
  const p = await call(rt, 'POST', '/api/patients', { fullName: 'Kamal Bhagat', sex: 'MALE', ageYears: 58, phone: `9${String(base + 71).slice(-9)}`, confirmedNew: true });
  const a = await call(rt, 'POST', '/api/admissions', { patientId: p.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Fever' });
  await call(rt, 'POST', `/api/patients/${p.id}/advances/cash`, { amount: '5000' });

  // the desk: the bill so far, and the family's link sent from here
  await menu(rita).filter({ hasText: 'In-patients' }).click();
  await rita.getByRole('button', { name: 'Bill so far for Kamal Bhagat' }).click();
  const figures = rita.getByRole('definition');
  await expect(figures).toHaveText(['₹1200.00', '₹0.00', '₹1200.00', '₹5000.00', '₹3800.00']);
  const familyMobile = `9${String(base + 73).slice(-9)}`;
  const form = rita.getByRole('form', { name: 'Send the link' });
  await form.getByLabel('Family member’s mobile').fill(familyMobile);
  await form.getByLabel('Language').selectOption('en');
  await form.getByRole('button', { name: 'Send the link' }).click();
  await expect(rita.getByRole('region', { name: 'The family’s link' }).getByRole('status')).toContainText('Link sent to +91');
  const link = (await waitForTemplate(page.request, `+91${familyMobile}`, 'amracare_ipd_family_bill')).at(-1)!;
  expect(link).toContain('/api/f/');

  // the family: a basic phone, JavaScript off; the same figures, initials only
  const phone = await (await browser.newContext({ ignoreHTTPSErrors: true, javaScriptEnabled: false, viewport: { width: 360, height: 640 } })).newPage();
  const res = await phone.goto(link);
  expect(res!.status()).toBe(200);
  expect((await res!.body()).length).toBeLessThan(16_000);
  await expect(phone.getByRole('heading', { level: 1 })).not.toBeEmpty();   // the hospital's name
  const text = await phone.locator('main').innerText();
  expect(text).toContain('K. B.');
  expect(text).not.toContain('Kamal');
  expect(text).toContain('Total so far: ₹1200.00');
  expect(text).toContain('Deposit paid: ₹5000.00');
  expect(text).toContain('Deposit left: ₹3800.00');
  const desk = await call(rt, 'GET', `/api/admissions/${a.id}/running-bill`);
  expect(text).toContain(`Total so far: ₹${desk.total}`);
  expect(text).toContain(`Deposit left: ₹${desk.left}`);
  await phone.getByRole('link', { name: 'मराठी' }).click();
  await expect(phone.locator('main')).toContainText(`आतापर्यंत एकूण: ₹${desk.total}`);
});

test('DEV-058: a charge outside the package is the patient’s until the owner absorbs it; the family sees the same (EC-41)', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `mp${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 79).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) })
      : method === 'PUT' ? await page.request.put(`${WEB}${path}`, { headers: h(t), data }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  await call(token, 'PUT', '/api/settings/notifications', { fallback: 'WHATSAPP_SMS' });
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Day-care ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['D1'] })).beds as { id: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Asha Kale', specialty: 'General Surgery' });
  // a day-care package: no bed day included, so the first bed day is outside it
  const pkg = await call(token, 'PUT', '/api/ipd-packages', { code: 'DAYCARE', name: 'Day-care cataract', price: '15000', taxCategory: 'EXEMPT', bedDays: 0, bedClassIds: [],
    consumableAllowance: '0', items: [] });

  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 83).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const rt = await staffToken(rita);
  const p = await call(rt, 'POST', '/api/patients', { fullName: 'Shalini Dhore', sex: 'FEMALE', ageYears: 66, phone: `9${String(base + 89).slice(-9)}`, confirmedNew: true });
  const a = await call(rt, 'POST', '/api/admissions', { patientId: p.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Cataract surgery' });

  // the desk puts the package on: the bed day lies outside it, the patient's to pay
  await menu(rita).filter({ hasText: 'In-patients' }).click();
  await rita.getByRole('button', { name: 'Bill so far for Shalini Dhore' }).click();
  const section = rita.getByRole('region', { name: 'Package' });
  await section.getByLabel('Choose a package').selectOption({ label: 'Day-care cataract · ₹15000.00' });
  await section.getByRole('button', { name: 'Put it on the stay' }).click();
  await expect(section.getByRole('status')).toHaveText('Package put on the stay.');
  const outsideList = section.getByRole('list', { name: 'Charges outside the package' });
  await expect(outsideList.getByRole('listitem')).toHaveCount(1);
  await expect(outsideList.getByRole('listitem').first()).toContainText('Bed day 1');
  await expect(outsideList.getByRole('listitem').first()).toContainText('₹1200.00 · the patient pays');
  expect((await call(rt, 'GET', `/api/admissions/${a.id}/running-bill`)).total).toBe('16200.00');

  // the family's page says the same
  const familyMobile = `9${String(base + 97).slice(-9)}`;
  const form = rita.getByRole('form', { name: 'Send the link' });
  await form.getByLabel('Family member’s mobile').fill(familyMobile);
  await form.getByLabel('Language').selectOption('en');
  await form.getByRole('button', { name: 'Send the link' }).click();
  const link = (await waitForTemplate(page.request, `+91${familyMobile}`, 'amracare_ipd_family_bill')).at(-1)!;
  const phone = await (await browser.newContext({ ignoreHTTPSErrors: true, javaScriptEnabled: false, viewport: { width: 360, height: 640 } })).newPage();
  await phone.goto(link);
  await expect(phone.locator('main')).toContainText('Total so far: ₹16200.00');
  await expect(phone.locator('main')).toContainText('Package: Day-care cataract: ₹15000.00');

  // the owner absorbs it: on In-patients, from their own screen
  await menu(page).filter({ hasText: 'In-patients' }).click();
  await page.getByRole('button', { name: 'Bill so far for Shalini Dhore' }).click();
  const owned = page.getByRole('region', { name: 'Package' }).getByRole('list', { name: 'Charges outside the package' });
  await owned.getByRole('button', { name: /^Absorb Bed day 1/ }).click();
  const absorb = owned.getByRole('form', { name: /^Absorb Bed day 1/ });
  await absorb.getByLabel('Why does the hospital bear it?').fill('Day-care stay, no bed charge');
  await absorb.getByRole('button', { name: 'Approve: the hospital bears it' }).click();
  await expect(owned.getByRole('listitem').first()).toContainText('borne by the hospital');
  const after = await call(rt, 'GET', `/api/admissions/${a.id}/running-bill`);
  expect(after.total).toBe('15000.00');
  await phone.reload();
  await expect(phone.locator('main')).toContainText(`Total so far: ₹${after.total}`);
  expect(pkg.code).toBe('DAYCARE');
});

test('DEV-059: a doctor discharges against medical advice on screen; a death prints its own documents as real PDFs (EC-34)', async ({ browser, page }) => {
  test.setTimeout(360_000);
  const short = `md${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 101).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Medical ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['M1', 'M2'] })).beds as { id: string; code: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Deepak Joshi', specialty: 'General Medicine' });

  const deepak = await invite(page, browser, short, { name: 'Dr. Deepak Joshi', mobile: `7${String(base + 103).slice(-9)}`, login: 'deepak', roles: ['Doctor'], doctor: 'Dr. Deepak Joshi' });
  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 107).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const rt = await staffToken(rita), dt = await staffToken(deepak);
  const p1 = await call(rt, 'POST', '/api/patients', { fullName: 'Ganesh Ingle', sex: 'MALE', ageYears: 64, phone: `9${String(base + 109).slice(-9)}`, confirmedNew: true });
  const p2 = await call(rt, 'POST', '/api/patients', { fullName: 'Vasant Kolhe', sex: 'MALE', ageYears: 70, phone: `9${String(base + 113).slice(-9)}`, confirmedNew: true });
  const a1 = await call(rt, 'POST', '/api/admissions', { patientId: p1.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Pneumonia' });
  const a2 = await call(rt, 'POST', '/api/admissions', { patientId: p2.id, bedId: beds[1].id, doctorId: doctor.id, reason: 'Chest pain' });

  // against medical advice, on the doctor's screen
  await menu(deepak).filter({ hasText: 'In-patients' }).click();
  await deepak.getByRole('button', { name: 'Discharge Ganesh Ingle' }).click();
  const form = deepak.getByRole('form', { name: 'Discharge summary' });
  await form.getByRole('radio', { name: 'Against medical advice' }).check();
  await form.getByLabel('Diagnosis (needed)').fill('Community-acquired pneumonia');
  await form.getByLabel('Condition when leaving (needed)').fill('Breathless at rest');
  await form.getByLabel('Reason for leaving against advice (needed)').fill('Family wants treatment in their village');
  await form.getByLabel('Risks explained (needed)').fill('Low oxygen may worsen; risk to life');
  await form.getByLabel('Taken by (name) (needed)').fill('Suresh Ingle');
  await form.getByLabel('Their relation to the patient (needed)').fill('Son');
  await form.getByRole('button', { name: 'Sign and discharge' }).click();
  await form.getByRole('group', { name: 'Confirm the discharge' }).getByRole('button', { name: 'Yes, sign and discharge' }).click();
  await expect(deepak.getByRole('status')).toHaveText('Signed. The patient is discharged and the bed goes for cleaning.');
  await expect(deepak.getByRole('list', { name: 'Documents to print' }).getByRole('listitem')).toHaveCount(2);
  const dama = await page.request.get(`${WEB}/api/admissions/${a1.id}/discharge/documents/DAMA_DECLARATION.pdf?lang=mr`, { headers: h(dt) });
  expect(dama.status()).toBe(200);
  expect((await dama.body()).subarray(0, 4).toString()).toBe('%PDF');
  const board = await call(rt, 'GET', '/api/bed-board');
  expect(JSON.stringify(board)).toContain('"cleaning":1');

  // a death: its own documents, the patient deceased and never admitted again
  const at = new Date().toISOString();   // the admission was a moment ago
  const died = await call(dt, 'POST', `/api/admissions/${a2.id}/discharge/sign`, { type: 'DEATH', dischargedAt: at, version: 0, body: {
    diagnosis: 'Acute myocardial infarction', causeImmediate: 'Ventricular fibrillation', causeAntecedent: 'Acute myocardial infarction',
    causeUnderlying: 'Coronary artery disease', mannerOfDeath: 'NATURAL', pronouncedBy: 'Dr. Deepak Joshi', bodyHandedTo: 'Meena Kolhe (wife)' } });
  expect(died.deceased).toBe(true);
  expect((died.documents as { kind: string }[]).map((d) => d.kind)).toEqual(['DEATH_SUMMARY', 'CAUSE_OF_DEATH']);
  for (const kind of ['DEATH_SUMMARY', 'CAUSE_OF_DEATH']) {
    const pdf = await page.request.get(`${WEB}/api/admissions/${a2.id}/discharge/documents/${kind}.pdf?lang=hi`, { headers: h(dt) });
    expect(pdf.status(), kind).toBe(200);
    expect((await pdf.body()).length).toBeGreaterThan(5_000);
  }
  const again = await page.request.post(`${WEB}/api/admissions`, { headers: h(rt), data: { patientId: p2.id, bedId: beds[1].id, doctorId: doctor.id, reason: 'Review visit' } });
  expect(await again.text()).toContain('patient-deceased');
});

test('DEV-060: after discharge the final bill splits as the pre-authorisation approved; the deposit pays the patient\'s share', async ({ browser, page }) => {
  test.setTimeout(360_000);
  const short = `fb${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 131).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) })
      : method === 'PUT' ? await page.request.put(`${WEB}${path}`, { headers: h(t), data }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.status() === 204 ? null : r.json();
  };
  const v = (await call(token, 'GET', '/api/ipd-settings')).version;
  await call(token, 'PUT', '/api/ipd-settings', { bedDayRule: 'CALENDAR_DAY', minStayHours: 6, version: v });
  const room = await call(token, 'POST', '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1200', taxCategory: 'EXEMPT', sacCode: '999311' });
  const cls = await call(token, 'POST', '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, 'POST', '/api/wards', { name: 'Medical ward', kind: 'GENERAL' });
  const beds = (await call(token, 'POST', `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['F1'] })).beds as { id: string }[];
  const doctor = await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Deepak Joshi', specialty: 'General Medicine' });

  // the owner sets up the insurer in Settings
  await menu(page).filter({ hasText: 'Settings' }).click();
  const payers = page.getByRole('form', { name: 'Add the payer' });
  await payers.getByLabel('Payer name').fill('Star Health');
  await payers.getByLabel('Kind').selectOption('INSURER');
  await payers.getByRole('button', { name: 'Add the payer' }).click();
  await expect(page.getByRole('list', { name: 'Payers' })).toContainText('Star Health · Insurer');

  const deepak = await invite(page, browser, short, { name: 'Dr. Deepak Joshi', mobile: `7${String(base + 137).slice(-9)}`, login: 'deepak', roles: ['Doctor'], doctor: 'Dr. Deepak Joshi' });
  const bina = await invite(page, browser, short, { name: 'Bina Bhagat', mobile: `7${String(base + 139).slice(-9)}`, login: 'bina', roles: ['Billing'] });
  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 149).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const rt = await staffToken(rita), dt = await staffToken(deepak), bt = await staffToken(bina);
  const p = await call(rt, 'POST', '/api/patients', { fullName: 'Lata Raut', sex: 'FEMALE', ageYears: 52, phone: `9${String(base + 151).slice(-9)}`, confirmedNew: true });
  const adm = await call(rt, 'POST', '/api/admissions', { patientId: p.id, bedId: beds[0].id, doctorId: doctor.id, reason: 'Dengue fever' });
  await call(bt, 'POST', `/api/patients/${p.id}/advances/cash`, { amount: '500' });

  // billing records the pre-authorisation on the stay's bill so far: ₹1,000 approved
  await menu(bina).filter({ hasText: 'In-patients' }).click();
  await bina.getByRole('button', { name: 'Bill so far for Lata Raut' }).click();
  const start = bina.getByRole('form', { name: 'Start the pre-authorisation' });
  await start.getByLabel('Payer').selectOption({ label: 'Star Health · Insurer' });
  await start.getByLabel('Policy or card number').fill('SH/2027/0042');
  await start.getByRole('button', { name: 'Start the pre-authorisation' }).click();
  // DEV-071: the papers on the checklist, then the request with the estimate
  const pre = bina.getByRole('region', { name: 'Pre-authorisation' });
  await expect(pre).toContainText('Papers being gathered');
  for (const paper of ['Pre-authorisation form signed by the treating doctor', 'Policy, scheme or company card', "Patient's photo ID",
    "Doctor's notes: diagnosis and treatment plan", 'Cost estimate']) {
    await pre.getByRole('checkbox', { name: paper }).click();
    await expect(pre.getByRole('checkbox', { name: paper })).toBeChecked();
  }
  const send = pre.getByRole('form', { name: 'Send the request to the payer' });
  await send.getByLabel('Estimate in rupees').fill('1500');
  await send.getByRole('button', { name: 'Send the request to the payer' }).click();
  await expect(pre).toContainText('Waiting for the payer');
  const answer = bina.getByRole('form', { name: 'Record the payer\'s answer' });
  await answer.getByLabel('Approved amount in rupees (the new total for an enhancement)').fill('1,000');
  await answer.getByLabel('Payer\'s reference').fill('AL-77');
  await answer.getByRole('button', { name: 'Record the payer\'s answer' }).click();
  await expect(bina.getByRole('list', { name: 'The payer\'s answers' })).toContainText('Approved · ₹1000.00 · AL-77');
  // EC-46: approved for less than the estimate; the bill so far shows what the payer covers and the patient's share
  await expect(pre).toContainText('Approved for less than asked');
  const so = await call(bt, 'GET', `/api/admissions/${adm.id}/running-bill`);
  expect(so.cover.covered).toBe(Math.min(1000, Number(so.total)).toFixed(2));
  expect(so.cover.patientShare).toBe((Number(so.total) - Number(so.cover.covered)).toFixed(2));
  await expect(bina.getByText('Star Health covers so far')).toBeVisible();

  // the doctor discharges; the stay waits for its final bill
  const body = { diagnosis: 'Dengue fever', courseInHospital: 'IV fluids; platelets watched', conditionAtDischarge: 'Stable', advice: 'Rest and fluids' };
  await call(dt, 'POST', `/api/admissions/${adm.id}/discharge/sign`, { type: 'NORMAL', body, dischargedAt: new Date(Date.now() + 60_000).toISOString().slice(0, 17) + '00Z', version: 0 });
  await bina.reload();
  await bina.getByRole('button', { name: 'Final bill: Lata Raut' }).click();
  await bina.getByRole('button', { name: 'Make the final bill' }).click();
  await expect(bina.getByRole('rowheader', { name: 'Bed charges · General (per day)' })).toBeVisible();
  const split = bina.getByLabel('Who pays');
  await expect(split).toContainText('Star Health pays');
  const fb = await call(bt, 'GET', `/api/admissions/${adm.id}/final-bill`);
  const total = Number(fb.total);
  expect(total).toBeGreaterThanOrEqual(1200);
  expect(fb.payerShare).toBe('1000.00');                                  // the approved amount, not the bill
  expect(fb.patientShare).toBe((total - 1000).toFixed(2));
  await expect(split).toContainText(`₹${(total - 1000).toFixed(2)}`);
  await bina.getByRole('button', { name: 'Finalise the final bill' }).click();
  await expect(bina.getByRole('status').filter({ hasText: 'finalised' })).toBeVisible();
  const done = await call(bt, 'GET', `/api/admissions/${adm.id}/final-bill`);
  expect(done.bill.status).toBe('FINAL');
  expect(done.bill.payerShare.amount).toBe('1000.00');
  expect(done.patientDue).toBe(Math.max(0, total - 1000 - 500).toFixed(2));   // the ₹500 deposit went to the patient's share
  const print = await page.request.get(`${WEB}/api/bills/${done.bill.id}/print`, { headers: h(bt) });
  expect(await print.text()).toContain('Star Health pays ₹1000.00');

  // DEV-073: the claim for the payer's ₹1,000 — sent, a query with a deadline (EC-47), a part settlement with TDS and a
  // deduction (EC-48); what the payer deducted moves to the patient, and the claim closes
  const ist = (days: number) => new Date(Date.now() + 5.5 * 3_600_000 + days * 86_400_000).toISOString().slice(0, 10);
  await menu(bina).filter({ hasText: 'Insurance claims' }).click();
  await expect(bina.getByRole('list', { name: 'Final bills to claim' })).toContainText('Lata Raut · Star Health · ₹1000.00');
  await bina.getByRole('button', { name: 'Make the claim for Lata Raut' }).click();
  await expect(bina.getByRole('status')).toHaveText('The claim is made. Mark it sent when it goes to the payer.');
  let form = bina.getByRole('form', { name: 'Mark sent' });
  await form.getByLabel('Claim number').fill('SH-CL-5521');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(bina.getByRole('status')).toHaveText('The claim is marked sent.');
  form = bina.getByRole('form', { name: 'Record a query' });
  await form.getByLabel("The payer's question").fill('Send the platelet count reports');
  await form.getByLabel('Answer by').fill(ist(2));
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(bina.getByRole('status')).toHaveText('The query is recorded.');
  await bina.getByRole('button', { name: 'Back to all claims' }).click();
  await expect(bina.getByRole('list', { name: 'Queries to answer' })).toContainText(`Due in 2 days · ${ist(2)} · Star Health · SH-CL-5521 · Lata Raut — Send the platelet count reports`);
  await bina.getByRole('list', { name: 'Queries to answer' }).getByRole('button', { name: 'Open the claim of Lata Raut' }).click();
  form = bina.getByRole('form', { name: 'Answer the query' });
  await form.getByLabel('Answer sent').fill('Reports sent by email');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(bina.getByRole('status')).toHaveText('The answer is recorded.');
  await bina.getByRole('button', { name: 'Record money received' }).click();
  form = bina.getByRole('form', { name: 'Record money received' });
  await form.getByLabel('Paid (₹)').fill('900');
  await form.getByRole('button', { name: 'Add a deduction line' }).click();
  await form.getByLabel('Line 1 amount (₹)').fill('50');
  await form.getByRole('button', { name: 'Add a deduction line' }).click();
  await form.getByLabel('Line 2 reason').selectOption({ label: 'Non-payable items' });
  await form.getByLabel('Line 2 amount (₹)').fill('50');
  await form.getByLabel('Bank reference (UTR)').fill('UTR5521');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(bina.getByRole('status')).toHaveText('The settlement is recorded.');
  await expect(bina.getByRole('definition')).toHaveText(['₹1000.00', '₹900.00', '₹50.00', '₹50.00', '₹0.00', '₹0.00', '₹50.00']);
  // DEV-074: the ₹50 still to come is in the receivables, sent today
  const owed = await call(bt, 'GET', '/api/claims/receivables');
  expect(owed.total).toMatchObject({ claims: 1, d0to30: '50.00', total: '50.00' });
  expect(owed.claims[0]).toMatchObject({ claimNumber: 'SH-CL-5521', bucket: 'D0_30', ageDays: 0, outstanding: '50.00' });
  const dueBefore = Number((await call(bt, 'GET', `/api/patients/${p.id}/account`)).due);
  await bina.getByRole('button', { name: 'Move to the patient' }).click();
  form = bina.getByRole('form', { name: 'Move to the patient' });
  await form.getByLabel('Amount (₹)').fill('50');
  await form.getByLabel('Why').fill('Non-payable items; Lata told at the desk');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(bina.getByRole('status')).toHaveText("Moved to the patient's account.");
  await expect(bina.getByRole('heading', { level: 2 }).filter({ hasText: 'Lata Raut' })).toContainText('Closed');
  expect(Number((await call(bt, 'GET', `/api/patients/${p.id}/account`)).due) - dueBefore).toBe(50);
  const claims = await call(bt, 'GET', '/api/claims');
  expect(claims[0]).toMatchObject({ status: 'CLOSED', claimNumber: 'SH-CL-5521', settled: '900.00', outstanding: '0.00' });
  await bina.getByRole('button', { name: 'Back to all claims' }).click();
  const owedNow = bina.getByRole('region', { name: 'Claim receivables' });
  await owedNow.getByRole('button', { name: 'Show the report' }).click();
  await expect(owedNow.getByText('No payer owes anything on that date.')).toBeVisible();
});

test('DEV-070: the desk keeps the patient\'s insurance on the record and sees it when admitting', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `cv${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 171).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const call = async (t: string, path: string, data: unknown) => {
    const r = await page.request.post(`${WEB}${path}`, { headers: { Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId,
      'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` }, data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.json();
  };
  const room = await call(token, '/api/charge-items', { code: 'RM-GEN', name: 'General ward bed', kind: 'ROOM', price: '1000', taxCategory: 'EXEMPT' });
  const cls = await call(token, '/api/bed-classes', { name: 'General', chargeItemId: room.id });
  const ward = await call(token, '/api/wards', { name: 'Medical ward', kind: 'GENERAL' });
  await call(token, `/api/wards/${ward.id}/beds`, { bedClassId: cls.id, codes: ['G1'] });
  await call(token, '/api/doctors', { fullName: 'Dr. Deepak Joshi', specialty: 'General Medicine' });

  // the owner sets up the insurer and its plan in Settings
  await menu(page).filter({ hasText: 'Settings' }).click();
  const payers = page.getByRole('form', { name: 'Add the payer' });
  await payers.getByLabel('Payer name').fill('Star Health');
  await payers.getByRole('button', { name: 'Add the payer' }).click();
  await page.getByRole('button', { name: 'Plans of Star Health' }).click();
  const plan = page.getByRole('form', { name: 'Add a plan to Star Health' });
  await plan.getByLabel('Plan name').fill('Family Health Optima');
  await plan.getByLabel('Room rent it pays a day, rupees (if limited)').fill('3000');
  await plan.getByRole('button', { name: 'Add a plan to Star Health' }).click();
  await expect(page.getByRole('list', { name: 'Plans of Star Health' })).toContainText('Family Health Optima · Room rent up to ₹3000.00 a day');

  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 173).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const phone = `9${String(base + 179).slice(-9)}`;
  await call(await staffToken(rita), '/api/patients', { fullName: 'Vinod Kale', sex: 'MALE', ageYears: 46, phone, confirmedNew: true });

  // at registration: the desk adds his card, a cover held by his wife
  await menu(rita).filter({ hasText: 'Reception' }).click();
  await rita.getByRole('searchbox', { name: 'Find a patient' }).fill(phone);
  await rita.getByRole('button', { name: 'Open Vinod Kale' }).click();
  const panel = rita.getByRole('region', { name: 'Insurance and schemes' });
  await expect(panel).toContainText('No insurance or scheme on file: the patient pays.');
  await panel.getByRole('button', { name: 'Add insurance or a scheme' }).click();
  const form = panel.getByRole('form', { name: 'Add insurance or a scheme' });
  await form.getByLabel('Payer').selectOption({ label: 'Star Health · Insurer' });
  await form.getByLabel('Plan').selectOption({ label: 'Family Health Optima' });
  await form.getByLabel('Member, policy or card number').fill('SH/FHO/77120');
  await form.getByLabel('Whose cover').selectOption({ label: "The spouse's" });
  await form.getByLabel('Name of the card holder').fill('Sunita Kale');
  await form.getByLabel('Sum insured in rupees (if known)').fill('5,00,000');
  await form.getByRole('button', { name: 'Save the cover' }).click();
  await expect(panel.getByRole('status')).toHaveText('The cover is added.');
  const line = 'Star Health · Family Health Optima · Member no. SH/FHO/77120 · Cover of Sunita Kale (spouse) · sum insured ₹500000.00 · Room rent up to ₹3000.00 a day';
  await expect(panel.getByRole('listitem')).toContainText([line]);

  // at admission: the same cover is shown
  await menu(rita).filter({ hasText: 'In-patients' }).click();
  const admit = rita.getByRole('region', { name: 'Admit a patient' });
  await admit.getByLabel('Find a patient').fill(phone);
  await admit.getByRole('button', { name: 'Admit Vinod Kale' }).click();
  await expect(admit.getByRole('region', { name: 'Insurance and schemes' })).toContainText(line);
});

test('DEV-075: a doctor earns her payout as her bill is paid, by the rule in force, and gives it back when the bill is cancelled', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `po${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 171).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.status() === 204 ? null : r.json();
  };
  await call(token, 'POST', '/api/charge-items/starter');
  await call(token, 'POST', '/api/doctors', { fullName: 'Dr. Sneha Kale', specialty: 'General Medicine' });
  const month = new Date(Date.now() + 5.5 * 3_600_000).toISOString().slice(0, 7);

  // the owner's rule: 60% of Dr. Kale's consultations
  await menu(page).filter({ hasText: 'Doctor payouts' }).click();
  const rules = page.getByRole('region', { name: 'Payout rules' });
  const form = rules.getByRole('form', { name: 'Add the rule' });
  await form.getByLabel('Doctor', { exact: true }).selectOption({ label: 'Dr. Sneha Kale' });
  await form.getByLabel('For').selectOption({ label: 'Consultations' });
  await form.getByLabel('Percentage').fill('60');
  await form.getByRole('button', { name: 'Add the rule' }).click();
  await expect(rules.getByRole('status')).toHaveText('The rule is saved.');
  await expect(rules.getByRole('list', { name: 'Payout rules' })).toContainText('Dr. Sneha Kale · Consultations · 60% of the line');
  // DEV-076: she is a visiting consultant with a PAN, for TDS on her statements
  const tds = page.getByRole('region', { name: 'TDS on professional fees' });
  await tds.getByLabel('PAN of Dr. Sneha Kale').fill('ABCDE1234F');
  await tds.getByRole('button', { name: 'Save Dr. Sneha Kale' }).click();
  await expect(tds.getByRole('status')).toHaveText('Dr. Sneha Kale saved.');
  await expect(tds.getByRole('form', { name: 'TDS rates' }).getByLabel('Tax year threshold (₹)')).toHaveValue('50000.00');

  // the billing desk names her on the consultation line
  const bina = await invite(page, browser, short, { name: 'Bina Bhagat', mobile: `7${String(base + 173).slice(-9)}`, login: 'bina', roles: ['Billing'] });
  const rita = await invite(page, browser, short, { name: 'Rita Patil', mobile: `7${String(base + 179).slice(-9)}`, login: 'rita', roles: ['Reception'] });
  const bt = await staffToken(bina), rt = await staffToken(rita);
  const phone = `9${String(base + 181).slice(-9)}`;
  await call(rt, 'POST', '/api/patients', { fullName: 'Kishor Mohod', sex: 'MALE', ageYears: 44, phone, confirmedNew: true });
  await menu(bina).filter({ hasText: 'Billing' }).click();
  await bina.getByLabel('Find the patient (name, number or mobile)').fill(phone);
  await bina.getByRole('button', { name: 'Bill Kishor Mohod' }).click();
  const draft = bina.getByRole('region', { name: 'Draft bill' });
  const add = draft.getByRole('form', { name: 'Add to the bill' });
  await add.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await add.getByLabel('Doctor who earns it').selectOption({ label: 'Dr. Sneha Kale' });
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(draft.getByRole('row').filter({ hasText: 'OPD consultation' })).toContainText('Dr. Sneha Kale');
  await draft.getByRole('button', { name: 'Finalise the bill' }).click();
  await expect(bina.getByRole('region', { name: /^Bill / })).toBeVisible();
  const bill = (await call(bt, 'GET', '/api/bills'))[0];
  expect(bill).toMatchObject({ status: 'FINAL', payable: '300.00' });

  // paid in two halves: half her ₹180, then the rest
  const net = async () => {
    const m = await call(token, 'GET', `/api/payouts/months/${month}`);
    return (m.doctors as { doctorName: string; net: string; reversed: string }[]).find((d) => d.doctorName === 'Dr. Sneha Kale');
  };
  expect(await net()).toBeUndefined();
  await call(bt, 'POST', `/api/bills/${bill.id}/payments/cash`, { amount: '150' });
  expect((await net())!.net).toBe('90.00');
  await call(bt, 'POST', `/api/bills/${bill.id}/payments/cash`, { amount: '150' });
  expect((await net())!.net).toBe('180.00');

  // cancelled: what she earned goes back
  const latest = await call(token, 'GET', `/api/bills/${bill.id}`);
  await call(token, 'POST', `/api/bills/${bill.id}/cancel`, { reason: 'Billed twice', version: latest.version });
  expect(await net()).toMatchObject({ net: '0.00', reversed: '180.00' });
  expect(await call(token, 'GET', `/api/payouts/months/${month}/statements`)).toEqual([]);   // statements come when the month is closed
  await menu(page).filter({ hasText: 'Doctor payouts' }).click();   // the owner's page was inviting staff
  const months = page.getByRole('region', { name: "Doctors' payouts by month" });
  await expect(months.getByRole('table', { name: 'Totals by doctor' })).toContainText('Dr. Sneha Kale');
  await expect(months.getByRole('table', { name: 'Payout lines' }).getByRole('row')).toHaveCount(5);

  // DEV-082: the owner exports today for Tally: the bill, the two cash receipts and the cancellation's credit note
  const today = new Date(Date.now() + 5.5 * 3_600_000).toISOString().slice(0, 10);
  await menu(page).filter({ hasText: 'Tally export' }).click();
  const period = page.getByRole('form', { name: 'Period to export' });
  await period.getByLabel('From').fill(today);
  await period.getByLabel('To').fill(today);
  await period.getByRole('button', { name: 'Check the period' }).click();
  const vt = page.getByRole('table', { name: 'Vouchers in the period' });
  await expect(vt.getByRole('row').nth(1)).toHaveText('Sales (bills)1₹300.00');
  await expect(vt.getByRole('row').nth(2)).toHaveText('Credit notes1₹300.00');
  await expect(vt.getByRole('row').nth(3)).toHaveText('Receipts2₹300.00');
  await page.getByRole('button', { name: 'Export for Tally' }).click();
  await expect(page.getByRole('status')).toHaveText('Exported: 4 vouchers. Download the masters file, then the vouchers file.');
  const [ex] = await call(token, 'GET', '/api/tally/exports') as { id: string }[];
  const xml = await (await page.request.get(`${WEB}/api/tally/exports/${ex.id}/vouchers`, { headers: h(token) })).text();
  expect(xml.match(/<VOUCHER /g)).toHaveLength(4);
  expect(xml).toContain('<LEDGERNAME>Consultation fees</LEDGERNAME>');
  expect(xml).not.toContain('Kishor');   // no patient names
  const masters = await (await page.request.get(`${WEB}/api/tally/exports/${ex.id}/masters`, { headers: h(token) })).text();
  expect(masters).toContain('<PARENT>Sundry Debtors</PARENT>');
});

test('DEV-077: a night duty belongs to the day it starts; a swap is asked, accepted and approved, and the duties move', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `ro${Date.now().toString(36)}`;
  const base = Date.now();
  const ownerMobile = `8${String(base + 191).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);
  const token = await staffToken(page);
  const me = await (await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
  const branchId = (me.facilities as { id: string }[])[0].id;
  const h = (t: string) => ({ Authorization: `Bearer ${t}`, 'X-Facility-Id': branchId, 'Idempotency-Key': `qa-${Date.now()}-${Math.floor(Math.random() * 1e9)}` });
  const call = async (t: string, method: 'GET' | 'POST', path: string, data?: unknown) => {
    const r = method === 'GET' ? await page.request.get(`${WEB}${path}`, { headers: h(t) }) : await page.request.post(`${WEB}${path}`, { headers: h(t), data });
    expect(r.status(), `${path}: ${await r.text()}`).toBeLessThan(300);
    return r.status() === 204 ? null : r.json();
  };
  const asha = await invite(page, browser, short, { name: 'Asha Kamble', mobile: `7${String(base + 193).slice(-9)}`, login: 'asha', roles: ['Nurse'] });
  const bina = await invite(page, browser, short, { name: 'Bina More', mobile: `7${String(base + 197).slice(-9)}`, login: 'bina', roles: ['Nurse'] });

  // the owner adds the shifts in the roster screen
  await menu(page).filter({ hasText: 'Duty roster' }).click();
  const add = page.getByRole('form', { name: 'Add the shift' });
  for (const [code, name, from, to, brk] of [['M', 'Morning', '07:00', '15:00', '30'], ['N', 'Night', '22:00', '07:00', '60']]) {
    await add.getByLabel('Code').fill(code);
    await add.getByLabel('Name').fill(name);
    await add.getByLabel('Starts').fill(from);
    await add.getByLabel('Ends').fill(to);
    await add.getByLabel('Break (minutes)').fill(brk);
    await add.getByRole('button', { name: 'Add the shift' }).click();
    await expect(page.getByRole('status')).toHaveText('The shift is added.');
  }
  await expect(page.getByRole('list', { name: 'Shifts' })).toContainText('N · Night · 22:00–07:00 (next day) · break 60 min · 8 h');

  // nights for Asha the day after tomorrow, mornings for Bina the day after
  const ist = (days: number) => new Date(Date.now() + 5.5 * 3_600_000 + days * 86_400_000).toISOString().slice(0, 10);
  const shifts = await call(token, 'GET', '/api/shifts') as { id: string; code: string }[];
  const staff = await call(token, 'GET', '/api/roster/staff') as { staffId: string; name: string }[];
  const sid = (n: string) => staff.find((s) => s.name === n)!.staffId, shift = (c: string) => shifts.find((s) => s.code === c)!.id;
  const [night] = await call(token, 'POST', '/api/roster', { duties: [{ staffId: sid('Asha Kamble'), dutyDate: ist(2), shiftId: shift('N') }] });
  await call(token, 'POST', '/api/roster', { duties: [{ staffId: sid('Bina More'), dutyDate: ist(3), shiftId: shift('M') }] });
  expect(night).toMatchObject({ dutyDate: ist(2), overnight: true, paidMinutes: 480 });
  expect(night.minutesByDate).toEqual([{ date: ist(2), minutes: 120 }, { date: ist(3), minutes: 420 }]);   // EC-51
  const at = await call(await staffToken(asha), 'GET', `/api/roster?from=${ist(3)}&to=${ist(3)}`) as { shiftCode: string; staffName: string }[];
  expect(at.filter((d) => d.shiftCode === 'N')).toEqual([]);   // the night is on the day it starts

  // Asha asks Bina to exchange, in the roster screen
  await menu(asha).filter({ hasText: 'Duty roster' }).click();
  const weekOf = (d: string) => { const x = new Date(`${d}T00:00:00Z`); x.setUTCDate(x.getUTCDate() - ((x.getUTCDay() + 6) % 7)); return x.toISOString().slice(0, 10); };
  if (weekOf(ist(2)) !== weekOf(ist(0))) await asha.getByRole('button', { name: 'Next week' }).click();
  await asha.getByRole('button', { name: `Asha Kamble, ${ist(2)}: N 22:00–07:00 (next day)` }).click();
  const ask = asha.getByRole('form', { name: 'Ask for a swap' });
  await ask.getByLabel('Colleague').selectOption({ label: 'Bina More' });
  await ask.getByLabel('Reason').fill('Family function');
  await ask.getByRole('button', { name: 'Ask for a swap' }).click();
  await expect(asha.getByRole('status')).toHaveText('The swap is asked. The colleague answers, then a planner approves.');

  // Bina accepts; the owner approves
  await menu(bina).filter({ hasText: 'Duty roster' }).click();
  await bina.getByRole('button', { name: 'Accept the swap with Asha Kamble' }).click();
  await expect(bina.getByRole('status')).toHaveText('Accepted. A planner approves next.');
  await page.reload();   // the owner's page is still on the roster: load the swap Bina accepted
  await page.getByRole('button', { name: 'Approve the swap of Asha Kamble and Bina More' }).click();
  await expect(page.getByRole('status')).toHaveText('Approved. The duties have moved.');
  const after = await call(token, 'GET', `/api/roster?from=${ist(2)}&to=${ist(3)}`) as { shiftCode: string; staffName: string; source: string }[];
  expect(after.map((d) => `${d.shiftCode} ${d.staffName} ${d.source}`).sort()).toEqual(['M Bina More PLAN', 'N Bina More SWAP']);

  // DEV-078: the owner sets the branch's place; Asha checks in and out from her phone, with a selfie
  const place = await call(token, 'GET', '/api/attendance/settings');
  const put = await page.request.put(`${WEB}/api/attendance/settings`, { headers: h(token),
    data: { latitude: 20.932, longitude: 77.7523, radiusM: 150, maxAccuracyM: 100, selfieRequired: true, version: place.version } });
  expect(put.status(), await put.text()).toBeLessThan(300);
  const ashaToken = await staffToken(asha);
  const jpeg = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0]);
  const punch = async (kind: string, lat: number) => page.request.post(
    `${WEB}/api/attendance/punch?kind=${kind}&latitude=${lat}&longitude=77.7523&accuracyM=20&uploadId=qa${kind}${Date.now()}`,
    { headers: { Authorization: `Bearer ${ashaToken}`, 'X-Facility-Id': branchId }, multipart: { selfie: { name: 'me.jpg', mimeType: 'image/jpeg', buffer: jpeg } } });
  const far = await punch('IN', 20.95);
  expect(far.status()).toBe(422);
  expect(await far.text()).toContain('outside-branch');
  const inn = await punch('IN', 20.9325);
  expect(inn.status(), await inn.text()).toBe(200);
  expect((await inn.json()).open).toMatchObject({ status: 'OPEN' });
  const out = await punch('OUT', 20.932);
  expect(out.status(), await out.text()).toBe(200);
  const today = await call(token, 'GET', `/api/attendance?day=${ist(0)}`) as { staffName: string; status: string; punches: unknown[] }[];
  expect(today.find((d) => d.staffName === 'Asha Kamble')).toMatchObject({ status: 'CLOSED' });
  expect(today.find((d) => d.staffName === 'Asha Kamble')!.punches).toHaveLength(2);

  // DEV-079: Asha joined on the 1st of this month at ₹18,000; the owner prepares and approves the month; her payslip comes on WhatsApp
  const month = ist(0).slice(0, 7);
  const ps = await page.request.put(`${WEB}/api/payroll/staff/${sid('Asha Kamble')}`, { headers: h(token), data: { sex: 'FEMALE', joinedOn: `${month}-01`, version: 0 } });
  expect(ps.status(), await ps.text()).toBeLessThan(300);
  await call(token, 'POST', `/api/payroll/staff/${sid('Asha Kamble')}/salaries`, { from: month, basic: '12000', hra: '4800', other: '1200' });
  const draft = await call(token, 'POST', '/api/payroll/runs', { month });
  const slip = (draft.payslips as { name: string; net: string; pf: string; esi: string }[]).find((p) => p.name === 'Asha Kamble')!;
  expect(slip).toMatchObject({ pf: '1440.00', esi: '135.00', net: '16425.00' });   // ₹18,000 − 12% of ₹12,000 − 0.75% of ₹18,000
  await call(token, 'POST', `/api/payroll/runs/${draft.id}/approve`);
  const message = (await waitForTemplate(page.request, `+917${String(base + 193).slice(-9)}`, 'amracare_payroll_payslip'));
  expect(message.join(' ')).toContain('16425.00');

  // DEV-080 (EC-55): Asha's nursing licence on file ended yesterday: her nurse role is held back; the renewal (ending in
  // 10 days) lifts the hold at once and the 15-day reminder comes on WhatsApp
  const ashaMobile = `+917${String(base + 193).slice(-9)}`;
  const licence = (until: string) => call(token, 'POST', `/api/staff/${sid('Asha Kamble')}/licences`,
    { kind: 'NURSING_COUNCIL', number: 'MNC-QA-1', council: 'Maharashtra Nursing Council', validUntil: until });
  await licence(ist(-1));
  const held = await (await page.request.get(`${WEB}/api/me`, { headers: h(ashaToken) })).json();
  expect(held.roles).toEqual([]);
  expect(held.permissions).not.toContain('VITALS_WRITE');
  expect(await waitForTemplate(page.request, ashaMobile, 'amracare_staff_licence_expired')).toContain('nursing council licence');
  const renewed = await licence(ist(10)) as { staffName: string; state: string; roleHeld: boolean }[];
  expect(renewed.find((l) => l.staffName === 'Asha Kamble')).toMatchObject({ state: 'DUE_15', roleHeld: false });
  const back = await (await page.request.get(`${WEB}/api/me`, { headers: h(ashaToken) })).json();
  expect(back.permissions).toContain('VITALS_WRITE');
  expect(await waitForTemplate(page.request, ashaMobile, 'amracare_staff_licence_due')).toContain('nursing council licence');
});
