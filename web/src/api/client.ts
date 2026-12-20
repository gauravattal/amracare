// Every generated API call goes through apiFetch (orval.config.ts → mutator). It adds:
//   - Authorization: Bearer <access token> (set by the login code with setAccessToken)
//   - X-Facility-Id: the branch chosen in the app (setFacilityId). The server reads it with identity.WorkingBranch
//     (since DEV-022) and checks it against the facility_ids in the token
//   - X-Device: this device's credential once it is registered (DEV-046, setDeviceCredential)
//   - Idempotency-Key on saving requests, unless the caller passed one (docs/DEVELOPMENT.md 9b): to retry the same
//     save safely, pass the same key again in the request options
// and turns error answers into ApiProblem (RFC 9457 body with code, detail and requestId).

let accessToken: string | null = null;
let baseUrl = '';
let facilityId: string | null = null;
let deviceCredential: string | null = null;
let onRefused: ((code: string) => void) | null = null;

/** DEV-046: the registered device's credential, sent on every call. */
export function setDeviceCredential(c: string | null): void { deviceCredential = c; }
/** DEV-046: told when the server refuses this device (device-revoked, device-not-registered, device-unknown). */
export function onDeviceRefused(f: ((code: string) => void) | null): void { onRefused = f; }

function deviceRefusal(status: number, p: Problem) {
  if (status === 403 && p.code && p.code.startsWith('device-') && onRefused) onRefused(p.code);
}

export function setAccessToken(token: string | null): void { accessToken = token; }
export function setFacilityId(id: string | null): void { facilityId = id; }
export function setApiBaseUrl(url: string): void { baseUrl = url.replace(/\/$/, ''); }

export interface Problem {
  type?: string; title?: string; status?: number; detail?: string; code?: string; requestId?: string;
  permission?: string; fields?: Record<string, string>;
}

export class ApiProblem extends Error {
  constructor(readonly status: number, readonly problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${status}`);
  }
  get code(): string { return this.problem.code ?? `http-${this.status}`; }
}

const SAVING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

export async function apiFetch<T>(url: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  if (facilityId && !headers.has('X-Facility-Id')) headers.set('X-Facility-Id', facilityId);
  if (deviceCredential && !headers.has('X-Device')) headers.set('X-Device', deviceCredential);
  const method = (options.method ?? 'GET').toUpperCase();
  if (SAVING.has(method) && !headers.has('Idempotency-Key')) headers.set('Idempotency-Key', crypto.randomUUID());
  const res = await fetch(baseUrl + url, { ...options, headers });
  const text = await res.text();
  const body = text ? JSON.parse(text) : undefined;
  if (!res.ok) { deviceRefusal(res.status, (body ?? {}) as Problem); throw new ApiProblem(res.status, (body ?? {}) as Problem); }
  return { data: body, status: res.status, headers: res.headers } as T;
}

/** DEV-032: a binary answer (a PDF) with the same headers as apiFetch; error answers become ApiProblem. */
export async function apiBlob(url: string): Promise<Blob> {
  const headers = new Headers();
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  if (facilityId) headers.set('X-Facility-Id', facilityId);
  if (deviceCredential) headers.set('X-Device', deviceCredential);
  const res = await fetch(baseUrl + url, { headers });
  if (!res.ok) {
    const text = await res.text();
    let body: Problem = {};
    try { body = text ? JSON.parse(text) as Problem : {}; } catch { /* not JSON */ }
    throw new ApiProblem(res.status, body);
  }
  return res.blob();
}

/**
 * DEV-027: reads a server-sent event stream with fetch, so the access token and branch go in headers (EventSource
 * cannot send them). Calls onEvent for every complete event; resolves when the server ends the stream; rejects on
 * a network error or an error answer (ApiProblem). Abort with the signal.
 */
export async function streamEvents(url: string, onEvent: (event: string, data: string) => void, signal: AbortSignal): Promise<void> {
  const headers = new Headers({ Accept: 'text/event-stream' });
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  if (facilityId) headers.set('X-Facility-Id', facilityId);
  if (deviceCredential) headers.set('X-Device', deviceCredential);
  const res = await fetch(baseUrl + url, { headers, signal, cache: 'no-store' });
  if (!res.ok || !res.body) {
    const text = await res.text().catch(() => '');
    throw new ApiProblem(res.status, (text ? JSON.parse(text) : {}) as Problem);
  }
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
  const parser = sseParser(onEvent);
  for (;;) {
    const { value, done } = await reader.read();
    if (done) return;
    parser(value);
  }
}

/** Splits a text stream into server-sent events (event and data fields; comments and ids ignored). */
export function sseParser(onEvent: (event: string, data: string) => void): (chunk: string) => void {
  let buffer = '';
  return (chunk) => {
    buffer += chunk.replace(/\r\n?/g, '\n');
    let end: number;
    while ((end = buffer.indexOf('\n\n')) >= 0) {
      const block = buffer.slice(0, end);
      buffer = buffer.slice(end + 2);
      let event = 'message';
      const data: string[] = [];
      for (const line of block.split('\n')) {
        if (line.startsWith(':')) continue;
        const i = line.indexOf(':');
        const field = i < 0 ? line : line.slice(0, i);
        const value = i < 0 ? '' : line.slice(i + 1).replace(/^ /, '');
        if (field === 'event') event = value;
        else if (field === 'data') data.push(value);
      }
      if (data.length) onEvent(event, data.join('\n'));
    }
  };
}
