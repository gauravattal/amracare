-- DEV-036: stock balances per location and batch, the insert-only stock ledger, and pending emergency issues.
-- Handbook 9r. Quantities are base units. A balance never goes below zero (EC-30): the check below and the
-- service's row locks (EC-23) both stop it.

CREATE TABLE stock_balance (
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    location_id  uuid NOT NULL REFERENCES stock_location(id),
    batch_id     uuid NOT NULL REFERENCES stock_batch(id),
    item_id      uuid NOT NULL REFERENCES stock_item(id),
    qty_units    bigint NOT NULL CHECK (qty_units >= 0),
    updated_at   timestamptz NOT NULL,
    PRIMARY KEY (location_id, batch_id)
);
CREATE INDEX stock_balance_item ON stock_balance (tenant_id, item_id, location_id);

CREATE TABLE stock_movement (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    location_id      uuid NOT NULL REFERENCES stock_location(id),
    item_id          uuid NOT NULL REFERENCES stock_item(id),
    batch_id         uuid NOT NULL REFERENCES stock_batch(id),
    kind             text NOT NULL CHECK (kind IN ('RECEIPT', 'ISSUE', 'DISPENSE', 'RETURN', 'ADJUSTMENT', 'TRANSFER_OUT', 'TRANSFER_IN',
                                                   'WRITE_OFF', 'PENDING_SETTLED')),
    qty_units        bigint NOT NULL CHECK (qty_units <> 0),        -- signed: in is positive, out is negative
    balance_after    bigint NOT NULL CHECK (balance_after >= 0),
    unit_cost_paise  numeric(14,4) CHECK (unit_cost_paise >= 0),    -- receipts: cost of one base unit
    reason           text CHECK (length(reason) <= 300),
    ref_type         text CHECK (length(ref_type) <= 40),
    ref_id           uuid,
    group_id         uuid NOT NULL,                                  -- the movements of one request
    at               timestamptz NOT NULL,
    by_user          text NOT NULL,
    by_name          text NOT NULL
);
CREATE INDEX stock_movement_item ON stock_movement (tenant_id, item_id, at DESC);
CREATE INDEX stock_movement_balance ON stock_movement (location_id, batch_id, at DESC);
CREATE INDEX stock_movement_ref ON stock_movement (tenant_id, ref_type, ref_id);

CREATE TABLE stock_pending_issue (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    location_id    uuid NOT NULL REFERENCES stock_location(id),
    item_id        uuid NOT NULL REFERENCES stock_item(id),
    qty_units      bigint NOT NULL CHECK (qty_units > 0),
    reason         text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    patient_id     uuid REFERENCES patient(id),
    flagged_at     timestamptz NOT NULL,
    flagged_by     text NOT NULL,
    flagged_name   text NOT NULL,
    settled_at     timestamptz,
    settled_group  uuid,
    CONSTRAINT pending_settled CHECK ((settled_at IS NULL) = (settled_group IS NULL))
);
CREATE INDEX stock_pending_open ON stock_pending_issue (tenant_id, location_id, item_id, flagged_at) WHERE settled_at IS NULL;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['stock_balance', 'stock_movement', 'stock_pending_issue'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (qty_units, updated_at) ON stock_balance TO amracare_app;           -- also allows SELECT … FOR UPDATE
GRANT UPDATE (settled_at, settled_group) ON stock_pending_issue TO amracare_app;
