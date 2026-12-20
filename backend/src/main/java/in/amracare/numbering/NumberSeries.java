package in.amracare.numbering;

import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Hands out gap-free numbers. See V3__number_series.sql for how gap-freeness is guaranteed.
 *
 * Callers (billing, ipd, claims) call next(...) inside the same transaction that saves the document:
 *
 *   @Transactional
 *   Bill create(...) {
 *       DocumentNumber no = numbers.next(tenantId, facilityId, "bill", billDate);
 *       ... INSERT INTO bill (..., number) VALUES (..., no.toString()) ...
 *   }
 *
 * Permission checks (who may set up series) belong to the caller; this service only enforces the data rules.
 */
@Service
public class NumberSeries {
    /** Series names: lower-case word, optionally ":" and a 1-2 character device code for offline counters. */
    static final Pattern SERIES = Pattern.compile("[a-z][a-z-]{0,23}(:[A-Z0-9]{1,2})?");

    private final JdbcClient jdbc;

    public NumberSeries(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** Sets up a series for a branch, e.g. configure(t, f, "bill", "AMR1"). A prefix can be used once per branch. */
    @Transactional
    public void configure(UUID tenantId, UUID facilityId, String series, String prefix) {
        if (series == null || !SERIES.matcher(series).matches()) throw new UserError("bad-series-name", "Series names are lower-case words, like bill or receipt.");
        if (prefix == null || !DocumentNumber.PREFIX.matcher(prefix).matches()) throw new UserError("bad-prefix", "A prefix is 1 to 4 capital letters or digits, like AMR1.");
        TenantScope.apply(jdbc, tenantId);
        try {
            int n = jdbc.sql("""
                    INSERT INTO number_series_config (tenant_id, facility_id, series, prefix) VALUES (?, ?, ?, ?)
                    ON CONFLICT (tenant_id, facility_id, series) DO NOTHING""")
                .params(tenantId, facilityId, series, prefix).update();
            if (n == 0) throw new UserError("series-exists", "This branch already has a " + series + " series. Its prefix cannot be changed once numbers may have been printed.");
        } catch (DuplicateKeyException e) {
            throw new UserError("prefix-in-use", "Prefix " + prefix + " is already used by another series at this branch.");
        }
    }

    /**
     * Sets up a series with a default prefix if the branch has none yet, inside the caller's transaction, and never
     * fails when it is already there (DEV-035: GRN and purchase-order numbers work before an admin sets them up).
     * If another series of the branch already uses the prefix, nothing is set up and {@link #next} says so.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ensure(UUID tenantId, UUID facilityId, String series, String defaultPrefix) {
        if (!SERIES.matcher(series).matches() || !DocumentNumber.PREFIX.matcher(defaultPrefix).matches()) throw new IllegalArgumentException(series);
        TenantScope.apply(jdbc, tenantId);
        jdbc.sql("""
                INSERT INTO number_series_config (tenant_id, facility_id, series, prefix)
                SELECT ?, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM number_series_config WHERE tenant_id = ? AND facility_id = ? AND prefix = ?)
                ON CONFLICT (tenant_id, facility_id, series) DO NOTHING""")
            .params(tenantId, facilityId, series, defaultPrefix, tenantId, facilityId, defaultPrefix).update();
    }

    /**
     * The next number for this branch and series, in the financial year of documentDate (India time).
     * Must run inside the caller's transaction (MANDATORY), so the number is given back if the document is not saved.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DocumentNumber next(UUID tenantId, UUID facilityId, String series, LocalDate documentDate) {
        TenantScope.apply(jdbc, tenantId);
        String prefix = jdbc.sql("SELECT prefix FROM number_series_config WHERE tenant_id = ? AND facility_id = ? AND series = ?")
            .params(tenantId, facilityId, series).query(String.class).optional()
            .orElseThrow(() -> new UserError("series-not-set-up", "The " + series + " number series is not set up for this branch. Ask your admin to set it up."));
        String fy = in.amracare.shared.IstClock.financialYear(documentDate);
        long value;
        try {
            value = jdbc.sql("""
                INSERT INTO number_series (tenant_id, facility_id, series, financial_year, last_value) VALUES (?, ?, ?, ?, 1)
                ON CONFLICT (tenant_id, facility_id, series, financial_year)
                DO UPDATE SET last_value = number_series.last_value + 1, updated_at = now()
                RETURNING last_value""")
            .params(tenantId, facilityId, series, fy).query(Long.class).single();
        } catch (org.springframework.dao.DataIntegrityViolationException e) {   // last_value would pass 999999
            throw new UserError("series-full", "The " + series + " series has used all 999999 numbers for " + fy + ". Set up a new series with a new prefix.");
        }
        return new DocumentNumber(prefix, fy, value);
    }

    /** DEV-043: the last number given in this series and financial year (0 when none yet), without giving one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long current(UUID tenantId, UUID facilityId, String series, LocalDate documentDate) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT last_value FROM number_series WHERE tenant_id = ? AND facility_id = ? AND series = ? AND financial_year = ?")
            .params(tenantId, facilityId, series, in.amracare.shared.IstClock.financialYear(documentDate)).query(Long.class).optional().orElse(0L);
    }
}
