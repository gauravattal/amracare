package in.amracare.devdata;

import java.util.List;

/**
 * Made-up names as used around Amravati: Marathi, Hindi-speaking and Muslim families. Each name has its usual
 * English spelling and its Devanagari spelling, so records can be written either way, as reception desks do.
 * These are common given names and surnames, not people.
 */
final class NamePools {
    private NamePools() {}

    record Name(String latin, String devanagari) {}
    record Community(String label, List<Name> male, List<Name> female, List<Name> surnames, int weight) {}

    private static Name n(String latin, String devanagari) { return new Name(latin, devanagari); }

    static final Community MARATHI = new Community("marathi",
        List.of(n("Prakash", "प्रकाश"), n("Ganesh", "गणेश"), n("Sanjay", "संजय"), n("Vijay", "विजय"), n("Rahul", "राहुल"),
                n("Sachin", "सचिन"), n("Nitin", "नितीन"), n("Amol", "अमोल"), n("Sandip", "संदीप"), n("Pravin", "प्रवीण"),
                n("Dnyaneshwar", "ज्ञानेश्वर"), n("Vitthal", "विठ्ठल"), n("Shankar", "शंकर"), n("Omkar", "ओंकार"), n("Aditya", "आदित्य"),
                n("Tushar", "तुषार"), n("Mangesh", "मंगेश"), n("Vaibhav", "वैभव"), n("Shubham", "शुभम"), n("Yash", "यश")),
        List.of(n("Sunita", "सुनीता"), n("Asha", "आशा"), n("Manisha", "मनीषा"), n("Vaishali", "वैशाली"), n("Pooja", "पूजा"),
                n("Sangita", "संगीता"), n("Kalpana", "कल्पना"), n("Rupali", "रुपाली"), n("Shubhangi", "शुभांगी"), n("Jyoti", "ज्योती"),
                n("Kusum", "कुसुम"), n("Lata", "लता"), n("Sakshi", "साक्षी"), n("Snehal", "स्नेहल"), n("Pranjali", "प्रांजली"),
                n("Gauri", "गौरी"), n("Rutuja", "ऋतुजा"), n("Shital", "शीतल"), n("Archana", "अर्चना"), n("Mangala", "मंगला")),
        List.of(n("Deshmukh", "देशमुख"), n("Patil", "पाटील"), n("Wankhede", "वानखडे"), n("Ingle", "इंगळे"), n("Gawande", "गावंडे"),
                n("Thakre", "ठाकरे"), n("Kale", "काळे"), n("Raut", "राऊत"), n("Bhagat", "भगत"), n("Shinde", "शिंदे"),
                n("Kadu", "कडू"), n("Bobde", "बोबडे"), n("Wanjari", "वंजारी"), n("Meshram", "मेश्राम"), n("Tayde", "तायडे"),
                n("Khandare", "खंडारे"), n("Chaudhari", "चौधरी"), n("Gajbhiye", "गजभिये"), n("Pawar", "पवार"), n("Jadhao", "जाधव")),
        60);

    static final Community HINDI = new Community("hindi",
        List.of(n("Ramesh", "रमेश"), n("Sunil", "सुनील"), n("Rakesh", "राकेश"), n("Manoj", "मनोज"), n("Ajay", "अजय"),
                n("Vikas", "विकास"), n("Deepak", "दीपक"), n("Ankit", "अंकित"), n("Rohit", "रोहित"), n("Arjun", "अर्जुन")),
        List.of(n("Neha", "नेहा"), n("Priya", "प्रिया"), n("Kavita", "कविता"), n("Anita", "अनीता"), n("Rekha", "रेखा"),
                n("Seema", "सीमा"), n("Komal", "कोमल"), n("Ritu", "रितु"), n("Nisha", "निशा"), n("Sarita", "सरिता")),
        List.of(n("Agrawal", "अग्रवाल"), n("Sharma", "शर्मा"), n("Gupta", "गुप्ता"), n("Jain", "जैन"), n("Tiwari", "तिवारी"),
                n("Verma", "वर्मा"), n("Mishra", "मिश्रा"), n("Rathi", "राठी"), n("Maheshwari", "माहेश्वरी"), n("Singh", "सिंह")),
        20);

    static final Community MUSLIM = new Community("muslim",
        List.of(n("Imran", "इमरान"), n("Salim", "सलीम"), n("Javed", "जावेद"), n("Arif", "आरिफ"), n("Faisal", "फैसल"),
                n("Irfan", "इरफान"), n("Nadeem", "नदीम"), n("Rizwan", "रिजवान"), n("Sohail", "सोहेल"), n("Yusuf", "युसूफ")),
        List.of(n("Shabana", "शबाना"), n("Nazia", "नाजिया"), n("Rukhsar", "रुखसार"), n("Farheen", "फरहीन"), n("Ayesha", "आयशा"),
                n("Sana", "सना"), n("Heena", "हिना"), n("Rubina", "रुबीना"), n("Shahin", "शाहीन"), n("Zainab", "जैनब")),
        List.of(n("Shaikh", "शेख"), n("Khan", "खान"), n("Ansari", "अन्सारी"), n("Pathan", "पठाण"), n("Qureshi", "कुरेशी"),
                n("Sayyed", "सय्यद"), n("Mirza", "मिर्झा"), n("Siddiqui", "सिद्दीकी")),
        20);

    static final List<Community> ALL = List.of(MARATHI, HINDI, MUSLIM);

    /** Allergies seen in OPD records, with how often (per 1000 patients). */
    record Allergy(String name, int perThousand) {}
    static final List<Allergy> ALLERGIES = List.of(
        new Allergy("Penicillin", 40), new Allergy("Sulfa drugs", 15), new Allergy("NSAIDs", 20),
        new Allergy("Aspirin", 10), new Allergy("Peanuts", 5), new Allergy("Iodine contrast", 5), new Allergy("Latex", 3));
}
