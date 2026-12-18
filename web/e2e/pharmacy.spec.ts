// DEV-034 the pharmacy's item master in the browser, against fake-stock.ts: strips, boxes and loose capsules convert,
// batches price loose units from the MRP, bottles are whole, admins keep locations. DEV-036: opening stock, balances in
// packs, take out, correct, move; a shortage reads as such; emergency issues waiting for stock are listed.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, PHARMACIST, RECEPTION } from './fake-keycloak';
import { fakeStock } from './fake-stock';

test.use({ serviceWorkers: 'block' });
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'DRUG_MANAGE', 'LAB_MANAGE', 'STOCK_READ'] };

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
