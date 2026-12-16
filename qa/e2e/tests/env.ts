// Shared settings and helpers for the end-to-end tests.
import { readFileSync } from 'node:fs';
import { createHash, randomBytes } from 'node:crypto';
import { expect, type APIRequestContext } from '@playwright/test';

export const DOMAIN = process.env.DOMAIN ?? 'amracare.in';
export const WEB = `https://app.${DOMAIN}`;
export const API = `https://api.${DOMAIN}`;
export const LOGIN = `https://login.${DOMAIN}/realms/amracare`;
/** Backend inside the CI environment, for the test-only message endpoint (infra/ci-env/compose.yaml). */
const BACKEND = process.env.BACKEND_TEST_URL ?? 'http://127.0.0.1:18080';
const SECRET = process.env.INTERNAL_SECRET ?? 'ci-internal-secret-0123456789';
export const STAFF_PASSWORD = process.env.STAFF_PASSWORD ?? 'Ci-Staff-Pass-2026';

export interface SeedExport {
  tenantId: string;
  branches: { id: string; name: string }[];
  staffLogins: string[];
  staffPhones: string[];
  patientLoginPhones: string[];
  people: { fullName: string; phone: string | null; minor: boolean; unknown: boolean; script: string }[];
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
  return list.map((m) => (m.channel === 'whatsapp' ? m.params[0] : (m.text?.match(/\d{6}/)?.[0] ?? ''))).filter(Boolean);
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
