-- DEV-039: reorder levels per branch and item, and how many days ahead expiry alerts start. Handbook 9v.
-- Alerts and the reorder list are worked out from the balances when asked; nothing else is stored.

ALTER TABLE pharmacy_setting ADD COLUMN expiry_alert_days int NOT NULL DEFAULT 90 CHECK (expiry_alert_days BETWEEN 7 AND 365);
GRANT UPDATE (expiry_alert_days) ON pharmacy_setting TO amracare_app;

CREATE TABLE stock_reorder_level (
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    item_id        uuid NOT NULL REFERENCES stock_item(id),
    min_units      bigint NOT NULL CHECK (min_units >= 0),       -- alert and reorder at or below this
    target_units   bigint NOT NULL CHECK (target_units >= min_units),   -- order up to this
    order_pack_id  uuid NOT NULL REFERENCES stock_pack(id),      -- the pack suppliers sell
    updated_at     timestamptz NOT NULL,
    updated_by     text NOT NULL,
    PRIMARY KEY (facility_id, item_id)
);
ALTER TABLE stock_reorder_level ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_reorder_level FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_reorder_level USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON stock_reorder_level TO amracare_app;
GRANT UPDATE (min_units, target_units, order_pack_id, updated_at, updated_by) ON stock_reorder_level TO amracare_app;
