-- DEV-048, EC-68: AmraCare support sees a hospital only with the owner's approval, for a limited time, and every view
-- is in the hospital's own audit log (handbook 9ae). The owner makes a grant and gives its one-time code to support;
-- the first engineer who enters it is bound to it. Only the code's SHA-256 is kept.
CREATE TABLE support_grant (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    reason         text NOT NULL CHECK (length(reason) BETWEEN 5 AND 300),        -- the ticket or problem
    scope          text NOT NULL CHECK (scope IN ('SYSTEM', 'PATIENTS')),          -- PATIENTS adds read-only patient lookup
    code_hash      text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    created_at     timestamptz NOT NULL,
    created_by     text NOT NULL,
    created_name   text NOT NULL,
    ends_at        timestamptz NOT NULL,
    claimed_at     timestamptz,
    claimed_by     text,                                                           -- the engineer's user id
    claimed_name   text,
    revoked_at     timestamptz,
    revoked_by     text,
    last_used_at   timestamptz,
    CHECK (ends_at > created_at AND ends_at <= created_at + interval '72 hours'),
    CHECK ((claimed_at IS NULL) = (claimed_by IS NULL) AND (claimed_by IS NULL) = (claimed_name IS NULL)),
    CHECK ((revoked_at IS NULL) = (revoked_by IS NULL))
);
CREATE INDEX support_grant_engineer ON support_grant (claimed_by, ends_at) WHERE claimed_by IS NOT NULL;

ALTER TABLE support_grant ENABLE ROW LEVEL SECURITY;
ALTER TABLE support_grant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON support_grant USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
-- the engineer entering a code finds exactly that grant (before the hospital is known)
CREATE POLICY support_grant_by_code ON support_grant FOR SELECT USING (code_hash = nullif(current_setting('app.support_code', true), ''));
-- the engineer's own grants, across hospitals: app.support_engineer is set only from a verified platform-ops token
CREATE POLICY support_grant_by_engineer ON support_grant FOR SELECT USING (claimed_by = nullif(current_setting('app.support_engineer', true), ''));
GRANT SELECT, INSERT ON support_grant TO amracare_app;
GRANT UPDATE (claimed_at, claimed_by, claimed_name, revoked_at, revoked_by, last_used_at) ON support_grant TO amracare_app;
