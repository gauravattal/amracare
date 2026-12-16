// Every generated API call goes through apiFetch (orval.config.ts → mutator). It adds:
//   - Authorization: Bearer <access token> (set by the login code with setAccessToken)
//   - X-Facility-Id: the branch chosen in the app (setFacilityId). The server does not read it yet; OPD, pharmacy and
//     billing endpoints will (DEV-02x), checked against the facility_ids in the token
//   - Idempotency-Key on saving requests, unless the caller passed one (docs/DEVELOPMENT.md 9b): to retry the same
//     save safely, pass the same key again in the request options
// and turns error answers into ApiProblem (RFC 9457 body with code, detail and requestId).

let accessToken: string | null = null;
let baseUrl = '';
let facilityId: string | null = null;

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
  const method = (options.method ?? 'GET').toUpperCase();
  if (SAVING.has(method) && !headers.has('Idempotency-Key')) headers.set('Idempotency-Key', crypto.randomUUID());
  const res = await fetch(baseUrl + url, { ...options, headers });
  const text = await res.text();
  const body = text ? JSON.parse(text) : undefined;
  if (!res.ok) throw new ApiProblem(res.status, (body ?? {}) as Problem);
  return { data: body, status: res.status, headers: res.headers } as T;
}
