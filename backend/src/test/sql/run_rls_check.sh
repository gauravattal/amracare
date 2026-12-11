#!/usr/bin/env bash
# EC-66: proves one hospital can never read or write another's rows. Needs PGHOST/PGPORT and a superuser in PGUSER.
set -euo pipefail
cd "$(dirname "$0")"
M=../../main/resources/db/migration
psql -v ON_ERROR_STOP=1 -q -f ../../../../infra/db-init.sql
psql -v ON_ERROR_STOP=1 -q -U amracare_owner -d amracare -f $M/V1__tenancy.sql
psql -v ON_ERROR_STOP=1 -q -U amracare_owner -d amracare -f rls_seed.sql
got=$(psql -U amracare_app -d amracare -At -f rls_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "2 1 1 0 0 " ] || { echo "FAIL isolation counts: $got (want 2 1 1 0 0)"; exit 1; }
if psql -U amracare_app -d amracare -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; INSERT INTO patient(id,tenant_id,mrn,full_name) VALUES (gen_random_uuid(),'00000000-0000-7000-8000-00000000000a','X-1','x'); COMMIT;" 2>/dev/null; then
  echo "FAIL: cross-tenant insert was allowed"; exit 1; fi
if psql -U amracare_app -d amracare -c "DELETE FROM patient" 2>/dev/null; then echo "FAIL: app role could delete"; exit 1; fi
echo "row-level security checks pass"
