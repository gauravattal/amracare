-- DEV-058 (handbook 9ar): in-patient packages and overruns (EC-41).
-- A package is a fixed price for a stay: so many bed days (in the bed classes it names, or any), included items and
-- an allowance for other consumables. Put on an admission, the package's terms are copied, so changing the package
-- later never changes a stay that has it. The running bill is then the package price and whatever lies outside it
-- (the days beyond, a dearer bed, items beyond the allowance), listed separately as the patient's to pay; the owner
-- can approve that the hospital absorbs a line (insert-only, with a reason).

CREATE TABLE ipd_package (
    id                         uuid PRIMARY KEY,
    tenant_id                  uuid NOT NULL REFERENCES tenant(id),
    facility_id                uuid NOT NULL REFERENCES facility(id),
    code                       text NOT NULL CHECK (code ~ '^[A-Z0-9-]{2,20}$'),
    name                       text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    price_paise                bigint NOT NULL CHECK (price_paise BETWEEN 0 AND 10000000000),
    tax_category               text NOT NULL CHECK (tax_category IN ('EXEMPT', 'GST_5', 'GST_12', 'GST_18')),
    sac_code                   text CHECK (sac_code ~ '^[0-9]{4,8}$'),
    bed_days                   int NOT NULL CHECK (bed_days BETWEEN 0 AND 365),
    bed_class_ids              uuid[] NOT NULL DEFAULT '{}',            -- empty: any bed class
    consumable_allowance_paise bigint NOT NULL DEFAULT 0 CHECK (consumable_allowance_paise >= 0),
    items                      jsonb NOT NULL DEFAULT '[]',             -- [{"itemId": uuid, "units": n}] included consumables
    active                     boolean NOT NULL DEFAULT true,
    version                    int NOT NULL DEFAULT 1,
    created_at                 timestamptz NOT NULL,
    created_by                 text NOT NULL,
    updated_at                 timestamptz NOT NULL,
    updated_by                 text NOT NULL,
    UNIQUE (facility_id, code),
    CHECK (jsonb_typeof(items) = 'array')
);
ALTER TABLE ipd_package ENABLE ROW LEVEL SECURITY;
ALTER TABLE ipd_package FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ipd_package USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ipd_package TO amracare_app;
GRANT UPDATE (name, price_paise, tax_category, sac_code, bed_days, bed_class_ids, consumable_allowance_paise, items, active, version, updated_at, updated_by)
    ON ipd_package TO amracare_app;

-- the package a stay has, its terms copied when it was put on; one at a time, the earlier ones ended
CREATE TABLE admission_package (
    id                         uuid PRIMARY KEY,
    tenant_id                  uuid NOT NULL REFERENCES tenant(id),
    admission_id               uuid NOT NULL REFERENCES admission(id),
    package_id                 uuid NOT NULL REFERENCES ipd_package(id),
    code                       text NOT NULL,
    name                       text NOT NULL,
    price_paise                bigint NOT NULL CHECK (price_paise >= 0),
    tax_category               text NOT NULL,
    sac_code                   text,
    bed_days                   int NOT NULL CHECK (bed_days >= 0),
    bed_class_ids              uuid[] NOT NULL,
    consumable_allowance_paise bigint NOT NULL CHECK (consumable_allowance_paise >= 0),
    items                      jsonb NOT NULL,
    applied_at                 timestamptz NOT NULL,
    applied_by                 text NOT NULL,
    applied_name               text NOT NULL,
    ended_at                   timestamptz,
    ended_by                   text,
    CHECK ((ended_at IS NULL) = (ended_by IS NULL))
);
CREATE UNIQUE INDEX admission_package_one ON admission_package (admission_id) WHERE ended_at IS NULL;
ALTER TABLE admission_package ENABLE ROW LEVEL SECURITY;
ALTER TABLE admission_package FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON admission_package USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON admission_package TO amracare_app;
GRANT UPDATE (ended_at, ended_by) ON admission_package TO amracare_app;

-- the owner's approval that the hospital bears a line outside the package (EC-41)
CREATE TABLE ipd_absorption (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    admission_id  uuid NOT NULL REFERENCES admission(id),
    charge_id     uuid NOT NULL UNIQUE REFERENCES ipd_charge(id),
    reason        text NOT NULL CHECK (length(reason) BETWEEN 3 AND 200),
    approved_at   timestamptz NOT NULL,
    approved_by   text NOT NULL,
    approved_name text NOT NULL
);
ALTER TABLE ipd_absorption ENABLE ROW LEVEL SECURITY;
ALTER TABLE ipd_absorption FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ipd_absorption USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON ipd_absorption TO amracare_app;
