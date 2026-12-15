-- DEV-008: audit trail. Two append-only logs, partitioned by month.
--   audit_event : every change someone makes (who, what, which record, before/after details)
--   access_log  : every time someone opens a patient's clinical record (DPDP / medical-records duty)
-- Rules:
--   * the app role can INSERT and SELECT only; UPDATE, DELETE and TRUNCATE are refused for every role by trigger
--   * row-level security: a hospital sees only its own rows (same current_tenant() as V1)
--   * old months are removed only by dropping a whole partition, as the owner, after the retention period

CREATE TABLE audit_event (
  id           uuid        NOT NULL,
  tenant_id    uuid        NOT NULL,
  facility_id  uuid,
  occurred_at  timestamptz NOT NULL DEFAULT now(),
  actor_id     text        NOT NULL,            -- Keycloak subject, or 'system:<job>'
  actor_roles  text[]      NOT NULL DEFAULT '{}',
  action       text        NOT NULL,            -- e.g. 'patient.registered', 'bill.cancelled'
  entity_type  text        NOT NULL,
  entity_id    uuid,
  details      jsonb       NOT NULL DEFAULT '{}',
  request_id   text,
  PRIMARY KEY (id, occurred_at)
) PARTITION BY RANGE (occurred_at);

CREATE TABLE access_log (
  id           uuid        NOT NULL,
  tenant_id    uuid        NOT NULL,
  facility_id  uuid,
  occurred_at  timestamptz NOT NULL DEFAULT now(),
  actor_id     text        NOT NULL,
  actor_roles  text[]      NOT NULL DEFAULT '{}',
  patient_id   uuid        NOT NULL,
  resource     text        NOT NULL,            -- e.g. 'consultation', 'prescription', 'discharge-summary'
  purpose      text        NOT NULL,            -- e.g. 'treatment', 'billing', 'emergency'
  request_id   text,
  PRIMARY KEY (id, occurred_at)
) PARTITION BY RANGE (occurred_at);

CREATE INDEX ON audit_event (tenant_id, entity_type, entity_id, occurred_at);
CREATE INDEX ON audit_event (tenant_id, actor_id, occurred_at);
CREATE INDEX ON access_log  (tenant_id, patient_id, occurred_at);
CREATE INDEX ON access_log  (tenant_id, actor_id, occurred_at);

-- Rows that fall outside every monthly partition land here instead of failing the user's action.
CREATE TABLE audit_event_default PARTITION OF audit_event DEFAULT;
CREATE TABLE access_log_default  PARTITION OF access_log  DEFAULT;

-- Creates monthly partitions (IST month boundaries) for both tables. Safe to call repeatedly.
-- Called here for the next months and by a monthly scheduled job (DEV-008 job, runs as owner).
CREATE FUNCTION ensure_audit_partitions(first_month date, months int) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE m date; t text; part text;
BEGIN
  FOR i IN 0 .. months - 1 LOOP
    m := (date_trunc('month', first_month) + make_interval(months => i))::date;
    FOREACH t IN ARRAY ARRAY['audit_event', 'access_log'] LOOP
      part := format('%s_%s', t, to_char(m, 'YYYY_MM'));
      IF to_regclass(part) IS NULL THEN
        EXECUTE format(
          'CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',
          part, t,
          (m::timestamp AT TIME ZONE 'Asia/Kolkata'),
          ((m + interval '1 month')::timestamp AT TIME ZONE 'Asia/Kolkata'));
      END IF;
    END LOOP;
  END LOOP;
END $$;

SELECT ensure_audit_partitions((now() AT TIME ZONE 'Asia/Kolkata')::date, 3);

-- Append-only, for every role including the owner. Retention works by DROP of a whole partition.
CREATE FUNCTION refuse_audit_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'audit records cannot be changed or deleted (table %)', TG_TABLE_NAME
    USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER audit_event_append_only BEFORE UPDATE OR DELETE ON audit_event
  FOR EACH ROW EXECUTE FUNCTION refuse_audit_change();
CREATE TRIGGER audit_event_no_truncate BEFORE TRUNCATE ON audit_event
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_audit_change();
CREATE TRIGGER access_log_append_only BEFORE UPDATE OR DELETE ON access_log
  FOR EACH ROW EXECUTE FUNCTION refuse_audit_change();
CREATE TRIGGER access_log_no_truncate BEFORE TRUNCATE ON access_log
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_audit_change();

-- Same tenant rule as every other table.
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['audit_event', 'access_log'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format($p$CREATE POLICY tenant_isolation ON %I
                      USING (tenant_id = current_tenant())
                      WITH CHECK (tenant_id = current_tenant())$p$, t);
  END LOOP;
END $$;

-- The app reaches the logs only through the parent tables, never a partition directly.
GRANT SELECT, INSERT ON audit_event, access_log TO amracare_app;
