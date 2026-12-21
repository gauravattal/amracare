package in.amracare.patient;

import in.amracare.audit.AuditLog;
import in.amracare.identity.CurrentUser;
import in.amracare.numbering.NumberSeries;
import in.amracare.patient.PatientDtos.*;
import in.amracare.patient.PatientTypes.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

/**
 * The patient register (DEV-022): registration with a duplicate check, transliterated and fuzzy search, changes,
 * identification of unknown patients, and reversible merging. EC-01 to EC-06 in docs/DEVELOPMENT.md 9f.
 * Every method works inside one hospital (row-level security via TenantScope); permissions are checked by the caller.
 */
@Service
public class PatientRegistry {
    static final String SERIES = "mrn";
    static final String TEMP_SERIES = "mrn-temp";
    /** Name keys at least this similar (pg_trgm, 0–1) are "the same name" for the duplicate check. */
    static final double SAME_NAME = 0.5;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditLog audit;
    private final PatientLinks links;

    PatientRegistry(JdbcClient jdbc, NumberSeries numbers, AuditLog audit, PatientLinks links) {
        this.jdbc = jdbc; this.numbers = numbers; this.audit = audit; this.links = links;
    }

    /** Every read of patient rows: the row plus whether it has an active guardian link (DEV-023). */
    private static final String ROW =
        "p.*, EXISTS (SELECT 1 FROM patient_link gl WHERE gl.patient_id = p.id AND gl.guardian AND gl.ended_at IS NULL) AS has_guardian";

    // ---------------------------------------------------------------- register

    @Transactional
    public PatientDetail register(CurrentUser user, UUID facility, NewPatient in) { return registerAs(user, facility, in, Ids.newId()); }

    /** DEV-043: registers with an id made on an offline device, so the same registration sent twice is one patient. */
    @Transactional
    public PatientDetail registerAs(CurrentUser user, UUID facility, NewPatient in, UUID presetId) {
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = LocalDate.now(IST);
        boolean unknown = PatientDtos.yes(in.unknown());
        Row mother = in.newbornOfId() == null ? null : row(in.newbornOfId())
            .orElseThrow(() -> new UserError("mother-not-found", "The mother's record was not found."));
        if (mother != null && mother.mergedInto() != null)
            throw new UserError("mother-merged", "The mother's record was merged into another; use that one.");
        if (unknown && mother != null) throw new UserError("unknown-newborn", "Register a newborn with the mother's record, not as unknown.");

        if (unknown && in.ageYears() == null)
            throw new UserError("age-required", "Give an estimated age for an unknown patient.");
        Birth birth = mother != null && in.dateOfBirth() == null && in.ageYears() == null
            ? new Birth(today, false) : birth(in.dateOfBirth(), in.ageYears(), today);

        String name;
        if (unknown) name = unknownName(in.sex(), in.ageYears());
        else if (blank(in.fullName()) && mother != null) name = "Baby of " + mother.fullName();
        else if (blank(in.fullName())) throw new UserError("name-required", "Enter the patient's name.");
        else name = clean(in.fullName());

        String phone = unknown ? null : phone(in.phone());
        PhoneRelation relation = in.phoneRelation();
        if (phone == null && mother != null && mother.phone() != null) { phone = mother.phone(); relation = PhoneRelation.PARENT; }
        if (phone != null && relation == null) relation = PhoneRelation.SELF;
        if (phone == null) relation = null;

        boolean lacksCapacity = PatientDtos.yes(in.lacksCapacity()) && !unknown;
        String capacityNote = capacityNote(lacksCapacity, in.capacityNote());

        if (!unknown && mother == null && !PatientDtos.yes(in.confirmedNew())) {
            var dupes = duplicatesInScope(name, in.sex(), birth, phone);
            if (!dupes.isEmpty())
                throw new UserError("possible-duplicates",
                    "This may be a patient who is already registered. Check the list, then confirm this is a new person.");
        }

        String number = numbers.next(user.tenantId(), facility, unknown ? TEMP_SERIES : SERIES, today).toString();
        UUID id = presetId;
        jdbc.sql("""
            INSERT INTO patient (id, tenant_id, mrn, full_name, sex, birth_date, birth_date_estimated, phone, phone_relation,
                                 locality, preferred_language, allergies, unknown, newborn_of, registered_facility_id,
                                 lacks_capacity, capacity_note)
            VALUES (:id, :tenant, :mrn, :name, :sex, :birth, :estimated, :phone, :relation, :locality, :lang, :allergies,
                    :unknown, :mother, :facility, :lacks, :note)""")
            .param("id", id).param("tenant", user.tenantId()).param("mrn", number).param("name", name)
            .param("sex", in.sex().name()).param("birth", birth.date()).param("estimated", birth.estimated())
            .param("phone", phone).param("relation", relation == null ? null : relation.name())
            .param("locality", blank(in.locality()) ? null : clean(in.locality()))
            .param("lang", (in.preferredLanguage() == null ? Language.mr : in.preferredLanguage()).name())
            .param("allergies", allergies(in.allergies())).param("unknown", unknown)
            .param("mother", mother == null ? null : mother.id()).param("facility", facility)
            .param("lacks", lacksCapacity).param("note", capacityNote)
            .update();
        audit.record("patient.registered", "patient", id, facility,
            Map.of("number", number, "unknown", unknown, "newborn", mother != null, "confirmedNew", PatientDtos.yes(in.confirmedNew()),
                "lacksCapacity", lacksCapacity));
        // EC-07: the guardian given on the form, or for a newborn the mother (her consent can be recorded later).
        NewLink guardian = in.guardian();
        if (guardian == null && mother != null)
            guardian = new NewLink(mother.id(), null, null, Relation.MOTHER, !mother.needsGuardian(today), null, null, null);
        // (a mother who is herself a child is linked as family; her own guardian then decides)
        if (guardian != null && !unknown) links.addInScope(user, facility, id, guardian);
        return detail(row(id).orElseThrow(), today);
    }

    // ---------------------------------------------------------------- duplicates and search

    /** EC-02: records that may be the same person. Similar name AND (same phone, or ages within 2 years, or an age missing). */
    @Transactional(readOnly = true)
    public List<PatientSummary> duplicates(CurrentUser user, DuplicateQuery q) {
        TenantScope.apply(jdbc, user.tenantId());
        if (blank(q.fullName())) return List.of();
        LocalDate today = LocalDate.now(IST);
        Birth b = q.dateOfBirth() == null && q.ageYears() == null ? null : birth(q.dateOfBirth(), q.ageYears(), today);
        return duplicatesInScope(clean(q.fullName()), q.sex(), b, phone(q.phone()));
    }

    private List<PatientSummary> duplicatesInScope(String name, Sex sex, Birth birth, String phone) {
        LocalDate today = LocalDate.now(IST);
        var rows = jdbc.sql("SELECT " + ROW + """
            , similarity(p.name_key, amracare_name_key(:name)) AS score
              FROM patient p
             WHERE p.merged_into IS NULL AND NOT p.unknown
               AND (p.name_key % amracare_name_key(:name) OR (CAST(:phone AS text) IS NOT NULL AND p.phone = :phone))
             ORDER BY score DESC LIMIT 50""")
            .param("name", name).param("phone", phone)
            .query((rs, n) -> new Scored(Row.of(rs), rs.getDouble("score"))).list();
        List<PatientSummary> out = new ArrayList<>();
        for (var s : rows) {
            Row r = s.row();
            if (s.score() < SAME_NAME) continue;
            if (sex != null && r.sex() != null && sex != r.sex() && sex != Sex.UNKNOWN && r.sex() != Sex.UNKNOWN) continue;
            List<String> reasons = new ArrayList<>();
            reasons.add(s.score() >= 0.99 ? "same-name" : "similar-name");
            boolean samePhone = phone != null && phone.equals(r.phone());
            if (samePhone) reasons.add("same-phone");
            Integer agesApart = birth == null || r.birthDate() == null ? null
                : Math.abs(birth.date().getYear() - r.birthDate().getYear());
            if (agesApart != null && agesApart <= 2) reasons.add("age-within-2-years");
            if (agesApart == null) reasons.add("age-not-known");
            if (samePhone || agesApart == null || agesApart <= 2) out.add(summary(r, today, reasons));
            if (out.size() == 10) break;
        }
        return out;
    }

    /**
     * Search by mobile number (all family members sharing it, EC-01), patient number, or name in English letters or
     * Devanagari, misspelt or in any word order. Merged records are left out.
     */
    @Transactional(readOnly = true)
    public List<PatientSummary> search(CurrentUser user, String query, int limit) {
        TenantScope.apply(jdbc, user.tenantId());
        String q = query == null ? "" : query.strip();
        if (q.length() < 2) return List.of();
        LocalDate today = LocalDate.now(IST);
        int max = Math.max(1, Math.min(limit, 50));
        String digits = q.replaceAll("[\\s\\-+()]", "");
        List<Row> rows;
        if (digits.matches("\\d{10,12}") && IndianMobile.parse(q).isPresent()) {
            rows = jdbc.sql("SELECT " + ROW + " FROM patient p WHERE phone = ? AND merged_into IS NULL ORDER BY birth_date NULLS LAST, full_name LIMIT ?")
                .params(IndianMobile.parse(q).get().e164(), max).query((rs, n) -> Row.of(rs)).list();
        } else if (q.contains("/") || q.matches("(?i)[a-z]{1,4}\\d.*")) {
            rows = jdbc.sql("SELECT " + ROW + " FROM patient p WHERE upper(mrn) LIKE upper(?) || '%' AND merged_into IS NULL ORDER BY mrn LIMIT ?")
                .params(q, max).query((rs, n) -> Row.of(rs)).list();
        } else {
            rows = jdbc.sql("SELECT " + ROW + """
                , greatest(similarity(p.name_key, k.k), word_similarity(k.k, p.name_key),
                                     CASE WHEN p.full_name ILIKE '%' || :q || '%' THEN 1 ELSE 0 END) AS score
                  FROM patient p, (SELECT amracare_name_key(:q) AS k) k
                 WHERE p.merged_into IS NULL
                   AND (p.name_key % k.k OR k.k <% p.name_key OR p.full_name ILIKE '%' || :q || '%')
                 ORDER BY score DESC, p.full_name LIMIT :max""")
                .param("q", q).param("max", max).query((rs, n) -> Row.of(rs)).list();
        }
        return rows.stream().map(r -> summary(r, today, null)).toList();
    }

    // ---------------------------------------------------------------- read and change

    @Transactional(readOnly = true)
    public Optional<PatientDetail> get(CurrentUser user, UUID id) {
        TenantScope.apply(jdbc, user.tenantId());
        return row(id).map(r -> detail(r, LocalDate.now(IST)));
    }

    /** Change details; also how an unknown patient is identified (EC-04) and a newborn named (EC-06). */
    @Transactional
    public PatientDetail update(CurrentUser user, UUID facility, UUID id, PatientUpdate in) {
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = LocalDate.now(IST);
        Row before = row(id).orElseThrow(PatientRegistry::notFound);
        if (before.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; change that one.");
        if (before.version() != in.version()) throw stale();
        Birth birth = in.dateOfBirth() == null && in.ageYears() == null
            ? new Birth(before.birthDate(), before.estimated()) : birth(in.dateOfBirth(), in.ageYears(), today);
        String phone = phone(in.phone());
        PhoneRelation relation = phone == null ? null : in.phoneRelation() == null ? PhoneRelation.SELF : in.phoneRelation();
        String name = clean(in.fullName());
        boolean lacksCapacity = in.lacksCapacity() == null ? before.lacksCapacity() : in.lacksCapacity();
        String capacityNote = in.lacksCapacity() == null && in.capacityNote() == null ? before.capacityNote()
            : capacityNote(lacksCapacity, in.capacityNote() == null ? before.capacityNote() : in.capacityNote());
        int n = jdbc.sql("""
            UPDATE patient SET full_name = :name, sex = :sex, birth_date = :birth, birth_date_estimated = :estimated,
                   phone = :phone, phone_relation = :relation, locality = :locality, preferred_language = :lang,
                   allergies = :allergies, unknown = false, lacks_capacity = :lacks, capacity_note = :note,
                   updated_at = now(), version = version + 1
             WHERE id = :id AND version = :version""")
            .param("name", name).param("sex", in.sex().name()).param("birth", birth.date()).param("estimated", birth.estimated())
            .param("phone", phone).param("relation", relation == null ? null : relation.name())
            .param("locality", blank(in.locality()) ? null : clean(in.locality())).param("lang", in.preferredLanguage().name())
            .param("allergies", allergies(in.allergies())).param("lacks", lacksCapacity).param("note", capacityNote)
            .param("id", id).param("version", in.version()).update();
        if (n == 0) throw stale();
        Row after = row(id).orElseThrow();
        audit.record(before.unknown() ? "patient.identified" : "patient.updated", "patient", id, facility,
            Map.of("changed", changed(before, after)));
        if (before.lacksCapacity() != after.lacksCapacity())
            audit.record("patient.capacity.changed", "patient", id, facility,
                Map.of("lacksCapacity", after.lacksCapacity(), "note", Objects.toString(after.capacityNote(), "")));
        return detail(after, today);
    }

    /** EC-02: mark a record as the same person as another. Nothing is moved or deleted, so it can be undone. */
    @Transactional
    public PatientDetail merge(CurrentUser user, UUID facility, UUID id, MergeRequest in) {
        TenantScope.apply(jdbc, user.tenantId());
        if (id.equals(in.intoId())) throw new UserError("merge-into-itself", "A record cannot be merged into itself.");
        Row from = row(id).orElseThrow(PatientRegistry::notFound);
        Row into = row(in.intoId()).orElseThrow(PatientRegistry::notFound);
        if (from.mergedInto() != null) throw new UserError("already-merged", "This record is already merged.");
        if (into.mergedInto() != null) throw new UserError("target-merged", "The other record is itself merged; choose the one it was merged into.");
        jdbc.sql("UPDATE patient SET merged_into = ?, merged_at = now(), updated_at = now(), version = version + 1 WHERE id = ?")
            .params(into.id(), id).update();
        jdbc.sql("UPDATE patient SET merged_into = ?, updated_at = now(), version = version + 1 WHERE merged_into = ?")
            .params(into.id(), id).update();   // records merged into this one now point at the survivor too
        audit.record("patient.merged", "patient", id, facility,
            Map.of("into", into.id().toString(), "fromNumber", from.mrn(), "intoNumber", into.mrn(), "reason", in.reason()));
        return detail(row(id).orElseThrow(), LocalDate.now(IST));
    }

    @Transactional
    public PatientDetail unmerge(CurrentUser user, UUID facility, UUID id, UnmergeRequest in) {
        TenantScope.apply(jdbc, user.tenantId());
        Row r = row(id).orElseThrow(PatientRegistry::notFound);
        if (r.mergedInto() == null) throw new UserError("not-merged", "This record is not merged.");
        jdbc.sql("UPDATE patient SET merged_into = NULL, merged_at = NULL, updated_at = now(), version = version + 1 WHERE id = ?")
            .param(id).update();
        audit.record("patient.unmerged", "patient", id, facility,
            Map.of("wasMergedInto", r.mergedInto().toString(), "reason", in.reason()));
        return detail(row(id).orElseThrow(), LocalDate.now(IST));
    }

    /**
     * DEV-029, for the clinical module: what vitals ranges and the doctor's screen need. Sex as MALE, FEMALE, OTHER or
     * UNKNOWN (null if not recorded); birth date may be estimated (EC-05). Empty if not found.
     */
    public record ClinicalFacts(UUID id, String fullName, String number, String sex, LocalDate birthDate,
                                boolean birthDateEstimated, List<String> allergies, UUID mergedInto) {}

    @Transactional(readOnly = true)
    public Optional<ClinicalFacts> clinicalFacts(UUID tenantId, UUID id) {
        TenantScope.apply(jdbc, tenantId);
        return row(id).map(r -> new ClinicalFacts(r.id(), r.fullName(), r.mrn(), r.sex() == null ? null : r.sex().name(),
            r.birthDate(), r.estimated(), r.allergies() == null ? List.of() : List.copyOf(r.allergies()), r.mergedInto()));
    }

    /** For other modules (appointments, messages): who the patient is and how to reach them. Empty if not found. */
    public record Contact(UUID id, String fullName, String number, String phone, Language language, boolean unknown,
                          UUID mergedInto, Integer ageYears) {}

    @Transactional(readOnly = true)
    public Optional<Contact> contact(UUID tenantId, UUID id) {
        TenantScope.apply(jdbc, tenantId);
        LocalDate today = LocalDate.now(IST);
        return row(id).map(r -> new Contact(r.id(), r.fullName(), r.mrn(), r.phone(), r.language(), r.unknown(), r.mergedInto(),
            age(r.birthDate(), today)));
    }

    /** For other modules: the record a patient id stands for today, following merges. */
    @Transactional(readOnly = true)
    public UUID survivor(UUID tenantId, UUID id) {
        TenantScope.apply(jdbc, tenantId);
        UUID current = id;
        for (int i = 0; i < 10; i++) {
            Optional<UUID> next = jdbc.sql("SELECT merged_into FROM patient WHERE id = ?").param(current)
                .query((rs, n) -> rs.getObject(1, UUID.class)).optional().filter(Objects::nonNull);
            if (next.isEmpty()) return current;
            current = next.get();
        }
        return current;
    }

    // ---------------------------------------------------------------- helpers

    record Birth(LocalDate date, boolean estimated) {}
    record Scored(Row row, double score) {}

    record Row(UUID id, String mrn, String fullName, Sex sex, LocalDate birthDate, boolean estimated, String phone,
               PhoneRelation relation, String locality, Language language, List<String> allergies, boolean unknown,
               UUID newbornOf, UUID mergedInto, Instant createdAt, int version, boolean lacksCapacity,
               String capacityNote, boolean hasGuardian, String abhaNumber, String abhaAddress, String abhaStatus, String registeredVia) {
        boolean minor(LocalDate today) { return birthDate != null && birthDate.isAfter(today.minusYears(PatientLinks.ADULT_AGE)); }
        boolean needsGuardian(LocalDate today) { return !unknown && (lacksCapacity || minor(today)); }
        static Row of(ResultSet rs) throws SQLException {
            String sex = rs.getString("sex"), rel = rs.getString("phone_relation");
            java.sql.Array a = rs.getArray("allergies");
            return new Row(rs.getObject("id", UUID.class), rs.getString("mrn"), rs.getString("full_name"),
                sex == null ? null : Sex.valueOf(sex), rs.getObject("birth_date", LocalDate.class),
                rs.getBoolean("birth_date_estimated"), rs.getString("phone"), rel == null ? null : PhoneRelation.valueOf(rel),
                rs.getString("locality"), Language.valueOf(rs.getString("preferred_language")),
                a == null ? List.of() : List.of((String[]) a.getArray()), rs.getBoolean("unknown"),
                rs.getObject("newborn_of", UUID.class), rs.getObject("merged_into", UUID.class),
                rs.getTimestamp("created_at").toInstant(), rs.getInt("version"), rs.getBoolean("lacks_capacity"),
                rs.getString("capacity_note"), rs.getBoolean("has_guardian"), rs.getString("abha_number"), rs.getString("abha_address"),
                rs.getString("abha_status"), rs.getString("registered_via"));
        }
    }

    private Optional<Row> row(UUID id) {
        return jdbc.sql("SELECT " + ROW + " FROM patient p WHERE id = ?").param(id).query((rs, n) -> Row.of(rs)).optional();
    }

    static Integer age(LocalDate birth, LocalDate today) {
        return birth == null ? null : Math.max(0, Period.between(birth, today).getYears());
    }

    private static PatientSummary summary(Row r, LocalDate today, List<String> reasons) {
        return new PatientSummary(r.id(), r.mrn(), r.fullName(), r.sex(), age(r.birthDate(), today), r.estimated(),
            r.phone(), r.locality(), r.unknown(), r.newbornOf() != null, reasons, r.needsGuardian(today) && !r.hasGuardian());
    }

    private static PatientDetail detail(Row r, LocalDate today) {
        return new PatientDetail(r.id(), r.mrn(), r.fullName(), r.sex(), r.birthDate(), r.estimated(), age(r.birthDate(), today),
            r.phone(), r.relation(), r.locality(), r.language(), r.allergies(), r.unknown(), r.newbornOf(), r.mergedInto(),
            r.createdAt(), r.version(), r.minor(today), r.lacksCapacity(), r.capacityNote(), r.needsGuardian(today),
            r.needsGuardian(today) && !r.hasGuardian(), r.abhaNumber(), r.abhaAddress(), r.abhaStatus(), r.registeredVia());
    }

    // ---------------------------------------------------------------- DEV-024 ABHA and how the record began

    /** An ABHA number as typed (14 digits, with or without dashes or spaces), or empty. */
    public static Optional<String> abhaNumber(String typed) {
        if (typed == null || typed.isBlank()) return Optional.empty();
        String d = typed.replaceAll("[\\s-]", "");
        if (!d.matches("[0-9]{14}")) throw new UserError("bad-abha-number", "An ABHA number has 14 digits, like 91-1234-5678-9012.");
        return Optional.of(d);
    }

    /** An ABHA address as typed ("sunita.patil" or "sunita.patil@abdm"), or empty. */
    public static Optional<String> abhaAddress(String typed) {
        if (typed == null || typed.isBlank()) return Optional.empty();
        String a = typed.strip().toLowerCase(java.util.Locale.ROOT);
        if (!a.contains("@")) a = a + "@abdm";
        if (!a.matches("[a-z0-9][a-z0-9._]{2,31}@(abdm|sbx)")) throw new UserError("bad-abha-address", "An ABHA address looks like sunita.patil@abdm.");
        return Optional.of(a);
    }

    /**
     * DEV-024: ABHA details the patient gave themselves (self-declared, not verified with ABDM), filled only where the
     * record has none, and how a new record began. Used by self-registration; desk and web booking keep DESK/WEB_BOOKING.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void selfDeclared(UUID tenantId, UUID patientId, String abhaNumber, String abhaAddress, String registeredVia) {
        TenantScope.apply(jdbc, tenantId);
        jdbc.sql("""
                UPDATE patient SET abha_number = coalesce(abha_number, ?), abha_address = coalesce(abha_address, ?),
                  abha_status = CASE WHEN coalesce(abha_number, ?) IS NULL AND coalesce(abha_address, ?) IS NULL THEN 'NONE'
                                     WHEN abha_status = 'VERIFIED' THEN 'VERIFIED' ELSE 'SELF_DECLARED' END,
                  registered_via = coalesce(?, registered_via)
                WHERE id = ?""")
            .params(abhaNumber, abhaAddress, abhaNumber, abhaAddress, registeredVia, patientId).update();
    }

    /** EC-05: an age alone becomes 1 January of the estimated birth year, marked estimated. */
    static Birth birth(LocalDate dob, Integer age, LocalDate today) {
        if (dob != null) {
            if (dob.isAfter(today)) throw new UserError("birth-in-future", "The date of birth is in the future.");
            if (dob.isBefore(today.minusYears(120))) throw new UserError("birth-too-old", "The date of birth is more than 120 years ago.");
            return new Birth(dob, false);
        }
        if (age != null) return new Birth(LocalDate.of(today.getYear() - age, 1, 1), true);
        throw new UserError("birth-required", "Enter the date of birth, or the age if the date is not known.");
    }

    /** EC-07: marking a patient as unable to decide needs a short reason (who said so, why). */
    static String capacityNote(boolean lacks, String note) {
        if (!lacks) return null;
        if (blank(note)) throw new UserError("capacity-note-required", "Say briefly why the patient cannot decide (and who assessed it).");
        return clean(note);
    }

    static String unknownName(Sex sex, int age) {
        String who = switch (sex) { case MALE -> "male"; case FEMALE -> "female"; default -> "person"; };
        return "Unknown " + who + ", about " + age;
    }

    private static String phone(String raw) {
        if (blank(raw)) return null;
        return IndianMobile.parse(raw).map(IndianMobile::e164)
            .orElseThrow(() -> new UserError("phone-invalid", "That is not an Indian mobile number."));
    }

    private static String[] allergies(List<String> list) {
        return PatientDtos.orEmpty(list).stream().map(PatientRegistry::clean).filter(s -> !s.isEmpty()).distinct().toArray(String[]::new);
    }

    private static List<String> changed(Row a, Row b) {
        List<String> c = new ArrayList<>();
        if (!a.fullName().equals(b.fullName())) c.add("fullName");
        if (a.sex() != b.sex()) c.add("sex");
        if (!Objects.equals(a.birthDate(), b.birthDate()) || a.estimated() != b.estimated()) c.add("birthDate");
        if (!Objects.equals(a.phone(), b.phone()) || a.relation() != b.relation()) c.add("phone");
        if (!Objects.equals(a.locality(), b.locality())) c.add("locality");
        if (a.language() != b.language()) c.add("preferredLanguage");
        if (!a.allergies().equals(b.allergies())) c.add("allergies");
        return c;
    }

    static boolean blank(String s) { return s == null || s.isBlank(); }
    static String clean(String s) { return s == null ? "" : s.strip().replaceAll("\\s+", " "); }
    private static UserError notFound() { return new UserError("patient-not-found", "That patient record was not found."); }
    private static UserError stale() {
        return new UserError("changed-by-someone-else", "Someone else changed this record just now. Reload it and make your change again.");
    }
}
