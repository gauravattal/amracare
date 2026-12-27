-- DEV-073 (handbook 9ax): the claim tracker. A claim is made from a final bill with a payer's share (DEV-060) and
-- followed through insert-only events: submitted, a query with a deadline and its answer, an enhancement of the
-- amount claimed, settlements (with deduction lines and reasons), a rejection with a reason code, an appeal. What the
-- payer did not pay is moved to the patient (the patient's due on the same final bill grows; the bill itself never
-- changes) or written off, which another person with CLAIM_WRITE_OFF approves. Claim papers are kept as files.

CREATE TABLE claim (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    bill_id        uuid NOT NULL UNIQUE REFERENCES bill(id),
    admission_id   uuid NOT NULL REFERENCES admission(id),
    patient_id     uuid NOT NULL REFERENCES patient(id),
    payer_id       uuid NOT NULL REFERENCES payer(id),
    preauth_id     uuid REFERENCES preauth(id),
    claimed_paise  bigint NOT NULL CHECK (claimed_paise > 0),        -- the payer's share when made; enhancements are events
    created_at     timestamptz NOT NULL,
    created_by     text NOT NULL,
    created_name   text NOT NULL
);
CREATE INDEX claim_payer ON claim (payer_id);
ALTER TABLE claim ENABLE ROW LEVEL SECURITY;
ALTER TABLE claim FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON claim USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON claim TO amracare_app;

CREATE TABLE claim_event (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    claim_id       uuid NOT NULL REFERENCES claim(id),
    seq            int NOT NULL CHECK (seq >= 1),
    kind           text NOT NULL CHECK (kind IN ('SUBMITTED', 'QUERY', 'QUERY_ANSWERED', 'ENHANCED', 'SETTLED', 'REJECTED', 'APPEALED',
                                                 'TO_PATIENT', 'WRITE_OFF_ASKED', 'WRITE_OFF_APPROVED', 'WRITE_OFF_REFUSED')),
    amount_paise   bigint CHECK (amount_paise >= 0),
    claim_number   text CHECK (length(claim_number) BETWEEN 1 AND 60),
    due_on         date,
    reason_code    text CHECK (reason_code IN ('NOT_COVERED', 'WAITING_PERIOD', 'PRE_EXISTING', 'POLICY_LAPSED', 'DOCUMENTS_INCOMPLETE',
                                               'NON_DISCLOSURE', 'LATE_INTIMATION', 'OTHER')),
    text           text CHECK (length(text) BETWEEN 1 AND 1000),
    reference      text CHECK (length(reference) BETWEEN 1 AND 60),
    occurred_on    date NOT NULL,                       -- the date on the payer's letter or portal
    answers        uuid REFERENCES claim_event(id),     -- QUERY_ANSWERED: the query; WRITE_OFF_APPROVED/REFUSED: the ask
    recorded_at    timestamptz NOT NULL,
    recorded_by    text NOT NULL,
    recorded_name  text NOT NULL,
    UNIQUE (claim_id, seq),
    CHECK (kind <> 'QUERY' OR (due_on IS NOT NULL AND text IS NOT NULL)),
    CHECK (kind <> 'REJECTED' OR reason_code IS NOT NULL),
    CHECK (kind NOT IN ('QUERY_ANSWERED', 'WRITE_OFF_APPROVED', 'WRITE_OFF_REFUSED') OR answers IS NOT NULL),
    CHECK (kind NOT IN ('ENHANCED', 'SETTLED', 'TO_PATIENT', 'WRITE_OFF_ASKED') OR amount_paise IS NOT NULL)
);
CREATE UNIQUE INDEX claim_event_answered_once ON claim_event (answers) WHERE answers IS NOT NULL;
CREATE INDEX claim_event_query_due ON claim_event (due_on) WHERE kind = 'QUERY';
ALTER TABLE claim_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE claim_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON claim_event USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON claim_event TO amracare_app;

-- what a settlement held back, line by line
CREATE TABLE claim_deduction (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    event_id       uuid NOT NULL REFERENCES claim_event(id),
    reason         text NOT NULL CHECK (reason IN ('TDS', 'NON_PAYABLE_ITEMS', 'ROOM_RENT_LIMIT', 'COPAY', 'PROPORTIONATE', 'TARIFF_DIFFERENCE', 'OTHER')),
    amount_paise   bigint NOT NULL CHECK (amount_paise > 0),
    note           text CHECK (length(note) <= 200)
);
ALTER TABLE claim_deduction ENABLE ROW LEVEL SECURITY;
ALTER TABLE claim_deduction FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON claim_deduction USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON claim_deduction TO amracare_app;

-- claim papers (PDF, JPEG or PNG, at most 10 MB), kept as sent
CREATE TABLE claim_document (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    claim_id       uuid NOT NULL REFERENCES claim(id),
    upload_id      text NOT NULL CHECK (length(upload_id) BETWEEN 8 AND 64),
    name           text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    content_type   text NOT NULL CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    file           bytea NOT NULL CHECK (octet_length(file) BETWEEN 1 AND 10485760),
    file_name      text NOT NULL,
    sha256         text NOT NULL,
    uploaded_at    timestamptz NOT NULL,
    uploaded_by    text NOT NULL,
    uploaded_name  text NOT NULL,
    UNIQUE (claim_id, upload_id)
);
ALTER TABLE claim_document ENABLE ROW LEVEL SECURITY;
ALTER TABLE claim_document FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON claim_document USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON claim_document TO amracare_app;

-- who is reminded before a query's deadline
CREATE TABLE claims_setting (
    tenant_id       uuid PRIMARY KEY REFERENCES tenant(id),
    reminder_name   text CHECK (length(reminder_name) BETWEEN 2 AND 100),
    reminder_phone  text CHECK (length(reminder_phone) BETWEEN 10 AND 20),
    reminder_lang   text NOT NULL DEFAULT 'en' CHECK (reminder_lang IN ('en', 'mr', 'hi')),
    remind_days     int NOT NULL DEFAULT 2 CHECK (remind_days BETWEEN 1 AND 15),
    version         int NOT NULL DEFAULT 0,
    updated_at      timestamptz,
    updated_by      text
);
ALTER TABLE claims_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE claims_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON claims_setting USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON claims_setting TO amracare_app;
GRANT UPDATE (reminder_name, reminder_phone, reminder_lang, remind_days, version, updated_at, updated_by) ON claims_setting TO amracare_app;

-- the hospitals the reminder job looks at (like ipd_tenant: ids only)
CREATE TABLE claim_tenant (
    tenant_id    uuid PRIMARY KEY REFERENCES tenant(id),
    added_at     timestamptz NOT NULL DEFAULT now(),
    checked_at   timestamptz
);
GRANT SELECT, INSERT ON claim_tenant TO amracare_app;
GRANT UPDATE (checked_at) ON claim_tenant TO amracare_app;

-- billing: what the payer did not pay and the patient now owes (moved from a claim); the final bill is not changed
CREATE TABLE bill_payer_shortfall (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    bill_id          uuid NOT NULL REFERENCES bill(id),
    claim_event_id   uuid NOT NULL UNIQUE REFERENCES claim_event(id),
    amount_paise     bigint NOT NULL CHECK (amount_paise > 0),
    created_at       timestamptz NOT NULL,
    created_by       text NOT NULL
);
CREATE INDEX bill_payer_shortfall_bill ON bill_payer_shortfall (bill_id);
ALTER TABLE bill_payer_shortfall ENABLE ROW LEVEL SECURITY;
ALTER TABLE bill_payer_shortfall FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bill_payer_shortfall USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON bill_payer_shortfall TO amracare_app;
