// DEV-095 teleconsultation in the browser (handbook 9bk): the doctor finds the patient, records identity and
// consent, starts it, then writes and saves the record of the call.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { DOCTOR, fakeKeycloak } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;

test('a doctor-started video teleconsultation: identity and consent recorded, then the record of the call', async ({ page }) => {
  await fakeKeycloak(page, DOCTOR);
  const sent: { path: string; body: Json }[] = [];
  let tc: Json | null = null;
  await page.route(/\/api\/patients\?/, (r) => r.fulfill({ json: [{ id: 'p1', fullName: 'Sunanda Mohod', number: 'SSH1/000301', ageYears: 66, ageEstimated: false, newborn: false }] }));
  await page.route('**/api/teleconsults', (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: tc ? [tc] : [] });
    const body = r.request().postDataJSON() as Json;
    sent.push({ path: 'start', body });
    if (!body.consentGiven) return r.fulfill({ status: 422, json: { status: 422, code: 'consent-needed', detail: 'x' } });
    tc = { id: 't1', patientId: 'p1', patientName: 'Sunanda Mohod', patientNumber: 'SSH1/000301', doctorName: 'Dr. Anjali Deshmukh', doctorRegistration: 'MMC 2016/04/1234',
      mode: body.mode, initiatedBy: body.initiatedBy, firstConsult: body.firstConsult, identity: body.identity, identityNote: body.identityNote, consent: 'EXPLICIT',
      startedAt: '2026-12-20T05:00:00Z' };
    return r.fulfill({ json: tc });
  });
  await page.route('**/api/teleconsults/t1/end', (r) => {
    const body = r.request().postDataJSON() as Json;
    sent.push({ path: 'end', body });
    tc = { ...tc, ...body, endedAt: '2026-12-20T05:12:00Z', minutes: 12 };
    return r.fulfill({ json: tc });
  });
  await page.goto('/teleconsult');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const find = page.getByRole('form', { name: 'Find the patient (name, number or mobile)' });
  await find.getByLabel('Find the patient (name, number or mobile)').fill('Sunanda');
  await find.getByRole('button', { name: 'Search' }).click();
  await page.getByRole('button', { name: 'Choose Sunanda Mohod' }).click();
  const form = page.getByRole('form', { name: 'Start a teleconsultation with Sunanda Mohod' });
  await form.getByLabel('Who started it').selectOption('DOCTOR');
  await form.getByLabel('How the patient was identified').selectOption('NAME_AGE_ADDRESS');
  await form.getByLabel('What was checked').fill('Name, age 66 and address given; matches record');
  await expectAccessible(page, 'teleconsult start');
  await form.getByRole('button', { name: 'Start' }).click();
  await expect(form.getByRole('alert')).toHaveText('Ask the patient and tick that they agreed before starting.');
  await form.getByLabel('The patient agreed to a teleconsultation').check();
  await form.getByLabel('How consent was given').fill('Agreed on the video call');
  await form.getByRole('button', { name: 'Start' }).click();

  const rec = page.getByRole('form', { name: 'Record of the call with Sunanda Mohod' });
  await expect(page.getByText('Dr. Anjali Deshmukh (MMC 2016/04/1234) · identity: Name, age and address given · consent: asked and given').first()).toBeVisible();
  await rec.getByLabel('Complaint').fill('Dizzy in the mornings');
  await rec.getByLabel('Advice given').fill('Continue amlodipine; check BP twice a day');
  await rec.getByLabel('Follow-up').fill('Video in 1 week');
  await rec.getByRole('button', { name: 'End and save the record' }).click();
  await expect(page.getByRole('status')).toHaveText('The record of the teleconsultation with Sunanda Mohod is saved.');
  await expect(page.getByRole('list', { name: 'Teleconsultations, last 30 days' })).toContainText('Advice given: Continue amlodipine; check BP twice a day · 12 min');
  expect(sent[1].body).toMatchObject({ patientId: 'p1', mode: 'VIDEO', initiatedBy: 'DOCTOR', identity: 'NAME_AGE_ADDRESS', consentGiven: true, consentNote: 'Agreed on the video call' });
  expect(sent[2]).toMatchObject({ path: 'end', body: { outcome: 'ADVICE_GIVEN', advice: 'Continue amlodipine; check BP twice a day' } });
});
