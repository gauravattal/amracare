-- DEV-040: the charge master and OPD bills with tax categories and rounding (EC-44, EC-45). Handbook 9w.
-- Prices include GST (as Indian MRPs and patient-facing prices do); each line's taxable value and GST are worked out
-- from its amount. A bill gets its number only when finalised, from a gap-free series per branch and financial year.

CREATE TABLE charge_item (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    code          text NOT NULL CHECK (code ~ '^[A-Z0-9-]{2,20}$'),
    name          text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    kind          text NOT NULL CHECK (kind IN ('CONSULTATION', 'PROCEDURE', 'LAB', 'ROOM', 'OTHER')),
    price_paise   bigint NOT NULL CHECK (price_paise >= 0),
    tax_category  text NOT NULL CHECK (tax_category IN ('EXEMPT', 'GST_5', 'GST_12', 'GST_18')),
    sac_code      text CHECK (sac_code ~ '^[0-9]{4,8}$'),
    active        boolean NOT NULL DEFAULT true,
    version       int NOT NULL DEFAULT 1,
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL,
    updated_at    timestamptz,
    updated_by    text
);
CREATE UNIQUE INDEX charge_item_code ON charge_item (tenant_id, code);
CREATE UNIQUE INDEX charge_item_name ON charge_item (tenant_id, lower(name));

CREATE TABLE bill (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    status           text NOT NULL CHECK (status IN ('DRAFT', 'FINAL', 'CANCELLED')),
    number           text CHECK (length(number) <= 16),      -- set when finalised (GST invoice rules: ≤ 16 characters)
    total_paise      bigint NOT NULL DEFAULT 0 CHECK (total_paise >= 0),
    round_off_paise  bigint NOT NULL DEFAULT 0 CHECK (round_off_paise BETWEEN -50 AND 50),
    payable_paise    bigint NOT NULL DEFAULT 0 CHECK (payable_paise >= 0 AND payable_paise % 100 = 0),
    created_at       timestamptz NOT NULL,
    created_by       text NOT NULL,
    created_name     text NOT NULL,
    finalised_at     timestamptz,
    finalised_by     text,
    finalised_name   text,
    cancelled_at     timestamptz,
    cancelled_by     text,
    cancelled_name   text,
    cancel_reason    text CHECK (length(cancel_reason) <= 300),
    version          int NOT NULL DEFAULT 1,
    CHECK ((status = 'DRAFT') = (number IS NULL)),
    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);
CREATE UNIQUE INDEX bill_number ON bill (tenant_id, number) WHERE number IS NOT NULL;
CREATE INDEX bill_patient ON bill (tenant_id, patient_id, created_at DESC);
CREATE INDEX bill_recent ON bill (tenant_id, facility_id, created_at DESC);

CREATE TABLE bill_line (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    bill_id               uuid NOT NULL REFERENCES bill(id),
    line_no               int NOT NULL,
    source                text NOT NULL CHECK (source IN ('CHARGE', 'DISPENSE')),
    charge_item_id        uuid REFERENCES charge_item(id),
    dispensation_line_id  uuid REFERENCES dispensation_line(id),
    description           text NOT NULL CHECK (length(description) BETWEEN 1 AND 200),
    hsn_sac               text,
    qty                   int NOT NULL CHECK (qty BETWEEN 1 AND 100000),
    unit_price_paise      bigint NOT NULL CHECK (unit_price_paise >= 0),   -- GST included
    discount_paise        bigint NOT NULL DEFAULT 0 CHECK (discount_paise >= 0),
    amount_paise          bigint NOT NULL CHECK (amount_paise >= 0),       -- qty × unit price − discount
    tax_rate              numeric(4,2) NOT NULL CHECK (tax_rate BETWEEN 0 AND 40),
    taxable_paise         bigint NOT NULL CHECK (taxable_paise >= 0),
    cgst_paise            bigint NOT NULL CHECK (cgst_paise >= 0),
    sgst_paise            bigint NOT NULL CHECK (sgst_paise >= 0),
    removed               boolean NOT NULL DEFAULT false,                 -- taken off a draft
    released              boolean NOT NULL DEFAULT false,                 -- its bill was cancelled
    CHECK (taxable_paise + cgst_paise + sgst_paise = amount_paise),
    CHECK ((source = 'CHARGE') = (charge_item_id IS NOT NULL) AND (source = 'DISPENSE') = (dispensation_line_id IS NOT NULL)),
    UNIQUE (bill_id, line_no)
);
-- a dispensed medicine is on at most one bill that is not cancelled
CREATE UNIQUE INDEX bill_line_dispensed ON bill_line (dispensation_line_id) WHERE dispensation_line_id IS NOT NULL AND NOT removed AND NOT released;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['charge_item', 'bill', 'bill_line'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (name, kind, price_paise, tax_category, sac_code, active, version, updated_at, updated_by) ON charge_item TO amracare_app;
GRANT UPDATE (status, number, total_paise, round_off_paise, payable_paise, finalised_at, finalised_by, finalised_name,
              cancelled_at, cancelled_by, cancelled_name, cancel_reason, version) ON bill TO amracare_app;
GRANT UPDATE (removed, released) ON bill_line TO amracare_app;
