// DEV-043 (handbook 9aa): the offline counter's store in IndexedDB ("amracare-offline"), every value encrypted with
// AES-GCM under a key made in this browser that cannot be read out (non-extractable CryptoKey). Removing the device
// (DEV-046) deletes the whole database, key included (EC-58).

export const DB_NAME = 'amracare-offline';
const VERSION = 1;

interface Sealed { iv: Uint8Array<ArrayBuffer>; data: ArrayBuffer }

function req<T>(r: IDBRequest<T>): Promise<T> {
  return new Promise((ok, fail) => { r.onsuccess = () => ok(r.result); r.onerror = () => fail(r.error); });
}

export class OfflineStore {
  private constructor(private db: IDBDatabase, private key: CryptoKey) {}

  static async open(idb: IDBFactory = indexedDB, subtle: SubtleCrypto = crypto.subtle): Promise<OfflineStore> {
    const open = idb.open(DB_NAME, VERSION);
    open.onupgradeneeded = () => {
      const db = open.result;
      for (const s of ['kv', 'commands', 'keys']) if (!db.objectStoreNames.contains(s)) db.createObjectStore(s);
    };
    const db = await req(open);
    let key = await req(db.transaction('keys').objectStore('keys').get('aes')) as CryptoKey | undefined;
    if (!key) {
      key = await subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
      await req(db.transaction('keys', 'readwrite').objectStore('keys').put(key, 'aes'));
    }
    return new OfflineStore(db, key);
  }

  private async seal(value: unknown): Promise<Sealed> {
    const iv = crypto.getRandomValues(new Uint8Array(new ArrayBuffer(12)));
    const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, this.key, new TextEncoder().encode(JSON.stringify(value)));
    return { iv, data };
  }

  private async open<T>(s: Sealed | undefined): Promise<T | undefined> {
    if (!s) return undefined;
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: s.iv }, this.key, s.data);
    return JSON.parse(new TextDecoder().decode(plain)) as T;
  }

  async get<T>(store: 'kv' | 'commands', key: IDBValidKey): Promise<T | undefined> {
    return this.open<T>(await req(this.db.transaction(store).objectStore(store).get(key)) as Sealed | undefined);
  }

  async put(store: 'kv' | 'commands', key: IDBValidKey, value: unknown): Promise<void> {
    const sealed = await this.seal(value);
    await req(this.db.transaction(store, 'readwrite').objectStore(store).put(sealed, key));
  }

  async delete(store: 'kv' | 'commands', key: IDBValidKey): Promise<void> {
    await req(this.db.transaction(store, 'readwrite').objectStore(store).delete(key));
  }

  /** Every value of a store, in key order. */
  async all<T>(store: 'kv' | 'commands'): Promise<T[]> {
    const raw = await req(this.db.transaction(store).objectStore(store).getAll()) as Sealed[];
    const out: T[] = [];
    for (const s of raw) out.push((await this.open<T>(s))!);
    return out;
  }

  /** The raw (encrypted) value, for tests that check nothing readable is kept. */
  async raw(store: 'kv' | 'commands', key: IDBValidKey): Promise<unknown> { return req(this.db.transaction(store).objectStore(store).get(key)); }

  close(): void { this.db.close(); }
}
