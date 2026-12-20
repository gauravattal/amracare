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
  // DEV-045: privacy and data rights
  privacy: { en: 'Privacy and your data', mr: 'गोपनीयता आणि तुमची माहिती', hi: 'गोपनीयता और आपकी जानकारी' },
  privacyLead: { en: 'See how each hospital uses your data, stop messages, or ask for your data. Hospitals answer within 90 days.', mr: 'प्रत्येक हॉस्पिटल तुमची माहिती कशी वापरते ते पाहा, संदेश थांबवा किंवा तुमची माहिती मागा. हॉस्पिटल 90 दिवसांत उत्तर देतात.', hi: 'देखें कि हर अस्पताल आपकी जानकारी कैसे उपयोग करता है, संदेश बंद करें या अपनी जानकारी माँगें। अस्पताल 90 दिनों में जवाब देते हैं।' },
  privacyFailed: { en: 'That did not work. Check your internet and try again.', mr: 'ते झाले नाही. इंटरनेट तपासा आणि पुन्हा प्रयत्न करा.', hi: 'यह नहीं हुआ। इंटरनेट जाँचें और फिर से कोशिश करें।' },
  privacyNone: { en: 'No hospital records are linked to this number yet.', mr: 'या नंबरशी अजून कोणत्याही हॉस्पिटलच्या नोंदी जोडलेल्या नाहीत.', hi: 'इस नंबर से अभी किसी अस्पताल के रिकॉर्ड नहीं जुड़े हैं।' },
  privacyReadNotice: { en: 'Read the privacy notice', mr: 'गोपनीयता सूचना वाचा', hi: 'गोपनीयता सूचना पढ़ें' },
  privacyHideNotice: { en: 'Hide the notice', mr: 'सूचना लपवा', hi: 'सूचना छिपाएँ' },
  privacyNoNotice: { en: 'This hospital has not published its privacy notice yet.', mr: 'या हॉस्पिटलने अजून गोपनीयता सूचना प्रकाशित केलेली नाही.', hi: 'इस अस्पताल ने अभी गोपनीयता सूचना प्रकाशित नहीं की है।' },
  privacyMessages: { en: 'Appointment, token and report messages', mr: 'अपॉइंटमेंट, टोकन आणि अहवाल संदेश', hi: 'अपॉइंटमेंट, टोकन और रिपोर्ट संदेश' },
  privacyOffers: { en: 'Health camps and offers', mr: 'आरोग्य शिबिरे आणि ऑफर', hi: 'स्वास्थ्य शिविर और ऑफ़र' },
  privacyOn: { en: 'on', mr: 'चालू', hi: 'चालू' },
  privacyOff: { en: 'off', mr: 'बंद', hi: 'बंद' },
  privacyStopMessages: { en: 'Stop these messages', mr: 'हे संदेश थांबवा', hi: 'ये संदेश बंद करें' },
  privacyAllowMessages: { en: 'Allow these messages again', mr: 'हे संदेश पुन्हा सुरू करा', hi: 'ये संदेश फिर से चालू करें' },
  privacyStopOffers: { en: 'Stop offers', mr: 'ऑफर थांबवा', hi: 'ऑफ़र बंद करें' },
  privacyAllowOffers: { en: 'Yes, send me offers', mr: 'होय, मला ऑफर पाठवा', hi: 'हाँ, मुझे ऑफ़र भेजें' },
  privacyAllowed: { en: 'Done. You agreed.', mr: 'झाले. तुम्ही संमती दिली.', hi: 'हो गया। आपने सहमति दी।' },
  privacyStopped: { en: 'Done. Nothing more will be sent for this.', mr: 'झाले. यासाठी आता काहीही पाठवले जाणार नाही.', hi: 'हो गया। इसके लिए अब कुछ नहीं भेजा जाएगा।' },
  privacyRequests: { en: 'Your requests', mr: 'तुमच्या विनंत्या', hi: 'आपके अनुरोध' },
  privacyNoRequests: { en: 'No requests yet.', mr: 'अजून विनंत्या नाहीत.', hi: 'अभी कोई अनुरोध नहीं।' },
  privacyWaiting: { en: 'Waiting for an answer, due by', mr: 'उत्तराची प्रतीक्षा, देय तारीख', hi: 'जवाब की प्रतीक्षा, देय तिथि' },
  privacyDone: { en: 'Done', mr: 'पूर्ण', hi: 'पूरा' },
  privacyRefused: { en: 'Refused', mr: 'नाकारली', hi: 'अस्वीकृत' },
  privacyAsk: { en: 'Ask the hospital:', mr: 'हॉस्पिटलला विचारा:', hi: 'अस्पताल से पूछें:' },
  pvAccess: { en: 'A summary of my data', mr: 'माझ्या माहितीचा सारांश', hi: 'मेरी जानकारी का सारांश' },
  pvCorrection: { en: 'Correct my details', mr: 'माझे तपशील दुरुस्त करा', hi: 'मेरा विवरण सुधारें' },
  pvErasure: { en: 'Erase my data', mr: 'माझी माहिती पुसा', hi: 'मेरी जानकारी मिटाएँ' },
  pvNominee: { en: 'Name someone to act for me', mr: 'माझ्या वतीने काम करणारी व्यक्ती नेमा', hi: 'मेरी ओर से कार्य करने वाला व्यक्ति नामित करें' },
  pvGrievance: { en: 'Make a complaint', mr: 'तक्रार करा', hi: 'शिकायत करें' },
  privacyDetails: { en: 'Write what you need', mr: 'तुम्हाला काय हवे ते लिहा', hi: 'लिखें कि आपको क्या चाहिए' },
  privacyWriteDetails: { en: 'Choose what you ask for and write a few words.', mr: 'तुम्ही काय मागता ते निवडा आणि थोडे लिहा.', hi: 'चुनें कि आप क्या माँगते हैं और कुछ शब्द लिखें।' },
  privacySend: { en: 'Send to the hospital', mr: 'हॉस्पिटलला पाठवा', hi: 'अस्पताल को भेजें' },
  privacyRequestSent: { en: 'Sent. The hospital will answer within 90 days.', mr: 'पाठवले. हॉस्पिटल 90 दिवसांत उत्तर देईल.', hi: 'भेज दिया। अस्पताल 90 दिनों में जवाब देगा।' },
  privacyOfficer: { en: 'Grievance officer', mr: 'तक्रार निवारण अधिकारी', hi: 'शिकायत अधिकारी' },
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
