package in.amracare.devdata;

import in.amracare.shared.IndianMobile;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Period;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class SyntheticPeopleTest {
    static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    static final List<SyntheticPeople.Person> P = SyntheticPeople.generate(5000, 42, TODAY);

    @Test void exactlyTheNumberAskedForAndTheSameEveryTime() {
        assertThat(P).hasSize(5000);
        assertThat(SyntheticPeople.generate(5000, 42, TODAY)).isEqualTo(P);
        assertThat(SyntheticPeople.generate(5000, 7, TODAY)).isNotEqualTo(P);
        assertThat(SyntheticPeople.generate(100, 42, TODAY)).isEqualTo(P.subList(0, 100));   // a bigger run only adds
    }

    @Test void phonesAreValidIndianMobilesAndFamiliesShareThem() {
        var withPhone = P.stream().filter(p -> p.phone() != null).toList();
        assertThat(withPhone).allSatisfy(p -> assertThat(IndianMobile.parse(p.phone())).contains(new IndianMobile(p.phone())));
        Map<String, Long> perPhone = withPhone.stream().collect(Collectors.groupingBy(SyntheticPeople.Person::phone, Collectors.counting()));
        long shared = perPhone.values().stream().filter(n -> n > 1).count();
        assertThat(shared).as("phones shared by a family").isGreaterThan(500);
        assertThat(perPhone.values().stream().max(Long::compare).orElseThrow()).isLessThanOrEqualTo(5);
        // A shared phone never crosses families.
        assertThat(withPhone.stream().collect(Collectors.groupingBy(SyntheticPeople.Person::phone,
            Collectors.mapping(SyntheticPeople.Person::familyId, Collectors.toSet()))).values()).allSatisfy(f -> assertThat(f).hasSize(1));
    }

    @Test void minorsAlwaysShareAnAdultsPhone() {
        var minors = P.stream().filter(SyntheticPeople.Person::minor).toList();
        assertThat(minors.size()).isBetween(800, 2000);
        assertThat(minors).allSatisfy(m -> {
            assertThat(Period.between(m.birthDate(), TODAY).getYears()).isLessThan(18);
            assertThat(m.phone()).isNotNull();
            assertThat(P).anySatisfy(a -> { assertThat(a.minor()).isFalse(); assertThat(a.phone()).isEqualTo(m.phone()); });
        });
    }

    @Test void theMixLooksLikeAnAmravatiOpd() {
        long devanagari = P.stream().filter(p -> p.script() == SyntheticPeople.Script.DEVANAGARI).count();
        assertThat(devanagari).isBetween(1100L, 1900L);
        assertThat(P.stream().filter(p -> p.script() == SyntheticPeople.Script.DEVANAGARI))
            .allSatisfy(p -> assertThat(p.fullName()).matches("[\\u0900-\\u097F ]+"));
        Map<String, Long> communities = P.stream().collect(Collectors.groupingBy(SyntheticPeople.Person::community, Collectors.counting()));
        assertThat(communities.get("marathi")).isGreaterThan(communities.get("hindi")).isGreaterThan(1000L);
        assertThat(communities.get("muslim")).isGreaterThan(400L);
        long unknown = P.stream().filter(SyntheticPeople.Person::unknown).count();
        assertThat(unknown).isBetween(5L, 120L);
        assertThat(P.stream().filter(SyntheticPeople.Person::unknown))
            .allSatisfy(p -> { assertThat(p.fullName()).startsWith("Unknown "); assertThat(p.phone()).isNull(); });
        long elderNoPhone = P.stream().filter(p -> !p.unknown() && p.phone() == null).count();
        assertThat(elderNoPhone).isGreaterThan(50);
        long allergic = P.stream().filter(p -> !p.allergies().isEmpty()).count();
        assertThat(allergic).isBetween(250L, 700L);
        assertThat(P.stream().map(SyntheticPeople.Person::language).collect(Collectors.toSet())).contains("mr", "hi");
    }

    @Test void phonesComeFromTheMadeUpBlockOnly() {
        assertThat(P.stream().map(SyntheticPeople.Person::phone).filter(Objects::nonNull)).allMatch(p -> p.startsWith("+9170000"));
        assertThat(DemoHospital.staffPhone(0)).isEqualTo("+917000100001");
    }
}
