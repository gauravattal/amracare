-- DEV-057 (handbook 9aq): the in-patient running bill, the low-deposit alert and the family's bill link.
-- The running bill is computed, never stored: the admission's charge lines against the patient's deposit money (the
-- unspent balance of advances, handbook 9y). The desk and the family page call the same code, so they show the same
-- total. Below the branch's low-deposit level an alert is recorded (insert-only, one per drop) and the family told.

ALTER TABLE ipd_setting ADD COLUMN low_deposit_paise bigint NOT NULL DEFAULT 500000 CHECK (low_deposit_paise BETWEEN 0 AND 100000000);
GRANT UPDATE (low_deposit_paise) ON ipd_setting TO amracare_app;

-- each drop below the level (LOW) and each return above it (OK); the latest says where the stay is now
CREATE TABLE ipd_deposit_alert (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    admission_id    uuid NOT NULL REFERENCES admission(id),
    seq             int NOT NULL CHECK (seq >= 1),
    state           text NOT NULL CHECK (state IN ('LOW', 'OK')),
    left_paise      bigint NOT NULL,                  -- deposit money less charges, when it was noticed (negative: owed)
    level_paise     bigint NOT NULL CHECK (level_paise >= 0),
    at              timestamptz NOT NULL,
    told            int NOT NULL DEFAULT 0 CHECK (told >= 0),   -- messages queued to the family for a LOW
    UNIQUE (admission_id, seq),
    CHECK (seq > 1 OR state = 'LOW')                    -- a stay's first alert is a drop
);
CREATE INDEX ipd_deposit_alert_latest ON ipd_deposit_alert (tenant_id, admission_id, seq DESC);
ALTER TABLE ipd_deposit_alert ENABLE ROW LEVEL SECURITY;
ALTER TABLE ipd_deposit_alert FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ipd_deposit_alert USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ipd_deposit_alert TO amracare_app;

-- the family's link to the running bill: only the SHA-256 of the code is kept (handbook 9ad, 9aq)
CREATE TABLE family_link (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    admission_id uuid NOT NULL REFERENCES admission(id),
    phone        text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    language     text NOT NULL CHECK (language IN ('en', 'mr', 'hi')),
    code_hash    text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    created_at   timestamptz NOT NULL,
    created_by   text NOT NULL,
    created_name text NOT NULL,
    expires_at   timestamptz NOT NULL,
    revoked_at   timestamptz,
    revoked_by   text,
    last_seen_at timestamptz,
    CHECK ((revoked_at IS NULL) = (revoked_by IS NULL))
);
CREATE INDEX family_link_admission ON family_link (tenant_id, admission_id);
ALTER TABLE family_link ENABLE ROW LEVEL SECURITY;
ALTER TABLE family_link FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON family_link USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
-- a page opened by its code finds exactly its own row, before the hospital is known (as token_link_by_code, V33)
CREATE POLICY family_link_by_code ON family_link FOR SELECT USING (code_hash = nullif(current_setting('app.link_code', true), ''));
GRANT SELECT, INSERT ON family_link TO amracare_app;
GRANT UPDATE (revoked_at, revoked_by, last_seen_at) ON family_link TO amracare_app;
