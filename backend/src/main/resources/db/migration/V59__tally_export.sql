-- DEV-082 (handbook 9bf): exports of bills, payments and purchases for Tally. The ledger names the hospital uses
-- (defaults in code), and a log of each period exported, so a period is not imported twice by mistake.

CREATE TABLE tally_setting (
    tenant_id     uuid PRIMARY KEY REFERENCES tenant(id),
    company       text CHECK (length(company) BETWEEN 1 AND 120),   -- the Tally company to import into; empty: the open one
    ledgers       jsonb NOT NULL,                                  -- ledger key -> name
    version       int NOT NULL DEFAULT 1,
    updated_at    timestamptz NOT NULL,
    updated_by    text NOT NULL,
    updated_name  text NOT NULL
);
ALTER TABLE tally_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE tally_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tally_setting USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON tally_setting TO amracare_app;
GRANT UPDATE (company, ledgers, version, updated_at, updated_by, updated_name) ON tally_setting TO amracare_app;

CREATE TABLE tally_export (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    from_date     date NOT NULL,
    to_date       date NOT NULL,
    vouchers      int NOT NULL CHECK (vouchers >= 0),
    ledgers       int NOT NULL CHECK (ledgers >= 0),
    sales_paise     bigint NOT NULL,
    receipts_paise  bigint NOT NULL,
    purchases_paise bigint NOT NULL,
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    created_name  text NOT NULL,
    CHECK (to_date >= from_date AND to_date - from_date <= 92)
);
CREATE INDEX tally_export_branch ON tally_export (facility_id, from_date);
ALTER TABLE tally_export ENABLE ROW LEVEL SECURITY;
ALTER TABLE tally_export FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tally_export USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON tally_export TO amracare_app;
