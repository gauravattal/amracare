// DEV-014: every staff screen reads its words from here. Marathi first-class, Hindi next.
export type Lang = 'en' | 'mr';
const words = {
  appName: { en: 'AmraCare', mr: 'AmraCare' },
  signIn: { en: 'Sign in', mr: 'साइन इन करा' },
  phone: { en: 'Mobile number', mr: 'मोबाइल नंबर' },
  facility: { en: 'Hospital or clinic', mr: 'हॉस्पिटल किंवा क्लिनिक' },
  role: { en: 'Your desk', mr: 'तुमचा विभाग' },
  reception: { en: 'Reception', mr: 'स्वागत कक्ष' },
  doctor: { en: 'Doctor', mr: 'डॉक्टर' },
  nurse: { en: 'Nurse', mr: 'परिचारिका' },
  pharmacy: { en: 'Pharmacy & store', mr: 'फार्मसी व भांडार' },
  billing: { en: 'Billing', mr: 'बिलिंग' },
  admin: { en: 'Admin', mr: 'प्रशासन' },
  comingSoon: { en: 'This screen is built in a later task.', mr: 'ही स्क्रीन पुढच्या टप्प्यात तयार होईल.' },
  signOut: { en: 'Sign out', mr: 'साइन आउट' },
} as const;
export type Key = keyof typeof words;
export const t = (k: Key, lang: Lang) => words[k][lang];
export const keys = Object.keys(words) as Key[];
