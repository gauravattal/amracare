-- DEV-090 (handbook 9bg): app stores require that a patient can ask, from the app, for their AmraCare login to be
-- deleted. The login is the Keycloak user of the mobile number; hospital records stay with each hospital, which the
-- law requires it to keep (data-rights requests for those are per hospital, 9ac). Platform-wide, so no tenant and no
-- row-level security; AmraCare operations (OPS_MANAGE) work through the list and mark each one done.

CREATE TABLE patient_login_deletion (
    id            uuid PRIMARY KEY,
    user_id       text NOT NULL,
    phone         text NOT NULL CHECK (phone ~ '^\+91[0-9]{10}$'),
    reason        text CHECK (length(reason) <= 300),
    requested_at  timestamptz NOT NULL,
    done_at       timestamptz,
    done_by       text,
    done_name     text,
    note          text CHECK (length(note) <= 300),
    CHECK ((done_at IS NULL) = (done_by IS NULL))
);
CREATE UNIQUE INDEX patient_login_deletion_open ON patient_login_deletion (user_id) WHERE done_at IS NULL;
GRANT SELECT, INSERT ON patient_login_deletion TO amracare_app;
GRANT UPDATE (done_at, done_by, done_name, note) ON patient_login_deletion TO amracare_app;
