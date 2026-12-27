// DEV-077 the duty roster in the browser (handbook 9bb): the week by person and day with a night duty on the day it
// starts (EC-51), asking for a swap, the colleague accepting, a planner approving; planning duties and shifts.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const NURSE = { ...RECEPTION, userId: 'asha', roles: ['nurse'], permissions: ['PATIENT_READ', 'ROSTER_VIEW'] };
const BINA = { ...RECEPTION, userId: 'bina', roles: ['nurse'], permissions: ['PATIENT_READ', 'ROSTER_VIEW'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'ROSTER_VIEW', 'ROSTER_MANAGE'] };
const night = { id: 'd1', staffId: 's-asha', staffName: 'Asha Kamble', dutyDate: '2028-03-05', shiftId: 'sh-n', shiftCode: 'N', shiftName: 'Night',
  startsAt: '2028-03-05T16:30:00Z', endsAt: '2028-03-06T01:30:00Z', overnight: true, breakMinutes: 60, paidMinutes: 480,
  minutesByDate: [{ date: '2028-03-05', minutes: 120 }, { date: '2028-03-06', minutes: 420 }], source: 'PLAN', status: 'ON' };
const morning = { ...night, id: 'd2', staffId: 's-bina', staffName: 'Bina More', dutyDate: '2028-03-06', shiftId: 'sh-m', shiftCode: 'M', shiftName: 'Morning',
  startsAt: '2028-03-06T01:30:00Z', endsAt: '2028-03-06T09:30:00Z', overnight: false, breakMinutes: 30, paidMinutes: 450, minutesByDate: [{ date: '2028-03-06', minutes: 480 }] };

async function fake(page: import('@playwright/test').Page, me: string, swap: Json | null) {
  const sent: { path: string; body: Json | null }[] = [];
  let duties: Json[] = [night, morning];
  let sw = swap;
  const manager = me === 'ajay';
  await page.route('**/api/roster/staff', (r) => r.fulfill({ json: [{ staffId: 's-asha', name: 'Asha Kamble', roles: ['nurse'], me: me === 'asha' },
    { staffId: 's-bina', name: 'Bina More', roles: ['nurse'], me: me === 'bina' }] }));
  await page.route('**/api/shifts', (r) => {
    if (r.request().method() === 'POST') sent.push({ path: '/api/shifts', body: r.request().postDataJSON() as Json });
    return r.fulfill({ json: [{ id: 'sh-m', code: 'M', name: 'Morning', startsAt: '07:00', endsAt: '15:00', breakMinutes: 30, overnight: false, paidMinutes: 450, active: true, version: 1 },
      { id: 'sh-n', code: 'N', name: 'Night', startsAt: '22:00', endsAt: '07:00', breakMinutes: 60, overnight: true, paidMinutes: 480, active: true, version: 1 }] });
  });
  await page.route(/\/api\/roster\?.*/, (r) => r.fulfill({ json: duties }));
  await page.route('**/api/roster', (r) => {
    const body = r.request().postDataJSON() as { duties: Json[] }; sent.push({ path: '/api/roster', body });
    return r.fulfill({ json: body.duties.map((d, i) => ({ ...morning, id: `n${i}`, dutyDate: d.dutyDate })) });
  });
  await page.route('**/api/shift-swaps', (r) => {
    if (r.request().method() === 'POST') {
      const body = r.request().postDataJSON() as Json; sent.push({ path: '/api/shift-swaps', body });
      sw = { id: 'sw1', from: night, toStaffId: 's-bina', toStaffName: 'Bina More', to: morning, reason: body.reason, status: 'ASKED', askedAt: '2028-03-01T04:30:00Z',
        canAnswer: false, canDecide: false, canWithdraw: true };
      return r.fulfill({ json: sw });
    }
    return r.fulfill({ json: sw ? [sw] : [] });
  });
  await page.route(/\/api\/shift-swaps\/sw1\/(accept|approve|decline|reject|withdraw)$/, (r) => {
    const action = new URL(r.request().url()).pathname.split('/').pop()!;
    sent.push({ path: action, body: r.request().postData() ? r.request().postDataJSON() as Json : null });
    const status = { accept: 'ACCEPTED', approve: 'APPROVED', decline: 'DECLINED', reject: 'REJECTED', withdraw: 'WITHDRAWN' }[action];
    sw = { ...sw!, status, canAnswer: false, canDecide: false, canWithdraw: false, ...(action === 'approve' ? { decidedName: 'Ajay Admin' } : {}) };
    if (action === 'approve') duties = [{ ...night, id: 'd3', staffId: 's-bina', staffName: 'Bina More', source: 'SWAP' }, { ...morning, id: 'd4', staffId: 's-asha', staffName: 'Asha Kamble', source: 'SWAP' }];
    return r.fulfill({ json: sw });
  });
  return { sent, manager };
}

test('a nurse sees her night on the day it starts and asks a colleague to exchange (EC-51)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-03-01T04:30:00Z'));
  await fakeKeycloak(page, NURSE);
  const { sent } = await fake(page, 'asha', null);
  await page.goto('/roster');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const grid = page.getByRole('table', { name: 'Duties by person and day' });
  await expect(page.getByRole('heading', { name: 'Week from 2028-02-28' })).toBeVisible();
  const asha = grid.getByRole('row').filter({ hasText: 'Asha Kamble (you)' });
  await expect(asha.getByRole('cell')).toHaveText(['', '', '', '', '', '', 'N 22:00–07:00 (next day)']);   // Sunday the 5th, not Monday
  await expectAccessible(page, 'roster');
  await asha.getByRole('button', { name: 'Asha Kamble, 2028-03-05: N 22:00–07:00 (next day)' }).click();
  const duty = page.getByRole('region', { name: 'Duty of Asha Kamble on 2028-03-05' });
  await expect(duty).toContainText('Night · N 22:00–07:00 (next day) · 8 h');
  await expect(duty).toContainText('By date, for allowances: 2028-03-05 2 h, 2028-03-06 7 h');
  const form = duty.getByRole('form', { name: 'Ask for a swap' });
  await form.getByRole('button', { name: 'Ask for a swap' }).click();
  await expect(page.getByRole('alert')).toHaveText('Choose the colleague.');
  await form.getByLabel('Colleague').selectOption({ label: 'Bina More' });
  await form.getByLabel('In exchange for').selectOption({ label: '2028-03-06 · M 07:00–15:00' });
  await form.getByLabel('Reason').fill('Family function');
  await form.getByRole('button', { name: 'Ask for a swap' }).click();
  await expect(page.getByRole('status')).toHaveText('The swap is asked. The colleague answers, then a planner approves.');
  expect(sent.at(-1)).toEqual({ path: '/api/shift-swaps', body: { fromDutyId: 'd1', toStaffId: 's-bina', toDutyId: 'd2', reason: 'Family function' } });
  await expect(page.getByRole('list', { name: 'Shift swaps' })).toContainText('Asha Kamble 2028-03-05 N 22:00–07:00 (next day) → Bina More for 2028-03-06 M 07:00–15:00 · Family function · Asked');
  await expect(page.getByRole('button', { name: 'Withdraw my request' })).toBeVisible();
});

test('the colleague accepts and a planner approves; the duties move', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-03-01T05:30:00Z'));
  await fakeKeycloak(page, BINA);
  const asked = { id: 'sw1', from: night, toStaffId: 's-bina', toStaffName: 'Bina More', to: morning, reason: 'Family function', status: 'ASKED',
    askedAt: '2028-03-01T04:30:00Z', canAnswer: true, canDecide: false, canWithdraw: false };
  const { sent } = await fake(page, 'bina', asked);
  await page.goto('/roster');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Accept the swap with Asha Kamble' }).click();
  await expect(page.getByRole('status')).toHaveText('Accepted. A planner approves next.');
  expect(sent.at(-1)!.path).toBe('accept');
  await expect(page.getByRole('list', { name: 'Shift swaps' })).toContainText('Accepted, waiting for approval');
});

test('the planner approves a swap, plans duties and adds a night shift', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2028-03-01T06:30:00Z'));
  await fakeKeycloak(page, ADMIN);
  const accepted = { id: 'sw1', from: night, toStaffId: 's-bina', toStaffName: 'Bina More', to: morning, reason: 'Family function', status: 'ACCEPTED',
    askedAt: '2028-03-01T04:30:00Z', canAnswer: false, canDecide: true, canWithdraw: false };
  const { sent } = await fake(page, 'ajay', accepted);
  await page.goto('/roster');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Approve the swap of Asha Kamble and Bina More' }).click();
  await expect(page.getByRole('status')).toHaveText('Approved. The duties have moved.');
  const grid = page.getByRole('table', { name: 'Duties by person and day' });
  await expect(grid.getByRole('row').filter({ hasText: 'Bina More' }).getByRole('cell').nth(6)).toHaveText('N 22:00–07:00 (next day)');

  const plan = page.getByRole('form', { name: 'Plan duties' });
  await plan.getByRole('button', { name: 'Add the duties' }).click();
  await expect(page.getByRole('alert')).toHaveText('Choose the person, the shift and at least one day.');
  await plan.getByLabel('Person').selectOption({ label: 'Asha Kamble' });
  await plan.getByLabel('Shift').selectOption({ label: 'M · Morning · 07:00–15:00' });
  await expect(plan.getByLabel(/Mon 28/)).toBeDisabled();   // past days
  await plan.getByLabel(/Thu 2/).check();
  await plan.getByLabel(/Fri 3/).check();
  await plan.getByRole('button', { name: 'Add the duties' }).click();
  await expect(page.getByRole('status')).toHaveText('2 duties added.');
  expect(sent.at(-1)).toEqual({ path: '/api/roster', body: { duties: [{ staffId: 's-asha', dutyDate: '2028-03-02', shiftId: 'sh-m' }, { staffId: 's-asha', dutyDate: '2028-03-03', shiftId: 'sh-m' }] } });

  const shift = page.getByRole('form', { name: 'Add the shift' });
  await shift.getByLabel('Code').fill('N2');
  await shift.getByLabel('Name').fill('Late night');
  await shift.getByLabel('Starts').fill('23:00');
  await shift.getByLabel('Ends').fill('07:00');
  await shift.getByLabel('Break (minutes)').fill('45');
  await shift.getByRole('button', { name: 'Add the shift' }).click();
  await expect(page.getByRole('status')).toHaveText('The shift is added.');
  expect(sent.at(-1)).toEqual({ path: '/api/shifts', body: { code: 'N2', name: 'Late night', startsAt: '23:00', endsAt: '07:00', breakMinutes: 45 } });
  await expect(page.getByRole('list', { name: 'Shifts' })).toContainText('N · Night · 22:00–07:00 (next day) · break 60 min · 8 h');
  await expectAccessible(page, 'planner');
});
