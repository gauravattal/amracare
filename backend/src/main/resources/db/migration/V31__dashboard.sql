-- DEV-044: the owner dashboard. Its numbers are kept in summary tables that the app refreshes every few minutes
-- (handbook 9ab). A PostgreSQL materialized view cannot be used: it carries no row-level security, and refreshed as
-- amracare_owner (NOBYPASSRLS, FORCE RLS everywhere) it would see no rows. These tables are refreshed one hospital at
-- a time inside that hospital's tenant scope, so a hospital can only ever read and write its own summary.
-- Days are Indian days (Asia/Kolkata). Money is in paise.

-- one row per branch per day, every day from the hospital's first activity (zeros included)
CREATE TABLE dash_day (
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    facility_id       uuid NOT NULL REFERENCES facility(id),
    day               date NOT NULL,
    new_patients      int NOT NULL DEFAULT 0,       -- registered at the branch that day (later merges still count)
    tokens            int NOT NULL DEFAULT 0,       -- OPD tokens for that day's sessions, not cancelled or moved
    seen              int NOT NULL DEFAULT 0,       -- tokens done
    no_show           int NOT NULL DEFAULT 0,
    consultations     int NOT NULL DEFAULT 0,       -- visits (encounters) started
    bills             int NOT NULL DEFAULT 0,       -- bills made final that day (a later cancellation shows under cancelled)
    billed_paise      bigint NOT NULL DEFAULT 0,    -- their payable amounts
    pharmacy_paise    bigint NOT NULL DEFAULT 0,    -- of which medicines dispensed (bill lines from dispensing)
    discount_paise    bigint NOT NULL DEFAULT 0,    -- discount credit notes approved that day
    cancelled_paise   bigint NOT NULL DEFAULT 0,    -- cancellation credit notes written that day
    cash_paise        bigint NOT NULL DEFAULT 0,    -- money received that day, by method (credit notes from returns are not money)
    upi_paise         bigint NOT NULL DEFAULT 0,
    card_paise        bigint NOT NULL DEFAULT 0,
    refunds_paise     bigint NOT NULL DEFAULT 0,    -- money paid back that day (cash and bank transfer)
    refreshed_at      timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, facility_id, day)
);

-- OPD work by doctor and day
CREATE TABLE dash_doctor_day (
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    day           date NOT NULL,
    doctor_id     uuid NOT NULL REFERENCES doctor(id),
    tokens        int NOT NULL DEFAULT 0,
    seen          int NOT NULL DEFAULT 0,
    no_show       int NOT NULL DEFAULT 0,
    refreshed_at  timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, facility_id, day, doctor_id)
);

-- what stands now, per branch: dues on final bills and patients' money held as balance (advances)
CREATE TABLE dash_now (
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    dues_paise      bigint NOT NULL DEFAULT 0,
    dues_bills      int NOT NULL DEFAULT 0,
    advances_paise  bigint NOT NULL DEFAULT 0,
    refreshed_at    timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, facility_id)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['dash_day', 'dash_doctor_day', 'dash_now'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
-- figures are recomputed in place; the keys never change and nothing is deleted
GRANT UPDATE (new_patients, tokens, seen, no_show, consultations, bills, billed_paise, pharmacy_paise, discount_paise, cancelled_paise,
              cash_paise, upi_paise, card_paise, refunds_paise, refreshed_at) ON dash_day TO amracare_app;
GRANT UPDATE (tokens, seen, no_show, refreshed_at) ON dash_doctor_day TO amracare_app;
GRANT UPDATE (dues_paise, dues_bills, advances_paise, refreshed_at) ON dash_now TO amracare_app;

-- The hospitals to refresh. A system table like payment_ref: it holds only ids and times, no hospital data, because
-- the refresh job runs outside any tenant and cannot list the (tenant-isolated) tenant table.
CREATE TABLE dash_tenant (
    tenant_id        uuid PRIMARY KEY REFERENCES tenant(id),
    added_at         timestamptz NOT NULL DEFAULT now(),
    refreshed_at     timestamptz,                  -- null: the whole history is still to be built
    refresh_ms       int                           -- how long the last refresh took
);
GRANT SELECT, INSERT ON dash_tenant TO amracare_app;
GRANT UPDATE (refreshed_at, refresh_ms) ON dash_tenant TO amracare_app;

ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY;    -- the owner may list every hospital once, to register them
INSERT INTO dash_tenant (tenant_id) SELECT id FROM tenant;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
