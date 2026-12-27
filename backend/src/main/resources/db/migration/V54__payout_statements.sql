-- DEV-076 (handbook 9ba): monthly payout statements with TDS on professional fees.
--
-- Visiting consultants (not employees) have TDS deducted on professional fees: Income-tax Act 2025 section 393(1)
-- (Table Sl. 6(iii)(D)(b), earlier section 194J), 10% (20% without a PAN), once the tax year's fees pass the threshold
-- (₹50,000 from 1 April 2025). The rates and the threshold are the hospital's settings, so a change in the law needs no
-- release. Salaried doctors are paid through payroll: their statement shows what they earned and no TDS.
-- When a payout month is closed, each doctor with payout lines that month gets one statement (insert-only).

CREATE TABLE payout_doctor (
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    doctor_id    uuid PRIMARY KEY REFERENCES doctor(id),
    engagement   text NOT NULL CHECK (engagement IN ('VISITING', 'EMPLOYEE')),
    pan          text CHECK (pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    version      int NOT NULL DEFAULT 0,
    updated_at   timestamptz NOT NULL,
    updated_by   text NOT NULL
);

CREATE TABLE payout_setting (
    tenant_id          uuid PRIMARY KEY REFERENCES tenant(id),
    tds_rate_bp        int NOT NULL CHECK (tds_rate_bp BETWEEN 0 AND 5000),       -- 1000 = 10%
    no_pan_rate_bp     int NOT NULL CHECK (no_pan_rate_bp BETWEEN 0 AND 5000),    -- 2000 = 20%
    threshold_paise    bigint NOT NULL CHECK (threshold_paise >= 0),              -- the tax year's fees above which TDS applies
    version            int NOT NULL DEFAULT 0,
    updated_at         timestamptz NOT NULL,
    updated_by         text NOT NULL
);

CREATE TABLE payout_statement (
    id                   uuid PRIMARY KEY,
    tenant_id            uuid NOT NULL REFERENCES tenant(id),
    facility_id          uuid NOT NULL REFERENCES facility(id),
    doctor_id            uuid NOT NULL REFERENCES doctor(id),
    month                date NOT NULL CHECK (extract(day FROM month) = 1),
    tax_year_start       date NOT NULL CHECK (extract(month FROM tax_year_start) = 4 AND extract(day FROM tax_year_start) = 1),
    engagement           text NOT NULL CHECK (engagement IN ('VISITING', 'EMPLOYEE')),
    pan                  text,
    lines                int NOT NULL CHECK (lines > 0),
    earned_paise         bigint NOT NULL,          -- the month's payout lines (earned less given back)
    year_earned_paise    bigint NOT NULL,          -- the tax year's fees to date at the hospital, this month included
    tds_rate_bp          int NOT NULL,
    threshold_paise      bigint NOT NULL,
    tds_paise            bigint NOT NULL CHECK (tds_paise >= 0),
    year_tds_paise       bigint NOT NULL CHECK (year_tds_paise >= 0),
    carried_in_paise     bigint NOT NULL CHECK (carried_in_paise <= 0),   -- a negative balance from the doctor's last statement here
    payable_paise        bigint NOT NULL CHECK (payable_paise >= 0),
    carried_out_paise    bigint NOT NULL CHECK (carried_out_paise <= 0),
    created_at           timestamptz NOT NULL,
    created_by           text NOT NULL,
    created_name         text NOT NULL,
    UNIQUE (facility_id, doctor_id, month),
    CHECK (payable_paise + carried_out_paise = earned_paise + carried_in_paise - tds_paise)
);
CREATE INDEX payout_statement_year ON payout_statement (tenant_id, doctor_id, tax_year_start);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['payout_doctor', 'payout_setting', 'payout_statement'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (engagement, pan, version, updated_at, updated_by) ON payout_doctor TO amracare_app;
GRANT UPDATE (tds_rate_bp, no_pan_rate_bp, threshold_paise, version, updated_at, updated_by) ON payout_setting TO amracare_app;
