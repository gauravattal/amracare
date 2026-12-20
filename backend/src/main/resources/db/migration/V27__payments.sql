-- DEV-041: payments against final bills (cash, card machine, UPI through the gateway, credit notes) and refunds.
-- EC-37, EC-38: a UPI payment is keyed by the gateway's order id and payment id (each once), webhooks and status checks
-- only move a pending payment forward, and a bill with a pending UPI payment takes no other payment. Handbook 9x.

CREATE TABLE payment (
    id                  uuid PRIMARY KEY,
    tenant_id           uuid NOT NULL REFERENCES tenant(id),
    facility_id         uuid NOT NULL REFERENCES facility(id),
    bill_id             uuid NOT NULL REFERENCES bill(id),
    number              text CHECK (length(number) <= 16),      -- the receipt number, once paid
    method              text NOT NULL CHECK (method IN ('CASH', 'CARD', 'UPI', 'CREDIT_NOTE')),
    amount_paise        bigint NOT NULL CHECK (amount_paise > 0),
    status              text NOT NULL CHECK (status IN ('PENDING', 'PAID', 'FAILED')),
    gateway             text CHECK (gateway IN ('fake', 'cashfree')),
    gateway_order_id    text,
    gateway_payment_id  text,
    card_reference      text CHECK (length(card_reference) <= 40),
    credit_note_id      uuid REFERENCES dispense_return(id),
    created_at          timestamptz NOT NULL,
    created_by          text NOT NULL,
    created_name        text NOT NULL,
    paid_at             timestamptz,
    failed_at           timestamptz,
    failure_reason      text CHECK (length(failure_reason) <= 200),
    checked_at          timestamptz,                             -- last status check with the gateway
    CHECK ((status = 'PAID') = (number IS NOT NULL) AND (status = 'PAID') = (paid_at IS NOT NULL)),
    CHECK ((method = 'UPI') = (gateway_order_id IS NOT NULL)),
    CHECK ((method = 'CREDIT_NOTE') = (credit_note_id IS NOT NULL)),
    CHECK (method = 'UPI' OR status = 'PAID')
);
CREATE UNIQUE INDEX payment_number ON payment (tenant_id, number) WHERE number IS NOT NULL;
CREATE UNIQUE INDEX payment_gateway_order ON payment (gateway, gateway_order_id) WHERE gateway_order_id IS NOT NULL;
CREATE UNIQUE INDEX payment_gateway_payment ON payment (gateway, gateway_payment_id) WHERE gateway_payment_id IS NOT NULL;
-- one UPI payment waiting per bill (EC-37: the counter sees it and does not ask again)
CREATE UNIQUE INDEX payment_one_pending ON payment (bill_id) WHERE status = 'PENDING';
CREATE INDEX payment_bill ON payment (tenant_id, bill_id);
CREATE INDEX payment_pending ON payment (created_at) WHERE status = 'PENDING';

-- the gateway's order id → hospital, for webhooks (which carry no hospital); no tenant data beyond the ids
CREATE TABLE payment_ref (
    gateway           text NOT NULL,
    gateway_order_id  text NOT NULL,
    tenant_id         uuid NOT NULL,
    payment_id        uuid NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    open              boolean NOT NULL DEFAULT true,   -- still to be asked about: not paid, and the gateway has not closed the order
    PRIMARY KEY (gateway, gateway_order_id)
);
CREATE INDEX payment_ref_open ON payment_ref (created_at) WHERE open;

CREATE TABLE refund (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    number          text NOT NULL CHECK (length(number) <= 16),
    bill_id         uuid REFERENCES bill(id),
    credit_note_id  uuid REFERENCES dispense_return(id),
    method          text NOT NULL CHECK (method IN ('CASH')),
    amount_paise    bigint NOT NULL CHECK (amount_paise > 0),
    reason          text NOT NULL CHECK (length(reason) BETWEEN 1 AND 300),
    created_at      timestamptz NOT NULL,
    created_by      text NOT NULL,
    created_name    text NOT NULL,
    CHECK ((bill_id IS NULL) <> (credit_note_id IS NULL))
);
CREATE UNIQUE INDEX refund_number ON refund (tenant_id, number);
CREATE INDEX refund_bill ON refund (tenant_id, bill_id);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['payment', 'refund'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (number, status, gateway_payment_id, paid_at, failed_at, failure_reason, checked_at) ON payment TO amracare_app;
GRANT SELECT, INSERT ON payment_ref TO amracare_app;
GRANT UPDATE (open) ON payment_ref TO amracare_app;
