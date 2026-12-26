// DEV-059 the discharge in the browser (EC-34): the doctor chooses how the patient is leaving, the form asks for what
// that type needs, signing confirms first, and each type has its own documents; a death warns what it stops.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { DOCTOR, fakeKeycloak } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
const stay = { id: 's1', bedId: 'bed-X1', bedCode: 'X1', wardName: 'Medical ward', bedClassName: 'General', dailyRate: '1500.00', startedAt: '2027-09-06T14:30:00Z' };
const admission = { id: 'a1', number: 'IP/2627/000020', patientId: 'p-20', patientName: 'Vasant Kolhe', patientMrn: 'SSH1/2627/000051', patientSex: 'MALE', patientAge: 70,
  doctorId: 'd1', doctorName: 'Dr. Deepak Joshi', reason: 'Chest pain', admittedAt: '2027-09-06T14:30:00Z', status: 'ADMITTED', version: 1, currentStay: stay, stays: [stay] };

test('the doctor records a death: the form asks for the causes, warns what stops, and gives the death documents', async ({ page }) => {
  await fakeKeycloak(page, DOCTOR, 'Dr. Deepak Joshi');
  const sent: { path: string; body: Record<string, unknown> }[] = [];
  let summary: Record<string, unknown> = { admissionId: 'a1', admissionNumber: 'IP/2627/000020', patientName: 'Vasant Kolhe', admittedAt: '2027-09-06T14:30:00Z',
    version: 0, signed: false, documents: [], deceased: false };
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-09-07', counts: { free: 0, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [admission] }));
  await page.route(/\/api\/admissions\/a1\/discharge(\/(draft|sign))?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() !== 'GET') {
      const body = r.request().postDataJSON(); sent.push({ path, body });
      summary = path.endsWith('/sign')
        ? { ...summary, version: 2, type: 'DEATH', body: body.body, dischargedAt: body.dischargedAt, signed: true, writtenBy: 'Dr. Deepak Joshi', deceased: true,
            documents: [{ kind: 'DEATH_SUMMARY', title: 'Death summary' }, { kind: 'CAUSE_OF_DEATH', title: 'Cause of death' }] }
        : { ...summary, version: 1, type: body.type, body: body.body, dischargedAt: body.dischargedAt, writtenBy: 'Dr. Deepak Joshi' };
    }
    return r.fulfill({ json: summary });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Discharge Vasant Kolhe' }).click();
  await expect(page.getByRole('heading', { name: 'Discharge: Vasant Kolhe' })).toBeVisible();
  const form = page.getByRole('form', { name: 'Discharge summary' });
  await expect(form.getByLabel('Advice (needed)')).toBeVisible();                  // a normal discharge asks for advice
  await form.getByRole('radio', { name: 'Died' }).check();
  await expect(form.getByLabel('Advice (needed)')).toHaveCount(0);
  await expect(form.getByLabel('Time of death')).toBeVisible();
  await expect(form).toContainText('Signing records the patient as deceased');
  await form.getByLabel('Diagnosis (needed)').fill('Acute anterior wall myocardial infarction');
  await form.getByLabel('Time of death').fill('2027-09-06T23:50');
  await form.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByRole('status')).toHaveText('Draft saved (version 1).');
  await form.getByRole('button', { name: 'Sign and discharge' }).click();
  await expect(page.getByRole('alert')).toHaveText('Fill in before signing: I (a) Immediate cause, I (c) Underlying cause, Manner of death, Death pronounced by.');
  await form.getByLabel('I (a) Immediate cause (needed)').fill('Ventricular fibrillation');
  await form.getByLabel('I (c) Underlying cause (needed)').fill('Coronary artery disease');
  await form.getByLabel('Manner of death (needed)').selectOption('NATURAL');
  await form.getByLabel('Death pronounced by (needed)').fill('Dr. Deepak Joshi');
  await expectAccessible(page, 'discharge form');
  await form.getByRole('button', { name: 'Sign and discharge' }).click();
  const confirm = form.getByRole('group', { name: 'Confirm the discharge' });
  await expect(confirm).toContainText('Sign the summary for Vasant Kolhe (Died)? It cannot be changed after signing');
  await confirm.getByRole('button', { name: 'Yes, sign and discharge' }).click();
  await expect(page.getByRole('status')).toHaveText('Signed. The patient is recorded as deceased; messages and appointments for them have stopped.');
  const docs = page.getByRole('list', { name: 'Documents to print' });
  await expect(docs.getByRole('listitem')).toHaveCount(2);
  await expect(docs).toContainText('Death summary');
  await expect(docs).toContainText('Cause of death (for Form 4)');
  await expect(docs.getByRole('button', { name: 'Open Cause of death (for Form 4) in मराठी' })).toBeVisible();
  expect(sent.map((x) => x.path)).toEqual(['/api/admissions/a1/discharge/draft', '/api/admissions/a1/discharge/sign']);
  expect(sent[1].body).toMatchObject({ type: 'DEATH', dischargedAt: '2027-09-06T18:20:00Z', version: 1,
    body: { causeImmediate: 'Ventricular fibrillation', mannerOfDeath: 'NATURAL' } });
  await expectAccessible(page, 'discharge documents');
});
