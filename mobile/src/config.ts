// Where the app finds the login server and the API. EXPO_PUBLIC_ values are built into the app (never secrets);
// set them in .env.local or the build environment. Defaults: staging (DEV-017).
export const config = {
  oidcAuthority: process.env.EXPO_PUBLIC_OIDC_AUTHORITY ?? 'https://login.staging.amracare.in/realms/amracare',
  oidcClientId: 'amracare-patient',
  apiUrl: (process.env.EXPO_PUBLIC_API_URL ?? 'https://api.staging.amracare.in').replace(/\/$/, ''),
  /** Must match the amracare-patient client's redirect URI in infra/keycloak/amracare-realm.json. */
  redirectUri: 'in.amracare.patient:/callback',
} as const;
