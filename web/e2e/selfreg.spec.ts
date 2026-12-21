// DEV-024 Settings → Patient self-registration QR: an admin makes a QR for the branch, sees it once with its address,
// prints the poster, and sees how many patients registered on each QR; stops one.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SCHEDULE_READ', 'SETTINGS_MANAGE', 'STAFF_MANAGE'] };

test('an admin makes a self-registration QR, prints its poster and stops an old one', async ({ page }) => {
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  const links: Record<string, unknown>[] = [{ id: 'old', facilityId: 'f', name: 'Gate', createdAt: '2026-12-01T05:00:00Z', lastSeenAt: '2026-12-20T09:15:00Z', registrations: 41 }];
  const posts: unknown[] = [];
  await page.route(/\/api\/selfreg-links(\/|$)/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (req.method() === 'GET') return r.fulfill({ json: links });
    if (path === '/api/selfreg-links') {
      posts.push(req.postDataJSON());
      const l = { id: 'new', facilityId: 'f', name: (req.postDataJSON() as { name: string }).name, createdAt: '2026-12-21T05:00:00Z', registrations: 0 };
      links.unshift(l);
      return r.fulfill({ json: { link: l, url: 'https://app.example.in/api/r/AbCdEfGhIjKlMnOp' } });
    }
    links[1] = { ...links[1], revokedAt: '2026-12-21T05:10:00Z' };
    return r.fulfill({ json: links[1] });
  });
  await page.addInitScript(() => { (window as unknown as { printed: number }).printed = 0; window.print = () => { (window as unknown as { printed: number }).printed++; }; });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'Patient self-registration QR' });
  const form = section.getByRole('form', { name: 'Make a QR' });
  await form.getByRole('button', { name: 'Make a QR' }).click();
  await expect(form.getByRole('alert')).toContainText('Write where the poster will be put up');
  await form.getByLabel('Where it will be put up (for your list)').fill('Reception desk');
  await form.getByRole('button', { name: 'Make a QR' }).click();
  expect(posts).toEqual([{ name: 'Reception desk' }]);

  const made = section.getByRole('region', { name: 'Reception desk' });
  await expect(made).toContainText('the QR is shown only once');
  const qr = made.getByRole('img', { name: /QR code to register as a patient at/ });
  await expect(qr).toHaveAttribute('src', /^data:image\/svg\+xml/);
  await expect(made.getByLabel('Form address')).toHaveValue('https://app.example.in/api/r/AbCdEfGhIjKlMnOp');
  await expect(made).toContainText('रुग्ण नोंदणी');
  await expectAccessible(page, 'self-registration QR');
  await made.getByRole('button', { name: 'Print the poster' }).click();
  expect(await page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);

  const list = section.getByRole('list', { name: 'Patient self-registration QR' });
  await expect(list.getByRole('listitem').filter({ hasText: 'Gate' })).toContainText('41 registered');
  await list.getByRole('button', { name: 'Stop this link Gate' }).click();
  await list.getByRole('button', { name: 'Yes, stop it Gate' }).click();
  await expect(list.getByRole('listitem').filter({ hasText: 'Gate' })).toContainText('Stopped');
});
