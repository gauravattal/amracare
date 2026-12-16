// DEV-014: every staff screen reads its words from here. English, Marathi and Hindi are all complete
// (i18n.test.ts fails if a word is missing). Add a key in all three languages at once.
export type Lang = 'en' | 'mr' | 'hi';
export const LANGS: readonly Lang[] = ['en', 'mr', 'hi'];
/** Each language named in itself, so staff can find theirs whatever is showing. */
export const LANG_NAMES: Record<Lang, string> = { en: 'English', mr: 'मराठी', hi: 'हिंदी' };

const words = {
  appName: { en: 'AmraCare', mr: 'AmraCare', hi: 'AmraCare' },
  signInTitle: { en: 'Staff sign in', mr: 'कर्मचारी साइन इन', hi: 'स्टाफ साइन इन' },
  signInLead: {
    en: 'Use your hospital account. A one-time code comes to your mobile.',
    mr: 'तुमचे हॉस्पिटल खाते वापरा. तुमच्या मोबाइलवर एक-वेळ कोड येईल.',
    hi: 'अपने अस्पताल खाते का उपयोग करें। आपके मोबाइल पर एक बार का कोड आएगा।',
  },
  signIn: { en: 'Sign in', mr: 'साइन इन करा', hi: 'साइन इन करें' },
  signingIn: { en: 'Signing you in…', mr: 'साइन इन होत आहे…', hi: 'साइन इन हो रहा है…' },
  signInFailed: {
    en: 'Sign-in did not work. Please try again.',
    mr: 'साइन इन झाले नाही. कृपया पुन्हा प्रयत्न करा.',
    hi: 'साइन इन नहीं हो सका। कृपया फिर से कोशिश करें।',
  },
  sessionEnded: {
    en: 'Your session ended. Please sign in again.',
    mr: 'तुमचे सत्र संपले. कृपया पुन्हा साइन इन करा.',
    hi: 'आपका सत्र समाप्त हो गया। कृपया फिर से साइन इन करें।',
  },
  loadFailed: {
    en: 'Could not load your account. Check the internet and try again.',
    mr: 'तुमचे खाते लोड झाले नाही. इंटरनेट तपासा आणि पुन्हा प्रयत्न करा.',
    hi: 'आपका खाता लोड नहीं हुआ। इंटरनेट जाँचें और फिर से कोशिश करें।',
  },
  noBranch: {
    en: 'Your account has no branch yet. Ask your hospital admin to add one.',
    mr: 'तुमच्या खात्याला अजून शाखा जोडलेली नाही. हॉस्पिटल प्रशासकाला सांगा.',
    hi: 'आपके खाते में अभी कोई शाखा नहीं जुड़ी है। अस्पताल एडमिन से कहें।',
  },
  notAllowed: {
    en: 'You do not have access to this screen.',
    mr: 'तुम्हाला ही स्क्रीन पाहण्याची परवानगी नाही.',
    hi: 'आपको यह स्क्रीन देखने की अनुमति नहीं है।',
  },
  offline: {
    en: 'You are offline. Saving will work again when the internet is back.',
    mr: 'तुम्ही ऑफलाइन आहात. इंटरनेट परत आल्यावर सेव्ह करता येईल.',
    hi: 'आप ऑफ़लाइन हैं। इंटरनेट वापस आने पर सेव कर सकेंगे।',
  },
  tryAgain: { en: 'Try again', mr: 'पुन्हा प्रयत्न करा', hi: 'फिर से कोशिश करें' },
  signOut: { en: 'Sign out', mr: 'साइन आउट', hi: 'साइन आउट' },
  signedInAs: { en: 'Signed in as', mr: 'साइन इन केलेले', hi: 'साइन इन किया हुआ' },
  language: { en: 'Language', mr: 'भाषा', hi: 'भाषा' },
  branch: { en: 'Branch', mr: 'शाखा', hi: 'शाखा' },
  menu: { en: 'Menu', mr: 'मेनू', hi: 'मेनू' },
  skip: { en: 'Skip to main content', mr: 'मुख्य मजकुराकडे जा', hi: 'मुख्य सामग्री पर जाएँ' },
  loading: { en: 'Loading…', mr: 'लोड होत आहे…', hi: 'लोड हो रहा है…' },
  home: { en: 'Home', mr: 'मुख्यपृष्ठ', hi: 'होम' },
  homeLead: { en: 'Choose a desk from the menu.', mr: 'मेनूमधून तुमचा विभाग निवडा.', hi: 'मेनू से अपना विभाग चुनें।' },
  comingSoon: {
    en: 'This screen is built in a later task.',
    mr: 'ही स्क्रीन पुढच्या टप्प्यात तयार होईल.',
    hi: 'यह स्क्रीन अगले चरण में बनेगी।',
  },
  reception: { en: 'Reception', mr: 'स्वागत कक्ष', hi: 'रिसेप्शन' },
  opd: { en: 'OPD / Doctor', mr: 'ओपीडी / डॉक्टर', hi: 'ओपीडी / डॉक्टर' },
  ward: { en: 'Ward & nursing', mr: 'वॉर्ड व नर्सिंग', hi: 'वार्ड और नर्सिंग' },
  pharmacy: { en: 'Pharmacy & store', mr: 'फार्मसी व भांडार', hi: 'फार्मेसी और स्टोर' },
  billing: { en: 'Billing', mr: 'बिलिंग', hi: 'बिलिंग' },
  claims: { en: 'Insurance claims', mr: 'विमा दावे', hi: 'बीमा दावे' },
  payroll: { en: 'Payroll', mr: 'पगार', hi: 'वेतन' },
  reports: { en: 'Reports', mr: 'अहवाल', hi: 'रिपोर्ट' },
  audit: { en: 'Audit log', mr: 'ऑडिट नोंदी', hi: 'ऑडिट लॉग' },
  staff: { en: 'Staff & roles', mr: 'कर्मचारी व भूमिका', hi: 'स्टाफ और भूमिकाएँ' },
  ops: { en: 'Platform operations', mr: 'प्लॅटफॉर्म संचालन', hi: 'प्लेटफ़ॉर्म संचालन' },
} as const satisfies Record<string, Record<Lang, string>>;

export type Key = keyof typeof words;
export const t = (k: Key, lang: Lang): string => words[k][lang];
export const keys = Object.keys(words) as Key[];

const LANG_KEY = 'amracare.lang';
export function savedLang(): Lang {
  try {
    const v = localStorage.getItem(LANG_KEY);
    if (v && (LANGS as string[]).includes(v)) return v as Lang;
  } catch { /* storage blocked: fall back to English */ }
  return 'en';
}
export function saveLang(lang: Lang): void {
  try { localStorage.setItem(LANG_KEY, lang); } catch { /* not kept; fine */ }
}
