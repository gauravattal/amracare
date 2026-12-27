// Staff sign in to the web app through the real Keycloak: password, then the code sent on WhatsApp.
import { expect, test, type Page } from '@playwright/test';
import { codeCount, nextCode, seed, signIn, STAFF_PASSWORD, staffPhone, WEB } from './env';

const menu = (page: Page) => page.getByRole('navigation', { name: 'Menu' }).getByRole('link');

test('reception: password + WhatsApp code, own desks, both branches, sign out', async ({ page }) => {
  await signIn(page, 'reception');
  await expect(menu(page)).toHaveText(['Home', 'Reception', 'Appointments', 'OPD queue', 'Doctor schedules', 'In-patients', 'Lab & investigations', 'Billing', 'Duty roster', 'Attendance']);
  await expect(page.getByLabel('Branch').locator('option')).toHaveText(seed().branches.map((b) => b.name).sort());
  await expect(page.getByText('Demo Reception')).toBeVisible();

  // The API answers with the signed-in user (token from the real Keycloak, checked by the backend).
  const token = await page.evaluate(() => {
    const key = Object.keys(sessionStorage).find((k) => k.startsWith('oidc.user:'))!;
    return JSON.parse(sessionStorage.getItem(key)!).access_token as string;
  });
  const me = await page.request.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${token}` } });
  expect(me.status()).toBe(200);
  const body = await me.json();
  expect(body.tenantId).toBe(seed().tenantId);
  expect(body.roles).toEqual(['reception']);
  expect(body.facilities.map((f: { name: string }) => f.name)).toEqual(['Badnera clinic', 'Main hospital, Rajapeth']);

  // DEV-040: a bill on the real backend: an exempt consultation and 7 taxed copies, one round-off, a gap-free number
  const patient = seed().people.find((p) => p.phone)!;
  await menu(page).filter({ hasText: 'Billing' }).click();
  await page.getByLabel('Find the patient (name, number or mobile)').fill(patient.fullName);
  await page.getByRole('button', { name: `Bill ${patient.fullName}` }).first().click();
  const bill = page.getByRole('region', { name: 'Draft bill' });
  const add = bill.getByRole('form', { name: 'Add to the bill' });
  await add.getByLabel('Charge').selectOption({ label: 'OPD consultation · ₹300.00' });
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(bill.getByRole('row').filter({ hasText: 'OPD consultation' })).toBeVisible();
  await add.getByLabel('Charge').selectOption({ label: 'Copy of medical records (per page) · ₹10.00 · GST 18%' });
  await add.getByLabel('Qty').fill('7');
  await add.getByRole('button', { name: 'Add to the bill' }).click();
  await expect(bill.getByRole('status')).toHaveText('Total ₹370.00 · Round off ₹0.00 · Payable ₹370.00');
  await expect(bill.getByRole('table', { name: 'GST by rate (prices include GST)' }).getByRole('row').filter({ hasText: '18%' })).toContainText('59.325.345.3470.00');
  await bill.getByRole('button', { name: 'Finalise the bill' }).click();
  await expect(page.getByRole('heading', { name: /^Bill [A-Z0-9]+\/\d{4}\/\d+$/ })).toBeVisible();
  // DEV-041: ₹70 in cash with change, the rest by UPI through the pretend gateway (the CI servers have no Cashfree keys)
  const pay = page.getByRole('region', { name: 'Payments' });
  const take = pay.getByRole('group', { name: 'Take payment (₹370.00 due)' });
  await take.getByLabel('Amount (₹)').fill('70');
  await take.getByLabel('Cash handed over (₹)').fill('100');
  await expect(take.getByRole('status')).toHaveText('Give back ₹30.00');
  await take.getByRole('button', { name: 'Take payment' }).click();
  await expect(pay.getByText(/^Received ₹70\.00\. Receipt [A-Z0-9]+\/\d{4}\/\d{6}\.$/)).toBeVisible();
  const rest = pay.getByRole('group', { name: 'Take payment (₹300.00 due)' });
  await rest.getByLabel('UPI').check();
  await rest.getByRole('button', { name: 'Show UPI QR' }).click();
  await expect(pay).toContainText('Waiting for UPI payment of ₹300.00');
  await pay.getByRole('button', { name: 'Mark paid (pretend)' }).click();
  await expect(pay.getByText(/^Received ₹300\.00\. Receipt /)).toBeVisible({ timeout: 20_000 });
  await expect(pay.getByRole('status').first()).toContainText('Payable ₹370.00 · paid ₹370.00 · due ₹0.00');
  // DEV-042: an advance goes to the patient's balance, with a receipt from the real series
  await page.getByRole('button', { name: 'Back to bills' }).click();
  await page.getByLabel('Find the patient (name, number or mobile)').fill(patient.fullName);
  await page.getByRole('button', { name: `Account: ${patient.fullName}` }).first().click();
  const account = page.getByRole('region', { name: `Account: ${patient.fullName}` });
  const before = Number((await account.getByRole('status').first().textContent())!.match(/Balance ₹([0-9.]+)/)![1]);
  const advance = account.getByRole('group', { name: 'Take an advance' });
  await advance.getByLabel('Amount (₹)').fill('500');
  await advance.getByRole('button', { name: 'Take advance' }).click();
  await expect(account.getByText(/^Received ₹500\.00\. Receipt [A-Z0-9]+\/\d{4}\/\d{6}\.$/)).toBeVisible();
  await expect(account.getByRole('status').first()).toContainText(`Balance ₹${(before + 500).toFixed(2)}`);

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Staff sign in' })).toBeVisible();
  // The Keycloak session is over too: signing in again asks for the password.
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
});

test('doctor sees the OPD desk only', async ({ page }) => {
  await signIn(page, 'doctor');
  await expect(menu(page)).toHaveText(['Home', 'Appointments', 'OPD queue', 'Triage (vitals)', 'OPD / Doctor', 'Doctor schedules', 'Teleconsultation', 'In-patients', 'Duty roster', 'Attendance']);
});

test('owner sees the management screens', async ({ page }) => {
  await signIn(page, 'owner');
  for (const item of ['Doctor schedules', 'Dashboard', 'Audit log', 'Staff & roles', 'Settings']) await expect(menu(page).filter({ hasText: item })).toHaveCount(1);
});

test('DEV-044: the owner dashboard is built from the real data and refreshes on request', async ({ page }) => {
  await signIn(page, 'owner');
  await menu(page).filter({ hasText: 'Dashboard' }).click();
  await page.getByLabel('Period').selectOption({ label: 'Last 7 days' });
  await page.getByLabel('All my branches').check();
  await page.getByRole('button', { name: 'Refresh now' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Updated just now' })).toBeVisible({ timeout: 15_000 });
  const tiles = page.getByRole('list', { name: 'Key figures' }).getByRole('listitem');
  await expect(tiles).toHaveCount(6);
  // the seeded hospital registered its 5000 made-up patients this week, across both branches
  const patients = Number((await tiles.filter({ hasText: 'New patients' }).locator('.tile-value').textContent())!.replace(/\D/g, ''));
  expect(patients).toBeGreaterThanOrEqual(seed().people.length);
  await expect(tiles.filter({ hasText: 'Net billed' }).locator('.tile-value')).toHaveText(/^−?₹[\d,]+(\.\d{2})?$/);
  await page.getByText('Day by day', { exact: true }).click();
  await expect(page.locator('table.dash-table').last().getByRole('row')).toHaveCount(8);   // header and seven days
});

test('a wrong password never reaches the code step', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.locator('#username').fill('demo.nurse');
  await page.locator('#password').fill('not-the-password');
  await page.locator('#kc-login').click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
  await expect(page.locator('#kc-otp-form')).toHaveCount(0);
});

test('a deep link survives the real login', async ({ page }) => {
  const phone = staffPhone('pharmacist');
  const before = await codeCount(page.request, phone);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.locator('#username').fill('demo.pharmacist');
  await page.locator('#password').fill(STAFF_PASSWORD);
  await page.locator('#kc-login').click();
  await page.locator('#otp').fill(await nextCode(page.request, phone, before));
  await page.locator('#kc-otp-form #kc-login').click();
  await expect(page).toHaveURL(`${WEB}/pharmacy`);
  await expect(page.getByRole('heading', { name: 'Pharmacy & store' })).toBeVisible();

  // DEV-034: the seeded item master converts strips, boxes and loose capsules on the real backend
  await page.getByLabel('Find a medicine').first().fill('amoxicillin 500');
  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const calc = page.getByRole('group', { name: 'Quantity calculator' });
  await calc.getByLabel('Quantity').fill('146');
  await calc.getByLabel('Of').selectOption({ label: 'capsule(s)' });
  await expect(calc.getByRole('status')).toHaveText('= 146 capsule(s) = 1 Box + 4 Strip + 6 capsule(s)');
  await calc.getByLabel('Quantity').fill('3');
  await calc.getByLabel('Of').selectOption({ label: 'Box (100)' });
  await expect(calc.getByRole('status')).toHaveText('= 300 capsule(s) = 3 Box');

  // DEV-036: a batch, opening stock at the first location, the balance in packs, and taking some out
  const batchNo = `QA${Date.now().toString(36).toUpperCase()}`;
  const batch = page.getByRole('form', { name: 'Add batch: Amoxicillin 500 mg capsule' });
  await batch.getByLabel('Batch number').fill(batchNo);
  await batch.getByLabel('Expiry month').fill('2030-12');
  await batch.getByLabel('MRP (₹)').fill('70');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  const add = page.getByRole('form', { name: 'Add opening stock: Amoxicillin 500 mg capsule' });
  await add.getByLabel('Batch').selectOption({ label: `${batchNo} · 2030-12` });
  await add.getByLabel('Units (capsule(s))').fill('146');
  await add.getByRole('button', { name: 'Add opening stock' }).click();
  await expect(add.getByRole('status')).toHaveText('Saved. 146 capsule(s) now here.');
  const here = page.getByRole('region', { name: 'Stock here' });
  const row = here.getByRole('listitem').filter({ hasText: batchNo });
  await expect(row).toContainText('1 Box + 4 Strip + 6 capsule(s)');
  await here.getByRole('button', { name: `Change: Amoxicillin 500 mg capsule ${batchNo}` }).click();
  const change = page.getByRole('form', { name: `Change: Amoxicillin 500 mg capsule ${batchNo}` });
  await change.getByLabel('Units (capsule(s))').fill('147');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(change.getByRole('alert')).toContainText('Not enough stock');
  await change.getByLabel('Units (capsule(s))').fill('46');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(here.getByRole('status')).toHaveText('Saved. 100 capsule(s) now here.');
  await expect(row).toContainText('1 Box');

  // DEV-035: a supplier's invoice, 1 box paid + 1 box free, into the same batch; our own labels
  const grn = page.getByRole('form', { name: 'Receive goods (supplier invoice)' });
  await grn.getByLabel('Invoice number').fill(`INV-${batchNo}`);
  const line = grn.getByRole('group', { name: 'Line 1' });
  await line.getByLabel('Find a medicine').fill('amoxicillin 500');
  await line.getByRole('listitem').filter({ hasText: 'Amoxicillin 500 mg capsule' }).getByRole('button', { name: 'Choose' }).click();
  const chosen = grn.getByRole('group', { name: 'Line 1: Amoxicillin 500 mg capsule' });
  await chosen.getByLabel('Packs paid for').fill('1');
  await chosen.getByLabel('Free packs').fill('1');
  await chosen.getByLabel('Rate per pack (₹, before GST)').fill('400');
  await chosen.getByLabel('Batch number').fill(batchNo);
  await chosen.getByLabel('Expiry month').fill('2030-12');
  await chosen.getByLabel('MRP (₹)').fill('70');
  await expect(grn.getByRole('status').filter({ hasText: 'Lines add up' })).toHaveText('Lines add up to ₹420.00');
  await grn.getByRole('button', { name: 'Receive into stock' }).click();
  await expect(grn.getByRole('status').filter({ hasText: 'received' })).toContainText('received: ₹420.00. 2 labels to print.');
  await expect(row).toContainText('3 Box');
  const labelsButton = grn.getByRole('button', { name: /^Print 2 labels: GRN\// });
  const popup = page.waitForEvent('popup');
  await labelsButton.click();
  const labels = await popup;
  await expect(labels.locator('.label')).toHaveCount(2);
  await expect(labels.locator('.label').first()).toContainText(`Batch ${batchNo} · Exp 12/2030`);
  await labels.close();

  // DEV-037: the dispensing desk is there and the Schedule H1 register prints from the real backend
  const disp = page.getByRole('region', { name: 'Dispense prescriptions' });
  await expect(disp.getByLabel('Signed on')).toBeVisible();
  const h1 = page.waitForEvent('popup');
  await disp.getByRole('button', { name: 'Print the H1 register' }).click();
  const register = await h1;
  await expect(register.locator('h1')).toContainText('Schedule H1 register');
  await register.close();

  // DEV-038: a count of the dispensing counter on the real backend, finished and then cancelled (the location is free again)
  const sc = page.getByRole('region', { name: 'Stock counts' });
  await sc.getByLabel('Location').selectOption({ label: 'Pharmacy counter' });
  await sc.getByRole('button', { name: 'Start a count' }).click();
  const card = sc.getByRole('group', { name: 'Pharmacy counter · Counting' });
  await expect(card).toBeVisible();
  for (const input of await card.getByRole('textbox').all()) await input.fill('0');
  await card.getByRole('button', { name: 'Finish counting' }).click();
  const waiting = sc.getByRole('group', { name: 'Pharmacy counter · Waiting for approval' });
  await expect(waiting).toBeVisible();
  await waiting.getByRole('button', { name: 'Cancel the count' }).click();
  await expect(sc.getByRole('group', { name: 'Pharmacy counter · Cancelled' }).first()).toBeVisible();

  // DEV-039: a high reorder level puts Amoxicillin on the alerts and on the reorder list of its last supplier, ready for WhatsApp
  const lvl = page.getByRole('form', { name: 'Reorder level at this branch: Amoxicillin 500 mg capsule' });
  await lvl.getByLabel('Reorder at or below (capsule(s))').fill('100000');
  await lvl.getByLabel('Order up to (capsule(s))').fill('200000');
  await lvl.getByLabel('Order in').selectOption({ label: 'Box (100)' });
  await lvl.getByRole('button', { name: 'Save the level' }).click();
  await expect(lvl.getByRole('status')).toHaveText('Changes saved.');
  await expect(page.getByRole('region', { name: 'Stock alerts' })).toContainText('Amoxicillin 500 mg capsule:');
  const group = page.getByRole('region', { name: 'Reorder list' }).getByRole('group', { name: 'Amravati Medical Agencies' });
  await expect(group).toContainText('Amoxicillin 500 mg capsule');
  await expect(group.getByRole('link', { name: 'Send to Amravati Medical Agencies on WhatsApp' })).toHaveAttribute('href', /^https:\/\/wa\.me\/919822000001\?text=/);
});
