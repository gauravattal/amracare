package in.amracare.shared;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MoneyTest {
    @Test void gstRoundsHalfUpToThePaisa() {
        assertThat(Money.parse("99.99").percent("18")).isEqualTo(new Money(1800)); // 17.9982 -> 18.00
        assertThat(Money.parse("0.25").percent("2")).isEqualTo(new Money(1));       // 0.5 paise -> 1
        assertThat(Money.parse("342").percent("2.5")).isEqualTo(new Money(855));
    }
    @Test void splitKeepsEveryPaisa() {
        Money[] parts = Money.parse("100").split(3);
        assertThat(parts).containsExactly(new Money(3334), new Money(3333), new Money(3333));
    }
    @Test void refusesThreeDecimals() {
        assertThatThrownBy(() -> Money.parse("1.005")).isInstanceOf(IllegalArgumentException.class);
        assertThat(Money.parse("1.500")).isEqualTo(new Money(150));
    }
    @Test void printsIndianGrouping() {
        assertThat(Money.parse("112770").toString()).isEqualTo("₹1,12,770.00");
        assertThat(Money.parse("-342.5").toString()).isEqualTo("-₹342.50");
    }
    @Test void overflowFailsLoudly() {
        assertThatThrownBy(() -> new Money(Long.MAX_VALUE).plus(new Money(1))).isInstanceOf(ArithmeticException.class);
    }
}
