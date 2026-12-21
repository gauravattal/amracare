// DEV-048 (EC-68) on the real stack: the owner gives AmraCare support a time-limited code; support enters it and
// looks read-only; the owner sees each view in the hospital's own log and ends the access, which stops support at once.
import { expect, test } from '@playwright/test';
import { signIn, WEB } from './env';

test('DEV-048: owner-approved, time-limited support access, every view visible to the owner', async ({ browser, page }) => {
  test.setTimeout(180_000);
  await signIn(page, 'owner');
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Settings' }).click();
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
});
