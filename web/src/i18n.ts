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

  // DEV-022 Reception: patient search and registration
  findPatient: { en: 'Find a patient', mr: 'रुग्ण शोधा', hi: 'मरीज़ खोजें' },
  findPatientHint: {
    en: 'Mobile number, patient number, or name in English or Marathi. Spelling mistakes are fine.',
    mr: 'मोबाइल नंबर, रुग्ण क्रमांक, किंवा इंग्रजी किंवा मराठीत नाव. स्पेलिंग चुकले तरी चालेल.',
    hi: 'मोबाइल नंबर, मरीज़ नंबर, या अंग्रेज़ी या मराठी में नाम। स्पेलिंग की गलती चलेगी।',
  },
  searching: { en: 'Searching…', mr: 'शोधत आहे…', hi: 'खोज रहे हैं…' },
  noMatches: {
    en: 'No patient found. Check the spelling or register a new patient.',
    mr: 'रुग्ण सापडला नाही. स्पेलिंग तपासा किंवा नवीन रुग्ण नोंदवा.',
    hi: 'कोई मरीज़ नहीं मिला। स्पेलिंग जाँचें या नया मरीज़ दर्ज करें।',
  },
  matchesFound: { en: 'patients found', mr: 'रुग्ण सापडले', hi: 'मरीज़ मिले' },
  registerNew: { en: 'Register new patient', mr: 'नवीन रुग्ण नोंदवा', hi: 'नया मरीज़ दर्ज करें' },
  backToSearch: { en: 'Back to search', mr: 'शोधाकडे परत', hi: 'खोज पर वापस' },
  patientKind: { en: 'Who is being registered?', mr: 'कोणाची नोंदणी करत आहात?', hi: 'किसका पंजीकरण कर रहे हैं?' },
  kindRegular: { en: 'Patient with a name', mr: 'नाव माहीत असलेला रुग्ण', hi: 'नाम वाला मरीज़' },
  kindUnknown: { en: 'Unknown emergency patient', mr: 'अनोळखी आपत्कालीन रुग्ण', hi: 'अज्ञात आपातकालीन मरीज़' },
  kindNewborn: { en: 'Newborn baby', mr: 'नवजात बाळ', hi: 'नवजात शिशु' },
  unknownLead: {
    en: 'For someone who cannot tell their name. They get a temporary number; add the real details once known.',
    mr: 'नाव सांगू न शकणाऱ्या व्यक्तीसाठी. तात्पुरता क्रमांक मिळेल; खरी माहिती कळल्यावर भरा.',
    hi: 'जो अपना नाम नहीं बता सकते उनके लिए। अस्थायी नंबर मिलेगा; असली जानकारी मिलने पर भरें।',
  },
  newbornLead: {
    en: 'Registered as "Baby of" the mother, with her mobile number. Give the name later.',
    mr: 'आईच्या नावाने "Baby of" म्हणून, तिच्या मोबाइल नंबरसह नोंद होईल. नाव नंतर द्या.',
    hi: 'माँ के नाम से "Baby of" के रूप में, उनके मोबाइल नंबर के साथ दर्ज होगा। नाम बाद में दें।',
  },
  mother: { en: 'Mother', mr: 'आई', hi: 'माँ' },
  findMother: { en: 'Find the mother', mr: 'आईचा शोध घ्या', hi: 'माँ को खोजें' },
  chooseMother: { en: 'Choose as mother', mr: 'आई म्हणून निवडा', hi: 'माँ के रूप में चुनें' },
  change: { en: 'Change', mr: 'बदला', hi: 'बदलें' },
  fullName: { en: 'Full name', mr: 'पूर्ण नाव', hi: 'पूरा नाम' },
  babyNameOptional: { en: 'Baby\'s name (if decided)', mr: 'बाळाचे नाव (ठरले असल्यास)', hi: 'शिशु का नाम (अगर तय हो)' },
  sex: { en: 'Sex', mr: 'लिंग', hi: 'लिंग' },
  sexMALE: { en: 'Male', mr: 'पुरुष', hi: 'पुरुष' },
  sexFEMALE: { en: 'Female', mr: 'स्त्री', hi: 'महिला' },
  sexOTHER: { en: 'Other', mr: 'इतर', hi: 'अन्य' },
  sexUNKNOWN: { en: 'Not known', mr: 'माहीत नाही', hi: 'पता नहीं' },
  dateOfBirth: { en: 'Date of birth', mr: 'जन्मतारीख', hi: 'जन्म तिथि' },
  onlyAgeKnown: { en: 'Only the age is known', mr: 'फक्त वय माहीत आहे', hi: 'सिर्फ़ उम्र पता है' },
  ageYears: { en: 'Age in years', mr: 'वय (वर्षे)', hi: 'उम्र (साल)' },
  aboutAge: { en: 'Age (a guess is fine)', mr: 'वय (अंदाजे चालेल)', hi: 'उम्र (अंदाज़ा चलेगा)' },
  years: { en: 'yrs', mr: 'वर्षे', hi: 'साल' },
  estimated: { en: 'estimated', mr: 'अंदाजे', hi: 'अनुमानित' },
  mobile: { en: 'Mobile number (optional)', mr: 'मोबाइल नंबर (ऐच्छिक)', hi: 'मोबाइल नंबर (वैकल्पिक)' },
  mobileHint: {
    en: 'Leave empty if there is none. Family members may share one number.',
    mr: 'नसेल तर रिकामे ठेवा. कुटुंबातील सदस्य एकच नंबर वापरू शकतात.',
    hi: 'न हो तो खाली छोड़ें। परिवार के लोग एक ही नंबर रख सकते हैं।',
  },
  whosePhone: { en: 'Whose number is it?', mr: 'हा नंबर कोणाचा आहे?', hi: 'यह नंबर किसका है?' },
  relSELF: { en: 'The patient\'s own', mr: 'रुग्णाचा स्वतःचा', hi: 'मरीज़ का अपना' },
  relPARENT: { en: 'Parent\'s', mr: 'आई-वडिलांचा', hi: 'माता-पिता का' },
  relSPOUSE: { en: 'Husband\'s or wife\'s', mr: 'पती/पत्नीचा', hi: 'पति/पत्नी का' },
  relCHILD: { en: 'Son\'s or daughter\'s', mr: 'मुलाचा/मुलीचा', hi: 'बेटे/बेटी का' },
  relRELATIVE: { en: 'Another relative\'s', mr: 'इतर नातेवाईकाचा', hi: 'किसी और रिश्तेदार का' },
  relOTHER: { en: 'Someone else\'s', mr: 'इतर कोणाचा', hi: 'किसी और का' },
  locality: { en: 'Area or village', mr: 'परिसर किंवा गाव', hi: 'इलाका या गाँव' },
  preferredLanguage: { en: 'Language for messages', mr: 'संदेशांची भाषा', hi: 'संदेशों की भाषा' },
  allergies: { en: 'Allergies', mr: 'ॲलर्जी', hi: 'एलर्जी' },
  allergiesHint: { en: 'Separate with commas. Leave empty if none.', mr: 'स्वल्पविरामाने वेगळे करा. नसल्यास रिकामे ठेवा.', hi: 'कॉमा से अलग करें। न हो तो खाली छोड़ें।' },
  register: { en: 'Register', mr: 'नोंदणी करा', hi: 'पंजीकरण करें' },
  saving: { en: 'Saving…', mr: 'सेव्ह होत आहे…', hi: 'सेव हो रहा है…' },
  save: { en: 'Save changes', mr: 'बदल सेव्ह करा', hi: 'बदलाव सेव करें' },
  cancel: { en: 'Cancel', mr: 'रद्द करा', hi: 'रद्द करें' },
  possibleDuplicates: {
    en: 'This patient may already be registered',
    mr: 'हा रुग्ण आधीच नोंदलेला असू शकतो',
    hi: 'यह मरीज़ शायद पहले से दर्ज है',
  },
  possibleDuplicatesLead: {
    en: 'Ask the patient and check these records. Open the right one instead of registering again.',
    mr: 'रुग्णाला विचारा आणि या नोंदी तपासा. पुन्हा नोंदवण्याऐवजी योग्य नोंद उघडा.',
    hi: 'मरीज़ से पूछें और ये रिकॉर्ड जाँचें। दोबारा दर्ज करने के बजाय सही रिकॉर्ड खोलें।',
  },
  reasonsame_name: { en: 'same name', mr: 'तेच नाव', hi: 'वही नाम' },
  reasonsimilar_name: { en: 'similar name', mr: 'मिळतेजुळते नाव', hi: 'मिलता-जुलता नाम' },
  reasonsame_phone: { en: 'same mobile', mr: 'तोच मोबाइल', hi: 'वही मोबाइल' },
  reasonage_within_2_years: { en: 'age within 2 years', mr: 'वय २ वर्षांच्या आत', hi: 'उम्र 2 साल के अंदर' },
  reasonage_not_known: { en: 'age not recorded', mr: 'वय नोंदलेले नाही', hi: 'उम्र दर्ज नहीं' },
  thisIsNew: {
    en: 'I checked: this is a different, new patient',
    mr: 'मी तपासले: हा वेगळा, नवीन रुग्ण आहे',
    hi: 'मैंने जाँचा: यह अलग, नया मरीज़ है',
  },
  openRecord: { en: 'Open', mr: 'उघडा', hi: 'खोलें' },
  registered: { en: 'Registered. Patient number', mr: 'नोंदणी झाली. रुग्ण क्रमांक', hi: 'पंजीकरण हो गया। मरीज़ नंबर' },
  savedChanges: { en: 'Changes saved.', mr: 'बदल सेव्ह झाले.', hi: 'बदलाव सेव हो गए।' },
  patientNumber: { en: 'Patient number', mr: 'रुग्ण क्रमांक', hi: 'मरीज़ नंबर' },
  age: { en: 'Age', mr: 'वय', hi: 'उम्र' },
  registeredOn: { en: 'Registered on', mr: 'नोंदणी दिनांक', hi: 'पंजीकरण तिथि' },
  none: { en: 'None', mr: 'नाही', hi: 'कोई नहीं' },
  noPhone: { en: 'No mobile', mr: 'मोबाइल नाही', hi: 'मोबाइल नहीं' },
  tagUnknown: { en: 'Unknown, temporary number', mr: 'अनोळखी, तात्पुरता क्रमांक', hi: 'अज्ञात, अस्थायी नंबर' },
  tagNewborn: { en: 'Newborn', mr: 'नवजात', hi: 'नवजात' },
  tagMerged: { en: 'Merged into another record', mr: 'दुसऱ्या नोंदीत जोडले', hi: 'दूसरे रिकॉर्ड में मिलाया गया' },
  edit: { en: 'Edit details', mr: 'माहिती बदला', hi: 'जानकारी बदलें' },
  identify: { en: 'Identify this patient', mr: 'या रुग्णाची ओळख नोंदवा', hi: 'इस मरीज़ की पहचान दर्ज करें' },
  registerBaby: { en: 'Register her newborn', mr: 'तिच्या नवजात बाळाची नोंद करा', hi: 'इनके नवजात का पंजीकरण करें' },
  mergeTitle: { en: 'Same person as another record?', mr: 'दुसऱ्या नोंदीतील तीच व्यक्ती?', hi: 'किसी दूसरे रिकॉर्ड वाला वही व्यक्ति?' },
  mergeLead: {
    en: 'Merging hides this record from search and points it to the one you choose. Both histories are kept, and it can be undone.',
    mr: 'जोडल्यावर ही नोंद शोधात दिसणार नाही आणि निवडलेल्या नोंदीकडे जाईल. दोन्ही इतिहास राहतात, आणि हे परत करता येते.',
    hi: 'मिलाने पर यह रिकॉर्ड खोज में नहीं दिखेगा और चुने गए रिकॉर्ड की ओर जाएगा। दोनों इतिहास रहते हैं, और इसे वापस किया जा सकता है।',
  },
  findOther: { en: 'Find the other record', mr: 'दुसरी नोंद शोधा', hi: 'दूसरा रिकॉर्ड खोजें' },
  chooseThis: { en: 'Choose', mr: 'निवडा', hi: 'चुनें' },
  reason: { en: 'Reason', mr: 'कारण', hi: 'कारण' },
  merge: { en: 'Merge into the chosen record', mr: 'निवडलेल्या नोंदीत जोडा', hi: 'चुने गए रिकॉर्ड में मिलाएँ' },
  confirmMerge: { en: 'Yes, merge', mr: 'होय, जोडा', hi: 'हाँ, मिलाएँ' },
  openSurvivor: { en: 'Open the record it was merged into', mr: 'जोडलेली नोंद उघडा', hi: 'जिसमें मिलाया गया वह रिकॉर्ड खोलें' },
  unmerge: { en: 'Undo the merge', mr: 'जोडणी रद्द करा', hi: 'मिलाना वापस लें' },
  merged: { en: 'Merged.', mr: 'जोडले.', hi: 'मिला दिया गया।' },
  unmerged: { en: 'Merge undone.', mr: 'जोडणी रद्द झाली.', hi: 'मिलाना वापस ले लिया गया।' },
  required: { en: 'required', mr: 'आवश्यक', hi: 'ज़रूरी' },
  errNameRequired: { en: 'Enter the patient\'s name.', mr: 'रुग्णाचे नाव लिहा.', hi: 'मरीज़ का नाम लिखें।' },
  errSexRequired: { en: 'Choose the sex.', mr: 'लिंग निवडा.', hi: 'लिंग चुनें।' },
  errBirthRequired: {
    en: 'Enter the date of birth, or tick "Only the age is known" and enter the age.',
    mr: 'जन्मतारीख लिहा, किंवा "फक्त वय माहीत आहे" निवडून वय लिहा.',
    hi: 'जन्म तिथि लिखें, या "सिर्फ़ उम्र पता है" चुनकर उम्र लिखें।',
  },
  errAgeRequired: { en: 'Enter an approximate age.', mr: 'अंदाजे वय लिहा.', hi: 'अनुमानित उम्र लिखें।' },
  errPhone: { en: 'That is not a 10-digit Indian mobile number.', mr: 'हा १० अंकी भारतीय मोबाइल नंबर नाही.', hi: 'यह 10 अंकों का भारतीय मोबाइल नंबर नहीं है।' },
  errMother: { en: 'Choose the mother first.', mr: 'आधी आई निवडा.', hi: 'पहले माँ चुनें।' },
  errDuplicates: {
    en: 'Check the possible duplicates below, then confirm this is a new patient.',
    mr: 'खालील संभाव्य दुहेरी नोंदी तपासा, मग हा नवीन रुग्ण असल्याची खात्री करा.',
    hi: 'नीचे संभावित दोहरे रिकॉर्ड जाँचें, फिर पुष्टि करें कि यह नया मरीज़ है।',
  },
  errStale: {
    en: 'Someone else changed this record just now. It has been reloaded; make your change again.',
    mr: 'आत्ताच दुसऱ्या कोणी ही नोंद बदलली. ती पुन्हा लोड केली आहे; तुमचा बदल पुन्हा करा.',
    hi: 'अभी किसी और ने यह रिकॉर्ड बदला। इसे फिर से लोड किया गया है; अपना बदलाव दोबारा करें।',
  },
  errSeries: {
    en: 'Patient numbers are not set up for this branch yet. Ask your hospital admin.',
    mr: 'या शाखेसाठी रुग्ण क्रमांक अजून सेट केलेले नाहीत. हॉस्पिटल प्रशासकाला सांगा.',
    hi: 'इस शाखा के लिए मरीज़ नंबर अभी सेट नहीं हैं। अस्पताल एडमिन से कहें।',
  },
  errForbidden: { en: 'You are not allowed to do this.', mr: 'तुम्हाला हे करण्याची परवानगी नाही.', hi: 'आपको यह करने की अनुमति नहीं है।' },
  errGeneric: {
    en: 'That did not work. Check the internet and try again.',
    mr: 'हे झाले नाही. इंटरनेट तपासा आणि पुन्हा प्रयत्न करा.',
    hi: 'यह नहीं हो पाया। इंटरनेट जाँचें और फिर से कोशिश करें।',
  },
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
