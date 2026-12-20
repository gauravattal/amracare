// DEV-046 (handbook 9z): this browser's device credential and the remote wipe. No React here (tested in device.test.ts).
// The credential is kept in localStorage under KEY and sent as X-Device by api/client. When the hospital removes the
// device, everything AmraCare keeps in this browser is deleted: local and session storage, IndexedDB databases (the
// offline store of DEV-043) and the service worker's caches.

export const KEY = 'amracare.device';
/** How often a registered device checks whether it was removed (the done-when: within 1 minute). */
export const CHECK_MS = 30_000;

export function loadCredential(store: Pick<Storage, 'getItem'> = localStorage): string | null {
  const c = store.getItem(KEY);
  return c && /^[0-9a-f-]{36}\.[A-Za-z0-9_-]{20,}$/.test(c) ? c : null;
}

export function saveCredential(c: string, store: Pick<Storage, 'setItem'> = localStorage): void { store.setItem(KEY, c); }
export function forgetCredential(store: Pick<Storage, 'removeItem'> = localStorage): void { store.removeItem(KEY); }

/** "abcd efgh", "ABCD-EFGH" → "ABCDEFGH"; null unless it is 8 letters or digits. */
export function normalCode(raw: string): string | null {
  const c = raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
  return /^[A-Z0-9]{8}$/.test(c) ? c : null;
}

export interface WipeTargets {
  local: Pick<Storage, 'clear'>; session: Pick<Storage, 'clear'>;
  idb?: { databases?: () => Promise<{ name?: string }[]>; deleteDatabase: (name: string) => unknown };
  caches?: { keys: () => Promise<string[]>; delete: (k: string) => Promise<boolean> };
}

/** Deletes everything AmraCare keeps in this browser. Returns what was deleted, for the record. */
export async function wipeLocalData(t: WipeTargets = {
  local: localStorage, session: sessionStorage, idb: typeof indexedDB === 'undefined' ? undefined : indexedDB,
  caches: typeof caches === 'undefined' ? undefined : caches,
}): Promise<{ databases: number; caches: number }> {
  let databases = 0, cacheCount = 0;
  if (t.idb?.databases) for (const d of await t.idb.databases()) if (d.name) { t.idb.deleteDatabase(d.name); databases++; }
  if (t.caches) for (const k of await t.caches.keys()) { await t.caches.delete(k); cacheCount++; }
  t.local.clear();
  t.session.clear();
  return { databases, caches: cacheCount };
}
