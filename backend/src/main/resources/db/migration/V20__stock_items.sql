-- DEV-034: the pharmacy's item master: stock items (medicines from the medicine list and other items), their packs
-- (a strip of 10, a box of 100), batches (batch number, expiry, MRP on a pack), and stock locations per branch.
-- Handbook 9q. Quantities elsewhere are always in the item's base unit. Nothing is deleted; batches never change.

CREATE TABLE stock_location (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    facility_id  uuid NOT NULL REFERENCES facility(id),
    name         text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    kind         text NOT NULL CHECK (kind IN ('STORE', 'DISPENSARY', 'WARD')),
    active       boolean NOT NULL DEFAULT true,
    version      int NOT NULL DEFAULT 1,
    created_at   timestamptz NOT NULL,
    created_by   text NOT NULL,
    updated_at   timestamptz,
    updated_by   text
);
CREATE UNIQUE INDEX stock_location_name ON stock_location (tenant_id, facility_id, lower(name));

CREATE TABLE stock_item (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    drug_id      uuid REFERENCES drug(id),
    name         text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    kind         text NOT NULL CHECK (kind IN ('MEDICINE', 'CONSUMABLE', 'OTHER')),
    base_unit    text NOT NULL CHECK (base_unit IN ('TABLET', 'CAPSULE', 'BOTTLE', 'VIAL', 'AMPOULE', 'TUBE', 'SACHET', 'INHALER', 'PIECE', 'PAIR', 'ML')),
    allow_loose  boolean NOT NULL,              -- may be sold or moved in fewer base units than the smallest pack
    schedule     text NOT NULL DEFAULT 'NONE' CHECK (schedule IN ('NONE', 'G', 'H', 'H1', 'X')),
    hsn_code     text CHECK (hsn_code ~ '^[0-9]{4,8}$'),
    gst_rate     numeric(4,2) NOT NULL CHECK (gst_rate >= 0 AND gst_rate <= 40),
    active       boolean NOT NULL DEFAULT true,
    version      int NOT NULL DEFAULT 1,
    created_at   timestamptz NOT NULL,
    created_by   text NOT NULL,
    updated_at   timestamptz,
    updated_by   text,
    CONSTRAINT stock_item_medicine CHECK ((kind = 'MEDICINE') = (drug_id IS NOT NULL))
);
CREATE UNIQUE INDEX stock_item_drug ON stock_item (tenant_id, drug_id) WHERE drug_id IS NOT NULL;
CREATE UNIQUE INDEX stock_item_name ON stock_item (tenant_id, lower(name));

CREATE TABLE stock_pack (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    item_id     uuid NOT NULL REFERENCES stock_item(id),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 40),
    units       int  NOT NULL CHECK (units BETWEEN 1 AND 100000),   -- base units in one pack
    barcode     text CHECK (barcode ~ '^[0-9A-Za-z-]{4,40}$'),
    active      boolean NOT NULL DEFAULT true,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL,
    UNIQUE (item_id, units)
);
CREATE UNIQUE INDEX stock_pack_barcode ON stock_pack (tenant_id, barcode) WHERE barcode IS NOT NULL;

CREATE TABLE stock_batch (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    item_id       uuid NOT NULL REFERENCES stock_item(id),
    batch_no      text NOT NULL CHECK (batch_no ~ '^[0-9A-Za-z/.-]{1,30}$'),
    expiry_date   date NOT NULL,                -- the last day of the printed expiry month
    mrp_paise     bigint NOT NULL CHECK (mrp_paise >= 0),
    mrp_pack_id   uuid NOT NULL REFERENCES stock_pack(id),   -- the pack the MRP is printed on
    manufacturer  text CHECK (length(manufacturer) <= 80),
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL
);
CREATE UNIQUE INDEX stock_batch_no ON stock_batch (item_id, upper(batch_no));

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['stock_location', 'stock_item', 'stock_pack', 'stock_batch'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (name, kind, active, version, updated_at, updated_by) ON stock_location TO amracare_app;
GRANT UPDATE (name, allow_loose, schedule, hsn_code, gst_rate, active, version, updated_at, updated_by) ON stock_item TO amracare_app;
GRANT UPDATE (name, barcode, active) ON stock_pack TO amracare_app;
