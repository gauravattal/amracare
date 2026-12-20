-- DEV-042 (handbook 9y): advances and allocations (EC-39), credit notes on final bills with an approver (EC-40),
-- refunds by cash with a signed voucher or, above the branch's limit, by bank transfer with approval (EC-42), and
-- cancelling a paid bill only through a credit note and refund (EC-43).
--
-- Money a patient pays is a `payment`. Where it goes is the insert-only `payment_allocation` ledger: each row moves
-- part of one payment to a bill, a cash refund or a bank-transfer refund request (a negative row moves it back).
-- What is left of the patient's payments at a branch is their balance (an advance).

-- 1. payments know their patient; an advance has no bill
ALTER TABLE payment ADD COLUMN patient_id uuid REFERENCES patient(id);
ALTER TABLE payment NO FORCE ROW LEVEL SECURITY;   -- the owner may fill in the new column for every hospital
UPDATE payment p SET patient_id = b.patient_id FROM bill b WHERE b.id = p.bill_id;
ALTER TABLE payment FORCE ROW LEVEL SECURITY;
ALTER TABLE payment ALTER COLUMN patient_id SET NOT NULL;
ALTER TABLE payment ALTER COLUMN bill_id DROP NOT NULL;   -- the bill it was taken at; none for an advance
CREATE INDEX payment_patient ON payment (tenant_id, facility_id, patient_id);
-- one UPI advance waiting per patient and branch (EC-37, like one per bill)
CREATE UNIQUE INDEX payment_one_pending_advance ON payment (facility_id, patient_id) WHERE status = 'PENDING' AND bill_id IS NULL;

-- 2. bank-transfer refunds wait for approval; the refund row is written when the money has gone
CREATE TABLE refund_request (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    bill_id          uuid REFERENCES bill(id),                       -- the bill it is about, if any
    amount_paise     bigint NOT NULL CHECK (amount_paise > 0),
    reason           text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    account_name     text NOT NULL CHECK (length(account_name) BETWEEN 1 AND 100),
    account_number   text NOT NULL CHECK (account_number ~ '^[0-9]{9,18}$'),
    ifsc             text NOT NULL CHECK (ifsc ~ '^[A-Z]{4}0[A-Z0-9]{6}$'),
    status           text NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED', 'PAID')),
    requested_at     timestamptz NOT NULL,
    requested_by     text NOT NULL,
    requested_name   text NOT NULL,
    decided_at       timestamptz,
    decided_by       text,
    decided_name     text,
    decision_note    text CHECK (length(decision_note) <= 300),
    refund_id        uuid,                                           -- the refund, once paid
    CHECK ((status = 'REQUESTED') = (decided_at IS NULL)),
    CHECK (decided_by IS NULL OR decided_by <> requested_by),       -- someone else approves or rejects
    CHECK ((status = 'PAID') = (refund_id IS NOT NULL))
);
CREATE INDEX refund_request_open ON refund_request (tenant_id, facility_id, status);

-- 3. refunds: from the patient's balance (cash, or bank transfer once approved) or a return's credit note (cash)
ALTER TABLE refund ADD COLUMN patient_id uuid REFERENCES patient(id);
ALTER TABLE refund ADD COLUMN request_id uuid REFERENCES refund_request(id);
ALTER TABLE refund ADD COLUMN bank_reference text CHECK (length(bank_reference) BETWEEN 4 AND 40);
ALTER TABLE refund NO FORCE ROW LEVEL SECURITY;
UPDATE refund r SET patient_id = b.patient_id FROM bill b WHERE b.id = r.bill_id;
UPDATE refund r SET patient_id = d.patient_id FROM dispense_return x JOIN dispensation d ON d.id = x.dispensation_id WHERE x.id = r.credit_note_id;
ALTER TABLE refund FORCE ROW LEVEL SECURITY;
ALTER TABLE refund ALTER COLUMN patient_id SET NOT NULL;
ALTER TABLE refund DROP CONSTRAINT refund_check;              -- a refund from the balance may name its bill, or nothing
ALTER TABLE refund DROP CONSTRAINT refund_method_check;
ALTER TABLE refund ADD CONSTRAINT refund_method_check CHECK (method IN ('CASH', 'BANK_TRANSFER'));
ALTER TABLE refund ADD CONSTRAINT refund_transfer_check
    CHECK ((method = 'BANK_TRANSFER') = (request_id IS NOT NULL) AND (method = 'BANK_TRANSFER') = (bank_reference IS NOT NULL));
CREATE UNIQUE INDEX refund_one_per_request ON refund (request_id) WHERE request_id IS NOT NULL;
CREATE INDEX refund_patient ON refund (tenant_id, facility_id, patient_id);
ALTER TABLE refund_request ADD CONSTRAINT refund_request_refund_fk FOREIGN KEY (refund_id) REFERENCES refund(id);

-- 4. credit notes on final bills: a discount after posting (approved by someone else) or a cancellation
CREATE TABLE bill_credit_note (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    bill_id          uuid NOT NULL REFERENCES bill(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    kind             text NOT NULL CHECK (kind IN ('DISCOUNT', 'CANCEL')),
    number           text CHECK (length(number) <= 16),          -- set when approved, from the branch's `bill-credit-note` series
    amount_paise     bigint NOT NULL CHECK (amount_paise > 0),
    round_off_paise  bigint NOT NULL DEFAULT 0 CHECK (round_off_paise BETWEEN 0 AND 50),   -- the part of the bill's round-off it gives back
    reason           text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    status           text NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED')),
    requested_at     timestamptz NOT NULL,
    requested_by     text NOT NULL,
    requested_name   text NOT NULL,
    decided_at       timestamptz,
    decided_by       text,
    decided_name     text,
    decision_note    text CHECK (length(decision_note) <= 300),
    CHECK ((status = 'APPROVED') = (number IS NOT NULL)),
    CHECK ((status = 'REQUESTED') = (decided_at IS NULL)),
    CHECK (kind = 'CANCEL' OR decided_by IS NULL OR decided_by <> requested_by),   -- EC-40: a discount needs a second person
    CHECK (kind = 'DISCOUNT' OR status <> 'REJECTED')                              -- a cancellation is written and approved at once
);
CREATE UNIQUE INDEX bill_credit_note_number ON bill_credit_note (tenant_id, number) WHERE number IS NOT NULL;
CREATE UNIQUE INDEX bill_credit_note_one_cancel ON bill_credit_note (bill_id) WHERE kind = 'CANCEL';
CREATE INDEX bill_credit_note_bill ON bill_credit_note (tenant_id, bill_id);
CREATE INDEX bill_credit_note_open ON bill_credit_note (tenant_id, facility_id) WHERE status = 'REQUESTED';

-- the GST in a credit note, by rate (shared out over the bill's rates in proportion)
CREATE TABLE bill_credit_note_rate (
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    credit_note_id   uuid NOT NULL REFERENCES bill_credit_note(id),
    gst_rate         numeric(4, 2) NOT NULL,
    taxable_paise    bigint NOT NULL,
    cgst_paise       bigint NOT NULL,
    sgst_paise       bigint NOT NULL,
    amount_paise     bigint NOT NULL,
    PRIMARY KEY (credit_note_id, gst_rate),
    CHECK (taxable_paise + cgst_paise + sgst_paise = amount_paise)
);

-- 5. the allocation ledger (EC-39)
CREATE TABLE payment_allocation (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),
    patient_id         uuid NOT NULL REFERENCES patient(id),
    payment_id         uuid NOT NULL REFERENCES payment(id),
    bill_id            uuid REFERENCES bill(id),
    refund_id          uuid REFERENCES refund(id),
    refund_request_id  uuid REFERENCES refund_request(id),
    amount_paise       bigint NOT NULL CHECK (amount_paise <> 0),   -- negative: moved back to the balance
    reason             text NOT NULL CHECK (reason IN ('PAID', 'BALANCE', 'CREDIT_NOTE', 'CANCELLED', 'REFUND', 'REJECTED', 'MIGRATED')),
    created_at         timestamptz NOT NULL,
    created_by         text NOT NULL,
    CHECK (num_nonnulls(bill_id, refund_id, refund_request_id) = 1)
);
CREATE INDEX payment_allocation_payment ON payment_allocation (payment_id);
CREATE INDEX payment_allocation_bill ON payment_allocation (bill_id) WHERE bill_id IS NOT NULL;
CREATE INDEX payment_allocation_patient ON payment_allocation (tenant_id, facility_id, patient_id);

-- what DEV-041 recorded, written as allocations: every paid payment went to its bill; a bill refund took money back off it
ALTER TABLE payment_allocation NO FORCE ROW LEVEL SECURITY;
INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, bill_id, amount_paise, reason, created_at, created_by)
    SELECT gen_random_uuid(), tenant_id, facility_id, patient_id, id, bill_id, amount_paise, 'MIGRATED', paid_at, 'migration'
    FROM payment WHERE status = 'PAID' AND bill_id IS NOT NULL;
INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, bill_id, amount_paise, reason, created_at, created_by)
    SELECT gen_random_uuid(), r.tenant_id, r.facility_id, r.patient_id,
           (SELECT p.id FROM payment p WHERE p.bill_id = r.bill_id AND p.status = 'PAID' ORDER BY p.paid_at DESC LIMIT 1), r.bill_id, -r.amount_paise, 'MIGRATED', r.created_at, 'migration'
    FROM refund r WHERE r.bill_id IS NOT NULL;
INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, refund_id, amount_paise, reason, created_at, created_by)
    SELECT gen_random_uuid(), r.tenant_id, r.facility_id, r.patient_id,
           (SELECT p.id FROM payment p WHERE p.bill_id = r.bill_id AND p.status = 'PAID' ORDER BY p.paid_at DESC LIMIT 1), r.id, r.amount_paise, 'MIGRATED', r.created_at, 'migration'
    FROM refund r WHERE r.bill_id IS NOT NULL;
ALTER TABLE payment_allocation FORCE ROW LEVEL SECURITY;

-- 6. per-branch billing settings
CREATE TABLE billing_setting (
    tenant_id                uuid NOT NULL REFERENCES tenant(id),
    facility_id              uuid NOT NULL REFERENCES facility(id),
    cash_refund_limit_paise  bigint NOT NULL CHECK (cash_refund_limit_paise >= 0),   -- above this, refunds go by bank transfer with approval
    updated_at               timestamptz NOT NULL,
    updated_by               text NOT NULL,
    PRIMARY KEY (facility_id)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['refund_request', 'bill_credit_note', 'bill_credit_note_rate', 'payment_allocation', 'billing_setting'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (status, decided_at, decided_by, decided_name, decision_note, refund_id) ON refund_request TO amracare_app;
GRANT UPDATE (status, number, round_off_paise, decided_at, decided_by, decided_name, decision_note) ON bill_credit_note TO amracare_app;
GRANT UPDATE (cash_refund_limit_paise, updated_at, updated_by) ON billing_setting TO amracare_app;
