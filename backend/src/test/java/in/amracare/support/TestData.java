package in.amracare.support;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

/** Fixed hospitals and branches for database tests, inserted once per database as the owner role. */
public final class TestData {
    public static final UUID TENANT_A = UUID.fromString("0193b7a0-0000-7000-8000-00000000000a");
    public static final UUID TENANT_B = UUID.fromString("0193b7a0-0000-7000-8000-00000000000b");
    public static final UUID FACILITY_A = UUID.fromString("0193b7a0-0000-7000-8000-0000000000f1");
    public static final UUID FACILITY_B = UUID.fromString("0193b7a0-0000-7000-8000-0000000000f2");
    /** A second branch of Hospital A (DEV-025); tokens of users named "two-…" have both branches. */
    public static final UUID FACILITY_A2 = UUID.fromString("0193b7a0-0000-7000-8000-0000000000f3");
    private static boolean done;

    private TestData() {}

    /** Call after Flyway has run (e.g. from a test's @BeforeEach). Safe to call repeatedly. */
    public static synchronized void ensureSeeded() {
        if (done) return;
        var owner = JdbcClient.create(new DriverManagerDataSource(DatabaseIT.jdbcUrl(), "amracare_owner", "amracare"));
        // New tenants need FORCE row-level security off for a moment; see handbook 7.3.
        owner.sql("ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY").update();
        owner.sql("INSERT INTO tenant (id, name) VALUES (?, 'Hospital A'), (?, 'Clinic B') ON CONFLICT DO NOTHING").params(TENANT_A, TENANT_B).update();
        owner.sql("ALTER TABLE tenant FORCE ROW LEVEL SECURITY").update();
        owner.sql("ALTER TABLE facility NO FORCE ROW LEVEL SECURITY").update();
        owner.sql("INSERT INTO facility (id, tenant_id, name) VALUES (?, ?, 'Main'), (?, ?, 'Main'), (?, ?, 'Second') ON CONFLICT DO NOTHING")
            .params(FACILITY_A, TENANT_A, FACILITY_B, TENANT_B, FACILITY_A2, TENANT_A).update();
        owner.sql("ALTER TABLE facility FORCE ROW LEVEL SECURITY").update();
        done = true;
    }

    /**
     * DEV-026A: what this hospital sends to patients without the app (NONE, SMS, WHATSAPP_SMS). Tests that expect
     * WhatsApp or SMS set it, because the default (no row) is NONE.
     */
    public static void messageFallback(org.springframework.transaction.support.TransactionTemplate tx, JdbcClient jdbc, UUID tenant, String fallback) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(tenant.toString()).query(String.class).single();
            jdbc.sql("""
                INSERT INTO notification_setting (tenant_id, fallback, updated_by) VALUES (?, ?, 'test')
                ON CONFLICT (tenant_id) DO UPDATE SET fallback = excluded.fallback""").params(tenant, fallback).update();
        });
    }
}
