// The patient app's login, exactly as mobile/src/auth.ts does it (PKCE, the app's redirect, offline access),
// driven over HTTP because a browser cannot open the app's in.amracare.patient: address.
import { expect, test } from '@playwright/test';
import { API, codeCount, formAction, LOGIN, nextCode, pkce, seed, WEB } from './env';

const REDIRECT = 'in.amracare.patient:/callback';

test('patient: mobile number + WhatsApp code → tokens → /api/patient/me; refresh; sign out revokes', async ({ playwright }) => {
  const http = await playwright.request.newContext({ ignoreHTTPSErrors: true, maxRedirects: 0 });
  const phone = seed().patientLoginPhones[0];
  expect(phone, 'seed made patient logins').toBeTruthy();
  const { verifier, challenge } = pkce();
  const auth = new URL(`${LOGIN}/protocol/openid-connect/auth`);
  Object.entries({ client_id: 'amracare-patient', response_type: 'code', scope: 'openid profile offline_access',
    redirect_uri: REDIRECT, code_challenge: challenge, code_challenge_method: 'S256', state: 's1', ui_locales: 'mr' })
    .forEach(([k, v]) => auth.searchParams.set(k, v));

  let page = await (await http.get(auth.toString())).text();
  const before = await codeCount(http, phone);
  page = await (await http.post(formAction(page, 'kc-phone-form'), { form: { phone: phone.slice(3, 8) + ' ' + phone.slice(8) } })).text();
  expect(page).toContain('kc-otp-form');
  const done = await http.post(formAction(page, 'kc-otp-form'), { form: { otp: await nextCode(http, phone, before) } });
  expect(done.status()).toBe(302);
  const back = new URL(done.headers()['location']);
  expect(`${back.protocol}${back.pathname}`).toBe(REDIRECT);
  expect(back.searchParams.get('state')).toBe('s1');

  const tokens = await (await http.post(`${LOGIN}/protocol/openid-connect/token`, { form: {
    grant_type: 'authorization_code', client_id: 'amracare-patient', code: back.searchParams.get('code')!,
    redirect_uri: REDIRECT, code_verifier: verifier } })).json();
  expect(tokens.scope).toContain('offline_access');

  const me = await http.get(`${API}/api/patient/me`, { headers: { Authorization: `Bearer ${tokens.access_token}` } });
  expect(me.status()).toBe(200);
  const body = await me.json();
  expect(body.phone).toBe(phone);
  // EC-01 (DEV-022): every seeded record on this number is a profile, with its hospital and patient number.
  // EC-07 (DEV-023): children appear through the guardian link the seed gives them to the adult owning the number.
  const today = new Date();
  const child = (birth: string | number[]) => {   // the export writes "2019-03-02" (or [2019, 3, 2])
    const [y, m, d] = Array.isArray(birth) ? birth : birth.split('-').map(Number);
    return new Date(y + 18, m - 1, d) > today;
  };
  const onPhone = seed().people.filter((p) => p.phone === phone && !p.unknown);
  const expected = Object.fromEntries(onPhone.map((p) => [p.fullName, child(p.birthDate) ? 'GUARDIAN' : 'SELF']));
  expect(Object.values(expected)).toContain('SELF');
  expect(Object.fromEntries(body.profiles.map((p: { name: string; access: string }) => [p.name, p.access]))).toEqual(expected);
  for (const p of body.profiles) expect(p).toMatchObject({ self: false, hospital: 'Shree Sai Hospital (demo)', number: expect.stringMatching(/^SSH1\//) });
  // DEV-026A: the phone registers for notifications, reads its Messages, and signs the phone out again.
  const bearer = { Authorization: `Bearer ${tokens.access_token}` };
  const pushToken = `ExponentPushToken[e2e-${phone.slice(3)}]`;
  expect((await http.post(`${API}/api/patient/devices`, { headers: bearer, data: { pushToken, platform: 'android' } })).status()).toBe(204);
  const inbox = await http.get(`${API}/api/patient/messages`, { headers: bearer });
  expect(inbox.status()).toBe(200);
  expect(await inbox.json()).toMatchObject({ messages: expect.any(Array), unread: expect.any(Number) });
  expect((await http.post(`${API}/api/patient/messages/read-all`, { headers: bearer })).status()).toBe(200);
  expect((await (await http.get(`${API}/api/patient/messages`, { headers: bearer })).json()).unread).toBe(0);
  expect((await http.post(`${API}/api/patient/devices/unregister`, { headers: bearer, data: { pushToken } })).status()).toBe(204);
  expect((await http.get(`${WEB}/api/settings/notifications`, { headers: bearer })).status()).toBe(401);   // not for patients
  // DEV-090: each profile's visits and bills through the real gateway; a record the number may not open is refused
  for (const p of body.profiles) {
    const visits = await http.get(`${API}/api/patient/records/${p.id}/visits`, { headers: bearer });
    expect(visits.status(), await visits.text()).toBe(200);
    expect(await visits.json()).toEqual(expect.any(Array));
    const bills = await http.get(`${API}/api/patient/records/${p.id}/bills`, { headers: bearer });
    expect(bills.status(), await bills.text()).toBe(200);
    const refills = await http.get(`${API}/api/patient/records/${p.id}/refills`, { headers: bearer });   // DEV-091
    expect(refills.status(), await refills.text()).toBe(200);
  }
  expect((await http.get(`${API}/api/patient/records/${crypto.randomUUID()}/visits`, { headers: bearer })).status()).toBe(422);
  // A patient token never opens staff endpoints.
  expect((await http.get(`${WEB}/api/me`, { headers: { Authorization: `Bearer ${tokens.access_token}` } })).status()).toBe(401);

  const renewed = await http.post(`${LOGIN}/protocol/openid-connect/token`, { form: {
    grant_type: 'refresh_token', client_id: 'amracare-patient', refresh_token: tokens.refresh_token } });
  expect(renewed.status()).toBe(200);
  const { refresh_token } = await renewed.json();

  const revoke = await http.post(`${LOGIN}/protocol/openid-connect/revoke`, { form: {
    client_id: 'amracare-patient', token: refresh_token, token_type_hint: 'refresh_token' } });
  expect(revoke.status()).toBe(200);
  const after = await http.post(`${LOGIN}/protocol/openid-connect/token`, { form: {
    grant_type: 'refresh_token', client_id: 'amracare-patient', refresh_token } });
  expect(after.status()).toBe(400);
  await http.dispose();
});

test('the PKCE verifier is required', async ({ playwright }) => {
  const http = await playwright.request.newContext({ ignoreHTTPSErrors: true, maxRedirects: 0 });
  const r = await http.get(`${LOGIN}/protocol/openid-connect/auth?client_id=amracare-patient&response_type=code&scope=openid&redirect_uri=${encodeURIComponent(REDIRECT)}`);
  expect(await r.text()).not.toContain('kc-phone-form');   // Keycloak refuses a request without a code challenge
  await http.dispose();
});
