// DEV-015: patient login with Keycloak (client amracare-patient): authorization code + PKCE in the phone's browser
// (expo-auth-session), where Keycloak asks for the mobile number and the one-time code (handbook 8.4).
// - Only the refresh token is kept, in the Keychain / Keystore (storage.ts). The access token lives in memory.
// - Scope offline_access: an offline refresh token, so patients stay signed in for weeks (Keycloak's offline idle
//   limit, 30 days) instead of one 12-hour staff session.
// - Sign out revokes the refresh token at Keycloak and deletes it from the phone.
import * as AuthSession from 'expo-auth-session';
import { config } from './config';
import type { Lang } from './i18n';
import { KEYS, storage } from './storage';

export const SCOPES = ['openid', 'profile', 'offline_access'];

export function discovery(authority: string = config.oidcAuthority): AuthSession.DiscoveryDocument {
  const base = `${authority}/protocol/openid-connect`;
  return {
    authorizationEndpoint: `${base}/auth`,
    tokenEndpoint: `${base}/token`,
    revocationEndpoint: `${base}/revoke`,
    endSessionEndpoint: `${base}/logout`,
    userInfoEndpoint: `${base}/userinfo`,
  };
}

interface Tokens { accessToken: string; refreshToken: string; expiresAt: number }
let current: Tokens | null = null;
let renewing: Promise<void> | null = null;

/** Renew this long before the access token expires (seconds). */
const EARLY = 30;

export type SignInResult = 'ok' | 'cancelled' | 'failed';

export async function signIn(lang: Lang): Promise<SignInResult> {
  const request = new AuthSession.AuthRequest({
    clientId: config.oidcClientId,
    redirectUri: config.redirectUri,
    scopes: SCOPES,
    responseType: AuthSession.ResponseType.Code,
    usePKCE: true,
    extraParams: { ui_locales: lang },
  });
  let result: AuthSession.AuthSessionResult;
  try {
    result = await request.promptAsync(discovery());
  } catch {
    return 'failed';
  }
  if (result.type === 'cancel' || result.type === 'dismiss') return 'cancelled';
  if (result.type !== 'success' || !result.params.code || !request.codeVerifier) return 'failed';
  try {
    const tokens = await AuthSession.exchangeCodeAsync({
      clientId: config.oidcClientId,
      code: result.params.code,
      redirectUri: config.redirectUri,
      extraParams: { code_verifier: request.codeVerifier },
    }, discovery());
    await keep(tokens, null);
    return 'ok';
  } catch {
    return 'failed';
  }
}

export type Restored = 'signedIn' | 'signedOut' | 'offline';

/** On app start: use the saved refresh token, if any, to get a fresh access token. */
export async function restore(): Promise<Restored> {
  const saved = await storage.get(KEYS.refreshToken);
  if (!saved) return 'signedOut';
  try {
    await renewWith(saved);
    return 'signedIn';
  } catch (e) {
    if (isRefused(e)) { await forget(); return 'signedOut'; }
    return 'offline';
  }
}

/** A valid access token, renewed first when it is about to expire; null when signed out. */
export async function accessToken(): Promise<string | null> {
  if (!current) return null;
  if (current.expiresAt - Date.now() < EARLY * 1000) {
    renewing ??= renewWith(current.refreshToken).finally(() => { renewing = null; });
    try { await renewing; } catch (e) { if (isRefused(e)) await forget(); throw e; }
  }
  return current?.accessToken ?? null;
}

export async function signOut(): Promise<void> {
  const token = current?.refreshToken ?? (await storage.get(KEYS.refreshToken));
  await forget();
  if (token) {
    // Best effort: the phone forgets the token even if Keycloak cannot be reached.
    await AuthSession.revokeAsync({
      token, tokenTypeHint: AuthSession.TokenTypeHint.RefreshToken, clientId: config.oidcClientId,
    }, discovery()).catch(() => false);
  }
}

/** Keycloak said the refresh token is no longer valid (expired, revoked, user disabled). */
export function isRefused(e: unknown): boolean {
  const err = e as { params?: { error?: string }; code?: string } | null;
  return err?.params?.error === 'invalid_grant' || err?.code === 'invalid_grant';
}

async function renewWith(refreshToken: string): Promise<void> {
  const tokens = await AuthSession.refreshAsync({ clientId: config.oidcClientId, refreshToken }, discovery());
  await keep(tokens, refreshToken);
}

async function keep(t: AuthSession.TokenResponse, previousRefresh: string | null): Promise<void> {
  const refreshToken = t.refreshToken ?? previousRefresh;
  if (!refreshToken) throw new Error('Keycloak gave no refresh token (is offline_access allowed?)');
  const issued = t.issuedAt ?? Math.floor(Date.now() / 1000);
  current = { accessToken: t.accessToken, refreshToken, expiresAt: (issued + (t.expiresIn ?? 300)) * 1000 };
  if (refreshToken !== previousRefresh) await storage.set(KEYS.refreshToken, refreshToken);
}

async function forget(): Promise<void> {
  current = null;
  await storage.remove(KEYS.refreshToken);
}

/** For tests only. */
export function _reset(): void { current = null; renewing = null; }
