package in.amracare.devdata;

import java.time.LocalDate;
import java.util.*;

/**
 * Makes made-up patients, the same ones every time for the same seed number. What a real OPD register looks like:
 * families who share one mobile number (children always share a parent's), minors, elderly patients without
 * a phone, a few "unknown" emergency patients, names in English letters or Devanagari, some allergies.
 * Pure Java, no database: SyntheticPeopleTest checks the mix.
 */
public final class SyntheticPeople {
    public enum Sex { MALE, FEMALE }
    public enum Script { LATIN, DEVANAGARI }

    /** One made-up person. phone is +91…, or null; familyId groups people sharing a phone. */
    public record Person(int index, String fullName, Script script, Sex sex, LocalDate birthDate, String phone,
                         int familyId, boolean minor, boolean unknown, String community, String language,
                         List<String> allergies) {}

    /** Share of each kind, in percent of people (rest are ordinary adults with their own phone or a family's). */
    static final int UNKNOWN_PERCENT = 1;
    static final int DEVANAGARI_PERCENT = 30;

    private SyntheticPeople() {}

    public static List<Person> generate(int count, long seed, LocalDate today) {
        if (count < 0) throw new IllegalArgumentException("count must be ≥ 0");
        Random r = new Random(seed);
        List<Person> out = new ArrayList<>(count);
        Set<String> phones = new HashSet<>();
        int family = 0;
        while (out.size() < count) {
            family++;
            if (r.nextInt(100) < UNKNOWN_PERCENT) {               // brought in unconscious, no name or phone yet
                Sex sex = r.nextBoolean() ? Sex.MALE : Sex.FEMALE;
                int age = 20 + r.nextInt(60);
                String name = "Unknown " + (sex == Sex.MALE ? "male" : "female") + ", about " + (age / 5 * 5);
                out.add(new Person(out.size(), name, Script.LATIN, sex, today.minusYears(age).withDayOfYear(1), null,
                    family, false, true, "unknown", "en", List.of()));
                continue;
            }
            NamePools.Community c = pickCommunity(r);
            NamePools.Name surname = pick(r, c.surnames());
            Script script = r.nextInt(100) < DEVANAGARI_PERCENT ? Script.DEVANAGARI : Script.LATIN;
            String language = switch (c.label()) { case "marathi" -> "mr"; case "hindi" -> "hi"; default -> r.nextBoolean() ? "hi" : "mr"; };
            String phone = newPhone(r, phones);
            // Family shape: single adult (45%), couple (20%), parent(s) with 1-3 children (30%), elder without phone (5%)
            int shape = r.nextInt(100);
            int adults = shape < 45 ? 1 : shape < 65 ? 2 : shape < 95 ? 1 + r.nextInt(2) : 1;
            int children = shape >= 65 && shape < 95 ? 1 + r.nextInt(3) : 0;
            boolean elderNoPhone = shape >= 95;
            for (int a = 0; a < adults && out.size() < count; a++) {
                Sex sex = a == 0 ? (r.nextBoolean() ? Sex.MALE : Sex.FEMALE) : opposite(out.getLast().sex());
                int age = elderNoPhone ? 70 + r.nextInt(20) : 19 + r.nextInt(55);
                out.add(person(out.size(), r, c, surname, script, sex, birth(r, today, age), elderNoPhone ? null : phone,
                    family, false, language));
            }
            for (int k = 0; k < children && out.size() < count; k++) {
                Sex sex = r.nextBoolean() ? Sex.MALE : Sex.FEMALE;
                out.add(person(out.size(), r, c, surname, script, sex, birth(r, today, r.nextInt(18)), phone, family, true, language));
            }
        }
        return out;
    }

    private static Person person(int index, Random r, NamePools.Community c, NamePools.Name surname, Script script, Sex sex,
                                 LocalDate birth, String phone, int family, boolean minor, String language) {
        NamePools.Name first = pick(r, sex == Sex.MALE ? c.male() : c.female());
        String name = script == Script.LATIN ? first.latin() + " " + surname.latin() : first.devanagari() + " " + surname.devanagari();
        return new Person(index, name, script, sex, birth, phone, family, minor, false, c.label(), language, allergies(r));
    }

    private static List<String> allergies(Random r) {
        List<String> found = new ArrayList<>();
        for (var a : NamePools.ALLERGIES) if (r.nextInt(1000) < a.perThousand()) found.add(a.name());
        return List.copyOf(found);
    }

    private static NamePools.Community pickCommunity(Random r) {
        int total = NamePools.ALL.stream().mapToInt(NamePools.Community::weight).sum();
        int x = r.nextInt(total);
        for (var c : NamePools.ALL) { if (x < c.weight()) return c; x -= c.weight(); }
        throw new IllegalStateException();
    }

    private static <T> T pick(Random r, List<T> list) { return list.get(r.nextInt(list.size())); }
    private static Sex opposite(Sex s) { return s == Sex.MALE ? Sex.FEMALE : Sex.MALE; }
    private static LocalDate birth(Random r, LocalDate today, int ageYears) {
        return today.minusYears(ageYears).minusDays(r.nextInt(365));
    }

    /**
     * A made-up Indian mobile number in the +91 70000 xxxxx block. The seed refuses to run unless WhatsApp and SMS are
     * the fake gateways, so nothing is ever sent to these numbers.
     */
    private static String newPhone(Random r, Set<String> used) {
        while (true) {
            String p = "+9170000" + String.format("%05d", r.nextInt(100_000));
            if (used.add(p)) return p;
        }
    }
}
