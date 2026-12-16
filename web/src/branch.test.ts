import { beforeEach, describe, expect, it } from 'vitest';
import { pickBranch, saveBranch } from './branch';

const A = { id: 'a', name: 'Main' }, B = { id: 'b', name: 'Rajapeth' };

describe('branch', () => {
  beforeEach(() => localStorage.clear());
  it('no branches → none', () => expect(pickBranch('u1', [])).toBeNull());
  it('first branch by default', () => expect(pickBranch('u1', [A, B])).toBe(A));
  it('remembers the choice per user', () => {
    saveBranch('u1', 'b');
    expect(pickBranch('u1', [A, B])).toBe(B);
    expect(pickBranch('u2', [A, B])).toBe(A);
  });
  it('ignores a saved branch the user no longer has', () => {
    saveBranch('u1', 'gone');
    expect(pickBranch('u1', [A, B])).toBe(A);
  });
});
