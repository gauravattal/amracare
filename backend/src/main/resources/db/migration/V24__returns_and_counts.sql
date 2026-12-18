-- DEV-038: returns of dispensed medicines with a credit note (EC-28) and stock counts that freeze a location until the
-- difference is approved (EC-29). Handbook 9u.

CREATE TABLE pharmacy_setting (
    tenant_id           uuid PRIMARY KEY REFERENCES tenant(id),
    return_window_days  int NOT NULL CHECK (return_window_days BETWEEN 0 AND 90),
    updated_at          timestamptz NOT NULL,
    updated_by          text NOT NULL
);

CREATE TABLE dispense_return (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    number           text NOT NULL,                -- the credit note number
    dispensation_id  uuid NOT NULL REFERENCES dispensation(id),
    location_id      uuid NOT NULL REFERENCES stock_location(id),
    credit_paise     bigint NOT NULL CHECK (credit_paise >= 0),
    reason           text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    group_id         uuid NOT NULL,                -- its stock movements (kind RETURN)
    returned_at      timestamptz NOT NULL,
    returned_by      text NOT NULL,
    returned_name    text NOT NULL
);
CREATE UNIQUE INDEX dispense_return_number ON dispense_return (tenant_id, number);
CREATE INDEX dispense_return_dispensation ON dispense_return (tenant_id, dispensation_id);

CREATE TABLE dispense_return_line (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    return_id             uuid NOT NULL REFERENCES dispense_return(id),
    dispensation_line_id  uuid NOT NULL REFERENCES dispensation_line(id),
    item_id               uuid NOT NULL REFERENCES stock_item(id),
    batch_id              uuid NOT NULL REFERENCES stock_batch(id),
    qty_units             bigint NOT NULL CHECK (qty_units > 0),
    credit_paise          bigint NOT NULL CHECK (credit_paise >= 0)
);
CREATE INDEX dispense_return_line_of ON dispense_return_line (tenant_id, dispensation_line_id);

CREATE TABLE stock_count (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    location_id     uuid NOT NULL REFERENCES stock_location(id),
    status          text NOT NULL CHECK (status IN ('OPEN', 'SUBMITTED', 'APPROVED', 'REJECTED', 'CANCELLED')),
    started_at      timestamptz NOT NULL,
    started_by      text NOT NULL,
    started_name    text NOT NULL,
    submitted_at    timestamptz,
    submitted_name  text,
    decided_at      timestamptz,
    decided_by      text,
    decided_name    text,
    decision_note   text CHECK (length(decision_note) <= 300),
    group_id        uuid,                     -- the adjustment movements, when approved
    version         int NOT NULL DEFAULT 1
);
-- one count at a time per location while it is open or waiting for approval (the location is frozen meanwhile)
CREATE UNIQUE INDEX stock_count_active ON stock_count (location_id) WHERE status IN ('OPEN', 'SUBMITTED');
CREATE INDEX stock_count_recent ON stock_count (tenant_id, facility_id, started_at DESC);

CREATE TABLE stock_count_line (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    count_id        uuid NOT NULL REFERENCES stock_count(id),
    item_id         uuid NOT NULL REFERENCES stock_item(id),
    batch_id        uuid NOT NULL REFERENCES stock_batch(id),
    expected_units  bigint NOT NULL CHECK (expected_units >= 0),   -- the balance when the count started
    counted_units   bigint CHECK (counted_units >= 0),
    UNIQUE (count_id, batch_id)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['pharmacy_setting', 'dispense_return', 'dispense_return_line', 'stock_count', 'stock_count_line'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (return_window_days, updated_at, updated_by) ON pharmacy_setting TO amracare_app;
GRANT UPDATE (status, submitted_at, submitted_name, decided_at, decided_by, decided_name, decision_note, group_id, version) ON stock_count TO amracare_app;
GRANT UPDATE (counted_units) ON stock_count_line TO amracare_app;
