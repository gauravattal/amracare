-- DEV-021 (handbook 9ah): staff management. An invitation is a one-time link to the new staff member's mobile; they
-- choose their password on it, which turns their login on. The same link, sent again, lets someone set a new password.

CREATE TABLE staff_invite (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    staff_id    uuid NOT NULL REFERENCES staff_member(id),
    code_hash   text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    lang        text NOT NULL CHECK (lang IN ('en', 'mr', 'hi')),
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL,
    expires_at  timestamptz NOT NULL,
    used_at     timestamptz,
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '72 hours')
);
CREATE INDEX staff_invite_staff ON staff_invite (staff_id, created_at DESC);
ALTER TABLE staff_invite ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_invite FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_invite USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
-- the link's page finds its invitation by the code alone, before the hospital is known
CREATE POLICY staff_invite_by_code ON staff_invite FOR SELECT USING (code_hash = nullif(current_setting('app.invite_code', true), ''));
GRANT SELECT, INSERT ON staff_invite TO amracare_app;
GRANT UPDATE (used_at) ON staff_invite TO amracare_app;

-- why a login was turned off (shown in the list and the history)
ALTER TABLE staff_member ADD COLUMN disabled_reason text CHECK (length(disabled_reason) BETWEEN 5 AND 300);
ALTER TABLE staff_member ADD CONSTRAINT staff_disabled_reason CHECK ((status = 'DISABLED') = (disabled_reason IS NOT NULL));
GRANT UPDATE (disabled_reason) ON staff_member TO amracare_app;

-- when the person first chose a password (signup, an invitation link, or the demo seed): turning a login back on
-- makes it ACTIVE again only if it had one; otherwise it is an invitation again
ALTER TABLE staff_member ADD COLUMN joined_at timestamptz;
ALTER TABLE staff_member NO FORCE ROW LEVEL SECURITY;
UPDATE staff_member SET joined_at = created_at WHERE status = 'ACTIVE';
ALTER TABLE staff_member FORCE ROW LEVEL SECURITY;
GRANT UPDATE (joined_at) ON staff_member TO amracare_app;
