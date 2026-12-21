-- DEV-024 (handbook 9ai): ABHA-ready records and the clinic's own QR self-registration.
-- ABHA (Ayushman Bharat Health Account) fields are stored now, as the patient gives them; linking and verifying them
-- with ABDM is later work. Each visit carries a care-context id from today, so its records can be linked to ABHA later
-- without changing any visit (visits are insert-only).

-- the patient's ABHA number (14 digits) and ABHA address (name@abdm), and whether anyone has verified them
ALTER TABLE patient NO FORCE ROW LEVEL SECURITY;
UPDATE patient SET abha_number = NULL WHERE abha_number IS NOT NULL AND abha_number !~ '^[0-9]{14}$';
ALTER TABLE patient FORCE ROW LEVEL SECURITY;
ALTER TABLE patient ADD CONSTRAINT patient_abha_number_format CHECK (abha_number ~ '^[0-9]{14}$');
ALTER TABLE patient ADD COLUMN abha_address text CHECK (abha_address ~ '^[a-z0-9][a-z0-9._]{2,31}@(abdm|sbx)$');
ALTER TABLE patient ADD COLUMN abha_status text NOT NULL DEFAULT 'NONE' CHECK (abha_status IN ('NONE', 'SELF_DECLARED', 'VERIFIED'));
ALTER TABLE patient ADD CONSTRAINT patient_abha_status CHECK ((abha_status = 'NONE') = (abha_number IS NULL AND abha_address IS NULL));
-- how the record began: at the desk, from a web booking, or by the patient on the clinic's QR form
ALTER TABLE patient ADD COLUMN registered_via text NOT NULL DEFAULT 'DESK' CHECK (registered_via IN ('DESK', 'WEB_BOOKING', 'SELF_QR'));

-- ABDM care contexts: one per visit, made when the visit is (a volatile default fills old visits once)
ALTER TABLE encounter ADD COLUMN care_context_id uuid NOT NULL DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX encounter_care_context ON encounter (care_context_id);

-- a branch's self-registration link (printed as a QR at the desk): shown once, only its SHA-256 kept
CREATE TABLE selfreg_link (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    name          text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    code_hash     text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    revoked_at    timestamptz,
    revoked_by    text,
    last_seen_at  timestamptz,
    CHECK ((revoked_at IS NULL) = (revoked_by IS NULL))
);
ALTER TABLE selfreg_link ENABLE ROW LEVEL SECURITY;
ALTER TABLE selfreg_link FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON selfreg_link USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
CREATE POLICY selfreg_link_by_code ON selfreg_link FOR SELECT USING (code_hash = nullif(current_setting('app.selfreg_code', true), ''));
GRANT SELECT, INSERT ON selfreg_link TO amracare_app;
GRANT UPDATE (revoked_at, revoked_by, last_seen_at) ON selfreg_link TO amracare_app;

-- a self-registration waiting for the code sent to the mobile
CREATE TABLE selfreg_request (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    link_id       uuid NOT NULL REFERENCES selfreg_link(id),
    full_name     text NOT NULL CHECK (length(full_name) BETWEEN 2 AND 120),
    phone         text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    age_years     int NOT NULL CHECK (age_years BETWEEN 0 AND 120),
    sex           text NOT NULL CHECK (sex IN ('MALE', 'FEMALE', 'OTHER')),
    lang          text NOT NULL CHECK (lang IN ('en', 'mr', 'hi')),
    locality      text CHECK (length(locality) <= 80),
    abha_number   text CHECK (abha_number ~ '^[0-9]{14}$'),
    abha_address  text CHECK (abha_address ~ '^[a-z0-9][a-z0-9._]{2,31}@(abdm|sbx)$'),
    code_hash     text NOT NULL CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    attempts      int NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL,
    status        text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
    patient_id    uuid REFERENCES patient(id),
    finished_at   timestamptz,
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '10 minutes'),
    CHECK ((status = 'DONE') = (patient_id IS NOT NULL))
);
CREATE INDEX selfreg_request_phone ON selfreg_request (phone, created_at);
CREATE INDEX selfreg_request_link ON selfreg_request (link_id, created_at);
ALTER TABLE selfreg_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE selfreg_request FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON selfreg_request USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON selfreg_request TO amracare_app;
GRANT UPDATE (attempts, status, patient_id, finished_at) ON selfreg_request TO amracare_app;
