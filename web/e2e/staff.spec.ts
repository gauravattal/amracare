// DEV-021: the owner invites a receptionist, changes her roles, turns her off with a reason and reads her history;
// an admin is not offered the owner or admin roles.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_MAIN, BRANCH_RAJAPETH, fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'STAFF_MANAGE', 'SCHEDULE_READ'] };
const base = { linkExpiresAt: null, createdAt: '2026-12-01T05:00:00Z', createdName: 'Signup', version: 1, branchIds: [BRANCH_MAIN.id] };

test('the owner invites, changes and turns off staff; every change is in the history', async ({ page }) => {
  await fakeKeycloak(page, OWNER, 'Omkar Deshmukh');
  const staff: Record<string, unknown>[] = [
    { ...base, id: 's1', username: 'shreesai.omkar', fullName: 'Omkar Deshmukh', phone: '+919822000001', roles: ['owner'], status: 'ACTIVE', me: true },
  ];
  const sent: Record<string, unknown> = {};
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/staff(\/|$|\?)/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (path === '/api/staff' && req.method() === 'GET') return r.fulfill({ json: staff });
    if (path === '/api/staff') {
      const b = req.postDataJSON() as Record<string, unknown>;
      sent.invite = b;
      const m = { ...base, id: 's2', username: `shreesai.${b.loginName}`, fullName: b.fullName, phone: `+91${b.phone}`, roles: b.roles,
        branchIds: b.branchIds, status: 'INVITED', linkExpiresAt: '2026-12-24T05:00:00Z', me: false };
      staff.push(m);
      return r.fulfill({ json: m });
    }
    const m = staff[1];
    if (path.endsWith('/history')) return r.fulfill({ json: [
      { at: '2026-12-21T06:00:00Z', action: 'staff.disabled', byName: 'Omkar Deshmukh', details: { reason: 'Left the hospital' } },
      { at: '2026-12-21T05:30:00Z', action: 'staff.updated', byName: 'Omkar Deshmukh', details: {} },
      { at: '2026-12-21T05:00:00Z', action: 'staff.invited', byName: 'Omkar Deshmukh', details: {} },
    ] });
    if (path.endsWith('/disable')) { sent.disable = req.postDataJSON(); Object.assign(m, { status: 'DISABLED', disabledReason: 'Left the hospital' }); return r.fulfill({ json: m }); }
    if (path.endsWith('/link')) return r.fulfill({ json: m });
    sent.update = req.postDataJSON();
    Object.assign(m, { roles: (sent.update as { roles: string[] }).roles, version: 2 });
    return r.fulfill({ json: m });
  });

  await page.goto('/staff');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const list = page.getByRole('list', { name: 'Staff & roles' });
  await expect(list.getByRole('listitem').first()).toContainText('Omkar Deshmukh (you)');
  await expect(list.getByRole('button', { name: 'Turn off Omkar Deshmukh' })).toHaveCount(0);   // never your own

  await page.getByRole('button', { name: 'Invite staff' }).click();
  const form = page.getByRole('form', { name: 'Invite staff' });
  await form.getByRole('button', { name: 'Send the invitation' }).click();
  await expect(form.getByRole('alert')).toHaveText('Fill in every field.');
  await form.getByLabel('Full name').fill('Rita Wankhede');
  await form.getByLabel(/Their own mobile/).fill('9822012345');
  await form.getByLabel('Your login name').fill('Rita');
  await expect(form).toContainText('They will sign in as shreesai.rita');
  await form.getByRole('button', { name: 'Send the invitation' }).click();
  await expect(form.getByRole('alert')).toHaveText('Choose at least one role.');
  await form.getByRole('checkbox', { name: 'Reception' }).check();
  await expect(form.getByRole('checkbox', { name: 'Owner' })).toBeVisible();                     // owners may give it
  await form.getByRole('checkbox', { name: 'Main hospital' }).check();
  await form.getByLabel('Language of their message').selectOption('mr');
  await expectAccessible(page, 'invite staff');
  await form.getByRole('button', { name: 'Send the invitation' }).click();
  expect(sent.invite).toEqual({ fullName: 'Rita Wankhede', phone: '9822012345', loginName: 'rita', roles: ['reception'], branchIds: [BRANCH_MAIN.id], lang: 'mr' });
  await expect(page.getByRole('status').first()).toContainText('the mobile ending 2345');
  const rita = list.getByRole('listitem').filter({ hasText: 'Rita Wankhede' });
  await expect(rita).toContainText('Invited');
  await expect(rita).toContainText('link works until');

  await rita.getByRole('button', { name: 'Edit Rita Wankhede' }).click();
  const edit = page.getByRole('form', { name: 'Change Rita Wankhede' });
  await edit.getByRole('checkbox', { name: 'Billing' }).check();
  await edit.getByRole('checkbox', { name: 'Rajapeth clinic' }).check();
  await edit.getByRole('button', { name: 'Save' }).click();
  expect(sent.update).toMatchObject({ roles: ['reception', 'billing'], branchIds: [BRANCH_MAIN.id, BRANCH_RAJAPETH.id], version: 1 });

  await rita.getByRole('button', { name: 'Turn off Rita Wankhede' }).click();
  const off = page.getByRole('form', { name: 'Turn off Rita Wankhede' });
  await off.getByRole('button', { name: 'Turn off now' }).click();
  await expect(rita.getByRole('alert')).toHaveText('Write why, in at least 5 letters.');
  await off.getByLabel(/Why\?/).fill('Left the hospital');
  await off.getByRole('button', { name: 'Turn off now' }).click();
  expect(sent.disable).toEqual({ reason: 'Left the hospital' });
  await expect(rita).toContainText('Turned off');
  await expect(rita.getByRole('button', { name: 'Turn on Rita Wankhede' })).toBeVisible();

  await rita.getByRole('button', { name: 'History Rita Wankhede' }).click();
  const history = rita.getByRole('table', { name: 'Changes to Rita Wankhede' });
  await expect(history.getByRole('row')).toHaveCount(4);
  await expect(history).toContainText('Turned off — Left the hospital');
  await expectAccessible(page, 'staff history');
});

test('an admin is not offered the owner and admin roles, nor owners to change', async ({ page }) => {
  await fakeKeycloak(page, { ...OWNER, userId: 'ajay', roles: ['admin'] }, 'Ajay Admin');
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/staff(\/|$|\?)/, (r) => r.fulfill({ json: [
    { ...base, id: 's1', username: 'shreesai.omkar', fullName: 'Omkar Deshmukh', phone: '+919822000001', roles: ['owner'], status: 'ACTIVE', me: false },
  ] }));
  await page.goto('/staff');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('list', { name: 'Staff & roles' })).toContainText('Omkar Deshmukh');
  await expect(page.getByRole('button', { name: 'Turn off Omkar Deshmukh' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Invite staff' }).click();
  const form = page.getByRole('form', { name: 'Invite staff' });
  await expect(form.getByRole('checkbox', { name: 'Reception' })).toBeVisible();
  await expect(form.getByRole('checkbox', { name: 'Owner' })).toHaveCount(0);
  await expect(form.getByRole('checkbox', { name: 'Admin' })).toHaveCount(0);
});
