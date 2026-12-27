// DEV-044: the owner's dashboard. Key figures with the change on the period before, dues and advances, the chart and
// its table, money and OPD breakdowns, doctors; periods, all branches and "Refresh now"; only REPORTS_VIEW sees it.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_MAIN, BRANCH_RAJAPETH, fakeKeycloak, RECEPTION } from './fake-keycloak';

const OWNER = {
  ...RECEPTION, userId: 'omkar', roles: ['owner'],
  permissions: ['PATIENT_READ', 'SCHEDULE_READ', 'SETTINGS_MANAGE', 'REPORTS_VIEW', 'AUDIT_VIEW', 'STAFF_MANAGE', 'BILL_CANCEL', 'BILL_DISCOUNT', 'STOCK_READ'],
};
const istToday = () => new Date(Date.now() + 5.5 * 3600_000).toISOString().slice(0, 10);
const shift = (iso: string, n: number) => { const d = new Date(`${iso}T00:00:00Z`); d.setUTCDate(d.getUTCDate() + n); return d.toISOString().slice(0, 10); };
const fig = (o: Partial<Record<string, string | number>> = {}) => ({
  newPatients: 0, tokens: 0, seen: 0, noShow: 0, consultations: 0, bills: 0, billed: '0.00', pharmacy: '0.00', discounts: '0.00', cancelled: '0.00',
  netBilled: '0.00', cash: '0.00', upi: '0.00', card: '0.00', collected: '0.00', refunds: '0.00', netCollected: '0.00', ...o,
});

function view(from: string, to: string, all: boolean) {
  const days = [];
  for (let d = from; d <= to; d = shift(d, 1)) {
    const i = days.length;
    days.push({ date: d, figures: fig({ newPatients: i % 4, tokens: 30 + (i % 7), seen: 28, bills: 25, netBilled: `${3000 + i * 100}.00`, netCollected: `${2800 + i * 90}.00` }) });
  }
  return {
    from, to, branches: all ? [BRANCH_MAIN, BRANCH_RAJAPETH] : [BRANCH_MAIN], refreshedAt: new Date(Date.now() - 3 * 60_000).toISOString(),
    totals: fig({ newPatients: 41, tokens: 912, seen: 860, noShow: 31, consultations: 855, bills: 790, billed: '118570.00', pharmacy: '41210.50',
      discounts: '2400.00', cancelled: '3400.00', netBilled: '112770.00', cash: '61000.00', upi: '43000.00', card: '6500.00', collected: '110500.00',
      refunds: '1500.00', netCollected: '109000.00' }),
    previous: fig({ newPatients: 41, tokens: 950, netBilled: '90216.00', netCollected: '0.00' }),
    days, doctors: [
      { doctorId: 'd1', name: 'Dr. Meera Deshmukh', tokens: 540, seen: 515, noShow: 18 },
      { doctorId: 'd2', name: 'Dr. Arun Kale', tokens: 372, seen: 345, noShow: 13 },
    ],
    standing: { dues: '3000.00', duesBills: 4, advances: '12500.00' },
  };
}

async function owner(page: Page) {
  const asked: URL[] = [];
  let refreshed = 0;
  await fakeKeycloak(page, OWNER);
  await page.route('**/api/dashboard?**', async (r) => {
    const u = new URL(r.request().url());
    asked.push(u);
    await r.fulfill({ json: view(u.searchParams.get('from')!, u.searchParams.get('to')!, u.searchParams.get('allBranches') === 'true') });
  });
  await page.route('**/api/dashboard/refresh', async (r) => { refreshed++; await r.fulfill({ json: { refreshedAt: new Date().toISOString() } }); });
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Dashboard' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  return { asked, refreshes: () => refreshed };
}

test('the owner sees the key figures, how they moved, and the breakdowns', async ({ page }) => {
  const { asked } = await owner(page);
  const today = istToday();
  await expect.poll(() => asked.length).toBeGreaterThan(0);
  expect(asked[0].searchParams.get('from')).toBe(shift(today, -29));
  expect(asked[0].searchParams.get('to')).toBe(today);
  expect(asked[0].searchParams.get('allBranches')).toBe('false');

  const tiles = page.getByRole('list', { name: 'Key figures' });
  const tile = (name: string) => tiles.getByRole('listitem').filter({ hasText: name });
  await expect(tile('Net billed')).toContainText('₹1,12,770');
  await expect(tile('Net billed')).toContainText('▲ 25% on the period before');
  await expect(tile('Net billed')).toContainText('790 bills');
  await expect(tile('Net collected')).toContainText('₹1,09,000');
  await expect(tile('Net collected')).toContainText('Nothing to compare with');
  await expect(tile('New patients')).toContainText('Same as the period before');
  await expect(tile('OPD tokens')).toContainText('▼ 4% on the period before');
  await expect(tile('OPD tokens')).toContainText('860 seen · 31 did not come');
  await expect(tile('Dues now')).toContainText('₹3,000');
  await expect(tile('Dues now')).toContainText('on 4 bills');
  await expect(tile('Advances held')).toContainText('₹12,500');
  await expect(page.getByRole('status').filter({ hasText: /Updated [23] min ago/ })).toContainText('Main hospital');

  await expect(page.getByRole('img', { name: /Bars of net billed and net collected for each day/ })).toBeVisible();
  const money = page.getByRole('region', { name: 'Money' });
  await expect(money.getByRole('row', { name: /of which medicines/ })).toContainText('₹41,210.50');
  await expect(money.getByRole('row', { name: /Net collected/ })).toContainText('₹1,09,000.00');
  const opd = page.getByRole('region', { name: 'OPD' });
  await expect(opd).toContainText('912 tokens: 860 seen, 31 did not come. 855 consultations written.');
  await expect(opd.getByRole('row', { name: /Dr. Meera Deshmukh/ })).toContainText('540');

  await page.getByText('Day by day', { exact: true }).click();
  await expect(page.getByRole('table').last().getByRole('row')).toHaveCount(31);   // header and 30 days, newest first
  await expectAccessible(page, 'owner dashboard');
});

test('the owner chooses the period and the branches, and refreshes', async ({ page }) => {
  const { asked, refreshes } = await owner(page);
  await expect.poll(() => asked.length).toBeGreaterThan(0);
  const period = page.getByLabel('Period');
  await period.selectOption({ label: 'Last 7 days' });
  await expect.poll(() => asked.at(-1)?.searchParams.get('from')).toBe(shift(istToday(), -6));

  await page.getByLabel('All my branches').check();
  await expect.poll(() => asked.at(-1)?.searchParams.get('allBranches')).toBe('true');
  await expect(page.getByRole('status').filter({ hasText: 'Rajapeth clinic' })).toBeVisible();

  await period.selectOption({ label: 'Choose dates' });
  await page.getByLabel('From', { exact: true }).fill('2026-11-10');
  await page.getByLabel('To', { exact: true }).fill('2026-11-01');
  await expect(page.getByRole('alert')).toHaveText('Choose a start date on or before the end date.');
  await page.getByLabel('To', { exact: true }).fill('2026-11-20');
  await expect.poll(() => `${asked.at(-1)?.searchParams.get('from')}..${asked.at(-1)?.searchParams.get('to')}`).toBe('2026-11-10..2026-11-20');
  await expect(page.getByRole('alert')).toHaveCount(0);

  const before = asked.length;
  await page.getByRole('button', { name: 'Refresh now' }).click();
  await expect.poll(refreshes).toBe(1);
  await expect.poll(() => asked.length).toBeGreaterThan(before);
  await expectAccessible(page, 'dashboard with dates');
});

test('DEV-097: the owner compares the branches side by side and charts one measure', async ({ page }) => {
  let asked: URL | null = null;
  await page.route('**/api/dashboard/branches?**', async (r) => {
    asked = new URL(r.request().url());
    await r.fulfill({ json: { from: asked.searchParams.get('from'), to: asked.searchParams.get('to'), refreshedAt: new Date().toISOString(),
      branches: [
        { branch: BRANCH_MAIN, totals: fig({ netBilled: '82770.00', netCollected: '80000.00', newPatients: 30, tokens: 640 }),
          previous: fig({ netBilled: '75000.00', netCollected: '70000.00', newPatients: 30, tokens: 600 }), standing: { dues: '2000.00', duesBills: 3, advances: '9500.00' } },
        { branch: BRANCH_RAJAPETH, totals: fig({ netBilled: '30000.00', netCollected: '29000.00', newPatients: 11, tokens: 272 }),
          previous: fig({ netBilled: '40000.00', netCollected: '0.00', newPatients: 12, tokens: 300 }), standing: { dues: '1000.00', duesBills: 1, advances: '3000.00' } },
      ],
      totals: fig({ netBilled: '112770.00', netCollected: '109000.00', newPatients: 41, tokens: 912 }) } });
  });
  await owner(page);
  const panel = page.getByRole('region', { name: 'Branches side by side' });
  const rows = panel.getByRole('table').getByRole('row');
  await expect(rows.nth(1)).toContainText(BRANCH_MAIN.name);
  await expect(rows.nth(1)).toContainText('₹82,770');
  await expect(rows.nth(1)).toContainText('▲ 10%');
  await expect(rows.nth(2)).toContainText('▼ 25%');
  await expect(rows.last()).toContainText('All branches');
  await expect(rows.last()).toContainText('₹1,12,770');
  await expect(rows.last()).toContainText('₹12,500');
  await expect(panel.getByRole('img', { name: 'Net billed by branch' })).toBeVisible();
  await panel.getByLabel('Compare').selectOption({ label: 'OPD tokens' });
  await expect(panel.getByRole('img', { name: 'OPD tokens by branch' })).toContainText('640');
  await expectAccessible(page, 'branches side by side');
  expect(asked!.searchParams.get('from')).toBe(shift(istToday(), -29));
});

test('reception has no dashboard', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/reports');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Dashboard' })).toHaveCount(0);
  await expect(page.getByRole('heading', { level: 1 })).not.toHaveText('Dashboard');
});
