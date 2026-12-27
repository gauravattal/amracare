-- DEV-080 (handbook 9be): staff licences (nursing council, pharmacy council, medical council) and what happens when
-- one expires (EC-55): reminders 60 and 15 days before, and on expiry the role that needs the licence is held back
-- until a renewed licence is recorded. Licences are insert-only: a renewal is a new row; the latest of a kind counts.

CREATE TABLE staff_licence (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    staff_id        uuid NOT NULL REFERENCES staff_member(id),
    kind            text NOT NULL CHECK (kind IN ('NURSING_COUNCIL', 'PHARMACY_COUNCIL', 'MEDICAL_COUNCIL')),
    number          text NOT NULL CHECK (length(number) BETWEEN 2 AND 40),
    council         text NOT NULL CHECK (length(council) BETWEEN 2 AND 120),
    valid_until     date NOT NULL,
    created_at      timestamptz NOT NULL,
    created_by      text NOT NULL,
    created_name    text NOT NULL
);
CREATE INDEX staff_licence_staff ON staff_licence (staff_id, kind, valid_until DESC);
ALTER TABLE staff_licence ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_licence FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_licence USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON staff_licence TO amracare_app;

-- roles held back because their licence expired: read on every request before the hospital is known, so ids only and
-- no row-level security (like ipd_tenant); a hold is lifted by setting held to false, never by deleting
CREATE TABLE role_hold (
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    user_id      text NOT NULL,
    role         text NOT NULL CHECK (role IN ('nurse', 'pharmacist', 'doctor')),
    held         boolean NOT NULL,
    since        timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, user_id, role)
);
GRANT SELECT, INSERT ON role_hold TO amracare_app;
GRANT UPDATE (held, since, updated_at) ON role_hold TO amracare_app;

CREATE TABLE licence_tenant (
    tenant_id    uuid PRIMARY KEY REFERENCES tenant(id),
    added_at     timestamptz NOT NULL DEFAULT now(),
    checked_at   timestamptz
);
GRANT SELECT, INSERT ON licence_tenant TO amracare_app;
GRANT UPDATE (checked_at) ON licence_tenant TO amracare_app;
