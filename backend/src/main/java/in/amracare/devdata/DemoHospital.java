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

    /** One login per staff role, demo.<role>, phone +9170001000NN; all work at both branches. */
    public static final List<String> STAFF_ROLES =
        List.of("reception", "doctor", "nurse", "pharmacist", "billing", "admin", "owner");

    public static String staffPhone(int i) { return "+917000100%03d".formatted(i + 1); }
}
