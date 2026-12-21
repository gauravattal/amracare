package in.amracare.devdata;

import in.amracare.numbering.NumberSeries;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

/**
 * Builds the demo hospital (DEV-017). Safe to run again: what exists is kept, what is missing is added.
 * The made-up people are the same for the same seed number, so patient n is always the same person.
 */
@Service
@ConditionalOnProperty(name = "amracare.seed.enabled", havingValue = "true")
@EnableConfigurationProperties(SeedProperties.class)
public class Seeder {
    private static final Logger log = LoggerFactory.getLogger(Seeder.class);
    private static final int BATCH = 500;

    public record Summary(boolean tenantCreated, int patientsBefore, int patientsAdded, int staffLoginsCreated,
                          List<String> patientLoginPhones) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final NumberSeries numbers;
    private final in.amracare.formulary.Formulary formulary;
    private final in.amracare.clinical.LabCatalogue labTests;
    private final in.amracare.pharmacy.StockItems stockItems;
    private final in.amracare.billing.ChargeMaster charges;
    private final SeedProperties props;
    private final Environment env;
    private final RestClient.Builder http;
    private final JsonMapper json;

    Seeder(JdbcClient jdbc, PlatformTransactionManager txManager, NumberSeries numbers, in.amracare.formulary.Formulary formulary,
           in.amracare.clinical.LabCatalogue labTests, in.amracare.pharmacy.StockItems stockItems, in.amracare.billing.ChargeMaster charges,
           SeedProperties props, Environment env, RestClient.Builder http, JsonMapper json) {
        this.charges = charges;
        this.formulary = formulary;
        this.labTests = labTests;
        this.stockItems = stockItems;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.numbers = numbers;
        this.props = props;
        this.env = env;
        this.http = http;
        this.json = json;
    }

    public Summary seed() {
        refuseUnlessMessagesAreFake();
        boolean created = ensureTenant();
        ensureBranches();
        ensureMrnSeries();
        int before = patientCount();
        List<SyntheticPeople.Person> people =
            SyntheticPeople.generate(props.patientCount(), props.seed(), LocalDate.of(2026, 12, 1));
        int added = addPatients(people, before);
        int links = addGuardianLinks();
        log.info("seed: {} guardian links added", links);
        int doctors = addDoctorsAndTimetable();
        log.info("seed: {} doctors added", doctors);
        int appointments = addAppointments();
        log.info("seed: {} appointments added", appointments);
        log.info("seed: {} medicines added (DEV-031 starter list)", formulary.importStarter(DemoHospital.TENANT, "seed").added());
        log.info("seed: {} lab tests added (DEV-033 starter list)", labTests.importStarter(DemoHospital.TENANT, "seed").added());
        log.info("seed: {} stock items added (DEV-034, one per medicine)", stockItems.importFromMedicines(DemoHospital.TENANT, "seed").added());
        log.info("seed: {} stock locations added (DEV-034)", addStockLocations());
        log.info("seed: {} suppliers added (DEV-035)", addSuppliers());
        log.info("seed: {} charges added (DEV-040)", charges.importStarter(DemoHospital.TENANT, "seed").added());
        int staff = 0;
        List<String> patientPhones = List.of();
        if (props.keycloakSet()) {
            var kc = new KeycloakAdmin(http, props.keycloak(), props.realm());
            staff = ensureStaffLogins(kc);
            patientPhones = ensurePatientLogins(kc, people);
        }
        export(people, patientPhones);
        var s = new Summary(created, before, added, staff, patientPhones);
        log.info("seed done: {}", s);
        return s;
    }

    /** The seed writes thousands of made-up mobile numbers: never let a real gateway near them. */
    void refuseUnlessMessagesAreFake() {
        String wa = env.getProperty("amracare.notifications.whatsapp.provider", "fake");
        String sms = env.getProperty("amracare.notifications.sms.provider", "fake");
        if (!"fake".equals(wa) || !"fake".equals(sms))
            throw new IllegalStateException("seed refused: WhatsApp (" + wa + ") and SMS (" + sms + ") must both be 'fake'");
    }

    /** New hospitals can only be added by the owner role (the app role may not insert tenants). */
    private boolean ensureTenant() {
        var owner = new DriverManagerDataSource(env.getRequiredProperty("spring.datasource.url"),
            env.getRequiredProperty("spring.flyway.user"), env.getRequiredProperty("spring.flyway.password"));
        var ownerJdbc = JdbcClient.create(owner);
        Boolean done = new TransactionTemplate(new DataSourceTransactionManager(owner)).execute(st -> {
            TenantScope.apply(ownerJdbc, DemoHospital.TENANT);
            return ownerJdbc.sql("INSERT INTO tenant (id, name, city) VALUES (?, ?, 'Amravati') ON CONFLICT (id) DO NOTHING")
                .params(DemoHospital.TENANT, DemoHospital.TENANT_NAME).update() == 1;
        });
        return Boolean.TRUE.equals(done);
    }

    private void ensureBranches() {
        tx.executeWithoutResult(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            for (var b : DemoHospital.BRANCHES)
                jdbc.sql("INSERT INTO facility (id, tenant_id, name, beds) VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING")
                    .params(b.id(), DemoHospital.TENANT, b.name(), b.beds()).update();
        });
    }

    /** DEV-034: a store and a dispensing counter at each branch, once. */
    private int addStockLocations() {
        return tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            if (jdbc.sql("SELECT count(*) FROM stock_location").query(Integer.class).single() > 0) return 0;
            int n = 0;
            for (UUID f : jdbc.sql("SELECT id FROM facility ORDER BY name").query(UUID.class).list()) {
                for (String[] l : new String[][]{{"Main store", "STORE"}, {"Pharmacy counter", "DISPENSARY"}}) {
                    jdbc.sql("INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (?, ?, ?, ?, ?, now(), 'seed')")
                        .params(Ids.newId(), DemoHospital.TENANT, f, l[0], l[1]).update();
                    n++;
                }
            }
            return n;
        });
    }

    /** DEV-035: two made-up suppliers for demos and tests, once. */
    private int addSuppliers() {
        return tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            if (jdbc.sql("SELECT count(*) FROM supplier").query(Integer.class).single() > 0) return 0;
            for (String[] su : new String[][]{{"Amravati Medical Agencies", "27AAPFU0939F1ZV", "9822000001"}, {"Vidarbha Pharma Distributors", null, "9822000002"}})
                jdbc.sql("INSERT INTO supplier (id, tenant_id, name, gstin, phone, created_at, created_by) VALUES (?, ?, ?, ?, ?, now(), 'seed')")
                    .params(Ids.newId(), DemoHospital.TENANT, su[0], su[1], su[2]).update();
            return 2;
        });
    }

    private void ensureMrnSeries() {
        DemoHospital.SERIES.forEach((branch, series) -> series.forEach((name, prefix) -> {
            try {
                numbers.configure(DemoHospital.TENANT, branch, name, prefix);
            } catch (UserError e) {
                if (!"series-exists".equals(e.code())) throw e;
            }
        }));
    }

    private int patientCount() {
        Integer n = tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            return jdbc.sql("SELECT count(*) FROM patient").query(Integer.class).single();
        });
        return n == null ? 0 : n;
    }

    /** Patients are added in order, so a second run with a bigger count adds only the new ones. */
    private int addPatients(List<SyntheticPeople.Person> people, int already) {
        int added = 0;
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        for (int from = already; from < people.size(); from += BATCH) {
            var batch = people.subList(from, Math.min(from + BATCH, people.size()));
            tx.executeWithoutResult(st -> {
                TenantScope.apply(jdbc, DemoHospital.TENANT);
                for (var p : batch) {
                    String series = p.unknown() ? "mrn-temp" : DemoHospital.MRN_SERIES;
                    String mrn = numbers.next(DemoHospital.TENANT, DemoHospital.MAIN, series, today).toString();
                    boolean estimated = !p.minor() && !p.unknown() && p.index() % 7 == 0;   // EC-05: only the age was known
                    LocalDate birth = estimated || p.unknown() ? LocalDate.of(p.birthDate().getYear(), 1, 1) : p.birthDate();
                    String relation = p.phone() == null ? null : relationFor(p, people);
                    jdbc.sql("""
                        INSERT INTO patient (id, tenant_id, mrn, full_name, phone, allergies, sex, birth_date, birth_date_estimated,
                                             phone_relation, preferred_language, locality, unknown, registered_facility_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .params(Ids.newId(), DemoHospital.TENANT, mrn, p.fullName(), p.phone(), p.allergies().toArray(String[]::new),
                            p.sex().name(), birth, estimated || p.unknown(), relation, p.language(),
                            p.unknown() ? null : DemoHospital.LOCALITIES.get(p.familyId() % DemoHospital.LOCALITIES.size()),
                            p.unknown(), DemoHospital.MAIN)
                        .update();
                }
            });
            added += batch.size();
        }
        return added;
    }

    /**
     * DEV-023 (EC-07): every child with a phone gets a guardian link, with consent recorded, to the adult who owns that
     * number (phone_relation SELF), so the parent's patient-app login shows the children. Plain SQL over what is in
     * the database, so it also works on a database seeded before links existed, and is safe to run again.
     */
    private int addGuardianLinks() {
        return tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            return jdbc.sql("""
                INSERT INTO patient_link (id, tenant_id, patient_id, related_patient_id, name, phone, relation, guardian,
                                          consent_method, identity_checked, consent_at, consent_by, created_by)
                SELECT gen_random_uuid(), c.tenant_id, c.id, g.id, g.full_name, g.phone,
                       CASE g.sex WHEN 'FEMALE' THEN 'MOTHER' WHEN 'MALE' THEN 'FATHER' ELSE 'PARENT' END,
                       true, 'SIGNED_FORM', true, now(), 'seed', 'seed'
                  FROM patient c
                  JOIN LATERAL (SELECT g.* FROM patient g
                                 WHERE g.phone = c.phone AND g.phone_relation = 'SELF' AND NOT g.unknown
                                   AND g.birth_date <= current_date - interval '18 years'
                                 ORDER BY g.mrn LIMIT 1) g ON true
                 WHERE c.phone IS NOT NULL AND NOT c.unknown AND c.birth_date > current_date - interval '18 years'
                   AND NOT EXISTS (SELECT 1 FROM patient_link l WHERE l.patient_id = c.id AND l.guardian)""")
                .update();
        });
    }

    /**
     * DEV-025: the demo doctors and their weekly OPD timetable at both branches (DemoHospital.DOCTORS), plus one week of
     * leave starting a week from the seed day, so the screens have something to show. Added once: skipped when the
     * hospital already has doctors.
     */
    private int addDoctorsAndTimetable() {
        return tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            if (jdbc.sql("SELECT count(*) FROM doctor").query(Integer.class).single() > 0) return 0;
            LocalDate start = LocalDate.of(2026, 1, 1);
            for (var d : DemoHospital.DOCTORS) {
                UUID id = Ids.newId();
                jdbc.sql("INSERT INTO doctor (id, tenant_id, full_name, specialty, qualification, registration_number, slot_minutes) VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(id, DemoHospital.TENANT, d.name(), d.specialty(), d.qualification(), d.registration(), d.slotMinutes()).update();
                for (var r : d.sessions())
                    for (int weekday : r.weekdays())
                        jdbc.sql("""
                            INSERT INTO schedule_rule (id, tenant_id, doctor_id, facility_id, weekday, start_time, end_time,
                                                       slot_minutes, room, valid_from, created_by)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'seed')""")
                            .params(Ids.newId(), DemoHospital.TENANT, id, r.branch(), weekday, r.start(), r.end(), d.slotMinutes(),
                                r.room(), start).update();
                if (d.leaveInDays() != null) {
                    LocalDate from = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(d.leaveInDays());
                    jdbc.sql("""
                        INSERT INTO schedule_exception (id, tenant_id, doctor_id, kind, from_date, to_date, reason, created_by)
                        VALUES (?, ?, ?, 'LEAVE', ?, ?, 'Medical conference (demo)', 'seed')""")
                        .params(Ids.newId(), DemoHospital.TENANT, id, from, from.plusDays(2)).update();
                }
            }
            return DemoHospital.DOCTORS.size();
        });
    }

    /**
     * DEV-026: every third slot of the open sessions in the next three days is booked for an adult patient with a
     * phone, so the Appointments screen has something to show. Added once (skipped when any appointment exists); no
     * messages are sent.
     */
    private int addAppointments() {
        return tx.execute(st -> {
            TenantScope.apply(jdbc, DemoHospital.TENANT);
            if (jdbc.sql("SELECT count(*) FROM appointment").query(Integer.class).single() > 0) return 0;
            LocalDate from = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
            var rules = jdbc.sql("SELECT * FROM schedule_rule").query((rs, n) -> new in.amracare.opd.SessionCalendar.Rule(
                rs.getObject("id", UUID.class), rs.getObject("doctor_id", UUID.class), rs.getObject("facility_id", UUID.class),
                rs.getInt("weekday"), rs.getObject("start_time", java.time.LocalTime.class), rs.getObject("end_time", java.time.LocalTime.class),
                rs.getInt("slot_minutes"), (Integer) rs.getObject("max_patients"), rs.getString("room"),
                rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class))).list();
            var leave = jdbc.sql("SELECT * FROM schedule_exception WHERE kind = 'LEAVE' AND undone_at IS NULL").query((rs, n) ->
                new in.amracare.opd.SessionCalendar.Exception(rs.getObject("id", UUID.class), rs.getObject("doctor_id", UUID.class),
                    in.amracare.opd.SessionCalendar.Kind.LEAVE, rs.getObject("facility_id", UUID.class), null,
                    rs.getObject("from_date", LocalDate.class), rs.getObject("to_date", LocalDate.class), null, null, null, null, null,
                    rs.getString("reason"))).list();
            List<UUID> people = jdbc.sql("""
                SELECT id FROM patient WHERE phone IS NOT NULL AND NOT unknown AND birth_date <= current_date - interval '18 years'
                 ORDER BY mrn LIMIT 400""").query(UUID.class).list();
            var now = java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata"));
            int n = 0, next = 0;
            for (var session : in.amracare.opd.SessionCalendar.expand(rules, leave, from, from.plusDays(2))) {
                if (session.status() != in.amracare.opd.SessionCalendar.Status.OPEN) continue;
                var slots = in.amracare.opd.SessionCalendar.slots(session);
                for (int i = 0; i < slots.size() && next < people.size(); i += 3) {
                    if (slots.get(i).isBefore(now)) continue;
                    jdbc.sql("""
                        INSERT INTO appointment (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, slot_start,
                                                 slot_minutes, source, booked_at, booked_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), 'seed')""")
                        .params(Ids.newId(), DemoHospital.TENANT, session.facilityId(), session.doctorId(), people.get(next++),
                            session.key(), session.date(), slots.get(i), session.slotMinutes(), i % 2 == 0 ? "DESK" : "PHONE")
                        .update();
                    n++;
                }
            }
            return n;
        });
    }

    /** First adult with a number owns it; children's phone is a parent's; other adults share a spouse's. */
    static String relationFor(SyntheticPeople.Person p, List<SyntheticPeople.Person> people) {
        if (p.minor()) return "PARENT";
        var owner = people.stream().filter(o -> p.phone().equals(o.phone()) && !o.minor()).findFirst().orElse(p);
        return owner.index() == p.index() ? "SELF" : "SPOUSE";
    }

    private int ensureStaffLogins(KeycloakAdmin kc) {
        if (props.staffPassword() == null || props.staffPassword().isBlank())
            throw new IllegalStateException("amracare.seed.staff-password must be set to create staff logins");
        int created = 0;
        var branches = DemoHospital.BRANCHES.stream().map(b -> b.id().toString()).toList();
        for (int i = 0; i < DemoHospital.STAFF_ROLES.size(); i++) {
            String role = DemoHospital.STAFF_ROLES.get(i);
            var attrs = Map.of("tenant_id", List.of(DemoHospital.TENANT.toString()), "facility_ids", branches,
                "phone_number", List.of(DemoHospital.staffPhone(i)));
            if (kc.ensureUser("demo." + role, "Demo", Character.toUpperCase(role.charAt(0)) + role.substring(1), attrs,
                props.staffPassword(), role)) created++;
            if (role.equals("platform-ops")) continue;                       // AmraCare's own, not the hospital's staff
            String userId = kc.userId("demo." + role).orElseThrow();
            String phone = DemoHospital.staffPhone(i);
            tx.executeWithoutResult(st -> {                                  // DEV-021: the Staff screen lists the demo logins
                TenantScope.apply(jdbc, DemoHospital.TENANT);
                jdbc.sql("""
                        INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name, joined_at)
                        VALUES (?, ?, ?, ?, ?, ?, CAST(? AS text[]), CAST(? AS uuid[]), 'ACTIVE', now(), 'seed', 'Seed', now())
                        ON CONFLICT (username) DO NOTHING""")
                    .params(UUID.randomUUID(), DemoHospital.TENANT, userId, "demo." + role, "Demo " + Character.toUpperCase(role.charAt(0)) + role.substring(1),
                        phone, "{" + role + "}", "{" + String.join(",", branches) + "}").update();
            });
        }
        return created;
    }

    /** Patient-app logins for a few adults with their own number (Keycloak refuses numbers shared by two logins). */
    private List<String> ensurePatientLogins(KeycloakAdmin kc, List<SyntheticPeople.Person> people) {
        Map<String, Long> perPhone = new HashMap<>();
        people.stream().filter(p -> p.phone() != null).forEach(p -> perPhone.merge(p.phone(), 1L, Long::sum));
        List<String> phones = new ArrayList<>();
        for (var p : people) {
            if (phones.size() >= props.patientLoginCount()) break;
            if (p.minor() || p.unknown() || p.phone() == null || p.script() != SyntheticPeople.Script.LATIN
                || perPhone.get(p.phone()) != 1) continue;
            String[] parts = p.fullName().split(" ", 2);
            kc.ensureUser("patient." + p.phone().substring(1), parts[0], parts[1],
                Map.of("phone_number", List.of(p.phone())), null, "patient");
            phones.add(p.phone());
        }
        return phones;
    }

    private void export(List<SyntheticPeople.Person> people, List<String> patientPhones) {
        if (props.exportPath() == null || props.exportPath().isBlank()) return;
        try {
            Path path = Path.of(props.exportPath());
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            var doc = new LinkedHashMap<String, Object>();
            doc.put("tenantId", DemoHospital.TENANT);
            doc.put("branches", DemoHospital.BRANCHES);
            doc.put("staffLogins", DemoHospital.STAFF_ROLES.stream().map(r -> "demo." + r).toList());
            doc.put("staffPhones", java.util.stream.IntStream.range(0, DemoHospital.STAFF_ROLES.size()).mapToObj(DemoHospital::staffPhone).toList());
            doc.put("patientLoginPhones", patientPhones);
            doc.put("people", people);
            Files.writeString(path, json.writerWithDefaultPrettyPrinter().writeValueAsString(doc));
            log.info("seed: wrote {} people to {}", people.size(), path);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("could not write the seed export", e);
        }
    }
}
