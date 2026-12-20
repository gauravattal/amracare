-- DEV-045: India's DPDP Act 2023 and DPDP Rules 2025 (duties apply from 13 May 2027): the privacy notice in English,
-- Marathi and Hindi, consent by purpose, and data-rights requests (access, correction, erasure, grievance, nominee)
-- answered within 90 days. Handbook 9ac; the legal review checklist is docs/legal/dpdp-checklist.md.

-- the hospital's privacy contact and policy (one row per hospital)
CREATE TABLE privacy_setting (
    tenant_id        uuid PRIMARY KEY REFERENCES tenant(id),
    officer_name     text NOT NULL CHECK (length(officer_name) BETWEEN 1 AND 100),     -- who answers requests and grievances
    officer_phone    text NOT NULL CHECK (officer_phone ~ '^\+91[6-9][0-9]{9}$'),
    officer_email    text NOT NULL CHECK (officer_email ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$' AND length(officer_email) <= 120),
    website          text CHECK (website ~ '^https://' AND length(website) <= 200),   -- Rule 3(c): the link for withdrawal and rights
    record_years     int NOT NULL DEFAULT 3 CHECK (record_years BETWEEN 3 AND 30),     -- medical records kept at least this long (IMC 1.3.1: 3)
    bill_years       int NOT NULL DEFAULT 8 CHECK (bill_years BETWEEN 6 AND 30),        -- bills and receipts (GST: 72 months after the annual return)
    processors       text NOT NULL CHECK (length(processors) BETWEEN 1 AND 1000),       -- who processes data for the hospital
    updated_at       timestamptz NOT NULL,
    updated_by       text NOT NULL,
    updated_name     text NOT NULL
);

-- published notices: a version has all three languages; never changed, a new version replaces it
CREATE TABLE privacy_notice (
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    version        int NOT NULL CHECK (version >= 1),
    lang           text NOT NULL CHECK (lang IN ('en', 'mr', 'hi')),
    body           text NOT NULL CHECK (length(body) BETWEEN 200 AND 20000),
    published_at   timestamptz NOT NULL,
    published_by   text NOT NULL,
    published_name text NOT NULL,
    PRIMARY KEY (tenant_id, version, lang)
);

-- consent, as a ledger: the latest event per patient and purpose is the state. Never changed or deleted (s.6(10): the
-- hospital must be able to prove consent).
--   CARE      the notice was given and the patient agreed to registration and care records
--   MESSAGES  service messages (appointments, queue, reports); sent unless withdrawn (s.7(a), data given for a purpose)
--   OFFERS    health camps and offers; only after an explicit yes (pre-ticked boxes are not consent)
CREATE TABLE consent_event (
    id              uuid PRIMARY KEY,
    seq             bigint GENERATED ALWAYS AS IDENTITY UNIQUE,   -- the order of events, even within one instant
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    patient_id      uuid NOT NULL REFERENCES patient(id),
    purpose         text NOT NULL CHECK (purpose IN ('CARE', 'MESSAGES', 'OFFERS')),
    action          text NOT NULL CHECK (action IN ('GIVEN', 'WITHDRAWN')),
    notice_version  int,                                    -- the notice shown, for GIVEN
    notice_lang     text CHECK (notice_lang IN ('en', 'mr', 'hi')),
    channel         text NOT NULL CHECK (channel IN ('DESK', 'APP', 'REQUEST')),
    given_by        text NOT NULL CHECK (given_by IN ('SELF', 'GUARDIAN', 'NOMINEE')),
    given_by_name   text CHECK (length(given_by_name) <= 100),   -- the guardian's or nominee's name
    at              timestamptz NOT NULL,
    recorded_by     text NOT NULL,                          -- staff user id, or 'patient-app:<phone>'
    recorded_name   text NOT NULL,
    CHECK (action = 'WITHDRAWN' OR (notice_version IS NOT NULL AND notice_lang IS NOT NULL)),
    CHECK ((given_by = 'SELF') = (given_by_name IS NULL))
);
CREATE INDEX consent_event_patient ON consent_event (tenant_id, patient_id, purpose, seq DESC);

-- data-rights requests (ss.11–14, Rule 14): due 90 days after they are received
CREATE TABLE data_request (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    facility_id       uuid NOT NULL REFERENCES facility(id),
    patient_id        uuid NOT NULL REFERENCES patient(id),
    kind              text NOT NULL CHECK (kind IN ('ACCESS', 'CORRECTION', 'ERASURE', 'GRIEVANCE', 'NOMINEE')),
    details           text NOT NULL CHECK (length(details) BETWEEN 1 AND 2000),
    channel           text NOT NULL CHECK (channel IN ('DESK', 'APP')),
    made_by           text NOT NULL CHECK (made_by IN ('SELF', 'GUARDIAN', 'NOMINEE')),
    made_by_name      text CHECK (length(made_by_name) <= 100),
    identity_check    text CHECK (length(identity_check) BETWEEN 3 AND 200),   -- how the person was identified
    received_at       timestamptz NOT NULL,
    received_by       text NOT NULL,
    received_name     text NOT NULL,
    due_on            date NOT NULL,                                           -- received + 90 days (Rule 14(3))
    status            text NOT NULL CHECK (status IN ('OPEN', 'DONE', 'REFUSED')),
    response          text CHECK (length(response) BETWEEN 10 AND 4000),       -- what the person is told
    decided_at        timestamptz,
    decided_by        text,
    decided_name      text,
    retain_until      date,                                                    -- erasure: records kept by law until
    CHECK ((made_by = 'SELF') = (made_by_name IS NULL)),
    CHECK ((status = 'OPEN') = (decided_at IS NULL) AND (status = 'OPEN') = (response IS NULL)),
    CHECK (status = 'OPEN' OR identity_check IS NOT NULL)                       -- nobody's data goes out unchecked
);
CREATE INDEX data_request_open ON data_request (tenant_id, due_on) WHERE status = 'OPEN';
CREATE INDEX data_request_patient ON data_request (tenant_id, patient_id, received_at DESC);

-- an erased patient: contact details removed, no messages; health and billing records kept until the law allows
ALTER TABLE patient ADD COLUMN restricted_at timestamptz;
ALTER TABLE patient ADD COLUMN erase_after date;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['privacy_setting', 'privacy_notice', 'consent_event', 'data_request'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);   -- no DELETE
    END LOOP;
END $$;
GRANT UPDATE (officer_name, officer_phone, officer_email, website, record_years, bill_years, processors, updated_at, updated_by, updated_name)
    ON privacy_setting TO amracare_app;
-- a request is answered once: its kind, details, patient and dates never change
GRANT UPDATE (identity_check, status, response, decided_at, decided_by, decided_name, retain_until) ON data_request TO amracare_app;
