// DEV-045: the request workflow behind docs/legal/dpdp-checklist.md. At the desk: the notice printed in the patient's
// language, consent with an unticked offers box, withdrawal, a request (a guardian must be named). On the Privacy
// screen: overdue requests flagged, no answer without an identity check, the access summary, the privacy contact,
// the notice in three languages that cannot be published with gaps. Only PRIVACY_MANAGE sees the screen.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'PATIENT_MERGE', 'SETTINGS_MANAGE', 'PRIVACY_MANAGE', 'STAFF_MANAGE'] };
type Json = Record<string, unknown>;

function privacy(over: Json = {}): Json {
  return {
    patientId: 'p-2', patientName: 'Vandana Gulhane', hospital: 'Shree Sai Hospital', noticeVersion: 2, noticeGiven: false, restricted: false,
    consents: [{ purpose: 'CARE', state: 'NONE' }, { purpose: 'MESSAGES', state: 'DEFAULT' }, { purpose: 'OFFERS', state: 'NONE' }],
    history: [], requests: [], officerName: 'Dr. Kavita Joshi', officerPhone: '+919822000111', officerEmail: 'privacy@sai.example', ...over,
  };
}

async function desk(page: Page) {
  const calls: { path: string; body: Json }[] = [];
  let state = privacy();
  await fakeKeycloak(page, RECEPTION);
  await fakePatients(page);
  await page.route(/\/api\/patients\/p-2\/privacy/, async (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() === 'GET') return r.fulfill({ json: state });
    const body = r.request().postDataJSON() as Json;
    calls.push({ path, body });
    if (path.endsWith('/consent')) state = privacy({ noticeGiven: true, consents: [{ purpose: 'CARE', state: 'GIVEN', noticeVersion: 2, noticeLang: body.noticeLang },
      { purpose: 'MESSAGES', state: 'DEFAULT' }, { purpose: 'OFFERS', state: body.offers ? 'GIVEN' : 'NONE' }] });
    if (path.endsWith('/consents')) state = { ...state, consents: (state.consents as Json[]).map((c) => c.purpose === body.purpose ? { ...c, state: body.action } : c) };
    if (path.endsWith('/requests')) {
      state = { ...state, requests: [{ id: 'r1', kind: body.kind, details: body.details, status: 'OPEN', daysLeft: 90, dueOn: '2027-03-21' }] };
      return r.fulfill({ json: (state.requests as Json[])[0] });
    }
    return r.fulfill({ json: state });
  });
  await page.route('**/api/privacy/notice/*/page', (r) => r.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html lang="mr"><title>Privacy notice</title><p>गोपनीयता सूचना</p></html>' }));
  await page.goto('/reception');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('98000 22001');
  await page.getByRole('button', { name: 'Open Vandana Gulhane' }).click();
  return calls;
}

test('the desk gives the notice, records consent and withdrawal, and takes a request', async ({ page }) => {
  const calls = await desk(page);
  const panel = page.getByRole('region', { name: 'Privacy and consent' });
  await expect(panel).toContainText('The current privacy notice has not been given to this patient.');
  await expect(panel.getByLabel('Language of the notice')).toHaveValue('mr');          // her language
  const offers = panel.getByLabel('The patient also agrees to receive health camps and offers');
  await expect(offers).not.toBeChecked();                                               // never pre-ticked
  const popup = page.waitForEvent('popup');
  await panel.getByRole('button', { name: 'Print the notice' }).click();
  await popup;
  await expectAccessible(page, 'privacy panel');

  await panel.getByRole('button', { name: 'Notice given: record consent' }).click();
  await expect(panel.getByRole('status')).toHaveText('Consent recorded.');
  expect(calls[0]).toEqual({ path: '/api/patients/p-2/privacy/consent', body: { noticeLang: 'mr', offers: false, givenBy: 'SELF' } });
  await expect(panel).toContainText('Privacy notice given in Marathi (version 2).');

  await panel.getByRole('button', { name: 'Withdraw Service messages' }).click();
  await expect(panel.getByRole('status')).toHaveText('Consent withdrawn. Nothing more will be sent for it.');
  expect(calls[1].body).toMatchObject({ purpose: 'MESSAGES', action: 'WITHDRAWN' });
  await expect(panel.getByRole('row', { name: /Service messages/ })).toContainText('Withdrawn');
  await expect(panel.getByRole('button', { name: 'Agree to Service messages' })).toBeVisible();

  await panel.getByRole('button', { name: 'Record a request or complaint' }).click();
  const form = panel.getByRole('group', { name: 'Record a request or complaint' });
  await form.getByLabel('What they ask for').selectOption({ label: 'Erase data' });
  await form.getByLabel('Details').fill('Wants her data erased');
  await form.getByLabel('Who is asking').selectOption({ label: 'A guardian' });
  await form.getByRole('button', { name: 'Save the request' }).click();
  await expect(form.getByRole('alert')).toHaveText("Write the guardian's or nominee's name.");
  await form.getByLabel("Guardian's or nominee's name").fill('Prakash Gulhane');
  await form.getByLabel('How identity was checked').fill('Aadhaar card seen');
  await form.getByRole('button', { name: 'Save the request' }).click();
  await expect(panel.getByRole('status')).toHaveText('Request recorded. It must be answered within 90 days.');
  expect(calls[2].body).toEqual({ kind: 'ERASURE', details: 'Wants her data erased', madeBy: 'GUARDIAN', madeByName: 'Prakash Gulhane', identityCheck: 'Aadhaar card seen' });
  await expect(panel).toContainText('Erase data: Wants her data erased · Due in 90 days');
  await expect(panel).toContainText('Grievance officer: Dr. Kavita Joshi, +919822000111, privacy@sai.example');
});

const request = (over: Json): Json => ({
  id: 'r1', patientId: 'p-2', patientName: 'Vandana Gulhane', patientNumber: 'SSH1/2627/000012', kind: 'ACCESS', details: 'Wants a summary',
  channel: 'APP', madeBy: 'SELF', receivedAt: '2026-09-17T05:00:00Z', receivedName: 'Patient app', dueOn: '2026-12-16', daysLeft: -3, status: 'OPEN',
  identityCheck: 'Signed in to the AmraCare app with the verified mobile number +919800022001', ...over,
});

async function admin(page: Page) {
  const calls: { path: string; body: Json }[] = [];
  let list: Json[] = [request({}), request({ id: 'r2', kind: 'ERASURE', details: 'Erase my data', channel: 'DESK', daysLeft: 60, identityCheck: undefined, receivedName: 'Rita' })];
  let settings: Json | null = null;
  const template = (filled: boolean) => ({ version: null, settingsReady: filled,
    en: `PRIVACY NOTICE: Shree Sai Hospital\nGrievance officer: ${filled ? 'Dr. Kavita Joshi' : '{officer}'}, ${filled ? '+919822000111' : '{phone}'}.`,
    mr: `गोपनीयता सूचना\nतक्रार निवारण अधिकारी: ${filled ? 'Dr. Kavita Joshi' : '{officer}'}.`, hi: `गोपनीयता सूचना\nशिकायत अधिकारी: ${filled ? 'Dr. Kavita Joshi' : '{officer}'}.` });
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/privacy/requests?**', (r) => r.fulfill({ json: list }));
  await page.route('**/api/privacy/requests/*/decide', async (r) => {
    const body = r.request().postDataJSON() as Json;
    calls.push({ path: new URL(r.request().url()).pathname, body });
    list = list.map((x) => x.id === 'r1' ? { ...x, status: body.outcome, response: body.response, identityCheck: body.identityCheck } : x);
    await r.fulfill({ json: list[0] });
  });
  await page.route('**/api/privacy/requests/*/summary', (r) => r.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html lang="en"><title>Your personal data</title><h1>Summary</h1></html>' }));
  await page.route('**/api/privacy/settings', async (r) => {
    if (r.request().method() === 'GET') return settings ? r.fulfill({ json: settings }) : r.fulfill({ status: 204 });
    settings = r.request().postDataJSON() as Json;
    calls.push({ path: '/api/privacy/settings', body: settings });
    await r.fulfill({ json: settings });
  });
  await page.route('**/api/privacy/notice', async (r) => {
    if (r.request().method() === 'GET') return r.fulfill({ json: template(settings !== null) });
    calls.push({ path: '/api/privacy/notice', body: r.request().postDataJSON() as Json });
    await r.fulfill({ json: { ...template(true), version: 1, publishedAt: '2026-12-21T05:00:00Z', publishedName: 'Ajay' } });
  });
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Privacy' }).click();
  return calls;
}

test('the privacy officer answers requests on time and only after an identity check', async ({ page }) => {
  const calls = await admin(page);
  const requests = page.getByRole('region', { name: 'Data-rights requests and complaints' });
  await expect(requests.getByRole('alert')).toHaveText('1 requests are past their 90 days.');
  const r1 = requests.getByRole('article', { name: 'Summary of their data: Vandana Gulhane (SSH1/2627/000012)' });
  await expect(r1).toContainText('Overdue by 3 days');
  await expect(r1.getByLabel('How identity was checked')).toHaveValue(/verified mobile number/);   // from the app
  const r2 = requests.getByRole('article', { name: /Erase data/ });
  await expect(r2).toContainText('Done removes the mobile number and area');
  await r2.getByRole('button', { name: 'Done' }).click();
  await expect(r2.getByRole('alert')).toHaveText("Write how the person's identity was checked.");
  await expectAccessible(page, 'privacy requests');

  const popup = page.waitForEvent('popup');
  await r1.getByRole('button', { name: 'Open the summary to print' }).click();
  await popup;
  await r1.getByLabel('What the person is told').fill('Short');
  await r1.getByRole('button', { name: 'Done' }).click();
  await expect(r1.getByRole('alert')).toHaveText('Write what the person is told (at least 10 letters).');
  await r1.getByLabel('What the person is told').fill('Summary shown in the app and printed at the desk.');
  await r1.getByRole('button', { name: 'Done' }).click();
  await expect(r1).toContainText('Done: Summary shown in the app and printed at the desk.');
  expect(calls[0].body).toMatchObject({ outcome: 'DONE', identityCheck: expect.stringContaining('verified mobile number') });
});

test('the hospital sets its privacy contact and publishes the notice in three languages', async ({ page }) => {
  const calls = await admin(page);
  const notice = page.getByRole('region', { name: 'Privacy notice' });
  await expect(notice.getByRole('status')).toContainText('Not published yet.');
  await expect(notice).toContainText('Fill these in first: {officer}, {phone}');
  await expect(notice.getByRole('button', { name: 'Publish as a new version' })).toBeDisabled();
  await expect(notice.getByLabel('Marathi')).toHaveAttribute('lang', 'mr');

  const form = page.getByRole('region', { name: 'Privacy contact and records' });
  await form.getByLabel('Grievance officer').fill('Dr. Kavita Joshi');
  await form.getByLabel("Officer's mobile").fill('98220 00111');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form.getByRole('alert')).toHaveText('Fill in the officer, a 10-digit mobile, an email and the service providers.');
  await form.getByLabel("Officer's email").fill('privacy@sai.example');
  await form.getByLabel('Service providers who handle patient data').fill('AmraCare, WhatsApp, SMS provider, Cashfree');
  await expect(form.getByLabel('Keep medical records for (years)')).toHaveValue('3');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form.getByRole('status')).toHaveText('Saved.');
  expect(calls[0].body).toMatchObject({ officerPhone: '+919822000111', recordYears: 3, billYears: 8 });

  await expect(notice).not.toContainText('Fill these in first');                    // the template refills with the details
  await notice.getByRole('button', { name: 'Publish as a new version' }).click();
  await expect(notice.getByRole('status').last()).toHaveText('Version 1 published.');
  expect(Object.keys(calls[1].body).sort()).toEqual(['en', 'hi', 'mr']);
  await expectAccessible(page, 'privacy settings and notice');
});

test('reception has no Privacy screen', async ({ page }) => {
  await fakeKeycloak(page, RECEPTION);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('navigation', { name: 'Menu' }).getByRole('link', { name: 'Privacy' })).toHaveCount(0);
});
