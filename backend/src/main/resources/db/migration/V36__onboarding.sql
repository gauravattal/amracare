-- DEV-020 (handbook 9ag): a clinic sets itself up. Signup makes the hospital (PENDING until the owner's mobile is
-- confirmed), its first branch with patient-number series, and the owner's login; then the setup checklist adds
-- hospital details, branches, departments, doctors, prices and the rest. staff_member is every staff login of the
-- hospital as the app knows it (DEV-021 invites, changes and disables them).

-- the hospital: a short code (the first part of every staff login name), whether signup finished, what kind it is
ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY;
ALTER TABLE tenant ADD COLUMN code text;
UPDATE tenant SET code = 'h' || substr(md5(id::text), 1, 8) WHERE code IS NULL;
ALTER TABLE tenant ALTER COLUMN code SET NOT NULL;
ALTER TABLE tenant ALTER COLUMN code SET DEFAULT 'h' || substr(md5(random()::text), 1, 10);   -- hospitals made outside signup (demo, tests)
ALTER TABLE tenant ADD CONSTRAINT tenant_code_format CHECK (code ~ '^[a-z][a-z0-9]{2,19}$');
ALTER TABLE tenant ADD CONSTRAINT tenant_code_unique UNIQUE (code);
ALTER TABLE tenant ADD COLUMN status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('PENDING', 'ACTIVE'));
ALTER TABLE tenant ADD COLUMN kind text CHECK (kind IN ('CLINIC', 'HOSPITAL', 'NURSING_HOME', 'DIAGNOSTIC_CENTRE'));
ALTER TABLE tenant ADD COLUMN phone text CHECK (phone ~ '^\+91[0-9]{10}$');
ALTER TABLE tenant ADD CONSTRAINT tenant_name_length CHECK (length(name) BETWEEN 2 AND 120);
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
-- signup inserts the hospital with app.tenant_id set to its new id (policy tenant_self); the code never changes
GRANT INSERT ON tenant TO amracare_app;
GRANT UPDATE (name, city, kind, phone, status) ON tenant TO amracare_app;

-- a branch's details for print and for patients
ALTER TABLE facility ADD COLUMN address text CHECK (length(address) <= 300);
ALTER TABLE facility ADD COLUMN phone text CHECK (phone ~ '^\+91[0-9]{10}$');
ALTER TABLE facility ADD COLUMN registration_number text CHECK (length(registration_number) <= 60);   -- Clinical Establishments Act
ALTER TABLE facility ADD COLUMN active boolean NOT NULL DEFAULT true;
ALTER TABLE facility ADD CONSTRAINT facility_name_length CHECK (length(name) BETWEEN 2 AND 120);
ALTER TABLE facility ADD CONSTRAINT facility_gstin_format CHECK (gstin ~ '^[0-9]{2}[A-Z0-9]{13}$');
CREATE UNIQUE INDEX facility_name ON facility (tenant_id, lower(name));

-- departments (General Medicine, Paediatrics, ...); a doctor may belong to one
CREATE TABLE department (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    name        text NOT NULL CHECK (length(name) BETWEEN 2 AND 80),
    active      boolean NOT NULL DEFAULT true,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL
);
CREATE UNIQUE INDEX department_name ON department (tenant_id, lower(name));
ALTER TABLE department ENABLE ROW LEVEL SECURITY;
ALTER TABLE department FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON department USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON department TO amracare_app;
GRANT UPDATE (name, active) ON department TO amracare_app;
ALTER TABLE doctor ADD COLUMN department_id uuid REFERENCES department(id);

-- the hospital's staff logins (the login itself lives in Keycloak; user_id is its id, the token's sub)
CREATE TABLE staff_member (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    user_id       text NOT NULL,
    username      text NOT NULL UNIQUE CHECK (username ~ '^[a-z][a-z0-9]{2,19}\.[a-z][a-z0-9._-]{1,30}$'),
    full_name     text NOT NULL CHECK (length(full_name) BETWEEN 2 AND 120),
    phone         text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    roles         text[] NOT NULL CHECK (cardinality(roles) BETWEEN 1 AND 7
                    AND roles <@ ARRAY['reception', 'doctor', 'nurse', 'pharmacist', 'billing', 'admin', 'owner']),
    branch_ids    uuid[] NOT NULL CHECK (cardinality(branch_ids) >= 1),
    status        text NOT NULL CHECK (status IN ('INVITED', 'ACTIVE', 'DISABLED')),
    doctor_id     uuid REFERENCES doctor(id),
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    created_name  text NOT NULL,
    updated_at    timestamptz,
    updated_by    text,
    updated_name  text,
    version       int NOT NULL DEFAULT 1,
    UNIQUE (tenant_id, user_id),
    UNIQUE (tenant_id, doctor_id)
);
ALTER TABLE staff_member ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_member FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_member USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON staff_member TO amracare_app;
GRANT UPDATE (full_name, phone, roles, branch_ids, status, doctor_id, updated_at, updated_by, updated_name, version) ON staff_member TO amracare_app;

-- a signup waiting for the code sent to the owner's mobile; the hospital row exists as PENDING meanwhile
CREATE TABLE tenant_signup (
    tenant_id      uuid PRIMARY KEY REFERENCES tenant(id),
    hospital_name  text NOT NULL,
    kind           text NOT NULL,
    city           text NOT NULL,
    branch_name    text NOT NULL,
    owner_name     text NOT NULL CHECK (length(owner_name) BETWEEN 2 AND 120),
    owner_phone    text NOT NULL CHECK (owner_phone ~ '^\+91[6-9][0-9]{9}$'),
    username       text NOT NULL,
    code_hash      text NOT NULL CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    attempts       int NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at     timestamptz NOT NULL,
    expires_at     timestamptz NOT NULL,
    finished_at    timestamptz,
    user_id        text,
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '15 minutes'),
    CHECK ((finished_at IS NULL) = (user_id IS NULL))
);
ALTER TABLE tenant_signup ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_signup FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tenant_signup USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON tenant_signup TO amracare_app;
GRANT UPDATE (attempts, finished_at, user_id) ON tenant_signup TO amracare_app;

-- signups per mobile (at most 3 a day): seen only with app.signup_phone set to that mobile
CREATE TABLE signup_limit (
    phone  text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    at     timestamptz NOT NULL
);
CREATE INDEX signup_limit_phone ON signup_limit (phone, at);
ALTER TABLE signup_limit ENABLE ROW LEVEL SECURITY;
ALTER TABLE signup_limit FORCE ROW LEVEL SECURITY;
CREATE POLICY by_phone ON signup_limit USING (phone = nullif(current_setting('app.signup_phone', true), ''))
    WITH CHECK (phone = nullif(current_setting('app.signup_phone', true), ''));
GRANT SELECT, INSERT ON signup_limit TO amracare_app;
