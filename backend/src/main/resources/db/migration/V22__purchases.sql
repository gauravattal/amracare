-- DEV-035: suppliers, purchase orders, goods receipt (GRN) and the average cost of each item per branch. Handbook 9s.
-- A GRN and its lines are insert-only (they match the supplier's invoice); stock comes in through the stock ledger (V21).

CREATE TABLE supplier (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    gstin       text CHECK (gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'),
    phone       text CHECK (phone ~ '^[0-9]{10}$'),
    address     text CHECK (length(address) <= 300),
    active      boolean NOT NULL DEFAULT true,
    version     int NOT NULL DEFAULT 1,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL,
    updated_at  timestamptz,
    updated_by  text
);
CREATE UNIQUE INDEX supplier_name ON supplier (tenant_id, lower(name));

CREATE TABLE purchase_order (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    number         text NOT NULL,
    supplier_id    uuid NOT NULL REFERENCES supplier(id),
    status         text NOT NULL CHECK (status IN ('ORDERED', 'PART_RECEIVED', 'RECEIVED', 'CANCELLED')),
    note           text CHECK (length(note) <= 300),
    ordered_at     timestamptz NOT NULL,
    ordered_by     text NOT NULL,
    ordered_name   text NOT NULL,
    cancelled_at   timestamptz,
    cancel_reason  text CHECK (length(cancel_reason) <= 300),
    version        int NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX purchase_order_number ON purchase_order (tenant_id, number);
CREATE INDEX purchase_order_open ON purchase_order (tenant_id, facility_id, ordered_at DESC);

CREATE TABLE purchase_order_line (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    order_id        uuid NOT NULL REFERENCES purchase_order(id),
    line_no         int NOT NULL,
    item_id         uuid NOT NULL REFERENCES stock_item(id),
    pack_id         uuid NOT NULL REFERENCES stock_pack(id),
    qty_packs       int NOT NULL CHECK (qty_packs BETWEEN 1 AND 100000),
    rate_paise      bigint CHECK (rate_paise >= 0),           -- the expected price of one pack, before GST
    received_units  bigint NOT NULL DEFAULT 0 CHECK (received_units >= 0),
    UNIQUE (order_id, line_no)
);

CREATE TABLE grn (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    number         text NOT NULL,
    supplier_id    uuid NOT NULL REFERENCES supplier(id),
    order_id       uuid REFERENCES purchase_order(id),
    location_id    uuid NOT NULL REFERENCES stock_location(id),
    invoice_no     text NOT NULL CHECK (length(invoice_no) BETWEEN 1 AND 40),
    invoice_date   date NOT NULL,
    total_paise    bigint NOT NULL CHECK (total_paise >= 0),   -- what the invoice charges, GST included
    group_id       uuid NOT NULL,                              -- the stock movements it made
    received_at    timestamptz NOT NULL,
    received_by    text NOT NULL,
    received_name  text NOT NULL
);
CREATE UNIQUE INDEX grn_number ON grn (tenant_id, number);
CREATE UNIQUE INDEX grn_invoice ON grn (tenant_id, supplier_id, lower(invoice_no));   -- one invoice is received once
CREATE INDEX grn_recent ON grn (tenant_id, facility_id, received_at DESC);

CREATE TABLE grn_line (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    grn_id           uuid NOT NULL REFERENCES grn(id),
    line_no          int NOT NULL,
    order_line_id    uuid REFERENCES purchase_order_line(id),
    item_id          uuid NOT NULL REFERENCES stock_item(id),
    batch_id         uuid NOT NULL REFERENCES stock_batch(id),
    pack_id          uuid NOT NULL REFERENCES stock_pack(id),
    qty_packs        int NOT NULL CHECK (qty_packs BETWEEN 0 AND 100000),
    free_packs       int NOT NULL CHECK (free_packs BETWEEN 0 AND 100000),
    units            bigint NOT NULL CHECK (units >= 0),          -- paid base units
    free_units       bigint NOT NULL CHECK (free_units >= 0),     -- free base units (EC-26: at zero cost)
    rate_paise       bigint NOT NULL CHECK (rate_paise >= 0),     -- one pack, before discount and GST
    discount_pct     numeric(5,2) NOT NULL CHECK (discount_pct BETWEEN 0 AND 100),
    gst_rate         numeric(4,2) NOT NULL CHECK (gst_rate BETWEEN 0 AND 40),
    amount_paise     bigint NOT NULL CHECK (amount_paise >= 0),   -- after discount, GST included
    unit_cost_paise  numeric(14,4) NOT NULL CHECK (unit_cost_paise >= 0),   -- amount ÷ (units + free units)
    CHECK (units + free_units > 0),
    UNIQUE (grn_id, line_no)
);
CREATE INDEX grn_line_item ON grn_line (tenant_id, item_id);

CREATE TABLE stock_item_cost (
    tenant_id            uuid NOT NULL REFERENCES tenant(id),
    facility_id          uuid NOT NULL REFERENCES facility(id),
    item_id              uuid NOT NULL REFERENCES stock_item(id),
    avg_unit_cost_paise  numeric(14,4) NOT NULL CHECK (avg_unit_cost_paise >= 0),
    updated_at           timestamptz NOT NULL,
    PRIMARY KEY (facility_id, item_id)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['supplier', 'purchase_order', 'purchase_order_line', 'grn', 'grn_line', 'stock_item_cost'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (name, gstin, phone, address, active, version, updated_at, updated_by) ON supplier TO amracare_app;
GRANT UPDATE (status, cancelled_at, cancel_reason, version) ON purchase_order TO amracare_app;
GRANT UPDATE (received_units) ON purchase_order_line TO amracare_app;
GRANT UPDATE (avg_unit_cost_paise, updated_at) ON stock_item_cost TO amracare_app;
