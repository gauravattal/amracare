import * as AuthSession from 'expo-auth-session';
import * as SecureStore from 'expo-secure-store';
import * as auth from './auth';
import { KEYS } from './storage';

jest.mock('expo-auth-session', () => {
  const made: any[] = [];
  class AuthRequest {
    codeVerifier = 'verifier-123';
    cfg: any;
    constructor(c: any) { this.cfg = c; made.push(this); }
    promptAsync = jest.fn(async () => (globalThis as any).__prompt);
  }
  return {
    AuthRequest, __made: made,
    ResponseType: { Code: 'code' },
    TokenTypeHint: { RefreshToken: 'refresh_token' },
    exchangeCodeAsync: jest.fn(),
    refreshAsync: jest.fn(),
    revokeAsync: jest.fn(async () => true),
  };
});

const A = AuthSession as unknown as {
  __made: any[]; exchangeCodeAsync: jest.Mock; refreshAsync: jest.Mock; revokeAsync: jest.Mock;
};
const tokens = (access: string, refresh?: string, expiresIn = 300) =>
  ({ accessToken: access, refreshToken: refresh, expiresIn, issuedAt: Math.floor(Date.now() / 1000) });
const refused = Object.assign(new Error('invalid_grant'), { params: { error: 'invalid_grant' } });
const saved = () => SecureStore.getItemAsync(KEYS.refreshToken);

beforeEach(() => {
  auth._reset();
  A.__made.length = 0;
  jest.clearAllMocks();
});

describe('signIn', () => {
  it('uses code + PKCE with the patient client, the language and offline access, and keeps only the refresh token', async () => {
    (globalThis as any).__prompt = { type: 'success', params: { code: 'c1' } };
    A.exchangeCodeAsync.mockResolvedValue(tokens('access-1', 'refresh-1'));
    expect(await auth.signIn('mr')).toBe('ok');
    const cfg = A.__made[0].cfg;
    expect(cfg).toMatchObject({
      clientId: 'amracare-patient', redirectUri: 'in.amracare.patient:/callback', usePKCE: true, responseType: 'code',
      extraParams: { ui_locales: 'mr' },
    });
    expect(cfg.scopes).toEqual(['openid', 'profile', 'offline_access']);
    expect(A.exchangeCodeAsync.mock.calls[0][0]).toMatchObject({ code: 'c1', extraParams: { code_verifier: 'verifier-123' } });
    expect(A.exchangeCodeAsync.mock.calls[0][1].tokenEndpoint).toMatch(/\/realms\/amracare\/protocol\/openid-connect\/token$/);
    expect(await saved()).toBe('refresh-1');
    expect(await auth.accessToken()).toBe('access-1');
  });

  it('reports a cancelled browser and a failed exchange, and keeps nothing', async () => {
    (globalThis as any).__prompt = { type: 'cancel' };
    expect(await auth.signIn('en')).toBe('cancelled');
    (globalThis as any).__prompt = { type: 'success', params: { code: 'c2' } };
    A.exchangeCodeAsync.mockRejectedValue(new Error('network'));
    expect(await auth.signIn('en')).toBe('failed');
    (globalThis as any).__prompt = { type: 'error', params: {} };
    expect(await auth.signIn('en')).toBe('failed');
    expect(await saved()).toBeNull();
    expect(await auth.accessToken()).toBeNull();
  });
});

describe('restore', () => {
  it('signed out when nothing is saved', async () => {
    expect(await auth.restore()).toBe('signedOut');
    expect(A.refreshAsync).not.toHaveBeenCalled();
  });
  it('renews with the saved token and keeps a rotated one', async () => {
    await SecureStore.setItemAsync(KEYS.refreshToken, 'old');
    A.refreshAsync.mockResolvedValue(tokens('access-2', 'new'));
    expect(await auth.restore()).toBe('signedIn');
    expect(A.refreshAsync.mock.calls[0][0]).toMatchObject({ clientId: 'amracare-patient', refreshToken: 'old' });
    expect(await saved()).toBe('new');
    expect(await auth.accessToken()).toBe('access-2');
  });
  it('a refused token is deleted (signed out); no network keeps it (offline)', async () => {
    await SecureStore.setItemAsync(KEYS.refreshToken, 'r');
    A.refreshAsync.mockRejectedValueOnce(new TypeError('Network request failed'));
    expect(await auth.restore()).toBe('offline');
    expect(await saved()).toBe('r');
    A.refreshAsync.mockRejectedValueOnce(refused);
    expect(await auth.restore()).toBe('signedOut');
    expect(await saved()).toBeNull();
  });
});

describe('accessToken', () => {
  it('renews once, shortly before expiry, even when asked twice at the same time', async () => {
    (globalThis as any).__prompt = { type: 'success', params: { code: 'c' } };
    A.exchangeCodeAsync.mockResolvedValue(tokens('short', 'r1', 20)); // expires within the 30 s margin
    await auth.signIn('en');
    A.refreshAsync.mockResolvedValue(tokens('fresh', undefined, 300)); // Keycloak may not send a new refresh token
    const [a, b] = await Promise.all([auth.accessToken(), auth.accessToken()]);
    expect([a, b]).toEqual(['fresh', 'fresh']);
    expect(A.refreshAsync).toHaveBeenCalledTimes(1);
    expect(await saved()).toBe('r1');
  });
  it('a refused renewal signs out', async () => {
    (globalThis as any).__prompt = { type: 'success', params: { code: 'c' } };
    A.exchangeCodeAsync.mockResolvedValue(tokens('short', 'r1', 1));
    await auth.signIn('en');
    A.refreshAsync.mockRejectedValue(refused);
    await expect(auth.accessToken()).rejects.toBe(refused);
    expect(await saved()).toBeNull();
    expect(await auth.accessToken()).toBeNull();
  });
});

describe('signOut', () => {
  it('forgets the token and revokes it at Keycloak', async () => {
    (globalThis as any).__prompt = { type: 'success', params: { code: 'c' } };
    A.exchangeCodeAsync.mockResolvedValue(tokens('a', 'r-out'));
    await auth.signIn('en');
    await auth.signOut();
    expect(await saved()).toBeNull();
    expect(await auth.accessToken()).toBeNull();
    expect(A.revokeAsync.mock.calls[0][0]).toMatchObject({ token: 'r-out', tokenTypeHint: 'refresh_token', clientId: 'amracare-patient' });
    expect(A.revokeAsync.mock.calls[0][1].revocationEndpoint).toMatch(/\/revoke$/);
  });
  it('still signs out on the phone when Keycloak cannot be reached', async () => {
    await SecureStore.setItemAsync(KEYS.refreshToken, 'r');
    A.revokeAsync.mockRejectedValueOnce(new TypeError('Network request failed'));
    await auth.signOut();
    expect(await saved()).toBeNull();
  });
});
