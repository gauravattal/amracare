package in.amracare.billing;

import in.amracare.audit.AuditLog;
import in.amracare.billing.BillingDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.Ids;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * DEV-040 the charge master (handbook 9w): what the hospital charges for, with a price that includes GST and a tax
 * category (EC-45). Admins and owners (SETTINGS_MANAGE) keep it; anyone who bills reads it. Items are switched off,
 * never deleted. A price change applies to new bill lines only.
 */
@Service
public class ChargeMaster {
    record Starter(String code, String name, Kind kind, String price, TaxCategory tax, String sac) {}
    static final List<Starter> STARTER = List.of(
        new Starter("OPD-CONSULT", "OPD consultation", Kind.CONSULTATION, "300", TaxCategory.EXEMPT, "999312"),
        new Starter("OPD-FOLLOWUP", "Follow-up consultation", Kind.CONSULTATION, "200", TaxCategory.EXEMPT, "999312"),
        new Starter("PROC-DRESSING", "Dressing", Kind.PROCEDURE, "150", TaxCategory.EXEMPT, "999312"),
        new Starter("PROC-INJECTION", "Injection charge", Kind.PROCEDURE, "50", TaxCategory.EXEMPT, "999312"),
        new Starter("PROC-ECG", "ECG", Kind.PROCEDURE, "250", TaxCategory.EXEMPT, "999316"),
        new Starter("LAB-CBC", "Complete blood count (CBC)", Kind.LAB, "250", TaxCategory.EXEMPT, "999316"),
        new Starter("LAB-RBS", "Random blood sugar", Kind.LAB, "80", TaxCategory.EXEMPT, "999316"),
        new Starter("OTH-CERT", "Medical certificate", Kind.OTHER, "100", TaxCategory.EXEMPT, "999312"),
        new Starter("OTH-COPY", "Copy of medical records (per page)", Kind.OTHER, "10", TaxCategory.GST_18, "998439"),
        new Starter("OTH-FILE", "Patient file folder", Kind.OTHER, "30", TaxCategory.GST_12, "4820"));

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    ChargeMaster(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    @Transactional
    public List<ChargeItem> search(CurrentUser user, UUID branch, String q, boolean includeInactive) {
        if (!Access.can(user, Permission.BILL_CREATE, branch)) Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String like = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT)) + "%";
        return jdbc.sql("SELECT * FROM charge_item WHERE (lower(name) LIKE ? OR lower(code) LIKE ?) AND (? OR active) ORDER BY kind, lower(name) LIMIT 200")
            .params(like, like, includeInactive).query((rs, n) -> item(rs)).list();
    }

    @Transactional
    public ChargeItem create(CurrentUser user, UUID branch, ChargeInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO charge_item (id, tenant_id, code, name, kind, price_paise, tax_category, sac_code, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), in.code().toUpperCase(Locale.ROOT), in.name().strip(), in.kind().name(), Money.parse(in.price()).paise(),
                    in.taxCategory().name(), blank(in.sacCode()), now(), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("charge-exists", "A charge with this code or name already exists.");
        }
        audit.record("billing.charge_added", "charge_item", id, branch, Map.of("code", in.code().toUpperCase(Locale.ROOT), "price", in.price()));
        return get(id);
    }

    @Transactional
    public ChargeItem update(CurrentUser user, UUID branch, UUID id, ChargeInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        ChargeItem old = get(id);
        if (!old.code().equals(in.code().toUpperCase(Locale.ROOT))) throw new UserError("charge-code-fixed", "A charge's code cannot change.");
        if (in.version() == null) throw new UserError("charge-changed", "Reload and try again.");
        int n;
        try {
            n = jdbc.sql("""
                    UPDATE charge_item SET name = ?, kind = ?, price_paise = ?, tax_category = ?, sac_code = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ?
                     WHERE id = ? AND version = ?""")
                .params(in.name().strip(), in.kind().name(), Money.parse(in.price()).paise(), in.taxCategory().name(), blank(in.sacCode()),
                    in.active() == null || in.active(), now(), user.userId(), id, in.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("charge-exists", "A charge with this name already exists.");
        }
        if (n == 0) throw new UserError("charge-changed", "Someone else changed this charge. Reload and try again.");
        audit.record("billing.charge_changed", "charge_item", id, branch, Map.of("code", old.code(), "oldPrice", old.price(), "price", in.price()));
        return get(id);
    }

    @Transactional
    public StarterResult addStarter(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        StarterResult r = importStarter(user.tenantId(), user.userId());
        audit.record("billing.starter_added", "tenant", user.tenantId(), branch, Map.of("added", r.added()));
        return r;
    }

    /** Seed and onboarding: the starter charges that are not there yet (by code). No permission check. */
    @Transactional
    public StarterResult importStarter(UUID tenant, String by) {
        TenantScope.apply(jdbc, tenant);
        int added = 0;
        for (Starter s : STARTER)
            added += jdbc.sql("""
                INSERT INTO charge_item (id, tenant_id, code, name, kind, price_paise, tax_category, sac_code, created_at, created_by)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM charge_item WHERE tenant_id = ? AND (code = ? OR lower(name) = lower(?)))""")
                .params(Ids.newId(), tenant, s.code(), s.name(), s.kind().name(), Money.parse(s.price()).paise(), s.tax().name(), s.sac(), now(), by,
                    tenant, s.code(), s.name()).update();
        return new StarterResult(added, STARTER.size() - added);
    }

    ChargeItem get(UUID id) {
        return jdbc.sql("SELECT * FROM charge_item WHERE id = ?").param(id).query((rs, n) -> item(rs)).optional()
            .orElseThrow(() -> new UserError("charge-not-found", "That charge was not found."));
    }

    private static ChargeItem item(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ChargeItem(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), Kind.valueOf(rs.getString("kind")),
            Bills.rupees(rs.getLong("price_paise")), TaxCategory.valueOf(rs.getString("tax_category")), rs.getString("sac_code"), rs.getBoolean("active"),
            rs.getInt("version"));
    }

    static BigDecimal rateOf(String category) { return TaxCategory.valueOf(category).rate(); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
