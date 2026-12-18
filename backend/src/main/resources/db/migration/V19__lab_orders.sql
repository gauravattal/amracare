-- DEV-033: lab tests and investigations: the hospital's test list, orders on a visit, results uploaded as PDF or photo,
-- and the doctor's review. Handbook 9p. Orders and results are never deleted; results are insert-only (a correction
-- is a new result that supersedes the old one), reviews are insert-only.

CREATE TABLE lab_test (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    code        text NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{0,19}$'),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    category    text NOT NULL CHECK (category IN ('BLOOD', 'URINE', 'STOOL', 'IMAGING', 'CARDIAC', 'OTHER')),
    sample      text CHECK (length(sample) <= 60),
    active      boolean NOT NULL DEFAULT true,
    version     int NOT NULL DEFAULT 1,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL,
    updated_at  timestamptz,
    updated_by  text,
    UNIQUE (tenant_id, code)
);

CREATE TABLE lab_order (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    encounter_id     uuid NOT NULL REFERENCES encounter(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    urgency          text NOT NULL CHECK (urgency IN ('ROUTINE', 'URGENT')),
    note             text CHECK (length(note) <= 300),
    ordered_at       timestamptz NOT NULL,
    ordered_by       text NOT NULL,
    ordered_by_name  text NOT NULL
);
CREATE INDEX lab_order_encounter ON lab_order (tenant_id, encounter_id);
CREATE INDEX lab_order_patient ON lab_order (tenant_id, patient_id, ordered_at DESC);

CREATE TABLE lab_order_item (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    order_id       uuid NOT NULL REFERENCES lab_order(id),
    test_id        uuid NOT NULL REFERENCES lab_test(id),
    test_name      text NOT NULL,                   -- as it read when ordered
    category       text NOT NULL,
    status         text NOT NULL CHECK (status IN ('ORDERED', 'RESULTED', 'CANCELLED')),
    cancelled_at   timestamptz,
    cancelled_by   text,
    cancel_reason  text CHECK (length(cancel_reason) <= 300),
    UNIQUE (order_id, test_id),
    CONSTRAINT lab_item_cancel CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL))
);
CREATE INDEX lab_order_item_open ON lab_order_item (tenant_id, status);

CREATE TABLE lab_result (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    order_item_id      uuid NOT NULL REFERENCES lab_order_item(id),
    patient_id         uuid NOT NULL REFERENCES patient(id),
    upload_id          text NOT NULL CHECK (upload_id ~ '^[A-Za-z0-9_-]{8,64}$'),   -- the screen's key: a repeated upload is saved once
    content_type       text NOT NULL CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    file               bytea NOT NULL CHECK (length(file) BETWEEN 1 AND 10485760),
    file_name          text NOT NULL CHECK (length(file_name) BETWEEN 1 AND 200),
    sha256             text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    summary            text CHECK (length(summary) <= 500),
    abnormal           boolean NOT NULL DEFAULT false,
    reported_on        date,                         -- the date on the lab's report
    supersedes         uuid REFERENCES lab_result(id),
    correction_reason  text CHECK (length(correction_reason) <= 300),
    uploaded_at        timestamptz NOT NULL,
    uploaded_by        text NOT NULL,
    uploaded_by_name   text NOT NULL,
    UNIQUE (order_item_id, upload_id),
    CONSTRAINT lab_result_correction CHECK ((supersedes IS NULL) = (correction_reason IS NULL))
);
CREATE INDEX lab_result_patient ON lab_result (tenant_id, patient_id, uploaded_at DESC);

CREATE TABLE lab_result_review (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    result_id         uuid NOT NULL UNIQUE REFERENCES lab_result(id),
    reviewed_at       timestamptz NOT NULL,
    reviewed_by       text NOT NULL,
    reviewed_by_name  text NOT NULL,
    comment           text CHECK (length(comment) <= 300)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['lab_test', 'lab_order', 'lab_order_item', 'lab_result', 'lab_result_review'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (name, category, sample, active, version, updated_at, updated_by) ON lab_test TO amracare_app;
GRANT UPDATE (status, cancelled_at, cancelled_by, cancel_reason) ON lab_order_item TO amracare_app;
