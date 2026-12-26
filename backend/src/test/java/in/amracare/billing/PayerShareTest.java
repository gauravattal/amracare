package in.amracare.billing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-060: the payer's share of a final bill (handbook 9at). */
class PayerShareTest {
    @Test void theApprovedAmountCapsThePayersShare() {
        assertThat(BillMath.payerShare(485000, 35000, 400000)).isEqualTo(400000);   // approved below what it may pay
        assertThat(BillMath.payerShare(485000, 35000, 600000)).isEqualTo(450000);   // the bill less the patient's lines
        assertThat(BillMath.payerShare(485000, 0, 0)).isZero();
        assertThat(BillMath.payerShare(30000, 50000, 400000)).isZero();             // all of it the patient's
    }
    @Test void theShareIsWholeRupees() {
        assertThat(BillMath.payerShare(485000, 1250, 900000)).isEqualTo(483700);    // ₹4,837.50 may be paid: ₹4,837
        assertThat(BillMath.payerShare(100000, 0, 50050)).isEqualTo(50000);
    }
    @Test void negativeAmountsAreRefused() {
        assertThatThrownBy(() -> BillMath.payerShare(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
