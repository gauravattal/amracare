// Every generated patient-API call goes through apiFetch (orval.config.ts → mutator). It adds the access token
// (fresh: auth.ts renews it shortly before it expires) and turns error answers into ApiProblem (RFC 9457 body).
import { config } from '../config';

let tokenSource: () => Promise<string | null> = async () => null;
export function setTokenSource(fn: () => Promise<string | null>): void { tokenSource = fn; }
/** DEV-090: the current access token, for downloads that cannot go through apiFetch (files.ts). */
export function accessToken(): Promise<string | null> { return tokenSource(); }

export interface Problem { type?: string; title?: string; status?: number; detail?: string; code?: string; requestId?: string }

export class ApiProblem extends Error {
  constructor(readonly status: number, readonly problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${status}`);
  }
  get code(): string { return this.problem.code ?? `http-${this.status}`; }
}

const SAVING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

export async function apiFetch<T>(url: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);
  const token = await tokenSource();
  if (token) headers.set('Authorization', `Bearer ${token}`);
  const method = (options.method ?? 'GET').toUpperCase();
  if (SAVING.has(method) && !headers.has('Idempotency-Key')) headers.set('Idempotency-Key', newKey());
  const res = await fetch(config.apiUrl + url, { ...options, headers });
  const text = await res.text();
  const body = text ? JSON.parse(text) : undefined;
  if (!res.ok) throw new ApiProblem(res.status, (body ?? {}) as Problem);
  return { data: body, status: res.status, headers: res.headers } as T;
}

function newKey(): string {
  // expo-crypto is native; crypto.randomUUID exists in Hermes on current React Native.
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now().toString(16)}-${Math.random().toString(16).slice(2)}`;
}
