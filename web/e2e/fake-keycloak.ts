// A pretend Keycloak and /api/me inside the browser (Playwright route interception), for the DEV-014 tests.
// It behaves like the real one where the app depends on it: discovery, authorize → /callback with code and state,
// code → tokens (checks the PKCE verifier against the challenge), refresh, and logout → post_logout_redirect_uri.
import { createHash } from 'node:crypto';
import type { Page, Request } from '@playwright/test';

export const KC = 'http://kc.test/realms/amracare';
const OIDC = `${KC}/protocol/openid-connect`;

export const BRANCH_MAIN = { id: '0193b7a0-0000-7000-8000-0000000000f1', name: 'Main hospital' };
export const BRANCH_RAJAPETH = { id: '0193b7a0-0000-7000-8000-0000000000f2', name: 'Rajapeth clinic' };

export const RECEPTION = {
  userId: 'rita', tenantId: '0193b7a0-0000-7000-8000-00000000000a',
  facilityIds: [BRANCH_MAIN.id, BRANCH_RAJAPETH.id], roles: ['reception'],
  permissions: ['PATIENT_REGISTER', 'PATIENT_READ', 'QUEUE_MANAGE', 'SCHEDULE_READ', 'APPOINTMENT_MANAGE', 'LAB_RESULT_UPLOAD', 'PAYMENT_COLLECT'],
  facilities: [BRANCH_MAIN, BRANCH_RAJAPETH],
};
// DEV-029
export const NURSE = {
  ...RECEPTION, userId: 'nisha', roles: ['nurse'],
  permissions: ['PATIENT_READ', 'PATIENT_READ_CLINICAL', 'SCHEDULE_READ', 'VITALS_WRITE', 'LAB_RESULT_UPLOAD', 'BED_MANAGE', 'STOCK_READ'],
};
export const DOCTOR = {
  ...RECEPTION, userId: 'deepak', roles: ['doctor'],
  permissions: ['PATIENT_READ', 'PATIENT_READ_CLINICAL', 'VITALS_WRITE', 'QUEUE_MANAGE', 'SCHEDULE_READ', 'APPOINTMENT_MANAGE', 'CONSULT_WRITE', 'PRESCRIPTION_WRITE', 'LAB_ORDER', 'DISCHARGE_SIGN', 'STOCK_READ'],
};
export const PHARMACIST = {
  ...RECEPTION, userId: 'pankaj', roles: ['pharmacist'], permissions: ['PATIENT_READ', 'DRUG_MANAGE', 'STOCK_READ', 'STOCK_ADJUST', 'DISPENSE'],
  facilityIds: [BRANCH_MAIN.id], facilities: [BRANCH_MAIN],
};

const b64url = (v: string | Buffer) => Buffer.from(v).toString('base64url');
const jwt = (claims: Record<string, unknown>) =>
  `${b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: 'test' }))}.${b64url(JSON.stringify(claims))}.c2ln`;
const cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': '*' };

export interface FakeLogin {
  authorizeUrls: URL[];
  logoutUrls: URL[];
  meRequests: Request[];
  /** What GET /api/me answers next (a body, or a status for errors). */
  me: unknown;
  meStatus: number;
}

export async function fakeKeycloak(page: Page, me: unknown = RECEPTION, name = 'Rita Wankhede'): Promise<FakeLogin> {
  const state: FakeLogin = { authorizeUrls: [], logoutUrls: [], meRequests: [], me, meStatus: 200 };
  const challenges = new Map<string, { challenge: string; nonce?: string }>();

  await page.route(`${KC}/**`, async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (req.method() === 'OPTIONS') return route.fulfill({ status: 204, headers: cors });
    if (url.pathname.endsWith('/.well-known/openid-configuration')) {
      return route.fulfill({ headers: cors, json: {
        issuer: KC,
        authorization_endpoint: `${OIDC}/auth`,
        token_endpoint: `${OIDC}/token`,
        end_session_endpoint: `${OIDC}/logout`,
        userinfo_endpoint: `${OIDC}/userinfo`,
        jwks_uri: `${OIDC}/certs`,
        response_types_supported: ['code'],
        code_challenge_methods_supported: ['S256'],
      } });
    }
    if (url.pathname.endsWith('/auth')) {
      state.authorizeUrls.push(url);
      const code = `code-${state.authorizeUrls.length}`;
      challenges.set(code, { challenge: url.searchParams.get('code_challenge') ?? '', nonce: url.searchParams.get('nonce') ?? undefined });
      const back = new URL(url.searchParams.get('redirect_uri')!);
      back.searchParams.set('code', code);
      back.searchParams.set('state', url.searchParams.get('state')!);
      back.searchParams.set('session_state', 'sess-1');
      return route.fulfill({ status: 302, headers: { Location: back.toString() } });
    }
    if (url.pathname.endsWith('/token')) {
      const form = new URLSearchParams(req.postData() ?? '');
      const now = Math.floor(Date.now() / 1000);
      if (form.get('grant_type') === 'authorization_code') {
        const c = challenges.get(form.get('code') ?? '');
        const verifier = form.get('code_verifier') ?? '';
        if (!c || b64url(createHash('sha256').update(verifier).digest()) !== c.challenge)
          return route.fulfill({ status: 400, headers: cors, json: { error: 'invalid_grant' } });
      }
      const id = { iss: KC, aud: 'amracare-web', sub: 'user-1', iat: now, exp: now + 300, name, preferred_username: 'rita',
        ...(challenges.size ? { nonce: [...challenges.values()].at(-1)?.nonce } : {}) };
      return route.fulfill({ headers: cors, json: {
        access_token: jwt({ ...id, typ: 'Bearer' }), id_token: jwt(id), refresh_token: 'refresh-1',
        token_type: 'Bearer', expires_in: 300, refresh_expires_in: 1800, scope: 'openid profile',
      } });
    }
    if (url.pathname.endsWith('/logout')) {
      state.logoutUrls.push(url);
      return route.fulfill({ status: 302, headers: { Location: url.searchParams.get('post_logout_redirect_uri') ?? '/' } });
    }
    return route.fulfill({ status: 404, headers: cors, body: 'not faked' });
  });

  // DEV-046: by default this browser is not a registered device and the hospital does not require one (devices.spec overrides)
  await page.route('**/api/devices/me', (route) => route.fulfill({ json: { state: 'NONE', required: false, wipe: false } }));
  await page.route('**/api/booking-links', (route) => route.request().method() === 'GET' ? route.fulfill({ json: [] }) : route.fallback());   // DEV-047: tests that use it route it themselves
  await page.route('**/api/support/grants', (route) => route.request().method() === 'GET' ? route.fulfill({ json: [] }) : route.fallback());   // DEV-048
  await page.route('**/api/exports', (route) => route.request().method() === 'GET' ? route.fulfill({ json: [] }) : route.fallback());   // DEV-049
  await page.route('**/api/selfreg-links', (route) => route.request().method() === 'GET' ? route.fulfill({ json: [] }) : route.fallback());   // DEV-024
  await page.route('**/api/exports/settings', (route) => route.request().method() === 'GET' ? route.fulfill({ json: { configured: false } }) : route.fallback());
  await page.route('**/api/me', async (route) => {
    state.meRequests.push(route.request());
    if (state.meStatus !== 200) {
      return route.fulfill({ status: state.meStatus, contentType: 'application/problem+json',
        json: { status: state.meStatus, code: 'sign-in-again', title: 'Sign in again', requestId: 'r-test' } });
    }
    return route.fulfill({ json: state.me });
  });
  return state;
}
