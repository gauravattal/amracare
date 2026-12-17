-- DEV-027: the OPD token queue. Handbook section 9j.
-- One queue per OPD session (session_key from SessionCalendar, so a night clinic's tokens belong to the day it starts:
-- EC-16). queue_session holds the token counter and the queue's state; queue_token is one patient's place in line.
-- Nothing is deleted: a token ends as DONE, NO_SHOW, CANCELLED or MOVED.

CREATE TABLE queue_session (
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    session_key   text NOT NULL,
    session_date  date NOT NULL,
    facility_id   uuid NOT NULL REFERENCES facility(id),
    doctor_id     uuid NOT NULL REFERENCES doctor(id),
    next_number   int  NOT NULL DEFAULT 1 CHECK (next_number BETWEEN 1 AND 9999),   -- EC-10: taken under a row lock
    late_minutes  int CHECK (late_minutes BETWEEN 1 AND 480),                        -- EC-11: doctor running late
    late_count    int  NOT NULL DEFAULT 0,                                            -- how many delay notices were sent
    moved_to      text,                                                              -- EC-11: the queue moved to this session
    move_reason   text,
    version       int  NOT NULL DEFAULT 0,                                            -- +1 on every change; screens compare it
    updated_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, session_key)
);

CREATE TABLE queue_token (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    doctor_id       uuid NOT NULL REFERENCES doctor(id),
    session_key     text NOT NULL,
    session_date    date NOT NULL,
    number          int  NOT NULL CHECK (number BETWEEN 1 AND 9999),
    patient_id      uuid NOT NULL REFERENCES patient(id),
    appointment_id  uuid REFERENCES appointment(id),
    kind            text NOT NULL CHECK (kind IN ('WALK_IN', 'BOOKED', 'EMERGENCY')),
    status          text NOT NULL DEFAULT 'WAITING'
                    CHECK (status IN ('WAITING', 'CALLED', 'DONE', 'SKIPPED', 'NO_SHOW', 'CANCELLED', 'MOVED')),
    sort_key        numeric(20, 6) NOT NULL,            -- place in line: seconds since 1970 of arrival (or slot), adjusted by moves
    recalled        boolean NOT NULL DEFAULT false,     -- EC-13: missed once and put back after the next tokens
    notified_ahead  int,                                -- EC-12: patients ahead when last told
    near_notified   boolean NOT NULL DEFAULT false,     -- "your turn is near" sent
    note            text,
    issued_at       timestamptz NOT NULL,
    issued_by       text NOT NULL,
    called_at       timestamptz,
    called_by       text,
    finished_at     timestamptz,
    finished_by     text,
    cancel_reason   text,
    moved_to_token  uuid REFERENCES queue_token(id),
    version         int NOT NULL DEFAULT 0,
    CONSTRAINT queue_token_cancel CHECK ((status = 'CANCELLED') = (cancel_reason IS NOT NULL) OR status = 'MOVED')
);
-- EC-10: a number is never given twice in a session, one token at a time is with the doctor, and a patient has one
-- live token per session.
CREATE UNIQUE INDEX queue_token_number ON queue_token (tenant_id, session_key, number);
CREATE UNIQUE INDEX queue_token_one_called ON queue_token (tenant_id, session_key) WHERE status = 'CALLED';
CREATE UNIQUE INDEX queue_token_one_live ON queue_token (tenant_id, session_key, patient_id) WHERE status IN ('WAITING', 'CALLED', 'SKIPPED');
CREATE INDEX queue_token_session ON queue_token (tenant_id, session_key, status, sort_key);
CREATE INDEX queue_token_appointment ON queue_token (appointment_id) WHERE appointment_id IS NOT NULL;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['queue_session', 'queue_token'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE ON %I TO amracare_app', t);   -- no DELETE
    END LOOP;
END $$;

-- EC-11: an appointment moved to another doctor's session is booked there with source MOVED.
ALTER TABLE appointment DROP CONSTRAINT appointment_source_check;
ALTER TABLE appointment ADD CONSTRAINT appointment_source_check CHECK (source IN ('DESK', 'PHONE', 'WAITLIST', 'DOCTOR', 'MOVED'));
