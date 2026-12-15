-- DEV-009: gap-free document numbers (bills, receipts, refunds, admissions, claims).
-- GST rule 46: an invoice number is at most 16 characters (letters, digits, '-' and '/') and unique per
-- GSTIN within a financial year. Format here: PREFIX/YYYY/NNNNNN, e.g. AMR1/2627/000042 (16 characters).
--
-- number_series_config : which prefix a branch uses for each series (set up by the hospital admin)
-- number_series        : the last number used, per branch, series and financial year (created on first use)
--
-- Gap-free: a number is taken by "INSERT ... ON CONFLICT DO UPDATE ... RETURNING" inside the transaction that
-- saves the bill. The row lock makes parallel bills wait their turn; if the bill's transaction rolls back,
-- the number is given back, so no number is ever skipped.
-- Offline counters get their own series with their own prefix ("bill:C1" with prefix "AC1"), so numbers made
-- offline can never collide with numbers made online.

CREATE TABLE number_series_config (
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  facility_id  uuid NOT NULL REFERENCES facility(id),
  series       text NOT NULL CHECK (series ~ '^[a-z][a-z-]{0,23}(:[A-Z0-9]{1,2})?$'),
  prefix       text NOT NULL CHECK (prefix ~ '^[A-Z0-9]{1,4}$'),
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, facility_id, series),
  UNIQUE (tenant_id, facility_id, prefix)          -- two series of one branch never share a prefix
);

CREATE TABLE number_series (
  tenant_id       uuid NOT NULL,
  facility_id     uuid NOT NULL,
  series          text NOT NULL,
  financial_year  text NOT NULL CHECK (financial_year ~ '^[0-9]{4}-[0-9]{2}$'),
  last_value      bigint NOT NULL CHECK (last_value BETWEEN 1 AND 999999),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, facility_id, series, financial_year),
  FOREIGN KEY (tenant_id, facility_id, series) REFERENCES number_series_config (tenant_id, facility_id, series)
);

DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['number_series_config', 'number_series'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format($p$CREATE POLICY tenant_isolation ON %I
                      USING (tenant_id = current_tenant())
                      WITH CHECK (tenant_id = current_tenant())$p$, t);
  END LOOP;
END $$;

GRANT SELECT, INSERT, UPDATE ON number_series_config, number_series TO amracare_app;
