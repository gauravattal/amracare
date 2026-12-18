import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiProblem, apiBlob, apiFetch, setAccessToken, setApiBaseUrl, setFacilityId } from './client';
import { getMe, type MeResponse } from './generated/amracare';

const me: MeResponse = {
  userId: 'rita', tenantId: '0193b7a0-0000-7000-8000-00000000000a',
  facilityIds: ['0193b7a0-0000-7000-8000-0000000000f1'], roles: ['reception'], permissions: ['PATIENT_REGISTER'],
  facilities: [{ id: '0193b7a0-0000-7000-8000-0000000000f1', name: 'Main' }],
};

function answer(status: number, body: unknown) {
  return vi.fn(async (_url: string, _init?: RequestInit) =>
    new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }));
}

afterEach(() => { vi.unstubAllGlobals(); setAccessToken(null); setApiBaseUrl(''); setFacilityId(null); });

describe('generated API client', () => {
  it('calls /api/me with the access token and returns typed data', async () => {
    const fetchMock = answer(200, me);
    vi.stubGlobal('fetch', fetchMock);
    setApiBaseUrl('https://api.example.test/');
    setAccessToken('tok-123');
    const r = await getMe();
    expect(fetchMock.mock.calls[0][0]).toBe('https://api.example.test/api/me');
    expect(new Headers(fetchMock.mock.calls[0][1]?.headers).get('Authorization')).toBe('Bearer tok-123');
    expect(r.status).toBe(200);
    if (r.status === 200) expect(r.data.roles).toEqual(['reception']);
  });

  it('turns error answers into ApiProblem with the stable code', async () => {
    vi.stubGlobal('fetch', answer(403, { type: 'https://amracare.in/problems/forbidden', title: 'Not allowed', status: 403,
      detail: 'Your role does not allow this action at this branch.', code: 'forbidden', permission: 'BILL_CANCEL', requestId: 'r1' }));
    const err = await getMe().catch((e) => e);
    expect(err).toBeInstanceOf(ApiProblem);
    expect(err.code).toBe('forbidden');
    expect(err.problem.permission).toBe('BILL_CANCEL');
    expect(err.message).toBe('Your role does not allow this action at this branch.');
  });

  it('adds an Idempotency-Key to saving requests and keeps one the caller chose', async () => {
    const fetchMock = answer(200, {});
    vi.stubGlobal('fetch', fetchMock);
    await apiFetch('/api/x', { method: 'POST', body: '{}' });
    await apiFetch('/api/x', { method: 'POST', body: '{}', headers: { 'Idempotency-Key': 'retry-key-1' } });
    await apiFetch('/api/x');
    const key = (i: number) => new Headers(fetchMock.mock.calls[i][1]?.headers).get('Idempotency-Key');
    expect(key(0)).toMatch(/^[0-9a-f-]{36}$/);
    expect(key(1)).toBe('retry-key-1');
    expect(key(2)).toBeNull();
  });

  it('sends the chosen branch, unless the caller set one', async () => {
    const fetchMock = answer(200, {});
    vi.stubGlobal('fetch', fetchMock);
    await apiFetch('/api/x');
    setFacilityId('f1');
    await apiFetch('/api/x');
    await apiFetch('/api/x', { headers: { 'X-Facility-Id': 'f2' } });
    const branch = (i: number) => new Headers(fetchMock.mock.calls[i][1]?.headers).get('X-Facility-Id');
    expect([branch(0), branch(1), branch(2)]).toEqual([null, 'f1', 'f2']);
  });

  it('fetches a PDF with the token and branch, and turns an error answer into a problem', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(''));
    vi.stubGlobal('fetch', fetchMock);
    setAccessToken('tok'); setFacilityId('branch-1');
    fetchMock.mockResolvedValueOnce(new Response('%PDF', { status: 200, headers: { 'Content-Type': 'application/pdf' } }));
    const blob = await apiBlob('/api/encounters/e/prescription/pdf');
    expect(await blob.text()).toBe('%PDF');
    const h = new Headers(fetchMock.mock.calls.at(-1)![1]?.headers);
    expect(h.get('Authorization')).toBe('Bearer tok');
    expect(h.get('X-Facility-Id')).toBe('branch-1');
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ code: 'prescription-not-signed' }), { status: 422 }));
    await expect(apiBlob('/x')).rejects.toBeInstanceOf(ApiProblem);
  });
});

