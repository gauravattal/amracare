-- DEV-046 (handbook 9z): devices registered to a hospital, revoked and wiped remotely. A revoked device's requests are
-- refused at once (the done-when: within 1 minute) and its next check-in tells it to wipe what it keeps offline.
-- Secrets and registration codes are stored only as their SHA-256.

CREATE TABLE device (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),      -- the branch it was registered for
    name               text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    kind               text NOT NULL CHECK (kind IN ('COUNTER', 'TABLET', 'PHONE', 'OTHER')),
    secret_hash        text NOT NULL UNIQUE CHECK (secret_hash ~ '^[0-9a-f]{64}$'),
    status             text NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    user_agent         text CHECK (length(user_agent) <= 300),
    registered_at      timestamptz NOT NULL,
    registered_by      text NOT NULL,
    registered_name    text NOT NULL,
    last_seen_at       timestamptz,
    last_seen_name     text,
    revoked_at         timestamptz,
    revoked_by         text,
    revoked_name       text,
    revoke_reason      text CHECK (length(revoke_reason) <= 200),
    wiped_at           timestamptz,                               -- the device said it wiped its offline data
    CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL) AND (status = 'REVOKED') = (revoke_reason IS NOT NULL)),
    CHECK (wiped_at IS NULL OR status = 'REVOKED')
);
CREATE INDEX device_tenant ON device (tenant_id, facility_id);

-- one-time registration codes, given out by an admin, valid 10 minutes
CREATE TABLE device_code (
    code_hash     text PRIMARY KEY CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    name          text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    kind          text NOT NULL CHECK (kind IN ('COUNTER', 'TABLET', 'PHONE', 'OTHER')),
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    expires_at    timestamptz NOT NULL,
    used_at       timestamptz,
    device_id     uuid REFERENCES device(id),
    CHECK ((used_at IS NULL) = (device_id IS NULL))
);

-- whether staff may use AmraCare only from registered devices
CREATE TABLE device_setting (
    tenant_id     uuid PRIMARY KEY REFERENCES tenant(id),
    required      boolean NOT NULL,
    updated_at    timestamptz NOT NULL,
    updated_by    text NOT NULL
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['device', 'device_code', 'device_setting'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (status, last_seen_at, last_seen_name, revoked_at, revoked_by, revoked_name, revoke_reason, wiped_at) ON device TO amracare_app;
GRANT UPDATE (used_at, device_id) ON device_code TO amracare_app;
GRANT UPDATE (required, updated_at, updated_by) ON device_setting TO amracare_app;
