-- DEV-047: patient web pages without an app (handbook 9ad). A live token status page behind a secret link in the
-- token message, and a booking page per branch with a one-time code sent to the patient's mobile. Plain HTML from
-- the server, no JavaScript, for basic Android browsers on 3G. Link codes are stored only as their SHA-256.

-- the link in a token message: opens that one token's status, until the day after its session
CREATE TABLE token_link (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    token_id      uuid NOT NULL REFERENCES queue_token(id),
    code_hash     text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    created_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL,
    last_seen_at  timestamptz,
    CHECK (expires_at > created_at)
);
CREATE INDEX token_link_token ON token_link (tenant_id, token_id);

-- a branch's public booking link (shared on a poster, WhatsApp status or Google Maps); stopped links stay as history
CREATE TABLE booking_link (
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

-- a booking being confirmed: the slot and the person's details wait for the code sent to the mobile
CREATE TABLE web_booking (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    link_id         uuid NOT NULL REFERENCES booking_link(id),
    session_key     text NOT NULL,
    slot_start      timestamp NOT NULL,
    full_name       text NOT NULL CHECK (length(full_name) BETWEEN 2 AND 100),
    phone           text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    age_years       int NOT NULL CHECK (age_years BETWEEN 0 AND 120),
    sex             text NOT NULL CHECK (sex IN ('MALE', 'FEMALE', 'OTHER')),
    lang            text NOT NULL CHECK (lang IN ('en', 'mr', 'hi')),
    code_hash       text NOT NULL CHECK (code_hash ~ '^[0-9a-f]{64}$'),   -- SHA-256 of the 6-digit code and this booking's id
    attempts        int NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at      timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    status          text NOT NULL CHECK (status IN ('PENDING', 'BOOKED', 'FAILED')),
    appointment_id  uuid REFERENCES appointment(id),
    patient_id      uuid REFERENCES patient(id),
    finished_at     timestamptz,
    CHECK ((status = 'BOOKED') = (appointment_id IS NOT NULL)),
    CHECK ((status = 'PENDING') = (finished_at IS NULL))
);
CREATE INDEX web_booking_phone ON web_booking (tenant_id, phone, created_at DESC);
CREATE INDEX web_booking_link ON web_booking (link_id, created_at DESC);

ALTER TABLE appointment DROP CONSTRAINT appointment_source_check;
ALTER TABLE appointment ADD CONSTRAINT appointment_source_check CHECK (source IN ('DESK', 'PHONE', 'WAITLIST', 'DOCTOR', 'MOVED', 'WEB'));

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['token_link', 'booking_link', 'web_booking'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);   -- no DELETE
    END LOOP;
END $$;
-- a page opened by its code finds exactly its own row, before the hospital is known (as display_by_code, V14)
CREATE POLICY token_link_by_code ON token_link FOR SELECT USING (code_hash = nullif(current_setting('app.link_code', true), ''));
CREATE POLICY booking_link_by_code ON booking_link FOR SELECT USING (code_hash = nullif(current_setting('app.link_code', true), ''));
GRANT UPDATE (last_seen_at) ON token_link TO amracare_app;
GRANT UPDATE (revoked_at, revoked_by, last_seen_at) ON booking_link TO amracare_app;
GRANT UPDATE (attempts, status, appointment_id, patient_id, finished_at) ON web_booking TO amracare_app;
