-- DEV-054 (handbook 9an): in-patient charges, starting with consumables scanned at the bedside.
-- A nurse scans a consumable for an admitted patient: the stock leaves the ward sub-store (a stock_movement) and a
-- charge line is written here, in the same transaction, one line per batch taken. The in-patient running bill
-- (DEV-057) totals these lines; bed charges (DEV-056) will be lines here too. Lines are never changed or deleted:
-- a mistake is undone by a reversing line (negative quantity and amount) that points at the line it reverses.

CREATE TABLE ipd_charge (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    admission_id  uuid NOT NULL REFERENCES admission(id),
    kind          text NOT NULL CHECK (kind IN ('CONSUMABLE')),
    description   text NOT NULL CHECK (length(description) BETWEEN 1 AND 160),
    stock_item_id uuid REFERENCES stock_item(id),
    batch_id      uuid REFERENCES stock_batch(id),
    location_id   uuid REFERENCES stock_location(id),
    movement_id   uuid REFERENCES stock_movement(id),   -- the stock movement this line matches (issue or return)
    qty_units     bigint NOT NULL CHECK (qty_units <> 0),
    amount_paise  bigint NOT NULL,
    gst_rate      numeric(4,2) NOT NULL CHECK (gst_rate BETWEEN 0 AND 40),
    hsn_sac       text CHECK (hsn_sac ~ '^[0-9]{4,8}$'),
    group_id      uuid NOT NULL,                        -- the lines of one scan, or of one undo
    reverses      uuid REFERENCES ipd_charge(id),
    reason        text CHECK (length(reason) BETWEEN 3 AND 200),
    charged_at    timestamptz NOT NULL,
    charged_by    text NOT NULL,
    charged_name  text NOT NULL,
    CHECK ((qty_units < 0) = (reverses IS NOT NULL) AND (reverses IS NULL) = (reason IS NULL)),
    CHECK ((qty_units > 0 AND amount_paise >= 0) OR (qty_units < 0 AND amount_paise <= 0)),
    CHECK (kind <> 'CONSUMABLE' OR (stock_item_id IS NOT NULL AND batch_id IS NOT NULL AND location_id IS NOT NULL AND movement_id IS NOT NULL))
);
CREATE UNIQUE INDEX ipd_charge_reversed_once ON ipd_charge (reverses) WHERE reverses IS NOT NULL;
CREATE UNIQUE INDEX ipd_charge_one_per_movement ON ipd_charge (movement_id) WHERE movement_id IS NOT NULL;
CREATE INDEX ipd_charge_admission ON ipd_charge (tenant_id, admission_id, charged_at);
ALTER TABLE ipd_charge ENABLE ROW LEVEL SECURITY;
ALTER TABLE ipd_charge FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ipd_charge USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ipd_charge TO amracare_app;
