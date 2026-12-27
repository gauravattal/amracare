package in.amracare.claims;

import in.amracare.claims.ClaimTrackerDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.IstClock;
import in.amracare.tenancy.TenantScope;
import in.amracare.shared.UserError;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-074 receivables by payer and age (handbook 9ay). As of a date: every claim made by then, with only the events that
 * happened by then, through {@link ClaimState} (the same arithmetic as the claim screen), so the totals are what the claims'
 * events say. Age counts from the day the claim was first sent; claims not yet sent are their own column.
 * CLAIM_MANAGE or REPORTS_VIEW.
 */
@Service
public class Receivables {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final JdbcClient jdbc;
    private final Clock clock;

    Receivables(JdbcClient jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    record Head(UUID id, UUID payerId, String payerName, String patientName, String billNumber, long claimed) {}

    @Transactional(readOnly = true)
    public ClaimTrackerDtos.Receivables report(CurrentUser user, UUID branch, LocalDate asOf) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch)) Access.require(user, Permission.REPORTS_VIEW, branch);
        LocalDate today = new IstClock(clock).today();
        LocalDate on = asOf == null ? today : asOf;
        if (on.isAfter(today)) throw new UserError("date-in-future", "The report's date cannot be in the future.");
        TenantScope.apply(jdbc, user.tenantId());
        // made by the end of that day in IST
        var end = on.plusDays(1).atStartOfDay(IST).toInstant();
        Map<UUID, Head> heads = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT c.id, c.payer_id, y.name, p.full_name, b.number, c.claimed_paise
                  FROM claim c JOIN payer y ON y.id = c.payer_id JOIN patient p ON p.id = c.patient_id JOIN bill b ON b.id = c.bill_id
                 WHERE c.facility_id = ? AND c.created_at < ?
                 ORDER BY y.name, c.created_at""").params(branch, java.sql.Timestamp.from(end))
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6)))
            .list().forEach(h -> heads.put(h.id(), h));
        Map<UUID, List<ClaimState.D>> ded = new HashMap<>();
        jdbc.sql("""
                SELECT d.event_id, d.reason, d.amount_paise FROM claim_deduction d JOIN claim_event e ON e.id = d.event_id JOIN claim c ON c.id = e.claim_id
                 WHERE c.facility_id = ? AND e.occurred_on <= ?""").params(branch, on)
            .query(rs -> { ded.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                .add(new ClaimState.D(DeductionReason.valueOf(rs.getString(2)), rs.getLong(3))); });
        Map<UUID, List<ClaimState.E>> events = new HashMap<>();
        Map<UUID, LocalDate> sent = new HashMap<>();
        Map<UUID, String> numbers = new HashMap<>();
        jdbc.sql("""
                SELECT e.claim_id, e.id, e.kind, e.amount_paise, e.claim_number, e.due_on, e.answers, e.occurred_on
                  FROM claim_event e JOIN claim c ON c.id = e.claim_id
                 WHERE c.facility_id = ? AND e.occurred_on <= ? ORDER BY e.claim_id, e.seq""").params(branch, on)
            .query(rs -> {
                UUID claim = rs.getObject(1, UUID.class), id = rs.getObject(2, UUID.class);
                EventKind kind = EventKind.valueOf(rs.getString(3));
                long a = rs.getLong(4);
                Long amount = rs.wasNull() ? null : a;
                events.computeIfAbsent(claim, k -> new ArrayList<>()).add(new ClaimState.E(id, kind, amount, rs.getString(5),
                    rs.getObject(6, LocalDate.class), rs.getObject(7, UUID.class), ded.getOrDefault(id, List.of())));
                if (kind == EventKind.SUBMITTED) { sent.putIfAbsent(claim, rs.getObject(8, LocalDate.class)); numbers.putIfAbsent(claim, rs.getString(5)); }
            });

        Map<UUID, long[]> byPayer = new LinkedHashMap<>();   // [claims, NOT_SENT, D0_30, D31_60, D61_90, D91_180, OVER_180]
        Map<UUID, String> payerNames = new HashMap<>();
        long[] total = new long[7];
        List<ReceivableClaim> claims = new ArrayList<>();
        for (Head h : heads.values()) {
            ClaimState s = ClaimState.of(h.claimed(), events.getOrDefault(h.id(), List.of()));
            if (s.outstanding() <= 0) continue;
            LocalDate from = sent.get(h.id());
            Integer age = from == null ? null : (int) ChronoUnit.DAYS.between(from, on);
            AgeBucket bucket = bucket(age);
            long[] row = byPayer.computeIfAbsent(h.payerId(), k -> new long[7]);
            payerNames.put(h.payerId(), h.payerName());
            row[0]++; row[1 + bucket.ordinal()] += s.outstanding();
            total[0]++; total[1 + bucket.ordinal()] += s.outstanding();
            claims.add(new ReceivableClaim(h.id(), h.payerName(), h.patientName(), h.billNumber(), numbers.get(h.id()), from, age, bucket, s.status(),
                ClaimTracker.rupees(s.outstanding())));
        }
        claims.sort(Comparator.comparing((ReceivableClaim c) -> c.ageDays() == null ? -1 : c.ageDays()).reversed()
            .thenComparing(ReceivableClaim::payerName).thenComparing(ReceivableClaim::billNumber));
        List<ReceivableRow> payers = new ArrayList<>();
        byPayer.entrySet().stream()   // the largest debt first
            .sorted(Comparator.comparingLong((Map.Entry<UUID, long[]> e) -> -sum(e.getValue())).thenComparing(e -> payerNames.get(e.getKey())))
            .forEach(e -> payers.add(row(e.getKey(), payerNames.get(e.getKey()), e.getValue())));
        return new ClaimTrackerDtos.Receivables(on, payers, row(null, "Total", total), claims);
    }

    static AgeBucket bucket(Integer age) {
        if (age == null) return AgeBucket.NOT_SENT;
        if (age <= 30) return AgeBucket.D0_30;
        if (age <= 60) return AgeBucket.D31_60;
        if (age <= 90) return AgeBucket.D61_90;
        if (age <= 180) return AgeBucket.D91_180;
        return AgeBucket.OVER_180;
    }

    private static long sum(long[] r) { return r[1] + r[2] + r[3] + r[4] + r[5] + r[6]; }

    private static ReceivableRow row(UUID payer, String name, long[] r) {
        long sum = sum(r);
        return new ReceivableRow(payer, name, (int) r[0], ClaimTracker.rupees(r[1]), ClaimTracker.rupees(r[2]), ClaimTracker.rupees(r[3]),
            ClaimTracker.rupees(r[4]), ClaimTracker.rupees(r[5]), ClaimTracker.rupees(r[6]), ClaimTracker.rupees(sum));
    }
}
