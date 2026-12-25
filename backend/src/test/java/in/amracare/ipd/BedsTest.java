package in.amracare.ipd;

import in.amracare.ipd.BedDtos.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BedsTest {
    static Bed bed(String code) {
        return new Bed(UUID.randomUUID(), UUID.randomUUID(), code, UUID.randomUUID(), "General", "1500.00", BedStatus.FREE, BoardState.FREE,
            null, null, null, true, 1);
    }

    @Test void bedsSortAsPeopleReadThem() {
        var sorted = Beds.sortBeds(List.of(bed("B10"), bed("A2"), bed("B2"), bed("B1"), bed("ICU-3"), bed("A10")));
        assertThat(sorted.stream().map(Bed::code).toList()).containsExactly("A2", "A10", "B1", "B2", "B10", "ICU-3");
    }

    @Test void anOccupiedBedIsDischargeDueOnItsExpectedDayAndAfter() {
        LocalDate today = LocalDate.of(2027, 2, 15);
        assertThat(Beds.boardState(BedStatus.OCCUPIED, null, today)).isEqualTo(BoardState.OCCUPIED);
        assertThat(Beds.boardState(BedStatus.OCCUPIED, today.plusDays(1), today)).isEqualTo(BoardState.OCCUPIED);
        assertThat(Beds.boardState(BedStatus.OCCUPIED, today, today)).isEqualTo(BoardState.DISCHARGE_DUE);
        assertThat(Beds.boardState(BedStatus.OCCUPIED, today.minusDays(2), today)).isEqualTo(BoardState.DISCHARGE_DUE);
        assertThat(Beds.boardState(BedStatus.CLEANING, null, today)).isEqualTo(BoardState.CLEANING);
        assertThat(Beds.boardState(BedStatus.BLOCKED, null, today)).isEqualTo(BoardState.BLOCKED);
        assertThat(Beds.boardState(BedStatus.FREE, null, today)).isEqualTo(BoardState.FREE);
    }
}
