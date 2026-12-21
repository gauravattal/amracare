package in.amracare.devdata;

import java.util.List;
import java.util.UUID;

/** The made-up hospital the seed creates. Fixed ids so tests and Keycloak users can refer to it. */
public final class DemoHospital {
    private DemoHospital() {}

    public static final UUID TENANT = UUID.fromString("0193b7a0-0000-7000-8000-0000000d0001");
    public static final String TENANT_NAME = "Shree Sai Hospital (demo)";
    public static final UUID MAIN = UUID.fromString("0193b7a0-0000-7000-8000-0000000d00f1");
    public static final UUID BADNERA = UUID.fromString("0193b7a0-0000-7000-8000-0000000d00f2");
    public static final List<Branch> BRANCHES = List.of(
        new Branch(MAIN, "Main hospital, Rajapeth", 60),
        new Branch(BADNERA, "Badnera clinic", 0));
    /** Patient numbers (MRN) come from this series at the main branch, e.g. SSH1/2026-27/000123. */
    public static final String MRN_SERIES = "mrn";
    public static final String MRN_PREFIX = "SSH1";
    /** Per branch: patient numbers ("mrn") and temporary numbers for unknown patients ("mrn-temp"), as DEV-022 uses them. */
    public static final java.util.Map<UUID, java.util.Map<String, String>> SERIES = java.util.Map.of(
        MAIN, java.util.Map.of("mrn", "SSH1", "mrn-temp", "TMP1"),
        BADNERA, java.util.Map.of("mrn", "SSH2", "mrn-temp", "TMP2"));
    /** Areas of Amravati and nearby villages, given to families in turn. */
    public static final List<String> LOCALITIES = List.of("Rajapeth", "Badnera", "Camp", "Sai Nagar", "Gadge Nagar",
        "Navsari", "Wadali", "Dastur Nagar", "Rathi Nagar", "Shegaon Naka", "Bhatkuli", "Nandgaon Peth", "Walgaon", "Achalpur");

    public record Branch(UUID id, String name, int beds) {}

    /** One login per staff role, demo.<role>, phone +9170001000NN; all work at both branches. demo.platform-ops is
     *  an AmraCare support engineer for trying the support console (DEV-048): it sees the hospital only with a code
     *  from demo.owner, like any support engineer. */
    public static final List<String> STAFF_ROLES =
        List.of("reception", "doctor", "nurse", "pharmacist", "billing", "admin", "owner", "platform-ops");

    public static String staffPhone(int i) { return "+917000100%03d".formatted(i + 1); }

    /** DEV-025 demo doctors: weekly sessions per branch (ISO weekdays), and leave a few days after the seed day. */
    public record DemoDoctor(String name, String specialty, String qualification, String registration, int slotMinutes,
                             List<DemoSession> sessions, Integer leaveInDays) {}
    public record DemoSession(UUID branch, List<Integer> weekdays, java.time.LocalTime start, java.time.LocalTime end, String room) {}

    private static java.time.LocalTime at(int h, int m) { return java.time.LocalTime.of(h, m); }
    private static final List<Integer> MON_SAT = List.of(1, 2, 3, 4, 5, 6);

    public static final List<DemoDoctor> DOCTORS = List.of(
        new DemoDoctor("Dr. Anjali Deshmukh", "General Medicine", "MBBS, MD (Medicine)", "MMC-2009-04512", 10, List.of(
            new DemoSession(MAIN, MON_SAT, at(10, 0), at(13, 0), "OPD 1"),
            new DemoSession(BADNERA, List.of(1, 3, 5), at(17, 0), at(19, 0), "Room 2")), null),
        new DemoDoctor("Dr. Rahul Wankhade", "Paediatrics", "MBBS, DCH", "MMC-2012-11873", 10, List.of(
            new DemoSession(MAIN, MON_SAT, at(11, 0), at(14, 0), "OPD 2")), null),
        new DemoDoctor("Dr. Sneha Kale", "Obstetrics and Gynaecology", "MBBS, MS (OBGY)", "MMC-2010-07734", 15, List.of(
            new DemoSession(MAIN, List.of(2, 4, 6), at(16, 0), at(19, 0), "OPD 3")), 7),
        new DemoDoctor("Dr. Prashant Bhoyar", "Orthopaedics", "MBBS, MS (Ortho)", "MMC-2008-02291", 15, List.of(
            new DemoSession(MAIN, List.of(1, 3, 5), at(17, 0), at(20, 0), "OPD 4"),
            new DemoSession(BADNERA, List.of(6), at(10, 0), at(13, 0), "Room 1")), null),
        new DemoDoctor("Dr. Imran Shaikh", "General Medicine (night clinic)", "MBBS", "MMC-2015-16420", 10, List.of(
            new DemoSession(MAIN, MON_SAT, at(21, 0), at(1, 0), "Casualty OPD")), null));
}
