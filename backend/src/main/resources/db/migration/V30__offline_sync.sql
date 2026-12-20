-- DEV-043 (handbook 9aa): offline counters. Work done offline on a registered device is recorded there as commands
-- (an id and the device's sequence number each) and sent to POST /api/sync when back online. The server applies them
-- once each (by id), in the device's order, each in its own transaction (EC-56, EC-60). Each device has a number, so
-- its offline bills and receipts come from its own gap-free series (bill:07 → B07/2627/000001) and never clash.
-- Patient edits are merged field by field; what cannot be merged waits for a supervisor (EC-57).

ALTER TABLE device ADD COLUMN number int;
ALTER TABLE device ADD COLUMN last_seq bigint NOT NULL DEFAULT 0;   -- the last command applied from this device
ALTER TABLE device NO FORCE ROW LEVEL SECURITY;
UPDATE device d SET number = n.rn FROM (SELECT id, row_number() OVER (PARTITION BY tenant_id ORDER BY registered_at, id) AS rn FROM device) n WHERE n.id = d.id;
ALTER TABLE device FORCE ROW LEVEL SECURITY;
ALTER TABLE device ALTER COLUMN number SET NOT NULL;
ALTER TABLE device ADD CONSTRAINT device_number_range CHECK (number BETWEEN 1 AND 1295);   -- two base-36 characters
CREATE UNIQUE INDEX device_number ON device (tenant_id, number);
GRANT UPDATE (last_seq) ON device TO amracare_app;

CREATE TABLE sync_command (
    command_id        uuid PRIMARY KEY,                     -- made on the device; the same command twice is applied once
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    facility_id       uuid NOT NULL REFERENCES facility(id),
    device_id         uuid NOT NULL REFERENCES device(id),
    seq               bigint NOT NULL CHECK (seq > 0),
    type              text NOT NULL CHECK (type IN ('patient.register', 'patient.update', 'queue.checkin', 'bill.cash')),
    status            text NOT NULL CHECK (status IN ('APPLIED', 'REJECTED')),
    result            jsonb,
    error_code        text CHECK (length(error_code) <= 64),
    error             text CHECK (length(error) <= 500),
    done_at           timestamptz NOT NULL,                 -- when it was done on the device (its clock)
    done_by_name      text NOT NULL CHECK (length(done_by_name) BETWEEN 1 AND 120),
    synced_at         timestamptz NOT NULL,
    synced_by         text NOT NULL,
    UNIQUE (device_id, seq),
    CHECK ((status = 'REJECTED') = (error_code IS NOT NULL))
);
CREATE INDEX sync_command_device ON sync_command (tenant_id, device_id, seq);

CREATE TABLE sync_conflict (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    facility_id       uuid NOT NULL REFERENCES facility(id),
    device_id         uuid NOT NULL REFERENCES device(id),
    command_id        uuid NOT NULL REFERENCES sync_command(command_id),
    patient_id        uuid NOT NULL REFERENCES patient(id),
    kind              text NOT NULL CHECK (kind IN ('FIELD', 'DUPLICATE')),
    field             text CHECK (field IN ('fullName', 'sex', 'phone', 'locality', 'preferredLanguage')),
    server_value      text CHECK (length(server_value) <= 200),   -- what the record had when the device's change arrived
    device_value      text CHECK (length(device_value) <= 200),   -- what the device changed it to
    detail            text CHECK (length(detail) <= 300),
    status            text NOT NULL CHECK (status IN ('OPEN', 'KEPT', 'USED_DEVICE', 'NOTED')),
    created_at        timestamptz NOT NULL,
    resolved_at       timestamptz,
    resolved_by       text,
    resolved_name     text,
    CHECK ((kind = 'FIELD') = (field IS NOT NULL)),
    CHECK ((status = 'OPEN') = (resolved_at IS NULL))
);
CREATE INDEX sync_conflict_open ON sync_conflict (tenant_id, facility_id) WHERE status = 'OPEN';

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['sync_command', 'sync_conflict'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (status, resolved_at, resolved_by, resolved_name) ON sync_conflict TO amracare_app;
