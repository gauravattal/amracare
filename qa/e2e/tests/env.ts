// Shared settings and helpers for the end-to-end tests.
import { mkdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash, randomBytes } from 'node:crypto';
import { expect, type APIRequestContext, type Page } from '@playwright/test';

export const DOMAIN = process.env.DOMAIN ?? 'amracare.in';
export const WEB = `https://app.${DOMAIN}`;
export const API = `https://api.${DOMAIN}`;
export const LOGIN = `https://login.${DOMAIN}/realms/amracare`;
/** Backend inside the CI environment, for the test-only message endpoint (infra/ci-env/compose.yaml). */
export const BACKEND = process.env.BACKEND_TEST_URL ?? 'http://127.0.0.1:18080';
export const SECRET = process.env.INTERNAL_SECRET ?? 'ci-internal-secret-0123456789';
export const STAFF_PASSWORD = process.env.STAFF_PASSWORD ?? 'Ci-Staff-Pass-2026';

export interface SeedExport {
  tenantId: string;
  branches: { id: string; name: string }[];
  staffLogins: string[];
  staffPhones: string[];
  patientLoginPhones: string[];
  people: { fullName: string; phone: string | null; minor: boolean; unknown: boolean; script: string; birthDate: string | number[] }[];
}
export const seed = (): SeedExport =>
  JSON.parse(readFileSync(process.env.SEED_EXPORT ?? '../../infra/ci-env/.work/seed.json', 'utf8'));

export const staffPhone = (role: string): string => {
  const s = seed();
  return s.staffPhones[s.staffLogins.indexOf(`demo.${role}`)];
};

/** How many login-code messages a number has had so far. */
async function codes(request: APIRequestContext, phone: string): Promise<string[]> {
  const r = await request.get(`${BACKEND}/api/test/messages?to=${encodeURIComponent(phone)}`, { headers: { 'X-Internal-Secret': SECRET } });
  expect(r.status(), 'test message endpoint').toBe(200);
  const list = (await r.json()) as { channel: string; template: string | null; params: string[]; text: string | null }[];
  return list.filter((m) => m.template === null || m.template === 'amracare_otp_login')   // only login codes (DEV-026 sends others)
    .map((m) => (m.channel === 'whatsapp' ? m.params[0] : (m.text?.match(/\d{6}/)?.[0] ?? ''))).filter(Boolean);
}

/** The parameters of the newest message of a WhatsApp template sent to a number, waiting up to 20 s for it (DEV-020). */
export async function waitForTemplate(request: APIRequestContext, phone: string, template: string, newerThan = 0): Promise<string[]> {
  let found: { template: string | null; params: string[] }[] = [];
  await expect.poll(async () => {
    const r = await request.get(`${BACKEND}/api/test/messages?to=${encodeURIComponent(phone)}`, { headers: { 'X-Internal-Secret': SECRET } });
    found = ((await r.json()) as { template: string | null; params: string[] }[]).filter((m) => m.template === template);
    return found.length;
  }, { timeout: 20_000, message: `a ${template} message to ${phone}` }).toBeGreaterThan(newerThan);
  return found[0].params;   // newest first
}

/** The WhatsApp template names (or SMS texts) sent to a number so far, newest first (DEV-026). */
export async function messagesTo(request: APIRequestContext, phone: string): Promise<string[]> {
  const r = await request.get(`${BACKEND}/api/test/messages?to=${encodeURIComponent(phone)}`, { headers: { 'X-Internal-Secret': SECRET } });
  expect(r.status(), 'test message endpoint').toBe(200);
  const list = (await r.json()) as { channel: string; template: string | null; text: string | null }[];
  return list.map((m) => m.template ?? m.text ?? '');
}

export async function codeCount(request: APIRequestContext, phone: string): Promise<number> {
  return (await codes(request, phone)).length;
}

/** Waits for a new login code to reach the (fake) WhatsApp of this number and returns it. */
export async function nextCode(request: APIRequestContext, phone: string, before: number): Promise<string> {
  let found: string[] = [];
  await expect.poll(async () => (found = await codes(request, phone)).length, { timeout: 20_000 }).toBeGreaterThan(before);
  return found[0];   // newest first
}

export function pkce() {
  const verifier = randomBytes(48).toString('base64url');
  return { verifier, challenge: createHash('sha256').update(verifier).digest('base64url') };
}

/** The action URL of a form in a Keycloak page. */
export function formAction(html: string, formId: string): string {
  const m = html.match(new RegExp(`<form[^>]*id="${formId}"[^>]*action="([^"]+)"`)) ?? html.match(new RegExp(`<form[^>]*action="([^"]+)"[^>]*id="${formId}"`));
  if (!m) throw new Error(`form ${formId} not found in page`);
  return m[1].replace(/&amp;/g, '&');
}

/**
 * One sign-in per phone at a time across Playwright workers: two parallel logins of the same user would each read
 * the newest code and one would get the other's. A directory is the lock (mkdir is atomic); a lock older than a minute
 * is left over from a crashed run and is taken over.
 */
async function withPhoneLock<T>(phone: string, fn: () => Promise<T>): Promise<T> {
  const dir = join(tmpdir(), `amracare-e2e-${phone.replace(/\D/g, '')}.lock`);
  for (;;) {
    try { mkdirSync(dir); break; } catch {
      try { if (Date.now() - statSync(dir).mtimeMs > 60_000) rmSync(dir, { recursive: true, force: true }); } catch { /* gone already */ }
      await new Promise((r) => setTimeout(r, 250));
    }
  }
  try { return await fn(); } finally { rmSync(dir, { recursive: true, force: true }); }
}

/** Staff sign-in through the real Keycloak: password, then the code sent on (fake) WhatsApp. Ends on Home. */
export async function signIn(page: Page, role: string) {
  const phone = staffPhone(role);
  await withPhoneLock(phone, () => signInLocked(page, role, phone));
}

async function signInLocked(page: Page, role: string, phone: string) {
  await signInWith(page, `demo.${role}`, STAFF_PASSWORD, phone);
}

/** DEV-020: sign in as any staff login (one made by signup or an invitation) with its password and mobile. */
export async function signInAs(page: Page, username: string, password: string, phone: string) {
  await withPhoneLock(phone, () => signInWith(page, username, password, phone));
}

async function signInWith(page: Page, username: string, password: string, phone: string) {
  const before = await codeCount(page.request, phone);
  await page.goto('/');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.locator('#kc-form-login')).toBeVisible();
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(password);
  await page.locator('#kc-login').click();
  await expect(page.locator('#kc-otp-form')).toBeVisible();
  await page.locator('#otp').fill(await nextCode(page.request, phone, before));
  await page.locator('#kc-otp-form #kc-login').click();
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
}

/** The signed-in staff user's access token, read from the web app's session storage (DEV-027). */
export async function staffToken(page: Page): Promise<string> {
  return page.evaluate(() => {
    const key = Object.keys(sessionStorage).find((k) => k.startsWith('oidc.user:'))!;
    return JSON.parse(sessionStorage.getItem(key)!).access_token as string;
  });
}
