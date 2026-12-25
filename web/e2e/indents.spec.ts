// DEV-055 ward store indents in the browser: the nurse sees the indent the par level raised and asks for more by hand;
// the store gives what it has (less when it is short) and sets par levels.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, NURSE, PHARMACIST } from './fake-keycloak';
import { fakeStock } from './fake-stock';

test.use({ serviceWorkers: 'block' });

const LOCS = [{ id: 'st', facilityId: 'f', name: 'Main store', kind: 'STORE', active: true, version: 1 },
  { id: 'w2', facilityId: 'f', name: 'Ward 2 store', kind: 'WARD', active: true, version: 1 },
  { id: 'q', facilityId: 'f', name: 'Quarantine', kind: 'QUARANTINE', active: true, version: 1 }];
const gauze = { id: 'ln1', itemId: 'gz', itemName: 'Gauze swab', baseUnit: 'PIECE', requestedUnits: 25, auto: true, onHand: 5, availableAtSupply: 200 };
const indent = (lines: Record<string, unknown>[]) => ({ id: 'in1', number: 'IND/2627/000003', locationId: 'w2', locationName: 'Ward 2 store', supplyLocationId: 'st',
  supplyLocationName: 'Main store', status: 'OPEN', auto: true, createdAt: '2027-03-10T05:30:00Z', createdBy: 'Nisha Pawar', lines });

async function fakeIndents(page: Page) {
  const sent: { path: string; body: unknown }[] = [];
  let open = [indent([gauze])];
  await page.route(/\/api\/stock-locations(\?.*)?$/, (r) => r.fulfill({ json: LOCS }));
  await page.route(/\/api\/stock-items\?/, (r) => r.fulfill({ json: [{ id: 'sy', name: 'Syringe 5 ml', kind: 'CONSUMABLE', baseUnit: 'PIECE', allowLoose: true, gstRate: 12,
    active: true, version: 1, packs: [{ id: 'p', name: 'Piece', units: 1, active: true }], batches: [] }] }));
  await page.route(/\/api\/indents(\?.*)?$/, (r) => r.fulfill({ json: open }));
  await page.route(/\/api\/indents\/(requests|in1\/issue)$/, (r) => {
    const path = new URL(r.request().url()).pathname, body = r.request().postDataJSON();
    sent.push({ path, body });
    if (path.endsWith('/requests')) {
      open = [indent([gauze, { id: 'ln2', itemId: 'sy', itemName: 'Syringe 5 ml', baseUnit: 'PIECE', requestedUnits: 10, auto: false, onHand: 0, availableAtSupply: 4 }])];
      return r.fulfill({ json: open[0] });
    }
    const done = { ...open[0], status: 'ISSUED' };
    open = [];
    return r.fulfill({ json: done });
  });
  return sent;
}

test('the nurse sees the indent the par level raised and asks the store for more by hand', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nisha Pawar');
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-03-10', counts: { free: 0, occupied: 0, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  const sent = await fakeIndents(page);
  await page.goto('/ward');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Ward store indents' });
  const row = panel.getByRole('listitem', { name: 'Indent IND/2627/000003' });
  await expect(row).toContainText('Main store to Ward 2 store · raised by the par level');
  await expect(row.getByRole('row', { name: /Gauze swab/ })).toContainText('25 piece(s)');
  await expect(row.getByRole('button', { name: /Issue/ })).toHaveCount(0);           // nurses do not issue

  const ask = panel.getByRole('form', { name: 'Ask the store for more' });
  await ask.getByRole('button', { name: 'Add to the indent' }).click();
  await expect(ask.getByRole('alert')).toHaveText('Choose an item and give a number.');
  await ask.getByLabel('Item').fill('syr');
  await ask.getByRole('button', { name: 'Choose Syringe 5 ml' }).click();
  await ask.getByLabel('How many (units)').fill('10');
  await expect(ask.getByLabel('Ward store')).toHaveValue('w2');
  await expect(ask.getByLabel('Sent from').locator('option')).toHaveText(['As in the par level', 'Main store']);   // never quarantine
  await ask.getByLabel('Sent from').selectOption({ label: 'Main store' });
  await ask.getByRole('button', { name: 'Add to the indent' }).click();
  await expect(panel.getByRole('status')).toHaveText('Syringe 5 ml added to IND/2627/000003.');
  await expect(row.getByRole('row', { name: /Syringe 5 ml/ })).toContainText('asked by hand');
  expect(sent[0].body).toEqual({ locationId: 'w2', supplyLocationId: 'st', itemId: 'sy', units: 10 });
  await expectAccessible(page, 'ward indents');
});

test('the store gives what it has, and sets a par level', async ({ page }) => {
  await fakeKeycloak(page, PHARMACIST);
  await fakeStock(page);
  const sent = await fakeIndents(page);
  const pars: Record<string, unknown>[] = [{ locationId: 'w2', locationName: 'Ward 2 store', itemId: 'gz', itemName: 'Gauze swab', baseUnit: 'PIECE', supplyLocationId: 'st',
    supplyLocationName: 'Main store', minUnits: 10, parUnits: 30, usable: 5, below: true, active: true, version: 1 }];
  await page.route(/\/api\/par-levels(\?.*)?$/, (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: pars });
    const b = r.request().postDataJSON();
    sent.push({ path: 'par', body: b });
    const p = { ...b, locationName: 'Ward 2 store', itemName: 'Syringe 5 ml', baseUnit: 'PIECE', supplyLocationName: 'Main store', usable: 0, below: true, active: true, version: 1 };
    pars.push(p);
    return r.fulfill({ json: p });
  });
  // the nurse's syringes are already on it; the store has only 4
  await page.route(/\/api\/indents(\?.*)?$/, (r) => r.fulfill({ json: sent.some((s) => s.path.endsWith('/issue')) ? [] : [indent([gauze,
    { id: 'ln2', itemId: 'sy', itemName: 'Syringe 5 ml', baseUnit: 'PIECE', requestedUnits: 10, auto: false, onHand: 0, availableAtSupply: 4 }])] }));
  await page.goto('/pharmacy');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const panel = page.getByRole('region', { name: 'Ward store indents' });
  const form = panel.getByRole('form', { name: 'Issue IND/2627/000003' });
  await expect(form.getByLabel('Give how many Gauze swab')).toHaveValue('25');
  await expect(form.getByLabel('Give how many Syringe 5 ml')).toHaveValue('4');            // all the store has
  await expectAccessible(page, 'store indents');
  await form.getByRole('button', { name: 'Issue IND/2627/000003' }).click();
  await expect(panel.getByRole('status')).toHaveText('IND/2627/000003 issued to Ward 2 store.');
  await expect(panel).toContainText('No open indents.');
  expect(sent.find((s) => s.path.endsWith('/issue'))!.body).toEqual({ lines: [{ lineId: 'ln1', units: 25 }, { lineId: 'ln2', units: 4 }] });

  const parPanel = page.getByRole('region', { name: 'Ward store par levels' });
  await expect(parPanel.getByRole('row', { name: /Gauze swab/ })).toContainText('below 10, keep 30 piece(s)');
  await expect(parPanel.getByRole('row', { name: /Gauze swab/ })).toContainText('5, below the minimum');
  const set = parPanel.getByRole('form', { name: 'Set a par level' });
  await set.getByLabel('Item').fill('syr');
  await set.getByRole('button', { name: 'Choose Syringe 5 ml' }).click();
  await set.getByLabel('Ask for more below (units)').fill('20');
  await set.getByLabel('Keep (units)').fill('20');
  await set.getByRole('button', { name: 'Save par level' }).click();
  await expect(parPanel.getByRole('alert')).toHaveText('Keep more than the minimum.');
  await set.getByLabel('Keep (units)').fill('40');
  await set.getByRole('button', { name: 'Save par level' }).click();
  await expect(parPanel.getByRole('status')).toHaveText('Par level saved for Syringe 5 ml in Ward 2 store; it is already low, so it is on the indent.');
  expect(sent.find((s) => s.path === 'par')!.body).toEqual({ locationId: 'w2', itemId: 'sy', supplyLocationId: 'st', minUnits: 20, parUnits: 40 });
});
