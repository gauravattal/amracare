package in.amracare.privacy;

import java.util.Map;

/**
 * DEV-045: AmraCare's starting privacy notice (DPDP Rule 3: on its own, itemised data, purposes and services, how to
 * withdraw, use rights and complain to the Board). Each hospital fills its details, may edit the text, and publishes
 * it; the Marathi and Hindi texts must be checked by a fluent reader and the hospital's lawyer before publishing
 * (docs/legal/dpdp-checklist.md). Placeholders: {hospital} {officer} {phone} {email} {website} {recordYears}
 * {billYears} {processors}.
 */
final class NoticeTemplate {
    private NoticeTemplate() {}

    static final Map<String, String> TEXT = Map.of("en", """
            PRIVACY NOTICE: {hospital}

            {hospital} uses your personal data to give you care. This notice tells you, on its own, what we collect, why, and your rights under the Digital Personal Data Protection Act, 2023.

            1. What we collect
            - Your name, sex, date of birth or age, mobile number, area or village and preferred language.
            - For a child or a person who cannot decide: the guardian's name, mobile number and relationship.
            - Your health information: visits, vital signs, doctors' notes, prescriptions, lab tests and reports, medicines given.
            - Bills, payments, refunds and payment references (we never store card or UPI PINs).
            - Messages we send you and your replies.

            2. Why we use it, and what for
            - Care (needed): to register you, give tokens and appointments, treat you, write prescriptions, do tests, give medicines and keep your medical records.
            - Billing (needed): to make bills and receipts and take payments.
            - Service messages: to tell you about appointments, your queue token, reports and bills by WhatsApp, SMS or the AmraCare app. You can stop these at any time.
            - Offers (only if you say yes): health camps and offers from {hospital}. We will not send these unless you agree.
            In a medical emergency we use your data to save your life or health without waiting for consent, as the law allows.

            3. Who else handles it
            Only people at {hospital} who need it for your care or bill. These service providers work for us under contract: {processors}. We do not sell your data.

            4. How long we keep it
            Medical records: at least {recordYears} years after your last visit. Bills and receipts: {billYears} years, as tax law requires. Then we erase them unless a law needs them kept longer.

            5. Your choices and rights
            - Withdraw consent for service messages or offers at the reception desk or in the AmraCare app, as easily as you gave it. Care already given is not affected.
            - Ask for a summary of your data and who it was shared with; ask us to correct, complete or update it; ask us to erase it (records the law requires us to keep are kept until then); name someone to act for you if you die or cannot act.
            - Make a complaint to us.
            Ask at the reception desk or in the AmraCare app ({website}). We answer within 90 days.

            6. Contact and complaints
            Grievance officer: {officer}, {phone}, {email}.
            If you are not satisfied with our answer, you can complain to the Data Protection Board of India.
            """, "mr", """
            गोपनीयता सूचना: {hospital}

            {hospital} तुमच्यावर उपचार करण्यासाठी तुमची वैयक्तिक माहिती वापरते. आम्ही कोणती माहिती घेतो, ती का घेतो आणि डिजिटल वैयक्तिक माहिती संरक्षण अधिनियम, 2023 नुसार तुमचे अधिकार कोणते, हे ही सूचना स्वतंत्रपणे सांगते.

            1. आम्ही कोणती माहिती घेतो
            - तुमचे नाव, लिंग, जन्मतारीख किंवा वय, मोबाइल क्रमांक, परिसर किंवा गाव आणि आवडती भाषा.
            - मूल किंवा स्वतः निर्णय घेऊ न शकणाऱ्या व्यक्तीसाठी: पालकाचे नाव, मोबाइल क्रमांक आणि नाते.
            - तुमची आरोग्य माहिती: भेटी, तपासणीतील नोंदी, डॉक्टरांच्या नोंदी, औषधचिठ्ठ्या, प्रयोगशाळा चाचण्या व अहवाल, दिलेली औषधे.
            - बिले, भरणा, परतावा आणि भरणा संदर्भ (कार्ड किंवा यूपीआय पिन आम्ही कधीही साठवत नाही).
            - आम्ही पाठवलेले संदेश आणि तुमची उत्तरे.

            2. आम्ही माहिती का आणि कशासाठी वापरतो
            - उपचार (आवश्यक): नोंदणी, टोकन व अपॉइंटमेंट, उपचार, औषधचिठ्ठी, चाचण्या, औषधे देणे आणि वैद्यकीय नोंदी ठेवणे.
            - बिलिंग (आवश्यक): बिले व पावत्या बनवणे आणि भरणा घेणे.
            - सेवा संदेश: अपॉइंटमेंट, टोकन, अहवाल आणि बिलांबद्दल व्हॉट्सॲप, एसएमएस किंवा AmraCare ॲपवर कळवणे. हे तुम्ही कधीही थांबवू शकता.
            - ऑफर (तुम्ही होकार दिला तरच): {hospital} ची आरोग्य शिबिरे आणि ऑफर. तुमच्या संमतीशिवाय आम्ही हे पाठवणार नाही.
            वैद्यकीय आणीबाणीत, कायद्याने परवानगी दिल्याप्रमाणे, तुमचा जीव किंवा आरोग्य वाचवण्यासाठी आम्ही संमतीची वाट न पाहता माहिती वापरतो.

            3. माहिती आणखी कोण हाताळते
            {hospital} मधील फक्त तेच लोक ज्यांना तुमच्या उपचारासाठी किंवा बिलासाठी ती लागते. आमच्यासाठी करारानुसार काम करणारे सेवा पुरवठादार: {processors}. आम्ही तुमची माहिती विकत नाही.

            4. माहिती किती काळ ठेवतो
            वैद्यकीय नोंदी: शेवटच्या भेटीनंतर किमान {recordYears} वर्षे. बिले व पावत्या: कर कायद्यानुसार {billYears} वर्षे. त्यानंतर, दुसऱ्या कायद्याने जास्त काळ ठेवणे आवश्यक नसल्यास, ती पुसली जाते.

            5. तुमचे पर्याय आणि अधिकार
            - सेवा संदेश किंवा ऑफरसाठी दिलेली संमती रिसेप्शनवर किंवा AmraCare ॲपमध्ये, ती दिली तितक्याच सहजपणे मागे घ्या. आधी दिलेल्या उपचारांवर परिणाम होत नाही.
            - तुमच्या माहितीचा सारांश आणि ती कोणाला दिली हे मागा; ती दुरुस्त, पूर्ण किंवा अद्ययावत करायला सांगा; ती पुसायला सांगा (कायद्याने ठेवाव्या लागणाऱ्या नोंदी तोपर्यंत ठेवल्या जातात); तुमच्या मृत्यूनंतर किंवा तुम्ही असमर्थ असताना तुमच्या वतीने काम करणारी व्यक्ती नेमा.
            - आमच्याकडे तक्रार करा.
            रिसेप्शनवर किंवा AmraCare ॲपमध्ये ({website}) विचारा. आम्ही 90 दिवसांच्या आत उत्तर देतो.

            6. संपर्क आणि तक्रार
            तक्रार निवारण अधिकारी: {officer}, {phone}, {email}.
            आमच्या उत्तराने समाधान न झाल्यास तुम्ही भारतीय डेटा संरक्षण मंडळाकडे (Data Protection Board of India) तक्रार करू शकता.
            """, "hi", """
            गोपनीयता सूचना: {hospital}

            {hospital} आपका इलाज करने के लिए आपकी व्यक्तिगत जानकारी का उपयोग करता है। यह सूचना अपने आप में बताती है कि हम क्या जानकारी लेते हैं, क्यों लेते हैं, और डिजिटल व्यक्तिगत डेटा संरक्षण अधिनियम, 2023 के तहत आपके अधिकार क्या हैं।

            1. हम क्या जानकारी लेते हैं
            - आपका नाम, लिंग, जन्मतिथि या आयु, मोबाइल नंबर, इलाका या गाँव और पसंदीदा भाषा।
            - बच्चे या स्वयं निर्णय न ले सकने वाले व्यक्ति के लिए: अभिभावक का नाम, मोबाइल नंबर और संबंध।
            - आपकी स्वास्थ्य जानकारी: मुलाक़ातें, जाँच के आँकड़े, डॉक्टर के नोट, पर्चे, लैब जाँच और रिपोर्ट, दी गई दवाइयाँ।
            - बिल, भुगतान, वापसी और भुगतान संदर्भ (कार्ड या यूपीआई पिन हम कभी नहीं रखते)।
            - हमारे भेजे संदेश और आपके जवाब।

            2. हम जानकारी क्यों और किसलिए उपयोग करते हैं
            - इलाज (आवश्यक): पंजीकरण, टोकन और अपॉइंटमेंट, इलाज, पर्चा, जाँच, दवा देना और मेडिकल रिकॉर्ड रखना।
            - बिलिंग (आवश्यक): बिल और रसीद बनाना और भुगतान लेना।
            - सेवा संदेश: अपॉइंटमेंट, टोकन, रिपोर्ट और बिल के बारे में व्हाट्सऐप, एसएमएस या AmraCare ऐप पर बताना। आप इन्हें कभी भी बंद कर सकते हैं।
            - ऑफ़र (केवल आपकी हाँ पर): {hospital} के स्वास्थ्य शिविर और ऑफ़र। आपकी सहमति के बिना हम ये नहीं भेजेंगे।
            चिकित्सा आपात स्थिति में, कानून की अनुमति के अनुसार, आपकी जान या स्वास्थ्य बचाने के लिए हम सहमति की प्रतीक्षा किए बिना जानकारी का उपयोग करते हैं।

            3. जानकारी और कौन संभालता है
            {hospital} में केवल वही लोग जिन्हें आपके इलाज या बिल के लिए इसकी ज़रूरत है। अनुबंध के तहत हमारे लिए काम करने वाले सेवा प्रदाता: {processors}। हम आपकी जानकारी नहीं बेचते।

            4. हम जानकारी कितने समय रखते हैं
            मेडिकल रिकॉर्ड: आख़िरी मुलाक़ात के बाद कम से कम {recordYears} वर्ष। बिल और रसीद: कर कानून के अनुसार {billYears} वर्ष। उसके बाद, यदि किसी कानून के तहत अधिक समय रखना ज़रूरी न हो, तो इन्हें मिटा दिया जाता है।

            5. आपके विकल्प और अधिकार
            - सेवा संदेशों या ऑफ़र के लिए दी गई सहमति रिसेप्शन पर या AmraCare ऐप में उतनी ही आसानी से वापस लें जितनी आसानी से दी थी। पहले दिए गए इलाज पर इसका असर नहीं होता।
            - अपनी जानकारी का सारांश और वह किसके साथ साझा हुई, यह माँगें; उसे सुधारने, पूरा करने या अद्यतन करने को कहें; उसे मिटाने को कहें (कानून के तहत रखे जाने वाले रिकॉर्ड तब तक रखे जाते हैं); अपनी मृत्यु या असमर्थता की स्थिति में अपनी ओर से कार्य करने के लिए किसी को नामित करें।
            - हमसे शिकायत करें।
            रिसेप्शन पर या AmraCare ऐप में ({website}) पूछें। हम 90 दिनों के भीतर जवाब देते हैं।

            6. संपर्क और शिकायत
            शिकायत अधिकारी: {officer}, {phone}, {email}।
            हमारे जवाब से संतुष्ट न होने पर आप भारतीय डेटा संरक्षण बोर्ड (Data Protection Board of India) में शिकायत कर सकते हैं।
            """);

    static String fill(String text, Map<String, String> values) {
        String out = text;
        for (var e : values.entrySet()) out = out.replace("{" + e.getKey() + "}", e.getValue());
        return out.strip();
    }
}
