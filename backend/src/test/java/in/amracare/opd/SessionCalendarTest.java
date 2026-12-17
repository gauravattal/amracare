package in.amracare.opd;

import in.amracare.opd.SessionCalendar.*;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-025 session rules without a database (handbook 9h). 2027-01-04 is a Monday. */
class SessionCalendarTest {
    static final UUID DOC = UUID.randomUUID(), OTHER_DOC = UUID.randomUUID(), MAIN = UUID.randomUUID(), BADNERA = UUID.randomUUID();
    static final LocalDate MON = LocalDate.of(2027, 1, 4);

    static Rule rule(int weekday, String start, String end, UUID branch) {
        return new Rule(UUID.randomUUID(), DOC, branch, weekday, LocalTime.parse(start), LocalTime.parse(end), 10, null, "OPD 1",
            LocalDate.of(2026, 1, 1), null);
    }
    static SessionCalendar.Exception ex(Kind kind, UUID rule, LocalDate from, LocalDate to, String start, String end, UUID branch) {
        return new SessionCalendar.Exception(UUID.randomUUID(), DOC, kind, branch, rule, from, to,
            start == null ? null : LocalTime.parse(start), end == null ? null : LocalTime.parse(end), start == null ? null : 15,
            null, null, kind + " reason");
    }

    @Test void weeklyRuleMakesSessionsOnItsWeekdayWithSlots() {
        var r = rule(1, "10:00", "13:00", MAIN);
        var s = SessionCalendar.expand(List.of(r), List.of(), MON, MON.plusDays(13));
        assertThat(s).extracting(Session::date).containsExactly(MON, MON.plusDays(7));
        assertThat(s.get(0).key()).isEqualTo("R:" + r.id() + ":2027-01-04");
        var slots = SessionCalendar.slots(s.get(0));
        assertThat(slots).hasSize(18);
        assertThat(slots.get(0)).isEqualTo(MON.atTime(10, 0));
        assertThat(slots.get(17)).isEqualTo(MON.atTime(12, 50));
    }

    @Test void validityDatesAreRespected() {
        var r = new Rule(UUID.randomUUID(), DOC, MAIN, 1, LocalTime.of(10, 0), LocalTime.of(12, 0), 10, null, null,
            MON.plusDays(7), MON.plusDays(13));
        assertThat(SessionCalendar.expand(List.of(r), List.of(), MON, MON.plusDays(27))).extracting(Session::date).containsExactly(MON.plusDays(7));
        var withdrawn = new Rule(r.id(), DOC, MAIN, 1, r.start(), r.end(), 10, null, null, MON, MON.minusDays(1));
        assertThat(SessionCalendar.expand(List.of(withdrawn), List.of(), MON, MON.plusDays(6))).isEmpty();
    }

    @Test void ec16_nightClinicEndsTheNextDayButBelongsToItsStartDay() {
        var r = rule(1, "21:00", "01:00", MAIN);
        var s = SessionCalendar.expand(List.of(r), List.of(), MON, MON).get(0);
        assertThat(s.date()).isEqualTo(MON);
        assertThat(s.end()).isEqualTo(MON.plusDays(1).atTime(1, 0));
        assertThat(SessionCalendar.slots(s)).hasSize(24).last().isEqualTo(MON.plusDays(1).atTime(0, 50));
        assertThat(SessionCalendar.expand(List.of(r), List.of(), MON.plusDays(1), MON.plusDays(1))).isEmpty();   // Tuesday: none
    }

    @Test void leaveTakesAwayEveryBranchOrOne() {
        var main = rule(1, "10:00", "13:00", MAIN);
        var badnera = rule(1, "17:00", "19:00", BADNERA);
        var everywhere = ex(Kind.LEAVE, null, MON, MON.plusDays(2), null, null, null);
        var s = SessionCalendar.expand(List.of(main, badnera), List.of(everywhere), MON, MON);
        assertThat(s).extracting(Session::status).containsOnly(Status.ON_LEAVE);
        assertThat(s).allSatisfy(x -> assertThat(x.reason()).isEqualTo("LEAVE reason"));
        assertThat(SessionCalendar.slots(s.get(0))).isNotEmpty();   // slots exist; the service shows none for closed sessions

        var onlyBadnera = ex(Kind.LEAVE, null, MON, MON, null, null, BADNERA);
        var s2 = SessionCalendar.expand(List.of(main, badnera), List.of(onlyBadnera), MON, MON);
        assertThat(s2).extracting(Session::facilityId, Session::status)
            .containsExactly(org.assertj.core.groups.Tuple.tuple(MAIN, Status.OPEN), org.assertj.core.groups.Tuple.tuple(BADNERA, Status.ON_LEAVE));
        // another doctor's leave changes nothing
        var others = new SessionCalendar.Exception(UUID.randomUUID(), OTHER_DOC, Kind.LEAVE, null, null, MON, MON, null, null, null, null, null, "x");
        assertThat(SessionCalendar.expand(List.of(main), List.of(others), MON, MON).get(0).status()).isEqualTo(Status.OPEN);
    }

    @Test void cancelChangeAndExtraAffectOnlyTheirDay() {
        var r = rule(1, "10:00", "13:00", MAIN);
        var cancel = ex(Kind.CANCEL, r.id(), MON, MON, null, null, MAIN);
        var change = ex(Kind.CHANGE, r.id(), MON.plusDays(7), MON.plusDays(7), "11:00", "12:00", MAIN);
        var extra = new SessionCalendar.Exception(UUID.randomUUID(), DOC, Kind.EXTRA, BADNERA, null, MON.plusDays(1), MON.plusDays(1),
            LocalTime.of(9, 0), LocalTime.of(10, 0), 20, 5, "Room 9", "camp");
        var s = SessionCalendar.expand(List.of(r), List.of(cancel, change, extra), MON, MON.plusDays(14));
        assertThat(s).extracting(Session::date, Session::status, Session::changed).containsExactly(
            org.assertj.core.groups.Tuple.tuple(MON, Status.CANCELLED, false),
            org.assertj.core.groups.Tuple.tuple(MON.plusDays(1), Status.OPEN, false),
            org.assertj.core.groups.Tuple.tuple(MON.plusDays(7), Status.OPEN, true),
            org.assertj.core.groups.Tuple.tuple(MON.plusDays(14), Status.OPEN, false));
        var changed = s.get(2);
        assertThat(changed.start()).isEqualTo(MON.plusDays(7).atTime(11, 0));
        assertThat(changed.slotMinutes()).isEqualTo(15);
        assertThat(changed.room()).isEqualTo("OPD 1");                 // kept from the timetable
        assertThat(SessionCalendar.slots(changed)).hasSize(4);
        var x = s.get(1);
        assertThat(x.key()).isEqualTo("X:" + extra.id());
        assertThat(x.ruleId()).isNull();
        assertThat(x.maxPatients()).isEqualTo(5);
        assertThat(SessionCalendar.slots(x)).hasSize(3);
    }

    @Test void leaveWinsOverCancelAndChange() {
        var r = rule(1, "10:00", "13:00", MAIN);
        var s = SessionCalendar.expand(List.of(r), List.of(ex(Kind.CHANGE, r.id(), MON, MON, "11:00", "12:00", MAIN),
            ex(Kind.LEAVE, null, MON, MON, null, null, null)), MON, MON);
        assertThat(s.get(0).status()).isEqualTo(Status.ON_LEAVE);
        assertThat(s.get(0).start()).isEqualTo(MON.atTime(10, 0));
    }

    @Test void weeklyOverlapAcrossBranchesAndMidnight() {
        assertThat(SessionCalendar.weeklyOverlap(rule(1, "10:00", "13:00", MAIN), rule(1, "12:30", "14:00", BADNERA))).isTrue();
        assertThat(SessionCalendar.weeklyOverlap(rule(1, "10:00", "13:00", MAIN), rule(1, "13:00", "14:00", MAIN))).isFalse();
        assertThat(SessionCalendar.weeklyOverlap(rule(1, "10:00", "13:00", MAIN), rule(2, "10:00", "13:00", MAIN))).isFalse();
        assertThat(SessionCalendar.weeklyOverlap(rule(1, "22:00", "02:00", MAIN), rule(2, "01:00", "03:00", MAIN))).isTrue();
        assertThat(SessionCalendar.weeklyOverlap(rule(7, "22:00", "02:00", MAIN), rule(1, "01:30", "03:00", MAIN))).isTrue();   // Sunday night into Monday
        var ended = new Rule(UUID.randomUUID(), DOC, MAIN, 1, LocalTime.of(10, 0), LocalTime.of(13, 0), 10, null, null,
            LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 30));
        var later = new Rule(UUID.randomUUID(), DOC, MAIN, 1, LocalTime.of(10, 0), LocalTime.of(13, 0), 10, null, null,
            LocalDate.of(2026, 7, 1), null);
        assertThat(SessionCalendar.weeklyOverlap(ended, later)).isFalse();
    }
}
