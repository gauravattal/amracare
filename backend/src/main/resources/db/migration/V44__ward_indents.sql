-- DEV-055 (handbook 9ao): ward sub-store par levels and indents.
-- A par level says how much of an item a ward store keeps (par_units), when to ask for more (below min_units) and
-- which store supplies it. When stock leaves the ward store and the usable stock falls below the minimum, the item
-- goes on the store's open indent (made if there is none) for enough to bring it back to par, in the same
-- transaction. Nurses add items by hand too. The supplying store issues the indent: the stock moves through the
-- ledger as transfers, and the indent is closed.

CREATE TABLE substore_par (
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    location_id        uuid NOT NULL REFERENCES stock_location(id),
    item_id            uuid NOT NULL REFERENCES stock_item(id),
    supply_location_id uuid NOT NULL REFERENCES stock_location(id),
    min_units          bigint NOT NULL CHECK (min_units >= 0),
    par_units          bigint NOT NULL CHECK (par_units > min_units AND par_units <= 1000000),
    active             boolean NOT NULL DEFAULT true,
    version            integer NOT NULL DEFAULT 1,
    updated_at         timestamptz NOT NULL,
    updated_by         text NOT NULL,
    PRIMARY KEY (location_id, item_id),
    CHECK (supply_location_id <> location_id)
);
ALTER TABLE substore_par ENABLE ROW LEVEL SECURITY;
ALTER TABLE substore_par FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON substore_par USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON substore_par TO amracare_app;
GRANT UPDATE (supply_location_id, min_units, par_units, active, version, updated_at, updated_by) ON substore_par TO amracare_app;

CREATE TABLE ward_indent (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),
    number             text NOT NULL,
    location_id        uuid NOT NULL REFERENCES stock_location(id),   -- the ward store that asks
    supply_location_id uuid NOT NULL REFERENCES stock_location(id),   -- the store that gives
    status             text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ISSUED', 'CANCELLED')),
    auto               boolean NOT NULL,                              -- started by a par level, not by hand
    created_at         timestamptz NOT NULL,
    created_by         text NOT NULL,
    created_name       text NOT NULL,
    closed_at          timestamptz,
    closed_by          text,
    closed_name        text,
    close_note         text CHECK (length(close_note) BETWEEN 3 AND 200),
    CHECK ((status = 'OPEN') = (closed_at IS NULL) AND (closed_at IS NULL) = (closed_by IS NULL) AND (closed_by IS NULL) = (closed_name IS NULL)),
    CHECK (status <> 'CANCELLED' OR close_note IS NOT NULL),
    CHECK (supply_location_id <> location_id)
);
CREATE UNIQUE INDEX ward_indent_number ON ward_indent (tenant_id, number);
CREATE UNIQUE INDEX ward_indent_one_open ON ward_indent (location_id, supply_location_id) WHERE status = 'OPEN';
CREATE INDEX ward_indent_facility ON ward_indent (tenant_id, facility_id, status, created_at);
ALTER TABLE ward_indent ENABLE ROW LEVEL SECURITY;
ALTER TABLE ward_indent FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ward_indent USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ward_indent TO amracare_app;
GRANT UPDATE (status, closed_at, closed_by, closed_name, close_note) ON ward_indent TO amracare_app;

CREATE TABLE ward_indent_line (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    indent_id       uuid NOT NULL REFERENCES ward_indent(id),
    item_id         uuid NOT NULL REFERENCES stock_item(id),
    requested_units bigint NOT NULL CHECK (requested_units > 0),
    issued_units    bigint CHECK (issued_units >= 0),                 -- set when the indent is issued
    auto            boolean NOT NULL,
    note            text CHECK (length(note) BETWEEN 1 AND 200),
    added_at        timestamptz NOT NULL,
    added_by        text NOT NULL,
    UNIQUE (indent_id, item_id)
);
ALTER TABLE ward_indent_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE ward_indent_line FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ward_indent_line USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ward_indent_line TO amracare_app;
GRANT UPDATE (requested_units, issued_units) ON ward_indent_line TO amracare_app;
