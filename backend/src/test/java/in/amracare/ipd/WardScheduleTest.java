package in.amracare.ipd;

import in.amracare.ipd.WardMedicineDtos.Frequency;
import in.amracare.ipd.WardMedicineDtos.SlotState;
import in.amracare.shared.IstClock;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WardScheduleTest {
    static final LocalDate DAY = LocalDate.of(2027, 3, 8);
    static Instant ist(int h, int m) { return DAY.atTime(h, m).atZone(IstClock.IST).toInstant(); }
    static List<LocalTime> local(List<Instant> l) { return l.stream().map(i -> LocalTime.ofInstant(i, IstClock.IST)).toList(); }

    @Test void doseTimesStartFromTheOrderAndEndAtItsStop() {
        assertThat(local(WardSchedule.slots(Frequency.TDS, ist(9, 5), null, DAY))).containsExactly(LocalTime.of(14, 0), LocalTime.of(20, 0));
        assertThat(local(WardSchedule.slots(Frequency.TDS, ist(9, 5), null, DAY.plusDays(1)))).containsExactly(LocalTime.of(8, 0), LocalTime.of(14, 0), LocalTime.of(20, 0));
        assertThat(local(WardSchedule.slots(Frequency.QID, ist(0, 0), ist(18, 0), DAY))).containsExactly(LocalTime.of(6, 0), LocalTime.of(12, 0));
        assertThat(local(WardSchedule.slots(Frequency.BD, ist(8, 0), null, DAY))).containsExactly(LocalTime.of(8, 0), LocalTime.of(20, 0));   // a dose at the start counts
        assertThat(WardSchedule.slots(Frequency.SOS, ist(8, 0), null, DAY)).isEmpty();
        assertThat(WardSchedule.slots(Frequency.STAT, ist(9, 5), null, DAY)).containsExactly(ist(9, 5));
        assertThat(WardSchedule.slots(Frequency.STAT, ist(9, 5), null, DAY.plusDays(1))).isEmpty();
        assertThat(WardSchedule.times(Frequency.Q4H)).hasSize(6);
        assertThat(WardSchedule.isSlot(Frequency.OD, ist(7, 0), null, ist(8, 0))).isTrue();
        assertThat(WardSchedule.isSlot(Frequency.OD, ist(7, 0), null, ist(9, 0))).isFalse();
    }

    @Test void aDoseTimeIsDueAnHourEitherSide() {
        assertThat(WardMedicines.state(ist(14, 0), ist(12, 59))).isEqualTo(SlotState.UPCOMING);
        assertThat(WardMedicines.state(ist(14, 0), ist(13, 0))).isEqualTo(SlotState.DUE);
        assertThat(WardMedicines.state(ist(14, 0), ist(15, 0))).isEqualTo(SlotState.DUE);
        assertThat(WardMedicines.state(ist(14, 0), ist(15, 1))).isEqualTo(SlotState.OVERDUE);
    }
}
