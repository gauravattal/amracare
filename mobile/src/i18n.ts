// DEV-015: every word the patient app shows, in English, Marathi and Hindi (i18n.test.ts fails if one is missing).
import { getLocales } from 'expo-localization';

export type Lang = 'en' | 'mr' | 'hi';
export const LANGS: readonly Lang[] = ['en', 'mr', 'hi'];
export const LANG_NAMES: Record<Lang, string> = { en: 'English', mr: 'मराठी', hi: 'हिंदी' };

const words = {
  appName: { en: 'AmraCare', mr: 'AmraCare', hi: 'AmraCare' },
  welcome: { en: 'Your health records', mr: 'तुमच्या आरोग्य नोंदी', hi: 'आपके स्वास्थ्य रिकॉर्ड' },
  welcomeLead: {
    en: 'See your visits, prescriptions and bills from AmraCare hospitals. Sign in with your mobile number; we send you a one-time code.',
    mr: 'AmraCare हॉस्पिटलमधील तुमच्या भेटी, प्रिस्क्रिप्शन आणि बिले पाहा. तुमच्या मोबाइल नंबरने साइन इन करा; आम्ही एक-वेळ कोड पाठवू.',
    hi: 'AmraCare अस्पतालों से अपनी विज़िट, पर्चे और बिल देखें। अपने मोबाइल नंबर से साइन इन करें; हम एक बार का कोड भेजेंगे।',
  },
  signIn: { en: 'Sign in with mobile number', mr: 'मोबाइल नंबरने साइन इन करा', hi: 'मोबाइल नंबर से साइन इन करें' },
  signingIn: { en: 'Signing you in…', mr: 'साइन इन होत आहे…', hi: 'साइन इन हो रहा है…' },
  signInCancelled: { en: 'Sign-in was cancelled.', mr: 'साइन इन रद्द झाले.', hi: 'साइन इन रद्द हो गया।' },
  signInFailed: {
    en: 'Sign-in did not work. Please try again.',
    mr: 'साइन इन झाले नाही. कृपया पुन्हा प्रयत्न करा.',
    hi: 'साइन इन नहीं हो सका। कृपया फिर से कोशिश करें।',
  },
  sessionEnded: {
    en: 'You were signed out. Please sign in again.',
    mr: 'तुम्ही साइन आउट झालात. कृपया पुन्हा साइन इन करा.',
    hi: 'आप साइन आउट हो गए। कृपया फिर से साइन इन करें।',
  },
  offline: {
    en: 'No internet connection. Check your data or Wi-Fi and try again.',
    mr: 'इंटरनेट नाही. मोबाइल डेटा किंवा वाय-फाय तपासा आणि पुन्हा प्रयत्न करा.',
    hi: 'इंटरनेट नहीं है। मोबाइल डेटा या वाई-फ़ाई जाँचें और फिर से कोशिश करें।',
  },
  tryAgain: { en: 'Try again', mr: 'पुन्हा प्रयत्न करा', hi: 'फिर से कोशिश करें' },
  loading: { en: 'Loading…', mr: 'लोड होत आहे…', hi: 'लोड हो रहा है…' },
  language: { en: 'Language', mr: 'भाषा', hi: 'भाषा' },
  whoIsThisFor: { en: 'Whose records do you want to see?', mr: 'कोणाच्या नोंदी पाहायच्या आहेत?', hi: 'किसके रिकॉर्ड देखना चाहते हैं?' },
  whoLead: {
    en: 'Family members who share this mobile number appear here.',
    mr: 'हा मोबाइल नंबर वापरणारे कुटुंबातील सदस्य येथे दिसतात.',
    hi: 'इस मोबाइल नंबर वाले परिवार के सदस्य यहाँ दिखते हैं।',
  },
  you: { en: 'You', mr: 'तुम्ही', hi: 'आप' },
  asGuardian: { en: 'You are the guardian', mr: 'तुम्ही पालक आहात', hi: 'आप अभिभावक हैं' },
  noName: { en: 'Name not added yet', mr: 'नाव अजून जोडलेले नाही', hi: 'नाम अभी नहीं जोड़ा गया' },
  switchPerson: { en: 'Switch person', mr: 'व्यक्ती बदला', hi: 'व्यक्ति बदलें' },
  hello: { en: 'Hello', mr: 'नमस्कार', hi: 'नमस्ते' },
  visits: { en: 'Visits', mr: 'भेटी', hi: 'विज़िट' },
  prescriptions: { en: 'Prescriptions', mr: 'प्रिस्क्रिप्शन', hi: 'पर्चे' },
  bills: { en: 'Bills & receipts', mr: 'बिले व पावत्या', hi: 'बिल और रसीदें' },
  reports: { en: 'Lab reports', mr: 'लॅब अहवाल', hi: 'लैब रिपोर्ट' },
  comingSoon: { en: 'Coming soon', mr: 'लवकरच', hi: 'जल्द आ रहा है' },
  signOut: { en: 'Sign out', mr: 'साइन आउट', hi: 'साइन आउट' },
  signedInWith: { en: 'Signed in with', mr: 'या नंबरने साइन इन', hi: 'इस नंबर से साइन इन' },
  // DEV-026A: messages from hospitals inside the app
  messages: { en: 'Messages', mr: 'संदेश', hi: 'संदेश' },
  messagesLead: {
    en: 'Appointment, token and bill messages from your hospitals arrive here.',
    mr: 'तुमच्या हॉस्पिटलकडून अपॉइंटमेंट, टोकन आणि बिलाचे संदेश येथे येतात.',
    hi: 'आपके अस्पतालों से अपॉइंटमेंट, टोकन और बिल के संदेश यहाँ आते हैं।',
  },
  unread: { en: 'new', mr: 'नवीन', hi: 'नए' },
  noMessages: { en: 'No messages yet.', mr: 'अजून कोणतेही संदेश नाहीत.', hi: 'अभी कोई संदेश नहीं।' },
  markAllRead: { en: 'Mark all as read', mr: 'सर्व वाचले म्हणून खूण करा', hi: 'सभी को पढ़ा हुआ करें' },
  openDocument: { en: 'Open the document', mr: 'कागदपत्र उघडा', hi: 'दस्तावेज़ खोलें' },
  back: { en: 'Back', mr: 'मागे', hi: 'वापस' },
  newMessage: { en: 'New', mr: 'नवीन', hi: 'नया' },
  messagesFailed: {
    en: 'Messages could not be loaded. Check your internet and try again.',
    mr: 'संदेश लोड झाले नाहीत. इंटरनेट तपासा आणि पुन्हा प्रयत्न करा.',
    hi: 'संदेश लोड नहीं हो सके। इंटरनेट जाँचें और फिर से कोशिश करें।',
  },
} as const satisfies Record<string, Record<Lang, string>>;

export type Key = keyof typeof words;
export const t = (k: Key, lang: Lang): string => words[k][lang];
export const keys = Object.keys(words) as Key[];

export function isLang(v: unknown): v is Lang { return typeof v === 'string' && (LANGS as string[]).includes(v); }

/** The phone's own language when it is one of ours, else English. */
export function deviceLang(): Lang {
  for (const l of getLocales()) if (isLang(l.languageCode)) return l.languageCode;
  return 'en';
}
