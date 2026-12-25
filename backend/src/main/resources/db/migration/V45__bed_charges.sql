-- DEV-056 (handbook 9ap): the bed-day rule and the bed charge job.
-- Each branch chooses how bed days are counted (calendar day, 24 hours from admission, or 24 hours with a minimum
-- for the last part). The rule in force is copied onto each admission when the patient is admitted, so changing
-- the setting never re-prices a stay that has begun. The job posts each bed day as an in-patient charge line
-- (kind BED) as the day begins, at the dearest bed of that day; when a transfer changes a posted day's bed, the
-- line is reversed and the day posted again.

CREATE TABLE ipd_setting (
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid PRIMARY KEY REFERENCES facility(id),
    bed_day_rule   text NOT NULL DEFAULT 'CALENDAR_DAY' CHECK (bed_day_rule IN ('CALENDAR_DAY', 'TWENTY_FOUR_HOURS', 'MINIMUM_STAY')),
    min_stay_hours int NOT NULL DEFAULT 6 CHECK (min_stay_hours BETWEEN 1 AND 23),
    version        int NOT NULL DEFAULT 1,
    updated_at     timestamptz NOT NULL,
    updated_by     text NOT NULL
);
ALTER TABLE ipd_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE ipd_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ipd_setting USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ipd_setting TO amracare_app;
GRANT UPDATE (bed_day_rule, min_stay_hours, version, updated_at, updated_by) ON ipd_setting TO amracare_app;

-- the rule each stay is charged by; admissions made before this migration count calendar days
ALTER TABLE admission ADD COLUMN bed_day_rule text NOT NULL DEFAULT 'CALENDAR_DAY'
    CHECK (bed_day_rule IN ('CALENDAR_DAY', 'TWENTY_FOUR_HOURS', 'MINIMUM_STAY'));
ALTER TABLE admission ADD COLUMN min_stay_hours int NOT NULL DEFAULT 6 CHECK (min_stay_hours BETWEEN 1 AND 23);

-- bed day lines
ALTER TABLE ipd_charge DROP CONSTRAINT ipd_charge_kind_check;
ALTER TABLE ipd_charge ADD CONSTRAINT ipd_charge_kind_check CHECK (kind IN ('CONSUMABLE', 'BED'));
ALTER TABLE ipd_charge ADD COLUMN bed_day int CHECK (bed_day >= 1);
ALTER TABLE ipd_charge ADD COLUMN bed_day_start timestamptz;
ALTER TABLE ipd_charge ADD COLUMN bed_seq int CHECK (bed_seq >= 1);            -- 1, then 2 if the day is posted again
ALTER TABLE ipd_charge ADD COLUMN charge_item_id uuid REFERENCES charge_item(id);
ALTER TABLE ipd_charge ADD COLUMN bed_class_id uuid REFERENCES bed_class(id);
ALTER TABLE ipd_charge ADD CONSTRAINT ipd_charge_bed_line CHECK (kind <> 'BED' OR (bed_day IS NOT NULL AND bed_day_start IS NOT NULL AND bed_seq IS NOT NULL
    AND charge_item_id IS NOT NULL AND bed_class_id IS NOT NULL AND abs(qty_units) = 1 AND stock_item_id IS NULL AND movement_id IS NULL));
CREATE UNIQUE INDEX ipd_charge_bed_day ON ipd_charge (admission_id, bed_day, bed_seq) WHERE kind = 'BED' AND reverses IS NULL;

-- the hospitals with in-patients, for the job (a system table like dash_tenant: ids only, no hospital data)
CREATE TABLE ipd_tenant (
    tenant_id   uuid PRIMARY KEY REFERENCES tenant(id),
    added_at    timestamptz NOT NULL DEFAULT now(),
    charged_at  timestamptz                       -- the job's last run for this hospital
);
GRANT SELECT, INSERT ON ipd_tenant TO amracare_app;
GRANT UPDATE (charged_at) ON ipd_tenant TO amracare_app;

ALTER TABLE admission NO FORCE ROW LEVEL SECURITY;   -- the owner lists the hospitals that already have admissions, once
INSERT INTO ipd_tenant (tenant_id) SELECT DISTINCT tenant_id FROM admission ON CONFLICT DO NOTHING;
ALTER TABLE admission FORCE ROW LEVEL SECURITY;
