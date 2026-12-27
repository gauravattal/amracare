-- DEV-096 (handbook 9bl): lab analysers send results through the AmraCare lab bridge (tools/lab-bridge), which
-- speaks the analyser's protocol (HL7 v2 over MLLP, or ASTM E1381/E1394) and posts each message with the analyser's
-- key. The key is stored only as its SHA-256. A message's specimen id is the test's sample id on the lab desk; a
-- match becomes the test's result (with a PDF), anything else waits on the lab desk to be attached by hand.

CREATE TABLE lab_analyser (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    name          text NOT NULL CHECK (length(name) BETWEEN 2 AND 60),
    model         text NOT NULL CHECK (length(model) BETWEEN 2 AND 60),
    protocol      text NOT NULL CHECK (protocol IN ('HL7', 'ASTM')),
    active        boolean NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    created_name  text NOT NULL,
    last_message_at timestamptz
);
ALTER TABLE lab_analyser ENABLE ROW LEVEL SECURITY;
ALTER TABLE lab_analyser FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lab_analyser USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON lab_analyser TO amracare_app;
GRANT UPDATE (active, last_message_at) ON lab_analyser TO amracare_app;

-- the key's hash to its hospital and analyser: read before the hospital is known, so ids only and no row-level security
CREATE TABLE lab_analyser_key (
    key_hash     text PRIMARY KEY CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    analyser_id  uuid NOT NULL UNIQUE REFERENCES lab_analyser(id)
);
GRANT SELECT, INSERT ON lab_analyser_key TO amracare_app;

-- every message received, as sent (insert-only), with what became of each specimen in it
CREATE TABLE lab_analyser_message (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    analyser_id   uuid NOT NULL REFERENCES lab_analyser(id),
    received_at   timestamptz NOT NULL,
    control_id    text CHECK (length(control_id) <= 64),
    raw           text NOT NULL CHECK (length(raw) <= 200000),
    error         text CHECK (length(error) <= 300)
);
CREATE INDEX lab_analyser_message_received ON lab_analyser_message (analyser_id, received_at DESC);
ALTER TABLE lab_analyser_message ENABLE ROW LEVEL SECURITY;
ALTER TABLE lab_analyser_message FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lab_analyser_message USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON lab_analyser_message TO amracare_app;

CREATE TABLE lab_analyser_specimen (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    message_id    uuid NOT NULL REFERENCES lab_analyser_message(id),
    sample_id     text NOT NULL CHECK (length(sample_id) BETWEEN 1 AND 40),
    results       jsonb NOT NULL,                                    -- [{code, name, value, units, range, flag}]
    order_item_id uuid REFERENCES lab_order_item(id),                -- matched when it arrived
    result_id     uuid REFERENCES lab_result(id)
);
CREATE INDEX lab_analyser_specimen_open ON lab_analyser_specimen (tenant_id) WHERE order_item_id IS NULL;
ALTER TABLE lab_analyser_specimen ENABLE ROW LEVEL SECURITY;
ALTER TABLE lab_analyser_specimen FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lab_analyser_specimen USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON lab_analyser_specimen TO amracare_app;

-- a specimen that did not match, attached to a test by the lab desk later (insert-only)
CREATE TABLE lab_analyser_attach (
    specimen_id   uuid PRIMARY KEY REFERENCES lab_analyser_specimen(id),
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    order_item_id uuid NOT NULL REFERENCES lab_order_item(id),
    result_id     uuid NOT NULL REFERENCES lab_result(id),
    attached_at   timestamptz NOT NULL,
    attached_by   text NOT NULL,
    attached_name text NOT NULL
);
ALTER TABLE lab_analyser_attach ENABLE ROW LEVEL SECURITY;
ALTER TABLE lab_analyser_attach FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON lab_analyser_attach USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON lab_analyser_attach TO amracare_app;
