-- DEV-060 (handbook 9at): the final in-patient bill and its payer and patient split.
-- A payer (insurer, TPA, government scheme or company) is set up once per hospital. A stay's pre-authorisation names
-- the payer and the policy; each answer from the payer is a new insert-only decision row, and the latest one counts
-- (an enhancement is a later approval with the new total). The final bill is an ordinary bill tied to the admission,
-- with IPD lines (the package as one line, what lies outside it, bed days, consumables). When it is finalised, the
-- payer's share (the approved amount at most, never the lines marked as the patient's) is written once, insert-only,
-- and the patient owes only the rest; the patient's deposits are then spent on it under the balance lock.

CREATE TABLE payer (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    name        text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    kind        text NOT NULL CHECK (kind IN ('INSURER', 'TPA', 'SCHEME', 'CORPORATE')),
    active      boolean NOT NULL DEFAULT true,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL
);
CREATE UNIQUE INDEX payer_name ON payer (tenant_id, lower(name));
ALTER TABLE payer ENABLE ROW LEVEL SECURITY;
ALTER TABLE payer FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payer USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON payer TO amracare_app;
GRANT UPDATE (active) ON payer TO amracare_app;

-- one pre-authorisation per stay
CREATE TABLE preauth (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    admission_id   uuid NOT NULL UNIQUE REFERENCES admission(id),
    payer_id       uuid NOT NULL REFERENCES payer(id),
    policy_number  text NOT NULL CHECK (length(policy_number) BETWEEN 1 AND 40),
    created_at     timestamptz NOT NULL,
    created_by     text NOT NULL,
    created_name   text NOT NULL
);
ALTER TABLE preauth ENABLE ROW LEVEL SECURITY;
ALTER TABLE preauth FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON preauth USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON preauth TO amracare_app;

-- the payer's answers, insert-only; the highest seq is the one that counts
CREATE TABLE preauth_decision (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    preauth_id      uuid NOT NULL REFERENCES preauth(id),
    seq             int NOT NULL CHECK (seq >= 1),
    status          text NOT NULL CHECK (status IN ('APPROVED', 'REJECTED')),
    approved_paise  bigint NOT NULL CHECK (approved_paise BETWEEN 0 AND 10000000000 AND approved_paise % 100 = 0),
    reference       text NOT NULL CHECK (length(reference) BETWEEN 1 AND 60),
    note            text CHECK (length(note) <= 300),
    recorded_at     timestamptz NOT NULL,
    recorded_by     text NOT NULL,
    recorded_name   text NOT NULL,
    UNIQUE (preauth_id, seq),
    CHECK (status = 'APPROVED' OR approved_paise = 0)
);
ALTER TABLE preauth_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE preauth_decision FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON preauth_decision USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON preauth_decision TO amracare_app;

-- the final bill of a stay: at most one that is not cancelled
ALTER TABLE bill ADD COLUMN admission_id uuid REFERENCES admission(id);
CREATE UNIQUE INDEX bill_one_per_stay ON bill (admission_id) WHERE admission_id IS NOT NULL AND status <> 'CANCELLED';

-- IPD lines on a bill (no charge item or dispensing line), and lines the payer does not pay
DO $$
DECLARE c text;
BEGIN
    SELECT conname INTO c FROM pg_constraint
     WHERE conrelid = 'bill_line'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%DISPENSE%' AND pg_get_constraintdef(oid) LIKE '%dispensation_line_id%';
    EXECUTE format('ALTER TABLE bill_line DROP CONSTRAINT %I', c);
    SELECT conname INTO c FROM pg_constraint
     WHERE conrelid = 'bill_line'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%source%' AND pg_get_constraintdef(oid) LIKE '%ANY%';
    EXECUTE format('ALTER TABLE bill_line DROP CONSTRAINT %I', c);
END $$;
ALTER TABLE bill_line ADD CONSTRAINT bill_line_source_check CHECK (source IN ('CHARGE', 'DISPENSE', 'IPD'));
ALTER TABLE bill_line ADD CONSTRAINT bill_line_source_ref CHECK (
    (source = 'CHARGE') = (charge_item_id IS NOT NULL) AND (source = 'DISPENSE') = (dispensation_line_id IS NOT NULL));
ALTER TABLE bill_line ADD COLUMN patient_only boolean NOT NULL DEFAULT false;   -- the payer does not pay this line
GRANT UPDATE (patient_only) ON bill_line TO amracare_app;

-- the payer's share of a final bill, written once when it is finalised
CREATE TABLE bill_payer_share (
    bill_id               uuid PRIMARY KEY REFERENCES bill(id),
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    payer_id              uuid NOT NULL REFERENCES payer(id),
    payer_name            text NOT NULL,
    preauth_decision_id   uuid NOT NULL REFERENCES preauth_decision(id),
    approved_paise        bigint NOT NULL CHECK (approved_paise >= 0),
    patient_only_paise    bigint NOT NULL CHECK (patient_only_paise >= 0),
    amount_paise          bigint NOT NULL CHECK (amount_paise >= 0 AND amount_paise <= approved_paise AND amount_paise % 100 = 0),
    created_at            timestamptz NOT NULL,
    created_by            text NOT NULL
);
ALTER TABLE bill_payer_share ENABLE ROW LEVEL SECURITY;
ALTER TABLE bill_payer_share FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bill_payer_share USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON bill_payer_share TO amracare_app;
