-- DEV-053 (handbook 9am): ward medicine orders and the medicine round (medication administration record, MAR).
-- A doctor orders a medicine for an admitted patient with a frequency; each day's dose times follow from it (IST).
-- A nurse records each dose given, held, refused or not available. Before a dose is GIVEN the patient's wristband is
-- scanned and must match the admission (EC-22); without a scan, a reason is recorded. Orders are stopped, never edited;
-- dose records are never changed or deleted.

CREATE TABLE ward_medication_order (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    admission_id  uuid NOT NULL REFERENCES admission(id),
    drug          text NOT NULL CHECK (length(drug) BETWEEN 2 AND 120),
    dose          text NOT NULL CHECK (length(dose) BETWEEN 1 AND 40),
    route         text NOT NULL CHECK (route IN ('ORAL', 'IV', 'IM', 'SC', 'SUBLINGUAL', 'INHALED', 'TOPICAL', 'RECTAL', 'NASAL', 'EYE', 'EAR', 'OTHER')),
    frequency     text NOT NULL CHECK (frequency IN ('OD', 'BD', 'TDS', 'QID', 'HS', 'Q4H', 'Q6H', 'Q8H', 'STAT', 'SOS')),
    instructions  text CHECK (length(instructions) BETWEEN 1 AND 300),
    starts_at     timestamptz NOT NULL CHECK (date_trunc('minute', starts_at) = starts_at),
    ordered_at    timestamptz NOT NULL,
    ordered_by    text NOT NULL,
    stopped_at    timestamptz,
    stopped_by    text,
    stop_reason   text CHECK (length(stop_reason) BETWEEN 3 AND 200),
    CHECK ((stopped_at IS NULL) = (stopped_by IS NULL) AND (stopped_at IS NULL) = (stop_reason IS NULL))
);
CREATE INDEX ward_medication_order_admission ON ward_medication_order (tenant_id, admission_id, ordered_at);
ALTER TABLE ward_medication_order ENABLE ROW LEVEL SECURITY;
ALTER TABLE ward_medication_order FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ward_medication_order USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ward_medication_order TO amracare_app;
GRANT UPDATE (stopped_at, stopped_by, stop_reason) ON ward_medication_order TO amracare_app;

CREATE TABLE medication_administration (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    order_id         uuid NOT NULL REFERENCES ward_medication_order(id),
    admission_id     uuid NOT NULL REFERENCES admission(id),
    slot_at          timestamptz,                    -- the scheduled dose time; NULL for an as-needed (SOS) dose
    status           text NOT NULL CHECK (status IN ('GIVEN', 'HELD', 'REFUSED', 'NOT_AVAILABLE')),
    recorded_at      timestamptz NOT NULL,
    recorded_by      text NOT NULL,
    wristband_scanned boolean NOT NULL,
    override_reason  text CHECK (length(override_reason) BETWEEN 5 AND 200),
    note             text CHECK (length(note) BETWEEN 1 AND 300),
    CHECK (status <> 'GIVEN' OR wristband_scanned OR override_reason IS NOT NULL),
    CHECK (status = 'GIVEN' OR note IS NOT NULL)
);
CREATE UNIQUE INDEX medication_administration_one_per_slot ON medication_administration (order_id, slot_at) WHERE slot_at IS NOT NULL;
CREATE INDEX medication_administration_admission ON medication_administration (tenant_id, admission_id, recorded_at);
ALTER TABLE medication_administration ENABLE ROW LEVEL SECURITY;
ALTER TABLE medication_administration FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON medication_administration USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON medication_administration TO amracare_app;
