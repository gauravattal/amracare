-- DEV-079 (handbook 9bd): monthly payroll for salaried staff with PF, ESI, Maharashtra professional tax and TDS on salary,
-- prorated for joining or leaving mid-month (EC-53); approved payslips go to each person on WhatsApp.
--
-- A salary is a structure from a month (basic, HRA, other allowances; insert-only, the latest that has started applies).
-- A payroll run for a month computes every payslip at once; the owner approves it (then nothing changes) or discards it
-- and runs again. Payslips are insert-only.

CREATE TABLE payroll_setting (
    tenant_id        uuid PRIMARY KEY REFERENCES tenant(id),
    proration        text NOT NULL CHECK (proration IN ('CALENDAR', 'FIXED_30')),   -- EC-53: days in the month, or 30
    pf_enabled       boolean NOT NULL,
    esi_enabled      boolean NOT NULL,
    pt_enabled       boolean NOT NULL,
    tds_enabled      boolean NOT NULL,
    version          int NOT NULL DEFAULT 0,
    updated_at       timestamptz NOT NULL,
    updated_by       text NOT NULL
);

CREATE TABLE payroll_staff (
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    staff_id     uuid PRIMARY KEY REFERENCES staff_member(id),
    sex          text NOT NULL CHECK (sex IN ('MALE', 'FEMALE')),          -- Maharashtra professional tax slabs differ
    joined_on    date NOT NULL,
    left_on      date,
    pan          text CHECK (pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    uan          text CHECK (uan ~ '^[0-9]{12}$'),
    version      int NOT NULL DEFAULT 0,
    updated_at   timestamptz NOT NULL,
    updated_by   text NOT NULL,
    CHECK (left_on IS NULL OR left_on >= joined_on)
);

CREATE TABLE salary_structure (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    staff_id         uuid NOT NULL REFERENCES staff_member(id),
    effective_from   date NOT NULL CHECK (extract(day FROM effective_from) = 1),
    basic_paise      bigint NOT NULL CHECK (basic_paise > 0),
    hra_paise        bigint NOT NULL CHECK (hra_paise >= 0),
    other_paise      bigint NOT NULL CHECK (other_paise >= 0),
    created_at       timestamptz NOT NULL,
    created_by       text NOT NULL,
    created_name     text NOT NULL,
    UNIQUE (staff_id, effective_from)
);

CREATE TABLE payroll_run (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    month            date NOT NULL CHECK (extract(day FROM month) = 1),
    status           text NOT NULL CHECK (status IN ('DRAFT', 'APPROVED', 'DISCARDED')),
    proration        text NOT NULL,
    gross_paise      bigint NOT NULL,
    net_paise        bigint NOT NULL,
    created_at       timestamptz NOT NULL,
    created_by       text NOT NULL,
    created_name     text NOT NULL,
    decided_at       timestamptz,
    decided_by       text,
    decided_name     text,
    CHECK ((status = 'DRAFT') = (decided_at IS NULL))
);
CREATE UNIQUE INDEX payroll_run_one_live ON payroll_run (tenant_id, month) WHERE status <> 'DISCARDED';

CREATE TABLE payslip (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    run_id            uuid NOT NULL REFERENCES payroll_run(id),
    staff_id          uuid NOT NULL REFERENCES staff_member(id),
    structure_id      uuid NOT NULL REFERENCES salary_structure(id),
    days_in_month     int NOT NULL CHECK (days_in_month BETWEEN 28 AND 31),
    divisor           int NOT NULL CHECK (divisor BETWEEN 28 AND 31),
    payable_days      int NOT NULL CHECK (payable_days BETWEEN 1 AND 31),
    worked_minutes    int NOT NULL CHECK (worked_minutes >= 0),        -- from attendance, shown for information
    basic_paise       bigint NOT NULL,
    hra_paise         bigint NOT NULL,
    other_paise       bigint NOT NULL,
    gross_paise       bigint NOT NULL,
    pf_paise          bigint NOT NULL CHECK (pf_paise >= 0),
    esi_paise         bigint NOT NULL CHECK (esi_paise >= 0),
    pt_paise          bigint NOT NULL CHECK (pt_paise >= 0),
    tds_paise         bigint NOT NULL CHECK (tds_paise >= 0),
    net_paise         bigint NOT NULL,
    UNIQUE (run_id, staff_id),
    CHECK (gross_paise = basic_paise + hra_paise + other_paise),
    CHECK (net_paise = gross_paise - pf_paise - esi_paise - pt_paise - tds_paise)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['payroll_setting', 'payroll_staff', 'salary_structure', 'payroll_run', 'payslip'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (proration, pf_enabled, esi_enabled, pt_enabled, tds_enabled, version, updated_at, updated_by) ON payroll_setting TO amracare_app;
GRANT UPDATE (sex, joined_on, left_on, pan, uan, version, updated_at, updated_by) ON payroll_staff TO amracare_app;
GRANT UPDATE (status, decided_at, decided_by, decided_name) ON payroll_run TO amracare_app;
