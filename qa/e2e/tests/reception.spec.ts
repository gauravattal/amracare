// DEV-022 on the real stack: Reception finds a family by mobile (EC-01), registers a Marathi-named patient, finds her
// again typed in English letters, is warned before registering her twice (EC-02), and registers an unknown
// emergency patient with a temporary number (EC-04), and registers a child with the guardian present (EC-07, DEV-023). Data comes from the synthetic seed (backend devdata).
// The tests share one sign-in: each staff number may get only 5 login codes an hour (notification throttling), and
// staff.spec.ts signs in as reception too.
import { expect, test, type Page } from '@playwright/test';
import { seed, signIn, WEB } from './env';

const search = (page: Page) => page.getByRole('searchbox', { name: 'Find a patient' });

test.describe.configure({ mode: 'serial' });
let page: Page;

test.beforeAll(async ({ browser }) => {
  page = await browser.newPage({ baseURL: WEB, ignoreHTTPSErrors: true });
  await signIn(page, 'reception');
});
test.afterAll(async () => { await page.close(); });

async function openReception(page: Page) {
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Reception' }).click();
  if (await page.getByRole('button', { name: 'Back to search' }).count()) await page.getByRole('button', { name: 'Back to search' }).click();
  await expect(page.getByRole('heading', { name: 'Find a patient' })).toBeVisible();
}

test('EC-01: a shared mobile number lists every family member', async () => {
  const byPhone = new Map<string, string[]>();
  for (const p of seed().people) if (p.phone) byPhone.set(p.phone, [...(byPhone.get(p.phone) ?? []), p.fullName]);
  const [phone, family] = [...byPhone.entries()].sort((a, b) => b[1].length - a[1].length)[0];
  expect(family.length, 'the seed has families sharing a phone').toBeGreaterThan(1);

  await openReception(page);
  await search(page).fill(phone.replace(/^\+91/, ''));
  await expect(page.locator('.results li')).toHaveCount(family.length);
  for (const name of family) await expect(page.locator('.results')).toContainText(name);
});

test('EC-02: a Marathi name is found in English letters and not registered twice', async () => {
  await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('सुनंदा वानखडे');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByLabel('Only the age is known').check();
  await page.getByLabel('Age in years').fill('47');
  await page.getByLabel('Area or village').fill('Camp');
  // The seed may already hold a similar name; then the receptionist confirms this is someone new.
  const confirm = page.getByLabel('I checked: this is a different, new patient');
  await page.waitForTimeout(1200);   // the duplicate check runs 0.4 s after typing stops
  if (await confirm.count()) await confirm.check();
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Registered' })).toContainText(/Patient number SSH[12]\/\d{4}\/\d{6}/);
  await expect(page.getByRole('heading', { name: 'सुनंदा वानखडे' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText('47 yrs (estimated)');   // EC-05

  await page.getByRole('button', { name: 'Back to search' }).click();
  await search(page).fill('Sunanda Wankhede');
  await expect(page.locator('.results')).toContainText('सुनंदा वानखडे');

  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('Sunanda Wankhade');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByLabel('Only the age is known').check();
  await page.getByLabel('Age in years').fill('48');
  const warning = page.getByRole('region', { name: 'This patient may already be registered' });
  await expect(warning).toContainText('सुनंदा वानखडे');
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Check the possible duplicates');
});

test('EC-04: an unknown emergency patient gets a temporary number', async () => {
  await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByRole('radio', { name: 'Unknown emergency patient' }).check();
  await page.getByRole('radio', { name: 'Male', exact: true }).check();
  await page.getByLabel('Age (a guess is fine)').fill('40');
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Unknown male, about 40' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText(/TMP[12]\//);
});

test('EC-07: a child registered with the guardian present; the guardian can use the app for her', async () => {
  await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('Siya Bhuyar');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByLabel('Date of birth').fill('2019-03-02');
  await page.getByLabel('Mobile number (optional)').fill('98001 00001');
  await page.getByLabel('Whose number is it?').selectOption('PARENT');
  const g = page.getByRole('group', { name: 'Guardian' });
  await g.getByLabel("Guardian's name").fill('Rekha Bhuyar');
  await g.getByRole('radio', { name: 'Signed the consent form' }).check();
  await g.getByRole('checkbox', { name: /I saw an identity document/ }).check();
  const confirm = page.getByRole('checkbox', { name: /I checked: this is a different, new patient/ });
  await page.waitForTimeout(1200);
  if (await confirm.count()) await confirm.check();
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Siya Bhuyar' })).toBeVisible();
  await expect(page.getByText('Child: a guardian decides')).toBeVisible();
  const row = page.getByRole('region', { name: 'Family and guardians' }).locator('li').filter({ hasText: 'Rekha Bhuyar' });
  await expect(row).toContainText('Mother');
  await expect(row).toContainText('Can use the app for them');
  await expect(page.getByRole('note')).toHaveCount(0);   // no "no guardian" warning
});
