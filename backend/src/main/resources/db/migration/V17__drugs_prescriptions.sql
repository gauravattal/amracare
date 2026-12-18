-- DEV-031: the hospital's medicine list (drug master) and versioned prescriptions with safety checks. Handbook 9n.

CREATE TABLE drug (
    id                       uuid PRIMARY KEY,
    tenant_id                uuid NOT NULL REFERENCES tenant(id),
    generic_name             text NOT NULL CHECK (length(generic_name) BETWEEN 1 AND 120),
    brand_name               text CHECK (length(brand_name) BETWEEN 1 AND 120),
    form                     text NOT NULL CHECK (form IN ('TABLET','CAPSULE','SYRUP','DROPS','INJECTION','INHALER','CREAM','SACHET','OTHER')),
    strength                 text NOT NULL CHECK (length(strength) BETWEEN 1 AND 60),
    dose_unit                text NOT NULL CHECK (dose_unit IN ('TABLET','CAPSULE','ML','MG','DROP','PUFF','SACHET','APPLICATION','UNIT')),
    mg_per_unit              numeric(10,3) CHECK (mg_per_unit > 0),            -- mg of the first ingredient in one dose unit
    ingredients              text[] NOT NULL CHECK (cardinality(ingredients) BETWEEN 1 AND 10),   -- lower case
    classes                  text[] NOT NULL DEFAULT '{}' CHECK (cardinality(classes) <= 10),      -- lower case
    child_mg_per_kg_day_min  numeric(8,3) CHECK (child_mg_per_kg_day_min > 0),
    child_mg_per_kg_day_max  numeric(8,3) CHECK (child_mg_per_kg_day_max > 0),
    adult_max_mg_day         numeric(10,2) CHECK (adult_max_mg_day > 0),
    default_route            text NOT NULL DEFAULT 'ORAL',
    active                   boolean NOT NULL DEFAULT true,
    version                  int NOT NULL DEFAULT 1,
    created_at               timestamptz NOT NULL DEFAULT now(),
    created_by               text NOT NULL,
    updated_at               timestamptz,
    updated_by               text,
    CONSTRAINT drug_child_range CHECK ((child_mg_per_kg_day_min IS NULL) = (child_mg_per_kg_day_max IS NULL)
                                       AND (child_mg_per_kg_day_min IS NULL OR child_mg_per_kg_day_min <= child_mg_per_kg_day_max))
);
CREATE UNIQUE INDEX drug_same ON drug (tenant_id, lower(generic_name), lower(coalesce(brand_name, '')), lower(strength), form);
CREATE INDEX drug_generic ON drug (tenant_id, lower(generic_name));

-- One prescription per visit; every save is a new version with all its items (insert-only, like clinical notes).
CREATE TABLE prescription (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    encounter_id  uuid NOT NULL UNIQUE REFERENCES encounter(id),
    patient_id    uuid NOT NULL REFERENCES patient(id),
    created_at    timestamptz NOT NULL,
    created_by    text NOT NULL
);
CREATE INDEX prescription_patient ON prescription (tenant_id, patient_id);

CREATE TABLE prescription_version (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    prescription_id  uuid NOT NULL REFERENCES prescription(id),
    version          int NOT NULL CHECK (version >= 1),
    status           text NOT NULL CHECK (status IN ('DRAFT', 'SIGNED')),
    written_at       timestamptz NOT NULL,          -- for SIGNED: the signing time
    written_by       text NOT NULL,
    written_by_name  text NOT NULL,
    reason           text CHECK (length(reason) <= 500),   -- why a signed prescription was changed (EC-19)
    weight_kg        numeric(5,2),                  -- the weight the checks used (EC-18)
    weight_at        timestamptz,
    age_months       int,
    UNIQUE (prescription_id, version)
);

CREATE TABLE prescription_item (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    version_id       uuid NOT NULL REFERENCES prescription_version(id),
    line             int NOT NULL CHECK (line BETWEEN 1 AND 30),
    drug_id          uuid NOT NULL REFERENCES drug(id),
    drug_name        text NOT NULL,                 -- as it read when prescribed
    form             text NOT NULL,
    strength         text NOT NULL,
    ingredients      text[] NOT NULL,
    dose             numeric(10,3) NOT NULL CHECK (dose > 0),
    dose_unit        text NOT NULL,
    frequency        text NOT NULL CHECK (frequency IN ('OD','BD','TDS','QID','HS','SOS','STAT','WEEKLY')),
    duration_days    int CHECK (duration_days BETWEEN 1 AND 365),   -- null: continue until told
    route            text NOT NULL,
    timing           text NOT NULL CHECK (timing IN ('AFTER_FOOD','BEFORE_FOOD','ANY')),
    instructions     text CHECK (length(instructions) <= 300),
    issues           jsonb NOT NULL DEFAULT '[]',   -- what the checks found when this version was saved
    override_reason  text CHECK (length(override_reason) <= 300),   -- EC-17: why a hard stop was overridden
    UNIQUE (version_id, line)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['drug', 'prescription', 'prescription_version', 'prescription_item'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
-- The medicine list can be edited (no DELETE: a drug is switched off); prescriptions only grow.
GRANT UPDATE (generic_name, brand_name, form, strength, dose_unit, mg_per_unit, ingredients, classes, child_mg_per_kg_day_min,
              child_mg_per_kg_day_max, adult_max_mg_day, default_route, active, version, updated_at, updated_by) ON drug TO amracare_app;
