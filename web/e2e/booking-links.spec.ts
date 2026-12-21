// DEV-047 Settings → Booking links for patients: an admin makes a public booking link for the branch, copies it once,
// sees when it was last opened, and stops it.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SCHEDULE_READ', 'SETTINGS_MANAGE', 'STAFF_MANAGE'] };

test('an admin makes a booking link, copies it once, and stops it', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route(/\/api\/displays(\/|$)/, (r) => r.fulfill({ json: [] }));
  const links: Record<string, unknown>[] = [{ id: 'old', facilityId: 'f', name: 'WhatsApp status', createdAt: '2026-12-01T05:00:00Z', lastSeenAt: '2026-12-20T09:15:00Z' }];
  const posts: unknown[] = [];
  await page.route(/\/api\/booking-links(\/|$)/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (req.method() === 'GET') return r.fulfill({ json: links });
    if (path === '/api/booking-links') {
      posts.push(req.postDataJSON());
      const l = { id: 'new', facilityId: 'f', name: (req.postDataJSON() as { name: string }).name, createdAt: '2026-12-21T05:00:00Z' };
      links.unshift(l);
      return r.fulfill({ json: { link: l, url: 'https://app.example.in/api/book/AbCdEfGhIjKlMnOp' } });
    }
    links[1] = { ...links[1], revokedAt: '2026-12-21T05:10:00Z' };
    return r.fulfill({ json: links[1] });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const form = page.getByRole('form', { name: 'Make a booking link' });
  await form.getByRole('button', { name: 'Make a booking link' }).click();
  await expect(form.getByRole('alert')).toHaveText('Write where the link will be shared, for example "Poster at the gate".');
  await form.getByLabel('Where it will be shared (for your list)').fill('Poster at the gate');
  await form.getByRole('button', { name: 'Make a booking link' }).click();
  expect(posts).toEqual([{ name: 'Poster at the gate' }]);
  const made = page.getByRole('region', { name: 'Poster at the gate' });
  await expect(made.getByLabel('Booking link')).toHaveValue('https://app.example.in/api/book/AbCdEfGhIjKlMnOp');
  await expect(made).toContainText('it is shown only once');
  await made.getByRole('button', { name: 'Copy link' }).click();
  await expect(made.getByRole('status')).toHaveText('Copied.');
  await expectAccessible(page, 'booking link');

  const list = page.getByRole('list', { name: 'Booking links for patients' });
  await expect(list.getByRole('listitem').filter({ hasText: 'WhatsApp status' })).toContainText('last opened');
  await list.getByRole('listitem').filter({ hasText: 'WhatsApp status' }).getByRole('button', { name: 'Stop this link WhatsApp status' }).click();
  await list.getByRole('button', { name: 'Yes, stop it WhatsApp status' }).click();
  await expect(list.getByRole('listitem').filter({ hasText: 'WhatsApp status' })).toContainText('Stopped');
});
