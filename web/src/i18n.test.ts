import { beforeEach, describe, expect, it } from 'vitest';
import { keys, LANGS, saveLang, savedLang, t } from './i18n';

describe('i18n', () => {
  it('has a word in every language for every key', () => {
    for (const lang of LANGS) for (const k of keys) expect(t(k, lang).trim(), `${lang}.${k}`).not.toBe('');
  });
  it('Marathi and Hindi labels are in Devanagari (except the brand)', () => {
    for (const lang of ['mr', 'hi'] as const)
      for (const k of keys.filter((k) => k !== 'appName')) expect(/[ऀ-ॿ]/.test(t(k, lang)), `${lang}.${k}`).toBe(true);
  });
  describe('saved language', () => {
    beforeEach(() => localStorage.clear());
    it('defaults to English', () => expect(savedLang()).toBe('en'));
    it('keeps the choice', () => { saveLang('hi'); expect(savedLang()).toBe('hi'); });
    it('ignores a value it does not know', () => { localStorage.setItem('amracare.lang', 'fr'); expect(savedLang()).toBe('en'); });
  });
});
