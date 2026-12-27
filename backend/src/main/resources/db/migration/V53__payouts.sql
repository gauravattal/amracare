-- DEV-075 (handbook 9az): doctors' payout rules and payout lines (EC-54).
--
-- A charge line names the doctor who earns it. When its bill is final, the rule in force on the day it was finalised
-- fixes what the doctor earns on the line when the bill is paid in full (`payout_basis`, once per line). Payout lines
-- follow the money: as the patient's payments and the payer's settlement reach the bill, the doctor earns that share
-- of the basis; when money goes back (a credit note, a cancellation) a negative line is written. Lines go in the month
-- they happen; a closed month is never changed, so a refund after the month closed is a negative line in a later month.
-- Everything here is insert-only.

-- 1. billing: who earns a charge line
ALTER TABLE bill_line ADD COLUMN doctor_id uuid REFERENCES doctor(id);
GRANT UPDATE (doctor_id) ON bill_line TO amracare_app;
CREATE INDEX bill_line_doctor ON bill_line (doctor_id) WHERE doctor_id IS NOT NULL;

-- 2. rules: the most specific one in force wins (doctor before any doctor; a charge before a kind before everything);
--    a later rule for the same scope replaces an earlier one from its date; NONE stops paying for that scope
CREATE TABLE payout_rule (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    doctor_id        uuid REFERENCES doctor(id),                      -- NULL: any doctor
    charge_item_id   uuid REFERENCES charge_item(id),
    charge_kind      text CHECK (charge_kind IN ('CONSULTATION', 'PROCEDURE', 'LAB', 'ROOM', 'OTHER')),
    method           text NOT NULL CHECK (method IN ('PERCENT', 'FIXED', 'PER_VISIT', 'NONE')),
    percent_bp       int CHECK (percent_bp BETWEEN 1 AND 10000),       -- PERCENT: basis points of the line before GST
    amount_paise     bigint CHECK (amount_paise > 0),                  -- FIXED: per unit; PER_VISIT: once per bill
    effective_from   date NOT NULL,
    note             text CHECK (length(note) <= 200),
    created_at       timestamptz NOT NULL,
    created_by       text NOT NULL,
    created_name     text NOT NULL,
    CHECK (charge_item_id IS NULL OR charge_kind IS NULL),
    CHECK ((method = 'PERCENT') = (percent_bp IS NOT NULL)),
    CHECK ((method IN ('FIXED', 'PER_VISIT')) = (amount_paise IS NOT NULL))
);
CREATE UNIQUE INDEX payout_rule_scope_day ON payout_rule (tenant_id, coalesce(doctor_id, '00000000-0000-0000-0000-000000000000'),
    coalesce(charge_item_id, '00000000-0000-0000-0000-000000000000'), coalesce(charge_kind, ''), effective_from);

-- 3. what each doctor's line earns when its bill is paid in full (fixed when first needed after the bill is final)
CREATE TABLE payout_basis (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    bill_id          uuid NOT NULL REFERENCES bill(id),
    bill_line_id     uuid NOT NULL UNIQUE REFERENCES bill_line(id),
    doctor_id        uuid NOT NULL REFERENCES doctor(id),
    rule_id          uuid REFERENCES payout_rule(id),                  -- NULL: no rule applied
    method           text NOT NULL CHECK (method IN ('PERCENT', 'FIXED', 'PER_VISIT', 'NONE')),
    full_paise       bigint NOT NULL CHECK (full_paise >= 0),
    created_at       timestamptz NOT NULL
);
CREATE INDEX payout_basis_bill ON payout_basis (bill_id);

-- 4. payout lines: what a doctor earned (or gave back) in a month
CREATE TABLE payout_line (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    doctor_id        uuid NOT NULL REFERENCES doctor(id),
    bill_id          uuid NOT NULL REFERENCES bill(id),
    basis_id         uuid NOT NULL REFERENCES payout_basis(id),
    month            date NOT NULL CHECK (extract(day FROM month) = 1),
    amount_paise     bigint NOT NULL CHECK (amount_paise <> 0),
    received_paise   bigint NOT NULL CHECK (received_paise >= 0),      -- money on the bill when written
    payable_paise    bigint NOT NULL CHECK (payable_paise >= 0),
    created_at       timestamptz NOT NULL
);
CREATE INDEX payout_line_month ON payout_line (tenant_id, facility_id, month, doctor_id);
CREATE INDEX payout_line_basis ON payout_line (basis_id);

-- 5. closed months: their lines never change, later money goes in a later month
CREATE TABLE payout_month (
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    month            date NOT NULL CHECK (extract(day FROM month) = 1),
    total_paise      bigint NOT NULL,                                  -- the month's lines when closed
    closed_at        timestamptz NOT NULL,
    closed_by        text NOT NULL,
    closed_name      text NOT NULL,
    PRIMARY KEY (facility_id, month)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['payout_rule', 'payout_basis', 'payout_line', 'payout_month'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;

-- a line in a closed month cannot be written
CREATE FUNCTION payout_line_open_month() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM payout_month m WHERE m.facility_id = NEW.facility_id AND m.month = NEW.month) THEN
        RAISE EXCEPTION 'payout month % is closed', NEW.month USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER payout_line_open_month BEFORE INSERT ON payout_line FOR EACH ROW EXECUTE FUNCTION payout_line_open_month();
