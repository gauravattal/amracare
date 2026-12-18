-- DEV-037: dispensing against prescriptions, batch recalls, quarantine, write-offs with approval, alerts when a
-- dispensed prescription is changed (EC-19), and what the Schedule H1 register prints. Handbook 9t.

ALTER TABLE stock_location DROP CONSTRAINT stock_location_kind_check;
ALTER TABLE stock_location ADD CONSTRAINT stock_location_kind_check CHECK (kind IN ('STORE', 'DISPENSARY', 'WARD', 'QUARANTINE'));

CREATE TABLE stock_batch_recall (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    batch_id     uuid NOT NULL UNIQUE REFERENCES stock_batch(id),
    reason       text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    recalled_at  timestamptz NOT NULL,
    recalled_by  text NOT NULL,
    recalled_name text NOT NULL
);

CREATE TABLE dispensation (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    facility_id           uuid NOT NULL REFERENCES facility(id),
    number                text NOT NULL,
    prescription_id       uuid REFERENCES prescription(id),
    prescription_version  int,
    patient_id            uuid REFERENCES patient(id),
    patient_name          text,            -- as it read when dispensed, for the H1 register
    patient_number        text,
    doctor_name           text,
    doctor_reg_no         text,
    location_id           uuid NOT NULL REFERENCES stock_location(id),
    total_paise           bigint NOT NULL CHECK (total_paise >= 0),
    group_id              uuid NOT NULL,   -- its stock movements
    dispensed_at          timestamptz NOT NULL,
    dispensed_by          text NOT NULL,
    dispensed_name        text NOT NULL,
    CHECK ((prescription_id IS NULL) = (prescription_version IS NULL))
);
CREATE UNIQUE INDEX dispensation_number ON dispensation (tenant_id, number);
CREATE INDEX dispensation_rx ON dispensation (tenant_id, prescription_id);
CREATE INDEX dispensation_day ON dispensation (tenant_id, facility_id, dispensed_at DESC);

CREATE TABLE dispensation_line (
    id                   uuid PRIMARY KEY,
    tenant_id            uuid NOT NULL REFERENCES tenant(id),
    dispensation_id      uuid NOT NULL REFERENCES dispensation(id),
    line_no              int NOT NULL,
    rx_line              int,              -- the prescription line it fills
    item_id              uuid NOT NULL REFERENCES stock_item(id),
    item_name            text NOT NULL,
    schedule             text NOT NULL,    -- the item's schedule when dispensed (H1 register)
    batch_id             uuid NOT NULL REFERENCES stock_batch(id),
    qty_units            bigint NOT NULL CHECK (qty_units > 0),
    price_paise          bigint NOT NULL CHECK (price_paise >= 0),   -- never above what the batch's MRP allows (EC-25, EC-27)
    substituted_drug_id  uuid REFERENCES drug(id),                    -- the prescribed medicine, when another was given
    substituted_name     text,                                        -- its name as prescribed
    substitution_reason  text CHECK (length(substitution_reason) <= 300),
    CHECK ((substituted_drug_id IS NULL) = (substitution_reason IS NULL) AND (substituted_drug_id IS NULL) = (substituted_name IS NULL)),
    UNIQUE (dispensation_id, line_no)
);
CREATE INDEX dispensation_line_schedule ON dispensation_line (tenant_id, schedule);

CREATE TABLE dispense_alert (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    facility_id           uuid NOT NULL REFERENCES facility(id),
    prescription_id       uuid NOT NULL REFERENCES prescription(id),
    new_version           int NOT NULL,
    dispensed_version     int NOT NULL,
    created_at            timestamptz NOT NULL,
    resolved_at           timestamptz,
    resolved_by           text,
    resolved_name         text,
    resolution            text CHECK (length(resolution) <= 300),
    UNIQUE (prescription_id, new_version)
);

CREATE TABLE stock_write_off (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    location_id     uuid NOT NULL REFERENCES stock_location(id),
    batch_id        uuid NOT NULL REFERENCES stock_batch(id),
    qty_units       bigint NOT NULL CHECK (qty_units > 0),
    reason          text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    requested_at    timestamptz NOT NULL,
    requested_by    text NOT NULL,
    requested_name  text NOT NULL,
    status          text NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    decided_at      timestamptz,
    decided_by      text,
    decided_name    text,
    decision_note   text CHECK (length(decision_note) <= 300),
    group_id        uuid
);
CREATE INDEX stock_write_off_open ON stock_write_off (tenant_id, facility_id, requested_at DESC);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['stock_batch_recall', 'dispensation', 'dispensation_line', 'dispense_alert', 'stock_write_off'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (resolved_at, resolved_by, resolved_name, resolution) ON dispense_alert TO amracare_app;
GRANT UPDATE (status, decided_at, decided_by, decided_name, decision_note, group_id) ON stock_write_off TO amracare_app;
