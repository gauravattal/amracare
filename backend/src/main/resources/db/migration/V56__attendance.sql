-- DEV-078 (handbook 9bc): attendance from the phone (the staff web app on a phone): check in and out with the phone's
-- location and, where the branch asks for it, a selfie (EC-52).
--
-- A check-in or check-out is a punch (insert-only) with the place it was made and how far that is from the branch.
-- A day's attendance pairs a check-in with its check-out; it belongs to the duty it matches (a night duty's day is the
-- day it starts, EC-51) or else to the day of the check-in. A check-in left open is flagged the next morning, and then
-- only a supervisor confirms the hours (EC-52). Selfies are kept 90 days, then erased; the punch stays.

CREATE TABLE attendance_setting (
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid PRIMARY KEY REFERENCES facility(id),
    latitude           numeric(9, 6) CHECK (latitude BETWEEN -90 AND 90),
    longitude          numeric(9, 6) CHECK (longitude BETWEEN -180 AND 180),
    radius_m           int NOT NULL DEFAULT 150 CHECK (radius_m BETWEEN 30 AND 2000),
    max_accuracy_m     int NOT NULL DEFAULT 100 CHECK (max_accuracy_m BETWEEN 10 AND 1000),
    selfie_required    boolean NOT NULL DEFAULT true,
    version            int NOT NULL DEFAULT 0,
    updated_at         timestamptz NOT NULL,
    updated_by         text NOT NULL,
    CHECK ((latitude IS NULL) = (longitude IS NULL))
);

CREATE TABLE attendance_day (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),
    staff_id           uuid NOT NULL REFERENCES staff_member(id),
    day                date NOT NULL,                          -- the matched duty's day, or the day of the check-in
    duty_id            uuid REFERENCES roster_entry(id),
    in_at              timestamptz NOT NULL,
    expected_end       timestamptz NOT NULL,                   -- the duty's end, or 12 hours after the check-in
    out_at             timestamptz,
    status             text NOT NULL CHECK (status IN ('OPEN', 'CLOSED', 'FLAGGED', 'CONFIRMED')),
    flagged_at         timestamptz,
    confirmed_minutes  int CHECK (confirmed_minutes BETWEEN 0 AND 1440),
    confirmed_at       timestamptz,
    confirmed_by       text,
    confirmed_name     text,
    confirm_note       text CHECK (length(confirm_note) BETWEEN 2 AND 200),
    CHECK (status <> 'CLOSED' OR out_at IS NOT NULL),
    CHECK (status NOT IN ('FLAGGED', 'CONFIRMED') OR flagged_at IS NOT NULL),
    CHECK ((status = 'CONFIRMED') = (confirmed_at IS NOT NULL AND confirmed_minutes IS NOT NULL AND confirmed_by IS NOT NULL)),
    CHECK (out_at IS NULL OR out_at > in_at)
);
CREATE UNIQUE INDEX attendance_one_open ON attendance_day (staff_id) WHERE status IN ('OPEN', 'FLAGGED');
CREATE INDEX attendance_day_branch ON attendance_day (tenant_id, facility_id, day);

CREATE TABLE attendance_punch (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),
    staff_id           uuid NOT NULL REFERENCES staff_member(id),
    attendance_id      uuid NOT NULL REFERENCES attendance_day(id),
    kind               text NOT NULL CHECK (kind IN ('IN', 'OUT')),
    at                 timestamptz NOT NULL,
    latitude           numeric(9, 6) NOT NULL,
    longitude          numeric(9, 6) NOT NULL,
    accuracy_m         int NOT NULL CHECK (accuracy_m >= 0),
    distance_m         int NOT NULL CHECK (distance_m >= 0),
    upload_id          text NOT NULL CHECK (upload_id ~ '^[A-Za-z0-9_-]{8,64}$'),
    selfie             bytea CHECK (selfie IS NULL OR octet_length(selfie) <= 1048576),
    selfie_sha256      text,
    selfie_erased_at   timestamptz,
    UNIQUE (staff_id, upload_id),
    UNIQUE (attendance_id, kind)
);

-- the hospitals the flag job looks at (ids only, like claim_tenant)
CREATE TABLE attendance_tenant (
    tenant_id    uuid PRIMARY KEY REFERENCES tenant(id),
    added_at     timestamptz NOT NULL DEFAULT now(),
    checked_at   timestamptz
);
GRANT SELECT, INSERT ON attendance_tenant TO amracare_app;
GRANT UPDATE (checked_at) ON attendance_tenant TO amracare_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['attendance_setting', 'attendance_day', 'attendance_punch'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (latitude, longitude, radius_m, max_accuracy_m, selfie_required, version, updated_at, updated_by) ON attendance_setting TO amracare_app;
GRANT UPDATE (out_at, status, flagged_at, confirmed_minutes, confirmed_at, confirmed_by, confirmed_name, confirm_note) ON attendance_day TO amracare_app;
GRANT UPDATE (selfie, selfie_erased_at) ON attendance_punch TO amracare_app;
