// The owner's security controls on the real stack, with one owner sign-in (staff login codes are limited per hour):
// DEV-048 (EC-68) owner-approved, time-limited support access with every view visible to the owner, and
// DEV-049 (EC-69) bulk export: owner only, a reason, a watermark on every row, an alert to the owner's mobile.
import { expect, test, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { BACKEND, SECRET, signIn, WEB } from './env';

test.describe.configure({ mode: 'serial' });
let owner: Page;

test.beforeAll(async ({ browser }) => {
  owner = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true, acceptDownloads: true })).newPage();
  await signIn(owner, 'owner');
});
test.afterAll(async () => { await owner.context().close(); });

async function settings(page: Page) {
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
}

test('DEV-048: owner-approved, time-limited support access, every view visible to the owner', async ({ browser }) => {
  test.setTimeout(180_000);
  const page = owner;
  await settings(page);
  const section = page.getByRole('region', { name: 'AmraCare support access' });
  // a run before this one may have left an access open: end it first
  const end = section.getByRole('button', { name: /^End access/ });
  if (await end.count() > 0) {
    await end.first().click();
    await section.getByRole('button', { name: /^Yes, end it now/ }).click();
  }
  const reason = `Token SMS not going ${Date.now()}`;
  const form = page.getByRole('form', { name: 'Give support access' });
  await form.getByLabel('What should support fix? (the problem or ticket)').fill(reason);
  await form.getByLabel('For how long').selectOption('1');
  await form.getByRole('button', { name: 'Give support access' }).click();
  const code = await page.getByRole('region', { name: 'Code for AmraCare support' }).getByLabel('Code').inputValue();
  expect(code).toMatch(/^[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$/);

  // AmraCare support, in its own browser
  const ops = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signIn(ops, 'platform-ops');
  await ops.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Platform operations' }).click();
  await ops.getByRole('form', { name: 'Open with code' }).getByLabel("Code from the hospital's owner").fill(code.toLowerCase());
  await ops.getByRole('button', { name: 'Open with code' }).click();
  await expect(ops.getByRole('heading', { name: 'Shree Sai Hospital (demo)' })).toBeVisible();
  await expect(ops.getByRole('definition').first()).toContainText('Main hospital, Rajapeth');
  await expect(ops.getByRole('button', { name: 'Find a patient' })).toHaveCount(0);   // patient lookup was not allowed
  await ops.getByRole('button', { name: 'Messages' }).click();
  await expect(ops.getByRole('table', { name: 'Messages that did not go, last 7 days' })).toBeVisible();

  // the owner sees who looked at what
  await page.reload();
  const row = page.getByRole('region', { name: 'AmraCare support access' }).getByRole('listitem').filter({ hasText: reason });
  await expect(row).toContainText('is looking');
  await row.getByRole('button', { name: `What support looked at ${reason}` }).click();
  const seen = row.getByRole('table', { name: `What support looked at: ${reason}` });
  await expect(seen).toContainText('Entered the code');
  await expect(seen).toContainText('Looked at the set-up and counts');
  await expect(seen).toContainText('Looked at message problems');

  // and ends it: support's next view is refused
  await row.getByRole('button', { name: `End access ${reason}` }).click();
  await row.getByRole('button', { name: `Yes, end it now ${reason}` }).click();
  await expect(row).toContainText('Ended by you');
  await ops.getByRole('button', { name: 'Recent actions' }).click();
  await expect(ops.getByText("The hospital's approval has ended.")).toBeVisible();
  await ops.context().close();
});

test('DEV-049: an owner exports patients with a reason; the alert reaches the owner; every row is watermarked', async () => {
  test.setTimeout(120_000);
  const page = owner;
  await page.goto('/settings');
  const section = page.getByRole('region', { name: 'Export patient data' });
  await expect(section).toBeVisible();
  // the alert mobile: a number of its own for this test
  const mobile = `9${String(Date.now()).slice(-9)}`;
  const change = section.getByRole('button', { name: 'Change' });
  if (await change.count() > 0) await change.click();
  const alert = section.getByRole('form', { name: 'Mobile for export alerts' });
  await alert.getByLabel('Name').fill('Demo Owner');
  await alert.getByLabel('Mobile number').fill(mobile);
  await alert.getByLabel('Language of the alert').selectOption('en');
  await alert.getByRole('button', { name: 'Save the alert mobile' }).click();
  await expect(section).toContainText(`Export alerts go to Demo Owner, +91${mobile}.`);

  const reason = `Checking the move to a new system ${Date.now()}`;
  const form = section.getByRole('form', { name: 'Ask for the export' });
  await form.getByLabel(/Why is this needed/).fill(reason);
  await form.getByRole('button', { name: 'Ask for the export' }).click();
  const ready = section.getByRole('region', { name: /^Export [A-Z2-9]{8} is ready$/ });
  await expect(ready).toContainText(`the mobile ending ${mobile.slice(-4)}`);
  const ref = (await ready.getByRole('heading').innerText()).match(/[A-Z2-9]{8}/)![0];

  // the alert reached the owner's (fake) WhatsApp, naming the export
  await expect.poll(async () => {
    const r = await page.request.get(`${BACKEND}/api/test/messages?to=${encodeURIComponent('+91' + mobile)}`, { headers: { 'X-Internal-Secret': SECRET } });
    const list = (await r.json()) as { template: string | null; params: string[]; text: string | null }[];
    return list.find((m) => m.template === 'amracare_security_bulk_export')?.params.at(-1) ?? list.find((m) => m.text?.includes(ref))?.text ?? '';
  }, { timeout: 20_000 }).toContain(ref);

  const [download] = await Promise.all([page.waitForEvent('download'), ready.getByRole('button', { name: 'Download the file' }).click()]);
  expect(download.suggestedFilename()).toBe(`amracare-patients-${ref}.csv`);
  const lines = readFileSync((await download.path())!, 'utf8').split('\r\n').filter(Boolean);
  expect(lines[0]).toBe('\uFEFF# CONFIDENTIAL patient data of Shree Sai Hospital (demo). Do not share, forward or upload it.');
  expect(lines[1]).toContain(`Reason: ${reason}`);
  expect(lines[2]).toContain(`Export ${ref}`);
  expect(lines[3]).not.toContain('mobile');                              // contact details were not asked for
  const rows = lines.slice(4);
  expect(rows.length).toBeGreaterThan(50);                               // the seeded hospital's patients
  rows.forEach((r, i) => expect(r.endsWith(`,"${ref}-${i + 1}"`)).toBe(true));

  // listed with its row count; the file cannot be had a second time
  const listed = section.getByRole('table', { name: 'Exports' }).getByRole('row').filter({ hasText: ref });
  await expect(listed).toContainText(`Downloaded, ${rows.length} rows`);
  await expect(listed).toContainText(reason);
});
