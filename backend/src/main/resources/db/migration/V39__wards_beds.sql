-- DEV-050 (handbook 9aj): wards, beds, bed classes and their tariffs, and the bed board.
-- A bed class (General, Semi-private, ICU…) points at a ROOM charge in the charge master: its daily rate, with GST.
-- A ward belongs to one branch; a bed to one ward and one class. Beds and wards are switched off, never deleted.
-- A bed is FREE, OCCUPIED (only admissions set this, DEV-051), CLEANING (after a discharge) or BLOCKED (with a reason).

CREATE TABLE bed_class (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    charge_item_id  uuid NOT NULL REFERENCES charge_item(id),
    active          boolean NOT NULL DEFAULT true,
    version         int NOT NULL DEFAULT 1,
    created_at      timestamptz NOT NULL,
    created_by      text NOT NULL,
    UNIQUE (tenant_id, name)
);
ALTER TABLE bed_class ENABLE ROW LEVEL SECURITY;
ALTER TABLE bed_class FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bed_class USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON bed_class TO amracare_app;
GRANT UPDATE (name, charge_item_id, active, version) ON bed_class TO amracare_app;

CREATE TABLE ward (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    facility_id  uuid NOT NULL REFERENCES facility(id),
    name         text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    floor        text CHECK (length(floor) BETWEEN 1 AND 30),
    kind         text NOT NULL CHECK (kind IN ('GENERAL', 'ICU', 'MATERNITY', 'PAEDIATRIC', 'PRIVATE', 'OTHER')),
    active       boolean NOT NULL DEFAULT true,
    version      int NOT NULL DEFAULT 1,
    created_at   timestamptz NOT NULL,
    created_by   text NOT NULL,
    UNIQUE (facility_id, name)
);
CREATE INDEX ward_tenant ON ward (tenant_id, facility_id);
ALTER TABLE ward ENABLE ROW LEVEL SECURITY;
ALTER TABLE ward FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ward USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ward TO amracare_app;
GRANT UPDATE (name, floor, kind, active, version) ON ward TO amracare_app;

CREATE TABLE bed (
    id                     uuid PRIMARY KEY,
    tenant_id              uuid NOT NULL REFERENCES tenant(id),
    ward_id                uuid NOT NULL REFERENCES ward(id),
    bed_class_id           uuid NOT NULL REFERENCES bed_class(id),
    code                   text NOT NULL CHECK (code ~ '^[A-Za-z0-9-]{1,12}$'),
    status                 text NOT NULL DEFAULT 'FREE' CHECK (status IN ('FREE', 'OCCUPIED', 'CLEANING', 'BLOCKED')),
    blocked_reason         text CHECK (length(blocked_reason) BETWEEN 3 AND 200),
    occupied_since         timestamptz,
    expected_discharge_on  date,
    status_changed_at      timestamptz NOT NULL,
    status_changed_by      text NOT NULL,
    active                 boolean NOT NULL DEFAULT true,
    version                int NOT NULL DEFAULT 1,
    created_at             timestamptz NOT NULL,
    created_by             text NOT NULL,
    UNIQUE (ward_id, code),
    CHECK ((status = 'BLOCKED') = (blocked_reason IS NOT NULL)),
    CHECK ((status = 'OCCUPIED') = (occupied_since IS NOT NULL)),
    CHECK (expected_discharge_on IS NULL OR status = 'OCCUPIED'),
    CHECK (active OR status IN ('FREE', 'BLOCKED'))
);
CREATE INDEX bed_tenant ON bed (tenant_id, ward_id);
ALTER TABLE bed ENABLE ROW LEVEL SECURITY;
ALTER TABLE bed FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bed USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON bed TO amracare_app;
GRANT UPDATE (bed_class_id, status, blocked_reason, occupied_since, expected_discharge_on, status_changed_at, status_changed_by, active, version)
    ON bed TO amracare_app;
