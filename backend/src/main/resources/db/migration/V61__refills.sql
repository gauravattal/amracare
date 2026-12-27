-- DEV-091 (handbook 9bh): a patient asks from the app for a refill of the prescription in force; a doctor approves
-- or declines it; the pharmacy prepares it and marks it ready, then collected. Insert-only: the request, and each
-- step as an event (like claims, 9ax); the state is the last event.

CREATE TABLE refill_request (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    prescription_id  uuid NOT NULL REFERENCES prescription(id),
    version          int NOT NULL CHECK (version >= 1),
    note             text CHECK (length(note) <= 300),
    phone            text NOT NULL CHECK (phone ~ '^\+91[0-9]{10}$'),   -- the verified number that asked (the patient or a guardian)
    requested_at     timestamptz NOT NULL,
    requested_by     text NOT NULL
);
CREATE INDEX refill_request_branch ON refill_request (facility_id, requested_at DESC);
CREATE INDEX refill_request_rx ON refill_request (prescription_id);
ALTER TABLE refill_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE refill_request FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON refill_request USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON refill_request TO amracare_app;

CREATE TABLE refill_event (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    refill_id   uuid NOT NULL REFERENCES refill_request(id),
    seq         int NOT NULL CHECK (seq >= 1),
    kind        text NOT NULL CHECK (kind IN ('APPROVED', 'DECLINED', 'READY', 'COLLECTED', 'CANCELLED')),
    text        text CHECK (length(text) <= 300),
    at          timestamptz NOT NULL,
    by_id       text NOT NULL,
    by_name     text NOT NULL,
    UNIQUE (refill_id, seq),
    CHECK (kind <> 'DECLINED' OR text IS NOT NULL)
);
ALTER TABLE refill_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE refill_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON refill_event USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON refill_event TO amracare_app;
