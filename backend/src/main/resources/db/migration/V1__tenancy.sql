-- DEV-006: tenants (hospitals), facilities (branches), and row-level security that fails closed.
-- Every request runs in a transaction that first does: SET LOCAL app.tenant_id = '<uuid>'.
-- With no tenant set, every tenant-scoped table returns no rows and accepts no writes.

CREATE FUNCTION current_tenant() RETURNS uuid
  LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;

CREATE TABLE tenant (
  id          uuid PRIMARY KEY,
  name        text NOT NULL,
  city        text NOT NULL DEFAULT 'Amravati',
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE facility (
  id          uuid PRIMARY KEY,
  tenant_id   uuid NOT NULL REFERENCES tenant(id),
  name        text NOT NULL,
  gstin       text,
  beds        int  NOT NULL DEFAULT 0 CHECK (beds BETWEEN 0 AND 500),
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON facility (tenant_id);

-- The first clinical table, so the policy is proven on real data from day one.
CREATE TABLE patient (
  id            uuid PRIMARY KEY,
  tenant_id     uuid NOT NULL REFERENCES tenant(id),
  mrn           text NOT NULL,                  -- hospital's own patient number
  full_name     text NOT NULL,
  phone         text,
  health_card   text,                           -- AmraCare Health Card number
  abha_number   text,                           -- ABHA, filled from Phase 3 (DEV-024)
  allergies     text[] NOT NULL DEFAULT '{}',
  created_at    timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, mrn)
);

-- One policy pattern for every tenant-scoped table.
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['facility', 'patient'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format($p$CREATE POLICY tenant_isolation ON %I
                      USING (tenant_id = current_tenant())
                      WITH CHECK (tenant_id = current_tenant())$p$, t);
  END LOOP;
END $$;

-- The tenant table itself: a session sees only its own hospital.
ALTER TABLE tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_self ON tenant USING (id = current_tenant());

GRANT USAGE ON SCHEMA public TO amracare_app;
GRANT SELECT ON tenant TO amracare_app;
GRANT SELECT, INSERT, UPDATE ON facility, patient TO amracare_app;   -- no DELETE: records are retired, not erased
