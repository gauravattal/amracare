import { describe, expect, it } from 'vitest';
import { keys, t } from './i18n';
describe('i18n', () => {
  it('has a Marathi word for every key', () => {
    for (const k of keys) expect(t(k, 'mr').trim(), k).not.toBe('');
  });
  it('Marathi labels are in Devanagari (except the brand)', () => {
    for (const k of keys.filter((k) => k !== 'appName')) expect(/[ऀ-ॿ]/.test(t(k, 'mr')), k).toBe(true);
  });
});
