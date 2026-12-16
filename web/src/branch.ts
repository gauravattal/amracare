// DEV-014: the branch (facility) the user is working at. Kept per user in localStorage, so a shared reception PC
// remembers each person's own branch. A saved branch the user no longer has is ignored.
import type { Branch } from './api/generated/amracare';

const key = (userId: string) => `amracare.branch.${userId}`;

export function pickBranch(userId: string, branches: readonly Branch[]): Branch | null {
  if (branches.length === 0) return null;
  let saved: string | null = null;
  try { saved = localStorage.getItem(key(userId)); } catch { /* storage blocked */ }
  return branches.find((b) => b.id === saved) ?? branches[0];
}

export function saveBranch(userId: string, branchId: string): void {
  try { localStorage.setItem(key(userId), branchId); } catch { /* not kept; fine */ }
}
