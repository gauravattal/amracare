package in.amracare.identity;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** DEV-007 done-when: each role's allowed and denied actions are unit-tested. */
class AccessTest {
    static final UUID TENANT = UUID.randomUUID(), MAIN = UUID.randomUUID(), BRANCH = UUID.randomUUID();
    static CurrentUser as(Role r) { return new CurrentUser("u1", TENANT, Set.of(MAIN), Set.of(r)); }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
        "RECEPTION, PATIENT_REGISTER, true",  "RECEPTION, PATIENT_READ_CLINICAL, false", "RECEPTION, BILL_CANCEL, false",
        "DOCTOR, PRESCRIPTION_WRITE, true",   "DOCTOR, DISCHARGE_SIGN, true",            "DOCTOR, BILL_CANCEL, false", "DOCTOR, STOCK_ADJUST, false",
        "NURSE, VITALS_WRITE, true",          "NURSE, BED_MANAGE, true",                 "NURSE, PRESCRIPTION_WRITE, false",
        "PHARMACIST, DISPENSE, true",         "PHARMACIST, STOCK_ADJUST, true",          "PHARMACIST, PATIENT_READ_CLINICAL, false",
        "BILLING, BILL_DISCOUNT, true",       "BILLING, CLAIM_MANAGE, true",             "BILLING, PATIENT_READ_CLINICAL, false",
        "ADMIN, AUDIT_VIEW, true",            "ADMIN, PAYROLL_VIEW, true",               "ADMIN, PAYROLL_APPROVE, false", "ADMIN, PRESCRIPTION_WRITE, false",
        "OWNER, PAYROLL_APPROVE, true",       "OWNER, PATIENT_READ_CLINICAL, false",     "OWNER, DISPENSE, false", "OWNER, OPS_MANAGE, false",
        "PLATFORM_OPS, OPS_MANAGE, true",     "PLATFORM_OPS, PATIENT_READ, false",       "ADMIN, OPS_MANAGE, false",
    })
    void roleMatrix(Role role, Permission p, boolean allowed) {
        assertThat(Access.can(as(role), p, MAIN)).isEqualTo(allowed);
    }

    @Test void noAccessAtABranchTheUserIsNotIn() {
        assertThat(Access.can(as(Role.DOCTOR), Permission.PRESCRIPTION_WRITE, BRANCH)).isFalse();
        assertThatThrownBy(() -> Access.require(as(Role.DOCTOR), Permission.PRESCRIPTION_WRITE, BRANCH)).isInstanceOf(Access.Denied.class);
    }

    @Test void rolesAddUp() {
        var both = new CurrentUser("u2", TENANT, Set.of(MAIN), Set.of(Role.RECEPTION, Role.BILLING));
        assertThat(Access.can(both, Permission.PATIENT_REGISTER, MAIN)).isTrue();
        assertThat(Access.can(both, Permission.BILL_DISCOUNT, MAIN)).isTrue();
    }

    @Test void platformChecksIgnoreBranchButStillNeedThePermission() {
        var ops = new CurrentUser("ops", TENANT, Set.of(MAIN), Set.of(Role.PLATFORM_OPS));
        Access.requirePlatform(ops, Permission.OPS_MANAGE);
        assertThatThrownBy(() -> Access.requirePlatform(as(Role.OWNER), Permission.OPS_MANAGE)).isInstanceOf(Access.Denied.class);
        assertThatThrownBy(() -> Access.requirePlatform(null, Permission.OPS_MANAGE)).isInstanceOf(Access.Denied.class);
    }

    @Test void everyRoleHasAtLeastOnePermissionAndNobodyHasEverything() {
        for (Role r : Role.values()) {
            assertThat(r.permissions()).isNotEmpty();
            assertThat(r.permissions()).hasSizeLessThan(Permission.values().length);
        }
    }
}
