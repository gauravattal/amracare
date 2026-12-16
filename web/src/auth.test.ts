import { describe, expect, it } from 'vitest';
import type { User } from 'oidc-client-ts';
import { displayName, returnPath } from './auth';

const user = (state: unknown, profile: Record<string, unknown> = { sub: 's1' }) => ({ state, profile }) as unknown as User;

describe('auth helpers', () => {
  it('returns to the page the user was on', () => expect(returnPath(user({ returnTo: '/pharmacy' }))).toBe('/pharmacy'));
  it('never leaves the app after login', () => {
    for (const bad of ['https://evil.example', '//evil.example', 'javascript:alert(1)', '/callback', 42, undefined])
      expect(returnPath(user({ returnTo: bad })), String(bad)).toBe('/');
    expect(returnPath(user(undefined))).toBe('/');
  });
  it('shows the name, else the username, else the id', () => {
    expect(displayName(user(null, { sub: 's', name: 'Dr Asha Deshmukh', preferred_username: 'asha' }))).toBe('Dr Asha Deshmukh');
    expect(displayName(user(null, { sub: 's', preferred_username: 'asha' }))).toBe('asha');
    expect(displayName(user(null, { sub: 's' }))).toBe('s');
  });
});
