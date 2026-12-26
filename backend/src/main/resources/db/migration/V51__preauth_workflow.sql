-- DEV-071 (handbook 9aw): the pre-authorisation workflow and its document checklist.
-- A hospital lists the papers a pre-authorisation needs, for every payer or for one; a stay's pre-authorisation takes
-- a copy of the list when it starts, and the desk ticks each paper as it is ready. A request to the payer (the first,
-- an enhancement when the bill grows past the approval, or a reconsideration after a rejection) is insert-only, with
-- the amount asked for; it can go only once the required papers are ready. Each answer answers the request waiting.

CREATE TABLE preauth_document_item (
    id          uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL REFERENCES tenant(id),
    payer_id    uuid REFERENCES payer(id),                 -- NULL: for every payer
    name        text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    required    boolean NOT NULL,
    active      boolean NOT NULL DEFAULT true,
    created_at  timestamptz NOT NULL,
    created_by  text NOT NULL
);
CREATE UNIQUE INDEX preauth_document_item_name ON preauth_document_item (tenant_id, coalesce(payer_id, '00000000-0000-0000-0000-000000000000'), lower(name));
ALTER TABLE preauth_document_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE preauth_document_item FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON preauth_document_item USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON preauth_document_item TO amracare_app;
GRANT UPDATE (active, required) ON preauth_document_item TO amracare_app;

-- a stay's checklist: copied from the list when the pre-authorisation starts, plus papers the payer asks for later
CREATE TABLE preauth_document (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    preauth_id     uuid NOT NULL REFERENCES preauth(id),
    ordinal        int NOT NULL,
    name           text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    required       boolean NOT NULL,
    received_at    timestamptz,
    received_by    text,
    received_name  text,
    note           text CHECK (length(note) <= 200),
    CHECK ((received_at IS NULL) = (received_by IS NULL) AND (received_at IS NULL) = (received_name IS NULL))
);
CREATE UNIQUE INDEX preauth_document_name ON preauth_document (preauth_id, lower(name));
ALTER TABLE preauth_document ENABLE ROW LEVEL SECURITY;
ALTER TABLE preauth_document FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON preauth_document USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON preauth_document TO amracare_app;
GRANT UPDATE (received_at, received_by, received_name, note) ON preauth_document TO amracare_app;

-- what was asked of the payer, insert-only
CREATE TABLE preauth_request (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    preauth_id       uuid NOT NULL REFERENCES preauth(id),
    seq              int NOT NULL CHECK (seq >= 1),
    kind             text NOT NULL CHECK (kind IN ('INITIAL', 'ENHANCEMENT', 'RECONSIDERATION')),
    requested_paise  bigint NOT NULL CHECK (requested_paise > 0 AND requested_paise <= 10000000000 AND requested_paise % 100 = 0),
    reference        text CHECK (length(reference) BETWEEN 1 AND 60),
    note             text CHECK (length(note) <= 300),
    submitted_at     timestamptz NOT NULL,
    submitted_by     text NOT NULL,
    submitted_name   text NOT NULL,
    UNIQUE (preauth_id, seq),
    CHECK ((seq = 1) = (kind = 'INITIAL'))
);
ALTER TABLE preauth_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE preauth_request FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON preauth_request USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON preauth_request TO amracare_app;

-- each answer answers one request (older answers, from before DEV-071, have none)
ALTER TABLE preauth_decision ADD COLUMN request_id uuid UNIQUE REFERENCES preauth_request(id);
