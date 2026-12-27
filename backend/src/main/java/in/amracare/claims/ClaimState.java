package in.amracare.claims;

import in.amracare.claims.ClaimTrackerDtos.ClaimStatus;
import in.amracare.claims.ClaimTrackerDtos.DeductionReason;
import in.amracare.claims.ClaimTrackerDtos.EventKind;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DEV-073 where a claim stands, worked out from its insert-only events (pure; handbook 9ax).
 * <ul>
 *   <li>claimed: the payer's share, or the last enhancement's new total;</li>
 *   <li>outstanding: claimed less what the payer paid, the TDS it kept, what was moved to the patient and what was
 *       written off (approved); other deductions stay outstanding until moved to the patient or written off;</li>
 *   <li>status: TO_SUBMIT before submission; REJECTED after a rejection not yet appealed (CLOSED once nothing is
 *       outstanding); QUERY while a query is open; PARTLY_SETTLED after a settlement with something outstanding;
 *       CLOSED when nothing is; SUBMITTED otherwise.</li>
 * </ul>
 */
record ClaimState(ClaimStatus status, long claimed, long paid, long tds, long deducted, long toPatient, long writtenOff, long outstanding,
                  long writeOffWaiting, UUID writeOffAsk, UUID openQuery, LocalDate openQueryDue, String claimNumber, boolean settledAny) {

    record E(UUID id, EventKind kind, Long amount, String claimNumber, LocalDate dueOn, UUID answers, List<D> deductions) {}

    record D(DeductionReason reason, long amount) {}

    static ClaimState of(long initialClaim, List<E> events) {
        long claimed = initialClaim, paid = 0, tds = 0, deducted = 0, toPatient = 0, writtenOff = 0;
        boolean submitted = false, rejected = false, settled = false;
        UUID openQuery = null, ask = null;
        LocalDate due = null;
        long askAmount = 0;
        String number = null;
        for (E e : events) {
            switch (e.kind()) {
                case SUBMITTED -> { submitted = true; number = e.claimNumber(); }
                case QUERY -> { openQuery = e.id(); due = e.dueOn(); }
                case QUERY_ANSWERED -> { if (e.answers().equals(openQuery)) { openQuery = null; due = null; } }
                case ENHANCED -> claimed = e.amount();
                case SETTLED -> {
                    settled = true;
                    paid += e.amount();
                    for (D d : e.deductions()) if (d.reason() == DeductionReason.TDS) tds += d.amount(); else deducted += d.amount();
                }
                case REJECTED -> { rejected = true; openQuery = null; due = null; }
                case APPEALED -> rejected = false;
                case TO_PATIENT -> toPatient += e.amount();
                case WRITE_OFF_ASKED -> { ask = e.id(); askAmount = e.amount(); }
                case WRITE_OFF_APPROVED -> { if (e.answers().equals(ask)) { writtenOff += askAmount; ask = null; askAmount = 0; } }
                case WRITE_OFF_REFUSED -> { if (e.answers().equals(ask)) { ask = null; askAmount = 0; } }
            }
        }
        long outstanding = claimed - paid - tds - toPatient - writtenOff;
        ClaimStatus status;
        if (!submitted) status = ClaimStatus.TO_SUBMIT;
        else if (outstanding <= 0 && (settled || rejected || toPatient + writtenOff > 0)) status = ClaimStatus.CLOSED;
        else if (rejected) status = ClaimStatus.REJECTED;
        else if (openQuery != null) status = ClaimStatus.QUERY;
        else if (settled) status = ClaimStatus.PARTLY_SETTLED;
        else status = ClaimStatus.SUBMITTED;
        return new ClaimState(status, claimed, paid, tds, deducted, toPatient, writtenOff, outstanding, askAmount, ask, openQuery, due, number, settled);
    }
}
