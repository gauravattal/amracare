// DEV-028 waiting-room display in the browser: opened from a secret link with no sign-in; numbers only; a new call
// flashes, chimes and is spoken (speech checked through a stand-in); a bad link explains itself; axe passes.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';

test.use({ serviceWorkers: 'block' });
const CODE = 'Q'.repeat(43);

function board(now: number | null, at: string | null, extra: Record<string, unknown> = {}) {
  return {
    hospital: 'Shree Sai Hospital', branch: 'Main hospital, Rajapeth', language: 'mr', announce: true, now: '2027-01-04T10:42:10',
    lines: [
      { sessionKey: 'R:1:2027-01-04', doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', room: 'OPD 1',
        start: '2027-01-04T10:00:00', end: '2027-01-04T13:00:00', nowServing: now, calledAt: at, next: [13, 14, 15],
        waitingCount: 9, closed: false, ...extra },
      { sessionKey: 'R:2:2027-01-04', doctorName: 'Dr. Rahul Wankhade', specialty: 'Paediatrics', room: 'OPD 2',
        start: '2027-01-04T10:00:00', end: '2027-01-04T13:00:00', nowServing: 4, calledAt: '2027-01-04T05:00:00Z', next: [],
        waitingCount: 0, closed: false, lateMinutes: 30 },
    ],
  };
}

async function spySpeech(page: Page) {
  await page.addInitScript(() => {
    const spoken: string[] = [];
    (window as unknown as { spoken: string[] }).spoken = spoken;
    Object.defineProperty(window, 'speechSynthesis', { value: { getVoices: () => [], speak: (u: { text: string }) => spoken.push(u.text) } });
    (window as unknown as { SpeechSynthesisUtterance: unknown }).SpeechSynthesisUtterance = class { lang = ''; rate = 1; voice = null; constructor(public text: string) {} };
  });
}

test('the TV shows token numbers without sign-in and calls out a new token', async ({ page }) => {
  await spySpeech(page);
  let current = board(12, '2027-01-04T05:10:00Z');
  const asked: string[] = [];
  await page.route('**/api/display/*', (route) => { asked.push(route.request().headers()['authorization'] ?? ''); return route.fulfill({ json: current }); });
  await page.goto(`/display/${CODE}`);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Shree Sai Hospital · Main hospital, Rajapeth');
  const anjali = page.getByRole('listitem').filter({ hasText: 'Dr. Anjali Deshmukh' });
  await expect(anjali.locator('.board-number')).toHaveText('12');
  await expect(anjali).toContainText('पुढील');            // Marathi, as the display was set
  await expect(anjali).toContainText('आणखी 6');
  await expect(page.getByRole('listitem').filter({ hasText: 'Dr. Rahul Wankhade' })).toContainText('30 मिनिटे उशिरा');
  await expect(page.getByText('10:42')).toBeVisible();
  expect(asked.every((a) => a === '')).toBe(true);        // no sign-in, no token sent
  await expectAccessible(page, 'display board');

  await page.getByRole('button', { name: 'डिस्प्ले सुरू करा' }).click();
  current = board(13, '2027-01-04T05:12:00Z', { next: [14, 15] });
  await expect(anjali.locator('.board-number')).toHaveText('13', { timeout: 8000 });
  await expect(anjali).toHaveClass(/called/);
  await expect.poll(() => page.evaluate(() => (window as unknown as { spoken: string[] }).spoken), { timeout: 5000 })
    .toEqual(['टोकन क्रमांक 13, कृपया OPD 1 येथे या.']);
});

test('a stopped or wrong link says so', async ({ page }) => {
  await page.route('**/api/display/*', (route) => route.fulfill({ status: 404, json: {} }));
  await page.goto(`/display/${CODE}`);
  await expect(page.getByRole('alert')).toHaveText(/not valid any more/);
});
