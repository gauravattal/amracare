// DEV-021 done-when on the real stack: "owner invites, edits and disables staff; changes audited". A clinic of its own
// (signed up through the API), its owner invites a receptionist on the Staff screen; she chooses her password on the
// link sent to her (fake) WhatsApp and signs in through the real Keycloak; the owner gives her billing too, then turns
// her off, after which Keycloak refuses her; the history shows every change.
import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { signInAs, waitForTemplate, WEB } from './env';

const menu = (page: Page) => page.getByRole('navigation', { name: 'Menu' }).getByRole('link');

async function newClinic(request: APIRequestContext, short: string, mobile: string, password: string) {
  const start = await request.post(`${WEB}/api/signup/start`, { data: { hospitalName: `Staff QA ${short}`, kind: 'CLINIC', city: 'Amravati',
    branchName: 'Main clinic', ownerName: 'Dr. Meera Patil', ownerPhone: mobile, code: short, loginName: 'meera', lang: 'en' } });
  expect(start.status(), await start.text()).toBe(200);
  const { signupId } = await start.json();
  const code = (await waitForTemplate(request, `+91${mobile}`, 'amracare_signup_code'))[0];
  const finish = await request.post(`${WEB}/api/signup/${signupId}/finish`, { data: { code, password } });
  expect(finish.status(), await finish.text()).toBe(200);
}

test('DEV-021: the owner invites, changes and turns off a receptionist; she joins by the link and signs in', async ({ browser, page }) => {
  test.setTimeout(300_000);
  const short = `sq${Date.now().toString(36)}`;
  const ownerMobile = `8${String(Date.now()).slice(-9)}`, ritaMobile = `7${String(Date.now() + 7).slice(-9)}`;
  await newClinic(page.request, short, ownerMobile, 'Owner-Pass-2026');
  await signInAs(page, `${short}.meera`, 'Owner-Pass-2026', `+91${ownerMobile}`);

  await menu(page).filter({ hasText: 'Staff & roles' }).click();
  await page.getByRole('button', { name: 'Invite staff' }).click();
  const form = page.getByRole('form', { name: 'Invite staff' });
  await form.getByLabel('Full name').fill('Rita Wankhede');
  await form.getByLabel(/Their own mobile/).fill(ritaMobile);
  await form.getByLabel('Your login name').fill('rita');
  await form.getByRole('checkbox', { name: 'Reception' }).check();
  await form.getByRole('button', { name: 'Send the invitation' }).click();
  const rita = page.getByRole('list', { name: 'Staff & roles' }).getByRole('listitem').filter({ hasText: 'Rita Wankhede' });
  await expect(rita).toContainText('Invited');

  // her link, on her phone: a plain page to choose the password
  const link = (await waitForTemplate(page.request, `+91${ritaMobile}`, 'amracare_staff_invite')).at(-1)!;
  const phone = await (await browser.newContext({ ignoreHTTPSErrors: true, javaScriptEnabled: false })).newPage();
  await phone.goto(link);
  await expect(phone.getByText(`${short}.rita`)).toBeVisible();
  await phone.getByLabel('Choose a password').fill('Rita-Pass-2026');
  await phone.getByLabel('Type it again').fill('Rita-Pass-2026');
  await phone.getByRole('button', { name: 'Save my password' }).click();
  await expect(phone.getByRole('heading', { name: 'Done. Your login is ready.' })).toBeVisible();

  // she signs in through the real Keycloak with the password and the code to her mobile
  const desk = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await signInAs(desk, `${short}.rita`, 'Rita-Pass-2026', `+91${ritaMobile}`);
  await expect(menu(desk)).toContainText(['Reception']);
  await expect(menu(desk).filter({ hasText: 'Staff & roles' })).toHaveCount(0);   // not the owner's screens

  // the owner gives her billing too, then turns her off with a reason
  await page.reload();
  await rita.getByRole('button', { name: 'Edit Rita Wankhede' }).click();
  const edit = page.getByRole('form', { name: 'Change Rita Wankhede' });
  await edit.getByRole('checkbox', { name: 'Billing' }).check();
  await edit.getByRole('button', { name: 'Save' }).click();
  await expect(rita).toContainText('Reception, Billing');
  await rita.getByRole('button', { name: 'Turn off Rita Wankhede' }).click();
  await page.getByRole('form', { name: 'Turn off Rita Wankhede' }).getByLabel(/Why\?/).fill('Left the clinic');
  await page.getByRole('button', { name: 'Turn off now' }).click();
  await expect(rita).toContainText('Turned off');

  // Keycloak no longer lets her in
  const again = await (await browser.newContext({ baseURL: WEB, ignoreHTTPSErrors: true })).newPage();
  await again.goto('/');
  await again.getByRole('button', { name: 'Sign in' }).click();
  await again.locator('#username').fill(`${short}.rita`);
  await again.locator('#password').fill('Rita-Pass-2026');
  await again.locator('#kc-login').click();
  await expect(again.getByText(/disabled/i)).toBeVisible();

  // every change, with who did it
  await rita.getByRole('button', { name: 'History Rita Wankhede' }).click();
  const history = rita.getByRole('table', { name: 'Changes to Rita Wankhede' });
  await expect(history).toContainText('Turned off — Left the clinic');
  await expect(history).toContainText('Changed');
  await expect(history).toContainText('Chose a password');
  await expect(history).toContainText('Invited');
  await expect(history).toContainText('Dr. Meera Patil');
});
