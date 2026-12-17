-- DEV-025: doctors, their weekly OPD timetable at each branch, and leave and one-day changes. Sessions and slots are
-- worked out from these (in.amracare.opd.SessionCalendar), so a change shows at once. Handbook section 9h.
-- All times are the branch's local time (India); nothing here is ever deleted.

-- A doctor who sees OPD patients. user_id links the doctor's staff login (Keycloak subject) when there is one.
CREATE TABLE doctor (
    id                  uuid PRIMARY KEY,
    tenant_id           uuid NOT NULL REFERENCES tenant(id),
    full_name           text NOT NULL,
    specialty           text NOT NULL,
    qualification       text,
    registration_number text,                         -- State Medical Council / NMC registration
    user_id             text,
    slot_minutes        int  NOT NULL DEFAULT 10 CHECK (slot_minutes BETWEEN 3 AND 120),
    active              boolean NOT NULL DEFAULT true,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz,
    version             int NOT NULL DEFAULT 0
);
CREATE INDEX doctor_tenant ON doctor (tenant_id, active, full_name);
CREATE UNIQUE INDEX doctor_user ON doctor (tenant_id, user_id) WHERE user_id IS NOT NULL;

-- The weekly timetable: "every Monday 10:00–13:00 at Rajapeth, 10-minute slots". end_time not after start_time means
-- the session runs past midnight (night clinic, EC-16); it still belongs to the day it starts.
-- A change to the timetable ends the old rule (valid_to) and starts a new one, so the past stays as it was.
CREATE TABLE schedule_rule (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    doctor_id     uuid NOT NULL REFERENCES doctor(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    weekday       int  NOT NULL CHECK (weekday BETWEEN 1 AND 7),       -- ISO: 1 Monday … 7 Sunday
    start_time    time NOT NULL,
    end_time      time NOT NULL,
    slot_minutes  int  NOT NULL CHECK (slot_minutes BETWEEN 3 AND 120),
    max_patients  int  CHECK (max_patients BETWEEN 1 AND 500),          -- a cap on patients, if the doctor wants one
    room          text,
    valid_from    date NOT NULL,
    valid_to      date,                                                -- last day it applies; NULL = until changed
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    text NOT NULL,
    ended_by      text,
    version       int NOT NULL DEFAULT 0,
    CONSTRAINT schedule_rule_not_empty CHECK (start_time <> end_time),
    -- valid_to = valid_from - 1 withdraws a rule before its first day
    CONSTRAINT schedule_rule_dates CHECK (valid_to IS NULL OR valid_to >= valid_from - 1)
);
CREATE INDEX schedule_rule_doctor ON schedule_rule (tenant_id, doctor_id);
CREATE INDEX schedule_rule_facility ON schedule_rule (tenant_id, facility_id, weekday);

-- Exceptions to the timetable:
--   LEAVE   the doctor is away from from_date to to_date (every branch, or only facility_id when given);
--   CANCEL  one session (rule_id) on from_date does not happen;
--   CHANGE  one session (rule_id) on from_date has other hours (start_time, end_time, slot_minutes);
--   EXTRA   a one-off session on from_date at facility_id.
-- Undone exceptions keep their row (undone_at).
CREATE TABLE schedule_exception (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    doctor_id     uuid NOT NULL REFERENCES doctor(id),
    kind          text NOT NULL CHECK (kind IN ('LEAVE', 'CANCEL', 'CHANGE', 'EXTRA')),
    facility_id   uuid REFERENCES facility(id),
    rule_id       uuid REFERENCES schedule_rule(id),
    from_date     date NOT NULL,
    to_date       date NOT NULL,
    start_time    time,
    end_time      time,
    slot_minutes  int CHECK (slot_minutes BETWEEN 3 AND 120),
    max_patients  int CHECK (max_patients BETWEEN 1 AND 500),
    room          text,
    reason        text NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    text NOT NULL,
    undone_at     timestamptz,
    undone_by     text,
    undo_reason   text,
    version       int NOT NULL DEFAULT 0,
    CONSTRAINT schedule_exception_dates CHECK (to_date >= from_date),
    CONSTRAINT schedule_exception_one_day CHECK (kind = 'LEAVE' OR to_date = from_date),
    CONSTRAINT schedule_exception_rule CHECK ((kind IN ('CANCEL', 'CHANGE')) = (rule_id IS NOT NULL)),
    CONSTRAINT schedule_exception_hours CHECK (
        (kind IN ('CHANGE', 'EXTRA')) = (start_time IS NOT NULL AND end_time IS NOT NULL AND slot_minutes IS NOT NULL)),
    CONSTRAINT schedule_exception_extra_place CHECK (kind <> 'EXTRA' OR facility_id IS NOT NULL),
    CONSTRAINT schedule_exception_undo CHECK (undone_at IS NULL OR (undone_by IS NOT NULL AND undo_reason IS NOT NULL))
);
CREATE INDEX schedule_exception_doctor ON schedule_exception (tenant_id, doctor_id, from_date);
CREATE INDEX schedule_exception_dates ON schedule_exception (tenant_id, from_date, to_date) WHERE undone_at IS NULL;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['doctor', 'schedule_rule', 'schedule_exception'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE ON %I TO amracare_app', t);   -- no DELETE
    END LOOP;
END $$;
