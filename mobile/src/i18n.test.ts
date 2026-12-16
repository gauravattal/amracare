import { getLocales } from 'expo-localization';
import { deviceLang, isLang, keys, LANGS, t } from './i18n';

describe('i18n', () => {
  it('has a word in every language for every key', () => {
    for (const lang of LANGS) for (const k of keys) expect(t(k, lang).trim()).not.toBe('');
  });
  it('Marathi and Hindi words are in Devanagari (except the brand)', () => {
    for (const lang of ['mr', 'hi'] as const)
      for (const k of keys.filter((k) => k !== 'appName')) expect([k, /[ऀ-ॿ]/.test(t(k, lang))]).toEqual([k, true]);
  });
  it('starts in the phone language when it is ours, else English', () => {
    (getLocales as jest.Mock).mockReturnValueOnce([{ languageCode: 'fr' }, { languageCode: 'mr' }]);
    expect(deviceLang()).toBe('mr');
    (getLocales as jest.Mock).mockReturnValueOnce([{ languageCode: 'ta' }]);
    expect(deviceLang()).toBe('en');
  });
  it('isLang', () => {
    expect(isLang('hi')).toBe(true);
    expect(isLang('fr')).toBe(false);
    expect(isLang(null)).toBe(false);
  });
});
