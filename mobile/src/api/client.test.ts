import { ApiProblem, apiFetch, setTokenSource } from './client';
import { getPatientMe } from './generated/patient';

const answer = (status: number, body: unknown) =>
  jest.fn(async (_url: string, _init?: RequestInit) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }));

afterEach(() => setTokenSource(async () => null));

describe('patient API client', () => {
  it('calls the configured API with a fresh token', async () => {
    const f = answer(200, { userId: 'u', phone: '+919800000002', profiles: [] });
    global.fetch = f as unknown as typeof fetch;
    setTokenSource(async () => 'tok-1');
    const r = await getPatientMe();
    expect(f.mock.calls[0][0]).toBe('https://api.staging.amracare.in/api/patient/me');
    expect(new Headers(f.mock.calls[0][1]?.headers).get('Authorization')).toBe('Bearer tok-1');
    expect(r.status).toBe(200);
  });
  it('turns errors into ApiProblem', async () => {
    global.fetch = answer(401, { code: 'sign-in-again', status: 401 }) as unknown as typeof fetch;
    const e = await getPatientMe().catch((x) => x);
    expect(e).toBeInstanceOf(ApiProblem);
    expect(e.code).toBe('sign-in-again');
  });
  it('adds an Idempotency-Key to saving requests', async () => {
    const f = answer(200, {});
    global.fetch = f as unknown as typeof fetch;
    await apiFetch('/api/patient/x', { method: 'POST', body: '{}' });
    expect(new Headers(f.mock.calls[0][1]?.headers).get('Idempotency-Key')).toBeTruthy();
  });
});
