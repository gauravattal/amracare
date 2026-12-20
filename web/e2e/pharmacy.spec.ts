// DEV-034 the pharmacy's item master in the browser, against fake-stock.ts: strips, boxes and loose capsules convert,
// batches price loose units from the MRP, bottles are whole, admins keep locations. DEV-036: opening stock, balances in
// packs, take out, correct, move; a shortage reads as such; emergency issues waiting for stock are listed. DEV-035 goods
// receipt and labels. DEV-037 dispensing against the newest prescription, the H1 register, write-offs and recalls.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, PHARMACIST, RECEPTION } from './fake-keycloak';
import { fakeStock } from './fake-stock';

test.use({ serviceWorkers: 'block' });
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'DRUG_MANAGE', 'LAB_MANAGE', 'STOCK_READ', 'STOCK_APPROVE'] };   // SETTINGS_MANAGE too: pharmacy settings

test('the pharmacist converts strips, boxes and loose capsules and prices them from a batch', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const items = page.getByRole('list', { name: 'Stock items' });
  await expect(items.getByRole('listitem').filter({ hasText: 'Amoxicillin' })).toContainText('Strip of 10 capsule(s), Box of 100 capsule(s)');
  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const calc = page.getByRole('group', { name: 'Quantity calculator' });
  await calc.getByLabel('Of').selectOption({ label: 'Box (100)' });
  await expect(calc.getByRole('status')).toHaveText('= 100 capsule(s) = 1 Box');
  await calc.getByLabel('Quantity').fill('146');
  await calc.getByLabel('Of').selectOption({ label: 'capsule(s)' });
  await expect(calc.getByRole('status')).toHaveText('= 146 capsule(s) = 1 Box + 4 Strip + 6 capsule(s)');

  const batch = page.getByRole('form', { name: 'Add batch: Amoxicillin 500 mg capsule' });
  await batch.getByLabel('Batch number').fill('am2701x');
  await batch.getByLabel('Expiry month').fill('2028-06');
  await batch.getByLabel('MRP (₹)').fill('71.505');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  await expect(page.getByRole('alert')).toHaveText('Enter the MRP in rupees, e.g. 35.50.');
  await batch.getByLabel('MRP (₹)').fill('71.50');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  await expect(page.locator('.stock-detail')).toContainText('AM2701X · expires 2028-06 · MRP ₹71.50 per Strip · ₹7.15 each');
  const body = reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/batches'))!.postDataJSON();
  expect(body).toEqual({ batchNo: 'am2701x', expiry: '2028-06', mrp: '71.50', mrpPackId: 'p-strip' });

  await page.getByRole('button', { name: 'Close: Amoxicillin 500 mg capsule' }).click();
  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const calc2 = page.getByRole('group', { name: 'Quantity calculator' });
  await calc2.getByLabel('Quantity').fill('13');
  await calc2.getByLabel('Of').selectOption({ label: 'capsule(s)' });
  await calc2.getByLabel('Price with batch').selectOption({ label: 'AM2701X · 2028-06' });
  await expect(calc2.getByRole('status')).toHaveText('= 13 capsule(s) = 1 Strip + 3 capsule(s) · ₹92.95');
  await expectAccessible(page, 'stock item');

  const pack = page.getByRole('form', { name: 'Add pack: Amoxicillin 500 mg capsule' });
  await pack.getByLabel('Pack name (e.g. Strip)').fill('Strip of 15');
  await pack.getByLabel('Units in one pack').fill('15');
  await pack.getByRole('button', { name: 'Add pack' }).click();
  await expect(page.getByRole('list', { name: 'Stock items' }).getByRole('listitem').filter({ hasText: 'Amoxicillin' })).toContainText('Strip of 15 of 15 capsule(s)');
});

test('a syrup bottle is never opened, and the admin keeps items and locations', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Make stock items for all medicines' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Added 39; 2 already had one.' })).toBeVisible();
  await page.getByRole('button', { name: 'Open: Paracetamol 250 mg/5 ml syrup' }).click();
  await expect(page.locator('.stock-detail')).toContainText('This item is not sold loose: use whole packs.');

  await page.getByRole('button', { name: 'Add an item (not a medicine)' }).click();
  const form = page.getByRole('form', { name: 'Add an item (not a medicine)' });
  await form.getByLabel('Name', { exact: true }).fill('Syringe 5 ml');
  await form.getByLabel('Pack name (e.g. Strip)').fill('Box');
  await form.getByLabel('Units in one pack').fill('100');
  await form.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('list', { name: 'Stock items' })).toContainText('Syringe 5 ml');

  const locs = page.getByRole('region', { name: 'Stock locations at this branch' });
  const add = page.getByRole('form', { name: 'Add location' });
  await add.getByLabel('Location name').fill('Ward 3 cabinet');
  await add.getByLabel('Kind').selectOption('WARD');
  await add.getByRole('button', { name: 'Add location' }).click();
  await expect(locs.getByRole('listitem').filter({ hasText: 'Ward 3 cabinet' })).toContainText('Ward');
  await locs.getByRole('button', { name: 'Switch off: Main store' }).click();
  await expect(locs.getByRole('listitem').filter({ hasText: 'Main store' })).toContainText('Switched off');
  await expectAccessible(page, 'pharmacy admin');
});

test('the pharmacist adds opening stock, sees it in packs, takes some out, corrects and moves it', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const here = page.getByRole('region', { name: 'Stock here' });
  await expect(here).toContainText('Nothing in stock at this location.');
  await expect(page.getByRole('region', { name: 'Emergency issues waiting for stock' })).toContainText('Amoxicillin 500 mg capsule · 4 waiting · Main store · Ward 3 night');

  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const batch = page.getByRole('form', { name: 'Add batch: Amoxicillin 500 mg capsule' });
  await batch.getByLabel('Batch number').fill('AM1');
  await batch.getByLabel('Expiry month').fill('2028-06');
  await batch.getByLabel('MRP (₹)').fill('70');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  const add = page.getByRole('form', { name: 'Add opening stock: Amoxicillin 500 mg capsule' });
  await add.getByLabel('Units (capsule(s))').fill('146');
  await add.getByLabel('Cost of one unit (₹, optional)').fill('4.25');
  await add.getByRole('button', { name: 'Add opening stock' }).click();
  await expect(add.getByRole('status')).toHaveText('Saved. 146 capsule(s) now here.');
  const body = reg.requests.find((r) => r.url().endsWith('/api/stock/receive'))!.postDataJSON();
  expect(body).toMatchObject({ locationId: 'l-1', qty: 146, unitCost: '4.25', reason: 'Opening stock' });

  const row = here.getByRole('listitem').filter({ hasText: 'AM1' });
  await expect(row).toContainText('1 Box + 4 Strip + 6 capsule(s)');
  await expectAccessible(page, 'stock here');

  await here.getByRole('button', { name: 'Change: Amoxicillin 500 mg capsule AM1' }).click();
  const change = page.getByRole('form', { name: 'Change: Amoxicillin 500 mg capsule AM1' });
  await change.getByLabel('Units (capsule(s))').fill('200');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(change.getByRole('alert')).toHaveText('Not enough stock in that batch here. Choose another batch or a smaller quantity.');
  await change.getByLabel('Units (capsule(s))').fill('46');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(here.getByRole('status')).toHaveText('Saved. 100 capsule(s) now here.');
  await expect(row).toContainText('1 Box');

  await here.getByRole('button', { name: 'Change: Amoxicillin 500 mg capsule AM1' }).click();
  await change.getByLabel('Correct the count').check();
  await change.getByLabel('Units (capsule(s))').fill('-3');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(change.getByRole('alert')).toHaveText('Write a reason.');
  await change.getByLabel('Reason').fill('Count found 3 less');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(row).toContainText('9 Strip + 7 capsule(s)');

  await here.getByRole('button', { name: 'Change: Amoxicillin 500 mg capsule AM1' }).click();
  await change.getByLabel('Move to another location').check();
  await expect(change.getByLabel('Move to', { exact: true })).toHaveValue('l-2');
  await change.getByLabel('Units (capsule(s))').fill('20');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(row).toContainText('7 Strip + 7 capsule(s)');
  await here.getByLabel('Location').selectOption({ label: 'Pharmacy counter' });
  await expect(here.getByRole('listitem').filter({ hasText: 'AM1' })).toContainText('2 Strip');
  const t = reg.requests.find((r) => r.url().endsWith('/api/stock/transfer'))!.postDataJSON();
  expect(t).toMatchObject({ fromLocationId: 'l-1', toLocationId: 'l-2', qty: 20 });
});

test('the pharmacist receives a supplier invoice with free packs and prints our own labels (DEV-035)', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const sup = page.getByRole('form', { name: 'Add supplier' });
  await sup.getByLabel('Name').fill('Vidarbha Distributors');
  await sup.getByLabel('GSTIN').fill('27AAPFU0939F1Z');
  await sup.getByRole('button', { name: 'Add supplier' }).click();
  await expect(sup.getByRole('alert')).toHaveText('Enter a name; a GSTIN has 15 characters and a mobile 10 digits.');
  await sup.getByLabel('GSTIN').fill('27aapfu0939f1zv');
  await sup.getByRole('button', { name: 'Add supplier' }).click();
  await expect(page.getByRole('region', { name: 'Suppliers' })).toContainText('Vidarbha Distributors');
  expect(reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/suppliers'))!.postDataJSON()).toEqual({ name: 'Vidarbha Distributors', gstin: '27AAPFU0939F1ZV' });

  const grn = page.getByRole('form', { name: 'Receive goods (supplier invoice)' });
  await grn.getByLabel('Invoice number').fill('AMA/2231');
  await grn.getByLabel('Invoice date').fill('2027-03-08');
  const line = grn.getByRole('group', { name: 'Line 1' });
  await line.getByLabel('Find a medicine').fill('amox');
  await line.getByRole('button', { name: 'Choose' }).click();
  const chosen = grn.getByRole('group', { name: 'Line 1: Amoxicillin 500 mg capsule' });
  await expect(chosen.getByLabel('Pack on the invoice')).toHaveValue('p-box');
  await chosen.getByLabel('Packs paid for').fill('3');
  await chosen.getByLabel('Free packs').fill('1');
  await chosen.getByLabel('Rate per pack (₹, before GST)').fill('500');
  await chosen.getByLabel('Discount %').fill('10');
  await expect(chosen.getByLabel('GST %')).toHaveValue('5');
  await chosen.getByLabel('GST %').fill('12');
  await expect(chosen).toContainText('Line amount ₹1512.00 with GST');
  await expect(grn.getByRole('status')).toHaveText('Lines add up to ₹1512.00');
  await grn.getByRole('button', { name: 'Receive into stock' }).click();
  await expect(grn.getByRole('alert')).toHaveText('Check each line: packs, rate, discount, GST, batch number and expiry month.');
  await chosen.getByLabel('Batch number').fill('am2701x');
  await chosen.getByLabel('Expiry month').fill('2028-06');
  await chosen.getByLabel('MRP (₹)').fill('70');
  await expect(chosen.getByLabel('MRP printed on')).toHaveValue('p-strip');
  await grn.getByLabel('Invoice total (₹, to check)').fill('1512');
  await expectAccessible(page, 'goods receipt');
  await grn.getByRole('button', { name: 'Receive into stock' }).click();
  await expect(grn.getByRole('status').filter({ hasText: 'received' })).toHaveText('GRN/26-27/000001 received: ₹1512.00. 4 labels to print.');
  const body = reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/grns'))!.postDataJSON();
  expect(body).toEqual({ supplierId: 'su-1', locationId: 'l-1', invoiceNo: 'AMA/2231', invoiceDate: '2027-03-08', invoiceTotal: '1512',
    lines: [{ itemId: 's-amox', packId: 'p-box', qtyPacks: 3, freePacks: 1, rate: '500', discountPct: '10', gstRate: '12', batchNo: 'am2701x', expiry: '2028-06', mrp: '70', mrpPackId: 'p-strip' }] });
  await expect(page.getByRole('region', { name: 'Recent goods receipts' })).toContainText('GRN/26-27/000001 · Amravati Medical Agencies · invoice AMA/2231 of 2027-03-08 · ₹1512.00');

  const popup = page.waitForEvent('popup');
  await grn.getByRole('button', { name: 'Print 4 labels: GRN/26-27/000001' }).click();
  await (await popup).waitForLoadState();
  expect(reg.requests.some((r) => r.url().endsWith('/api/grns/g-1/labels'))).toBe(true);

  // the same invoice twice is refused with the reason
  await grn.getByLabel('Invoice number').fill('DUP-1');
  const again = grn.getByRole('group', { name: 'Line 1' });
  await again.getByLabel('Find a medicine').fill('amox');
  await again.getByRole('button', { name: 'Choose' }).click();
  const l2 = grn.getByRole('group', { name: 'Line 1: Amoxicillin 500 mg capsule' });
  await l2.getByLabel('Packs paid for').fill('1');
  await l2.getByLabel('Rate per pack (₹, before GST)').fill('500');
  await l2.getByLabel('Batch number').fill('X1');
  await l2.getByLabel('Expiry month').fill('2028-06');
  await l2.getByLabel('MRP (₹)').fill('70');
  await grn.getByRole('button', { name: 'Receive into stock' }).click();
  await expect(grn.getByRole('alert')).toHaveText('This invoice from this supplier has already been received.');
});

test('the pharmacist dispenses a changed prescription, prints the H1 register, asks for a write-off and recalls a batch (DEV-037)', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const disp = page.getByRole('region', { name: 'Dispense prescriptions' });
  await expect(disp.getByRole('region', { name: 'Changed after dispensing: check these' }))
    .toContainText('Sunita Wankhade: version 1 was given, the doctor signed version 2 · Fewer days');

  // stock to give from: a batch and opening stock of 30
  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const batch = page.getByRole('form', { name: 'Add batch: Amoxicillin 500 mg capsule' });
  await batch.getByLabel('Batch number').fill('AM1');
  await batch.getByLabel('Expiry month').fill('2028-06');
  await batch.getByLabel('MRP (₹)').fill('70');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  const add = page.getByRole('form', { name: 'Add opening stock: Amoxicillin 500 mg capsule' });
  await add.getByLabel('Units (capsule(s))').fill('30');
  await add.getByRole('button', { name: 'Add opening stock' }).click();
  await expect(add.getByRole('status')).toHaveText('Saved. 30 capsule(s) now here.');

  await disp.getByRole('list', { name: 'Dispense prescriptions' }).getByRole('button', { name: 'Open: Sunita Wankhade' }).click();
  const form = disp.getByRole('form', { name: 'Dispense for Sunita Wankhade' });
  await expect(form).toContainText('Version 1 was given before. Check what changed before giving more.');
  await expect(form.getByLabel('Give from')).toHaveValue('l-2');   // the dispensing counter first
  await form.getByLabel('Give from').selectOption({ label: 'Main store' });
  const line = form.getByRole('group', { name: '1. Amoxicillin 500 mg capsule' });
  await expect(line).toContainText('1 capsule · three times a day · 5 days');
  await expect(line.getByLabel('Units (capsule)')).toHaveValue('15');
  await expect(line.getByLabel('Batch')).toContainText('AM1 · 2028-06 · 3 Strip');
  await expectAccessible(page, 'dispense');
  await form.getByRole('button', { name: 'Give medicines' }).click();
  const done = disp.getByRole('region', { name: 'Medicines given' });
  await expect(done.getByRole('status')).toHaveText('DSP/26-27/000001 given: ₹105.00.');
  await expect(done).toContainText('Amoxicillin 500 mg capsule: 15 from batch AM1 (expires 2028-06) · ₹105.00');
  const body = reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/dispensations'))!.postDataJSON();
  expect(body).toEqual({ prescriptionId: 'rx-1', version: 2, locationId: 'l-1', lines: [{ rxLine: 1, itemId: 's-amox', qty: 15 }] });
  await done.getByRole('button', { name: 'Back to the list' }).click();

  const popup = page.waitForEvent('popup');
  await disp.getByRole('button', { name: 'Print the H1 register' }).click();
  await (await popup).waitForLoadState();
  expect(reg.requests.some((r) => r.url().includes('/api/h1-register/print?from='))).toBe(true);

  // a write-off waits for approval
  const here = page.getByRole('region', { name: 'Stock here' });
  await here.getByRole('button', { name: 'Change: Amoxicillin 500 mg capsule AM1' }).click();
  const change = page.getByRole('form', { name: 'Change: Amoxicillin 500 mg capsule AM1' });
  await change.getByLabel('Ask to write off').check();
  await change.getByLabel('Units (capsule(s))').fill('5');
  await change.getByLabel('Reason').fill('Strips torn');
  await change.getByRole('button', { name: 'Save the change' }).click();
  await expect(here.getByRole('status')).toHaveText('Write-off asked; it waits for approval.');
  const wo = page.getByRole('region', { name: 'Write-offs' });
  await expect(wo.getByRole('listitem').filter({ hasText: 'Strips torn' })).toContainText('Waiting for approval');
  await expect(wo.getByRole('button', { name: /^Approve/ })).toHaveCount(0);

  // a recall moves the batch to quarantine
  await page.getByRole('button', { name: 'Recall batch: AM1' }).click();
  await page.getByLabel('Recall reason').fill('Manufacturer recall');
  await page.getByRole('button', { name: 'Recall AM1' }).click();
  await expect(page.locator('.stock-detail').getByRole('status').filter({ hasText: 'Recalled' })).toHaveText('Recalled. 15 units moved to quarantine.');
  await expect(page.getByRole('region', { name: 'Stock here' })).toContainText('Nothing in stock at this location.');
});

test('the admin approves or rejects a write-off', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('region', { name: 'Dispense prescriptions' })).toHaveCount(0);
  const wo = page.getByRole('region', { name: 'Write-offs' });
  await expect(wo).toContainText('Paracetamol 250 mg/5 ml syrup · SY1 · 2 · Main store · Bottle broken · Pankaj');
  await wo.getByRole('button', { name: 'Approve: Paracetamol 250 mg/5 ml syrup SY1' }).click();
  await expect(wo.getByRole('listitem').first()).toContainText('Approved');
  expect(reg.requests.find((r) => r.url().endsWith('/api/write-offs/w-0/decide'))!.postDataJSON()).toEqual({ approve: true });
  await expectAccessible(page, 'write-offs');
});

test('the pharmacist takes back sealed packs with a credit note and counts a location blind (DEV-038)', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const rt = page.getByRole('region', { name: 'Returns' });
  await rt.getByLabel('Dispensing number').fill('DSP/26-27/000009');
  await rt.getByRole('button', { name: 'Find' }).click();
  const form = rt.getByRole('form', { name: 'Return for DSP/26-27/000009' });
  await expect(form).toContainText('returns until 2027-03-16');
  const qty = form.getByLabel('Amoxicillin 500 mg capsule · AM9: 25 given, 0 back (capsule(s); whole Strips of 10 only)');
  await qty.fill('5');
  await form.getByLabel('Reason').fill('Course changed');
  await form.getByRole('button', { name: 'Take back and make a credit note' }).click();
  await expect(rt.getByRole('alert')).toHaveText('Only sealed packs come back: enter whole packs.');
  await qty.fill('20');
  await expectAccessible(page, 'returns');
  await form.getByRole('button', { name: 'Take back and make a credit note' }).click();
  await expect(rt.getByRole('status')).toHaveText('Credit note CN/26-27/000001: ₹140.00.');
  expect(reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/dispense-returns'))!.postDataJSON())
    .toEqual({ dispensationId: 'ds-9', reason: 'Course changed', lines: [{ dispensationLineId: 'dl-1', qty: 20 }] });
  const popup = page.waitForEvent('popup');
  await rt.getByRole('button', { name: 'Print the credit note' }).click();
  await (await popup).waitForLoadState();

  // stock to count, then a blind count of the main store
  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const batch = page.getByRole('form', { name: 'Add batch: Amoxicillin 500 mg capsule' });
  await batch.getByLabel('Batch number').fill('AM1');
  await batch.getByLabel('Expiry month').fill('2028-06');
  await batch.getByLabel('MRP (₹)').fill('70');
  await batch.getByRole('button', { name: 'Add batch' }).click();
  const add = page.getByRole('form', { name: 'Add opening stock: Amoxicillin 500 mg capsule' });
  await add.getByLabel('Units (capsule(s))').fill('50');
  await add.getByRole('button', { name: 'Add opening stock' }).click();
  const sc = page.getByRole('region', { name: 'Stock counts' });
  await sc.getByRole('button', { name: 'Start a count' }).click();
  const card = sc.getByRole('group', { name: 'Main store · Counting' });
  await expect(card.getByRole('columnheader', { name: 'Expected' })).toHaveCount(0);
  await card.getByLabel('Counted: Amoxicillin 500 mg capsule AM1 (capsule(s))').fill('48');
  await card.getByRole('button', { name: 'Finish counting' }).click();
  const waiting = sc.getByRole('group', { name: 'Main store · Waiting for approval' });
  await expect(waiting.getByRole('row').filter({ hasText: 'AM1' })).toContainText('5048-2');
  await expect(waiting.getByRole('button', { name: /^Approve/ })).toHaveCount(0);
  await expectAccessible(page, 'stock count');
});

test('the admin approves a count and sets the return window (DEV-038)', async ({ page }) => {
  await fakeKeycloak(page, { ...ADMIN, permissions: [...ADMIN.permissions, 'SETTINGS_MANAGE'] });
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const sc = page.getByRole('region', { name: 'Stock counts' });
  await expect(sc.getByRole('button', { name: 'Start a count' })).toHaveCount(0);
  const card = sc.getByRole('group', { name: 'Pharmacy counter · Waiting for approval' });
  await expect(card.getByRole('row').filter({ hasText: 'SY1' })).toContainText('1211-1');
  await card.getByRole('button', { name: 'Approve and adjust Pharmacy counter' }).click();
  await expect(sc.getByRole('group', { name: 'Pharmacy counter · Approved' })).toBeVisible();
  expect(reg.requests.find((r) => r.url().endsWith('/api/stock-counts/sc-0/decide'))!.postDataJSON()).toEqual({ approve: true, version: 2 });
  const ps = page.getByRole('form', { name: 'Pharmacy settings' });
  await expect(ps.getByLabel('Days to return sealed packs')).toHaveValue('7');
  await ps.getByLabel('Days to return sealed packs').fill('3');
  await ps.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('region', { name: 'Pharmacy settings' }).getByRole('status')).toHaveText('Changes saved.');
  expect(reg.requests.find((r) => r.method() === 'PUT' && r.url().endsWith('/api/pharmacy-setting'))!.postDataJSON()).toEqual({ returnWindowDays: 3, expiryAlertDays: 90 });
  await expectAccessible(page, 'counts admin');
});

test('the pharmacist sets a reorder level, sees the alert and sends the reorder list (DEV-039)', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  const reg = await fakeStock(page);
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const alerts = page.getByRole('region', { name: 'Stock alerts' });
  await expect(alerts).toContainText('No alerts: stock is above its levels and nothing expires soon.');
  await expect(page.getByRole('region', { name: 'Reorder list' })).toContainText('Nothing to order');

  await page.getByRole('button', { name: 'Open: Amoxicillin 500 mg capsule' }).click();
  const lvl = page.getByRole('form', { name: 'Reorder level at this branch: Amoxicillin 500 mg capsule' });
  await lvl.getByLabel('Reorder at or below (capsule(s))').fill('100');
  await lvl.getByLabel('Order up to (capsule(s))').fill('100');
  await lvl.getByRole('button', { name: 'Save the level' }).click();
  await expect(lvl.getByRole('alert')).toHaveText('Order up to more than the reorder level (0 switches the level off).');
  await lvl.getByLabel('Order up to (capsule(s))').fill('300');
  await lvl.getByLabel('Order in').selectOption({ label: 'Box (100)' });
  await lvl.getByRole('button', { name: 'Save the level' }).click();
  await expect(lvl.getByRole('status')).toHaveText('Changes saved.');
  expect(reg.requests.find((r) => r.url().endsWith('/api/stock-items/s-amox/reorder-level'))!.postDataJSON()).toEqual({ minUnits: 100, targetUnits: 300, orderPackId: 'p-box' });

  await expect(alerts).toContainText('Amoxicillin 500 mg capsule: 0 capsule(s) left (level 100)');
  const ro = page.getByRole('region', { name: 'Reorder list' });
  const group = ro.getByRole('group', { name: 'Amravati Medical Agencies' });
  await expect(group).toContainText('Amoxicillin 500 mg capsule: 0 capsule(s) left (level 100) → order 3 Box · 0 used in 30 days · last ₹500.00 a Box');
  const wa = group.getByRole('link', { name: 'Send to Amravati Medical Agencies on WhatsApp' });
  const href = await wa.getAttribute('href');
  expect(href).toMatch(/^https:\/\/wa\.me\/919822000000\?text=Order%20\(/);
  expect(decodeURIComponent(href!.split('text=')[1])).toContain('1. Amoxicillin 500 mg capsule: 3 Box');
  await expectAccessible(page, 'reorder');
  await group.getByRole('button', { name: 'Place a purchase order with Amravati Medical Agencies' }).click();
  await expect(ro.getByRole('status')).toHaveText('Purchase order PO/26-27/000001 placed with Amravati Medical Agencies.');
  expect(reg.requests.find((r) => r.url().endsWith('/api/purchase-orders'))!.postDataJSON())
    .toEqual({ supplierId: 'su-1', note: 'From the reorder list', lines: [{ itemId: 's-amox', packId: 'p-box', qtyPacks: 3, rate: '500.00' }] });
});
