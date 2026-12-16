// DEV-014: staff login with Keycloak (OpenID Connect, authorization code + PKCE) through oidc-client-ts.
// - Tokens live in sessionStorage (gone when the tab closes; nothing in localStorage).
// - The access token is renewed in the background with the refresh token before it expires.
// - Settings come from VITE_OIDC_AUTHORITY and VITE_OIDC_CLIENT_ID (.env.development, .env.production, .env.e2e).
import { User, UserManager, WebStorageStateStore } from 'oidc-client-ts';
import type { Lang } from './i18n';

let manager: UserManager | null = null;

export function auth(): UserManager {
  if (!manager) {
    const origin = window.location.origin;
    manager = new UserManager({
      authority: import.meta.env.VITE_OIDC_AUTHORITY,
      client_id: import.meta.env.VITE_OIDC_CLIENT_ID,
      redirect_uri: `${origin}/callback`,
      post_logout_redirect_uri: `${origin}/`,
      response_type: 'code',
      scope: 'openid profile',
      userStore: new WebStorageStateStore({ store: window.sessionStorage }),
      stateStore: new WebStorageStateStore({ store: window.sessionStorage }),
      automaticSilentRenew: true,
      loadUserInfo: false,
    });
  }
  return manager;
}

/** Sends the browser to Keycloak. After login it comes back to /callback, then to returnTo. */
export function signIn(lang: Lang, returnTo: string): Promise<void> {
  return auth().signinRedirect({ ui_locales: lang, state: { returnTo } });
}

// React StrictMode runs effects twice in development; the code in the URL can be used only once.
let callback: Promise<User> | null = null;
export function finishSignIn(): Promise<User> {
  callback ??= auth().signinCallback().then((u) => {
    if (!u) throw new Error('no user after sign-in');
    return u;
  });
  return callback;
}

export function returnPath(user: User): string {
  const s = user.state as { returnTo?: unknown } | undefined;
  const p = typeof s?.returnTo === 'string' ? s.returnTo : '/';
  // Only paths inside this app: never send the user to another site after login.
  return p.startsWith('/') && !p.startsWith('//') && p !== '/callback' ? p : '/';
}

export async function currentUser(): Promise<User | null> {
  const u = await auth().getUser();
  return u && !u.expired ? u : null;
}

/** Ends the Keycloak session too (so a shared PC is safe), then comes back to the sign-in page. */
export async function signOut(): Promise<void> {
  const m = auth();
  const u = await m.getUser();
  await m.removeUser();
  await m.signoutRedirect({ id_token_hint: u?.id_token });
}

export function displayName(user: User): string {
  const p = user.profile;
  return p.name ?? p.preferred_username ?? p.sub;
}
