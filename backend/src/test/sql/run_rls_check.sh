#!/usr/bin/env bash
# Database safety checks, run in CI on PostgreSQL 18 (job "database").
#   EC-66   one hospital can never read or write another's rows
#   DEV-008 audit logs are append-only, partitioned and tenant-isolated
#   every later tenant table (notifications, idempotency keys, number series) is tenant-isolated
#   DEV-022 a verified phone (app.patient_phone) reads only its own records, and never writes
#   DEV-023 a child's record is read only through a consented guardian link, never by the phone it carries
#   DEV-025 doctors, timetable and exceptions are tenant-isolated and never deleted
#   DEV-026 appointments and the waitlist likewise ("delete" at the desk is a cancel)
#   DEV-029 vitals: values never change, only "entered in error"
#   DEV-030 encounters and clinical notes: tenant-isolated; no UPDATE and no DELETE, so a signed note never changes
#   DEV-031 medicine list (edited, never deleted) and prescriptions (insert-only): tenant-isolated
#   DEV-032 prescription PDFs and links: insert-only; a link's code hash opens only that link and its document
#   DEV-033 lab tests, orders, results and reviews: tenant-isolated; results and reviews insert-only; no DELETE
#   DEV-044 dashboard summaries: tenant-isolated; figures recomputed, keys fixed; no DELETE; the hospital list holds only ids
#   DEV-043 offline sync: tenant-isolated; commands insert-only, one per device number; device numbers fixed; no DELETE
#   DEV-046 devices: tenant-isolated; secrets fixed and stored as SHA-256; revoking needs a reason; no DELETE
#   DEV-042 allocations, bill credit notes, refund requests: tenant-isolated; amounts fixed; someone else approves; no DELETE
#   DEV-041 payments and refunds: tenant-isolated; amounts fixed; one UPI payment waiting per bill; paid means a receipt; no DELETE
#   DEV-040 charge master and bills: tenant-isolated; bill lines' money fixed; one bill per dispensed line; payable whole rupees; no DELETE
#   DEV-039 reorder levels: tenant-isolated; no DELETE; expiry alert days kept in range
#   DEV-038 pharmacy setting, returns, stock counts: tenant-isolated; returns insert-only; one open count per location; no DELETE
#   DEV-037 dispensations, recalls, alerts, write-offs: tenant-isolated; dispensations and recalls insert-only; no DELETE
#   DEV-035 suppliers, purchase orders, GRN and average cost: tenant-isolated; GRN insert-only; no DELETE
#   DEV-036 stock balances, ledger and pending issues: tenant-isolated; ledger insert-only; balances never below zero; no DELETE
#   DEV-034 stock items, packs, batches, locations: tenant-isolated; batches never change; base units fixed; no DELETE
#   DEV-028 a waiting-room display link reads only its own display row
#   DEV-027 the token queue is tenant-isolated, never deletes, and never repeats a number in a session
#   DEV-026A the app inbox opens only to its own verified phone (read, mark read); the message setting is tenant-isolated
# Needs PGHOST/PGPORT and a superuser in PGUSER; the roles from infra/db-init.sql use password "amracare".
set -euo pipefail
cd "$(dirname "$0")"
M=../../main/resources/db/migration
fail() { echo "FAIL: $*"; exit 1; }

psql -v ON_ERROR_STOP=1 -q -f ../../../../infra/db-init.sql
for f in $(ls $M/V*__*.sql | sort -V); do
  psql -v ON_ERROR_STOP=1 -q -U amracare_owner -d amracare -f "$f"
done
psql -v ON_ERROR_STOP=1 -q -U amracare_owner -d amracare -f rls_seed.sql

app() { psql -U amracare_app -d amracare "$@"; }
own() { psql -U amracare_owner -d amracare "$@"; }

got=$(app -At -f rls_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "2 1 1 0 0 " ] || fail "tenant isolation counts: $got (want 2 1 1 0 0)"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; INSERT INTO patient(id,tenant_id,mrn,full_name) VALUES (gen_random_uuid(),'00000000-0000-7000-8000-00000000000a','X-1','x'); COMMIT;" 2>/dev/null \
  && fail "cross-tenant insert was allowed"
app -c "DELETE FROM patient" 2>/dev/null && fail "app role could delete patients"
echo "ok  tenant isolation (EC-66)"

got=$(app -At -f audit_check.sql 2>&1 | grep -E '^[0-9]+$|ERROR' | tr '\n' ' ')
case "$got" in "1 1 "*) ;; *) fail "audit inserts: $got";; esac
[ "$(own -At -c "SELECT count(*) FROM audit_event_default")" = "0" ] || fail "audit row fell into the default partition"
[ "$(own -At -c "SELECT count(*) FROM pg_inherits WHERE inhparent='audit_event'::regclass")" -ge 4 ] || fail "monthly partitions missing"
for sql in "UPDATE audit_event SET action='x'" "DELETE FROM audit_event" "TRUNCATE audit_event" "DELETE FROM access_log"; do
  app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000a'; $sql; COMMIT;" 2>/dev/null && fail "app role could run: $sql"
  own -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000a'; $sql; COMMIT;" 2>/dev/null && fail "owner role could run: $sql"
done
app -c "SELECT count(*) FROM audit_event_default" 2>/dev/null && fail "app role can read a partition directly"
[ "$(own -At -c "SELECT count(*) FROM audit_event")" = "0" ] || fail "owner without tenant saw audit rows"
echo "ok  audit trail append-only, partitioned, tenant-isolated (DEV-008)"

got=$(app -At -f tenant_tables_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "1 1 0 0 0 " ] || fail "later tenant tables isolation: $got (want 1 1 0 0 0)"
echo "ok  notification_message, idempotency_key, number_series_config tenant-isolated"

got=$(app -At -f patient_phone_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "2 2 0 0 " ] || fail "patient phone access: $got (want 2 2 0 0)"
app -c "BEGIN; SET LOCAL app.patient_phone='+919800000001'; INSERT INTO patient(id,tenant_id,mrn,full_name,phone) VALUES (gen_random_uuid(),'00000000-0000-7000-8000-00000000000a','X-2','x','+919800000001'); COMMIT;" 2>/dev/null \
  && fail "a verified phone could insert a patient"
echo "ok  patient-app phone access reads only matching rows, never writes (DEV-022)"

got=$(app -At -f guardian_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "2 1 1 1 0 0 " ] || fail "guardian proxy access: $got (want 2 1 1 1 0 0)"
echo "ok  children are read in the app only through consented guardian links (DEV-023)"

got=$(app -At -f schedule_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "1 1 1 1 1 0 0 0 0 0 " ] || fail "schedule and appointment tables isolation: $got (want 1 1 1 1 1 0 0 0 0 0)"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000a'; DELETE FROM schedule_rule; COMMIT;" 2>/dev/null \
  && fail "the app role could delete a timetable row"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000a'; DELETE FROM appointment; COMMIT;" 2>/dev/null \
  && fail "the app role could delete an appointment (they are cancelled, never deleted)"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; INSERT INTO doctor (id, tenant_id, full_name, specialty) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', 'X', 'Y'); COMMIT;" 2>/dev/null \
  && fail "hospital B could add a doctor to hospital A"
echo "ok  doctor, schedule_rule, schedule_exception, appointment, waitlist_entry tenant-isolated, no DELETE (DEV-025, DEV-026)"

got=$(app -At -f app_message_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "1 0 1 0 1 0 1 0 " ] || fail "app inbox and message setting isolation: $got (want 1 0 1 0 1 0 1 0)"
app -c "BEGIN; SET LOCAL app.patient_phone='+919811100001'; UPDATE app_message SET body='x'; COMMIT;" 2>/dev/null \
  && fail "a verified phone could change a message's text"
app -c "BEGIN; SET LOCAL app.patient_phone='+919811100001'; INSERT INTO app_message (id, tenant_id, notification_id, phone, hospital, template_code, category, body) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', gen_random_uuid(), '+919811100001', 'X', 'x', 'service', 'x'); COMMIT;" 2>/dev/null \
  && fail "a verified phone could add a message"
app -c "DELETE FROM patient_device" 2>/dev/null && fail "the app role could delete a device (they are turned off)"
echo "ok  app inbox: own phone reads and marks read only; message setting tenant-isolated (DEV-026A)"

got=$(app -At -f queue_check.sql | grep -E '^[0-9]+$' | tr '\n' ' ')
[ "$got" = "1 1 0 0 " ] || fail "token queue isolation: $got (want 1 1 0 0)"
A="SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000a'"
app -c "BEGIN; $A; INSERT INTO queue_token (id, tenant_id, facility_id, doctor_id, session_key, session_date, number, patient_id, kind, sort_key, issued_at, issued_by) SELECT gen_random_uuid(), tenant_id, '00000000-0000-7000-8000-0000000000fa', '00000000-0000-7000-8000-0000000000d1', 'R:q:2027-01-04', '2027-01-04', 1, id, 'WALK_IN', 2, now(), 'check' FROM patient WHERE mrn = 'A-2'; COMMIT;" 2>/dev/null \
  && fail "token number 1 was given twice in one session (EC-10)"
app -c "BEGIN; $A; DELETE FROM queue_token; COMMIT;" 2>/dev/null && fail "the app role could delete a token"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; UPDATE queue_session SET next_number = 5; COMMIT;" >/dev/null 2>&1
[ "$(own -At -c "BEGIN; $A; SELECT next_number FROM queue_session; COMMIT;" | grep -E '^[0-9]+$')" = "1" ] || fail "hospital B changed hospital A's token counter"
echo "ok  queue_session and queue_token tenant-isolated, numbers unique per session, no DELETE (DEV-027)"

# DEV-028 waiting-room displays: tenant-isolated; before the hospital is known, only the row matching the link's hash
H=$(printf 'a%.0s' $(seq 1 64))
app -q -c "BEGIN; $A; INSERT INTO queue_display (id, tenant_id, facility_id, name, language, code_hash, created_by) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000fa', 'Hall TV', 'en', '$H', 'check'); COMMIT;" >/dev/null
q() { app -At -c "BEGIN; $1; SELECT count(*) FROM queue_display; COMMIT;" | grep -E '^[0-9]+$'; }
got="$(q "$A") $(q "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'") $(q "SET LOCAL app.display_code='$H'") $(q "SET LOCAL app.display_code='$(printf 'b%.0s' $(seq 1 64))'") $(q "SELECT 'no setting'")"
[ "$got" = "1 0 1 0 0" ] || fail "queue_display isolation: $got (want 1 0 1 0 0)"
app -c "BEGIN; SET LOCAL app.display_code='$H'; UPDATE queue_display SET name='x'; COMMIT;" 2>/dev/null && fail "the display link could rename the display"
app -c "BEGIN; $A; DELETE FROM queue_display; COMMIT;" 2>/dev/null && fail "the app role could delete a display"
echo "ok  queue_display tenant-isolated; a link reads only its own row; no rename, no DELETE (DEV-028)"

# DEV-029 vitals: tenant-isolated; a reading's values never change (only the "entered in error" columns); no DELETE
app -q -c "BEGIN; $A; INSERT INTO vitals (id, tenant_id, facility_id, patient_id, recorded_at, recorded_by, pulse, assessment, worst_level) SELECT '00000000-0000-7000-8000-00000000c001', tenant_id, '00000000-0000-7000-8000-0000000000fa', id, now(), 'check', 80, '[]', 'NORMAL' FROM patient WHERE mrn = 'A-1'; COMMIT;" >/dev/null
vq() { app -At -c "BEGIN; $1; SELECT count(*) FROM vitals; COMMIT;" | grep -E '^[0-9]+$'; }
got="$(vq "$A") $(vq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1 0" ] || fail "vitals isolation: $got (want 1 0)"
app -c "BEGIN; $A; UPDATE vitals SET pulse = 60; COMMIT;" 2>/dev/null && fail "a reading's value could be changed"
app -c "BEGIN; $A; DELETE FROM vitals; COMMIT;" 2>/dev/null && fail "the app role could delete a reading"
app -q -c "BEGIN; $A; UPDATE vitals SET voided_at = now(), voided_by = 'check', void_reason = 'test'; COMMIT;" >/dev/null 2>&1 \
  || fail "a reading could not be marked as entered in error"
echo "ok  vitals tenant-isolated; values never change, only 'entered in error'; no DELETE (DEV-029)"

# DEV-030 encounters and note versions: tenant-isolated; the app role can only add rows (a signed note never changes)
app -q -c "BEGIN; $A; INSERT INTO encounter (id, tenant_id, facility_id, patient_id, doctor_name, care_started_at, started_by) SELECT '00000000-0000-7000-8000-00000000e001', tenant_id, '00000000-0000-7000-8000-0000000000fa', id, 'Dr. Check', now(), 'check' FROM patient WHERE mrn = 'A-1'; INSERT INTO clinical_note_version (id, tenant_id, encounter_id, version, status, diagnosis, written_at, written_by, written_by_name) SELECT '00000000-0000-7000-8000-00000000e002', tenant_id, '00000000-0000-7000-8000-00000000e001', 1, 'SIGNED', 'Fever', now(), 'check', 'Dr. Check' FROM encounter WHERE id = '00000000-0000-7000-8000-00000000e001'; COMMIT;" >/dev/null
nq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM encounter) || '/' || (SELECT count(*) FROM clinical_note_version); COMMIT;" | grep -E '^[0-9]+/[0-9]+$'; }
got="$(nq "$A") $(nq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1 0/0" ] || fail "encounter isolation: $got (want 1/1 0/0)"
app -c "BEGIN; $A; INSERT INTO encounter (id, tenant_id, facility_id, patient_id, doctor_name, care_started_at, started_by) SELECT gen_random_uuid(), '00000000-0000-7000-8000-00000000000b', '00000000-0000-7000-8000-0000000000fa', id, 'x', now(), 'x' FROM patient WHERE mrn = 'A-1'; COMMIT;" 2>/dev/null \
  && fail "an encounter could be written for another hospital"
app -c "BEGIN; $A; UPDATE clinical_note_version SET diagnosis = 'tampered'; COMMIT;" 2>/dev/null && fail "a signed note could be changed"
app -c "BEGIN; $A; DELETE FROM clinical_note_version; COMMIT;" 2>/dev/null && fail "the app role could delete a note version"
app -c "BEGIN; $A; UPDATE encounter SET care_started_at = now(); COMMIT;" 2>/dev/null && fail "the care time could be changed"
app -c "BEGIN; $A; DELETE FROM encounter; COMMIT;" 2>/dev/null && fail "the app role could delete an encounter"
app -c "BEGIN; $A; INSERT INTO clinical_note_version (id, tenant_id, encounter_id, version, status, written_at, written_by, written_by_name) SELECT gen_random_uuid(), tenant_id, id, 2, 'DRAFT', now(), 'check', 'x' FROM encounter; COMMIT;" 2>/dev/null \
  && fail "an empty note version was accepted"
echo "ok  encounter and clinical_note_version tenant-isolated; only new versions, no UPDATE, no DELETE (DEV-030)"

# DEV-031 drug and prescriptions: tenant-isolated; a drug can be changed but not deleted; prescriptions only grow
app -q -c "BEGIN; $A; INSERT INTO drug (id, tenant_id, generic_name, form, strength, dose_unit, ingredients, created_by) VALUES ('00000000-0000-7000-8000-00000000f001', '00000000-0000-7000-8000-00000000000a', 'Paracetamol', 'TABLET', '500 mg', 'TABLET', '{paracetamol}', 'check'); INSERT INTO prescription (id, tenant_id, facility_id, encounter_id, patient_id, created_at, created_by) SELECT '00000000-0000-7000-8000-00000000f002', tenant_id, facility_id, id, patient_id, now(), 'check' FROM encounter WHERE id = '00000000-0000-7000-8000-00000000e001'; INSERT INTO prescription_version (id, tenant_id, prescription_id, version, status, written_at, written_by, written_by_name) VALUES ('00000000-0000-7000-8000-00000000f003', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f002', 1, 'SIGNED', now(), 'check', 'Dr. Check'); INSERT INTO prescription_item (id, tenant_id, version_id, line, drug_id, drug_name, form, strength, ingredients, dose, dose_unit, frequency, route, timing) VALUES ('00000000-0000-7000-8000-00000000f004', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f003', 1, '00000000-0000-7000-8000-00000000f001', 'Paracetamol 500 mg tablet', 'TABLET', '500 mg', '{paracetamol}', 1, 'TABLET', 'TDS', 'ORAL', 'ANY'); COMMIT;" >/dev/null
rq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM drug) || '/' || (SELECT count(*) FROM prescription) || '/' || (SELECT count(*) FROM prescription_version) || '/' || (SELECT count(*) FROM prescription_item); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(rq "$A") $(rq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1 0/0/0/0" ] || fail "drug and prescription isolation: $got (want 1/1/1/1 0/0/0/0)"
app -q -c "BEGIN; $A; UPDATE drug SET active = false, version = version + 1; COMMIT;" >/dev/null 2>&1 || fail "a drug could not be switched off"
app -c "BEGIN; $A; UPDATE drug SET tenant_id = tenant_id; COMMIT;" >/dev/null 2>&1 && fail "a drug's hospital could be changed"
app -c "BEGIN; $A; DELETE FROM drug; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete a drug"
for t in prescription prescription_version prescription_item; do
  app -c "BEGIN; $A; UPDATE $t SET tenant_id = tenant_id; COMMIT;" >/dev/null 2>&1 && fail "the app role could change $t"
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
echo "ok  drug and prescriptions tenant-isolated; drugs switched off, never deleted; prescriptions insert-only (DEV-031)"

# DEV-032 prescription_document and prescription_link: tenant-isolated, insert-only; app.rx_code shows one link and its PDF
H1=$(printf '1%.0s' $(seq 1 64)); H2=$(printf '2%.0s' $(seq 1 64))
app -q -c "BEGIN; $A; INSERT INTO prescription_document (id, tenant_id, prescription_id, version, language, template, template_version, sha256, pdf, created_at, created_by) VALUES ('00000000-0000-7000-8000-00000000f101', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f002', 1, 'mr', 'prescription', 2, '$H1', '\\x25504446', now(), 'check'), ('00000000-0000-7000-8000-00000000f102', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f002', 1, 'en', 'prescription', 2, '$H1', '\\x25504446', now(), 'check'); INSERT INTO prescription_link (id, tenant_id, document_id, code_hash, expires_at, created_at, created_by) VALUES ('00000000-0000-7000-8000-00000000f103', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f101', '$H2', now() + interval '30 days', now(), 'check'); COMMIT;" >/dev/null
lq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM prescription_document) || '/' || (SELECT count(*) FROM prescription_link); COMMIT;" | grep -E '^[0-9]+/[0-9]+$'; }
got="$(lq "$A") $(lq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'") $(lq "SET LOCAL app.rx_code='$H2'") $(lq "SET LOCAL app.rx_code='$H1'") $(lq "SELECT 'no setting'")"
[ "$got" = "2/1 0/0 1/1 0/0 0/0" ] || fail "prescription document isolation: $got (want 2/1 0/0 1/1 0/0 0/0)"
for t in prescription_document prescription_link; do
  app -c "BEGIN; $A; UPDATE $t SET created_by = 'x'; COMMIT;" >/dev/null 2>&1 && fail "the app role could change $t"
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; SET LOCAL app.rx_code='$H2'; INSERT INTO prescription_link (id, tenant_id, document_id, code_hash, expires_at, created_at, created_by) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f101', '$H1', now(), now(), 'x'); COMMIT;" >/dev/null 2>&1 \
  && fail "a link holder could add a link"
echo "ok  prescription_document and prescription_link tenant-isolated, insert-only; a link code opens only its own PDF (DEV-032)"

# DEV-033 lab_test, lab_order, lab_order_item, lab_result, lab_result_review
E1='00000000-0000-7000-8000-00000000e001'; LT='00000000-0000-7000-8000-00000000a501'; LO='00000000-0000-7000-8000-00000000a502'; LI='00000000-0000-7000-8000-00000000a503'; LR='00000000-0000-7000-8000-00000000a504'
app -q -c "BEGIN; $A; INSERT INTO lab_test (id, tenant_id, code, name, category, created_at, created_by) VALUES ('$LT', '00000000-0000-7000-8000-00000000000a', 'CBC', 'CBC', 'BLOOD', now(), 'check'); INSERT INTO lab_order (id, tenant_id, facility_id, encounter_id, patient_id, urgency, ordered_at, ordered_by, ordered_by_name) SELECT '$LO', tenant_id, facility_id, id, patient_id, 'ROUTINE', now(), 'check', 'Dr' FROM encounter WHERE id = '$E1'; INSERT INTO lab_order_item (id, tenant_id, order_id, test_id, test_name, category, status) VALUES ('$LI', '00000000-0000-7000-8000-00000000000a', '$LO', '$LT', 'CBC', 'BLOOD', 'RESULTED'); INSERT INTO lab_result (id, tenant_id, order_item_id, patient_id, upload_id, content_type, file, file_name, sha256, uploaded_at, uploaded_by, uploaded_by_name) SELECT '$LR', tenant_id, '$LI', patient_id, 'check-0001', 'application/pdf', '\\x25504446', 'r.pdf', '$H1', now(), 'check', 'C' FROM lab_order WHERE id = '$LO'; INSERT INTO lab_result_review (id, tenant_id, result_id, reviewed_at, reviewed_by, reviewed_by_name) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '$LR', now(), 'check', 'Dr'); COMMIT;" >/dev/null
xq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM lab_test) || '/' || (SELECT count(*) FROM lab_order) || '/' || (SELECT count(*) FROM lab_order_item) || '/' || (SELECT count(*) FROM lab_result) || '/' || (SELECT count(*) FROM lab_result_review); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(xq "$A") $(xq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1/1 0/0/0/0/0" ] || fail "lab isolation: $got (want 1/1/1/1/1 0/0/0/0/0)"
for t in lab_test lab_order lab_order_item lab_result lab_result_review; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
for t in lab_order lab_result lab_result_review; do
  app -c "BEGIN; $A; UPDATE $t SET tenant_id = tenant_id; COMMIT;" >/dev/null 2>&1 && fail "the app role could change $t"
done
app -c "BEGIN; $A; UPDATE lab_test SET code = 'X'; COMMIT;" >/dev/null 2>&1 && fail "a lab test's code could be changed"
app -c "BEGIN; $A; UPDATE lab_order_item SET test_name = 'X'; COMMIT;" >/dev/null 2>&1 && fail "an ordered test's name could be changed"
app -q -c "BEGIN; $A; UPDATE lab_test SET active = false, version = version + 1; COMMIT;" >/dev/null 2>&1 || fail "a lab test could not be switched off"
echo "ok  lab tests, orders, results and reviews tenant-isolated; results and reviews insert-only; no DELETE (DEV-033)"

# DEV-034 stock_location, stock_item, stock_pack, stock_batch
SI='00000000-0000-7000-8000-00000000b501'; SP='00000000-0000-7000-8000-00000000b502'
app -q -c "BEGIN; $A; INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000fa', 'Store', 'STORE', now(), 'check'); INSERT INTO stock_item (id, tenant_id, drug_id, name, kind, base_unit, allow_loose, gst_rate, created_at, created_by) VALUES ('$SI', '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-00000000f001', 'Paracetamol 500 mg tablet', 'MEDICINE', 'TABLET', true, 5, now(), 'check'); INSERT INTO stock_pack (id, tenant_id, item_id, name, units, created_at, created_by) VALUES ('$SP', '00000000-0000-7000-8000-00000000000a', '$SI', 'Strip', 10, now(), 'check'); INSERT INTO stock_batch (id, tenant_id, item_id, batch_no, expiry_date, mrp_paise, mrp_pack_id, created_at, created_by) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '$SI', 'B1', '2030-01-31', 3500, '$SP', now(), 'check'); COMMIT;" >/dev/null
sq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM stock_location) || '/' || (SELECT count(*) FROM stock_item) || '/' || (SELECT count(*) FROM stock_pack) || '/' || (SELECT count(*) FROM stock_batch); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sq "$A") $(sq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1 0/0/0/0" ] || fail "stock isolation: $got (want 1/1/1/1 0/0/0/0)"
for t in stock_location stock_item stock_pack stock_batch; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE stock_batch SET mrp_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a batch's MRP could be changed"
app -c "BEGIN; $A; UPDATE stock_item SET base_unit = 'PIECE'; COMMIT;" >/dev/null 2>&1 && fail "an item's base unit could be changed"
app -c "BEGIN; $A; UPDATE stock_pack SET units = 20; COMMIT;" >/dev/null 2>&1 && fail "a pack's size could be changed"
app -q -c "BEGIN; $A; UPDATE stock_item SET active = false, version = version + 1; COMMIT;" >/dev/null 2>&1 || fail "an item could not be switched off"
echo "ok  stock locations, items, packs and batches tenant-isolated; batches, base units and pack sizes never change; no DELETE (DEV-034)"

# DEV-036 stock_balance, stock_movement, stock_pending_issue
LOC=$(app -At -c "BEGIN; $A; SELECT id FROM stock_location LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
BAT=$(app -At -c "BEGIN; $A; SELECT id FROM stock_batch LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
FA='00000000-0000-7000-8000-0000000000fa'; TA='00000000-0000-7000-8000-00000000000a'
app -q -c "BEGIN; $A; INSERT INTO stock_balance VALUES ('$TA', '$LOC', '$BAT', '$SI', 10, now()); INSERT INTO stock_movement (id, tenant_id, facility_id, location_id, item_id, batch_id, kind, qty_units, balance_after, group_id, at, by_user, by_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$LOC', '$SI', '$BAT', 'RECEIPT', 10, 10, gen_random_uuid(), now(), 'check', 'Check'); INSERT INTO stock_pending_issue (id, tenant_id, facility_id, location_id, item_id, qty_units, reason, flagged_at, flagged_by, flagged_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$LOC', '$SI', 2, 'Ward', now(), 'check', 'Check'); COMMIT;" >/dev/null
sl() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM stock_balance) || '/' || (SELECT count(*) FROM stock_movement) || '/' || (SELECT count(*) FROM stock_pending_issue); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sl "$A") $(sl "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1 0/0/0" ] || fail "stock ledger isolation: $got (want 1/1/1 0/0/0)"
for t in stock_balance stock_movement stock_pending_issue; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE stock_movement SET qty_units = 1; COMMIT;" >/dev/null 2>&1 && fail "a stock movement could be changed"
app -c "BEGIN; $A; UPDATE stock_balance SET qty_units = -1; COMMIT;" >/dev/null 2>&1 && fail "a balance could go below zero"
app -c "BEGIN; $A; UPDATE stock_balance SET batch_id = item_id; COMMIT;" >/dev/null 2>&1 && fail "a balance's batch could be changed"
app -c "BEGIN; $A; UPDATE stock_pending_issue SET qty_units = 1; COMMIT;" >/dev/null 2>&1 && fail "a pending issue's quantity could be changed"
app -q -c "BEGIN; $A; SELECT qty_units FROM stock_balance FOR UPDATE; UPDATE stock_balance SET qty_units = qty_units - 10, updated_at = now(); COMMIT;" >/dev/null 2>&1 || fail "a balance could not be locked and reduced"
app -q -c "BEGIN; $A; UPDATE stock_pending_issue SET settled_at = now(), settled_group = gen_random_uuid(); COMMIT;" >/dev/null 2>&1 || fail "a pending issue could not be settled"
echo "ok  stock balances, movements and pending issues tenant-isolated; ledger insert-only; never below zero; no DELETE (DEV-036)"

# DEV-035 supplier, purchase_order, purchase_order_line, grn, grn_line, stock_item_cost
SU='00000000-0000-7000-8000-00000000b601'; PO='00000000-0000-7000-8000-00000000b602'; GR='00000000-0000-7000-8000-00000000b603'
app -q -c "BEGIN; $A; INSERT INTO supplier (id, tenant_id, name, created_at, created_by) VALUES ('$SU', '$TA', 'Supplier', now(), 'check');
  INSERT INTO purchase_order (id, tenant_id, facility_id, number, supplier_id, status, ordered_at, ordered_by, ordered_name) VALUES ('$PO', '$TA', '$FA', 'PO/1', '$SU', 'ORDERED', now(), 'check', 'Check');
  INSERT INTO purchase_order_line (id, tenant_id, order_id, line_no, item_id, pack_id, qty_packs) VALUES (gen_random_uuid(), '$TA', '$PO', 1, '$SI', '$SP', 2);
  INSERT INTO grn (id, tenant_id, facility_id, number, supplier_id, order_id, location_id, invoice_no, invoice_date, total_paise, group_id, received_at, received_by, received_name)
    VALUES ('$GR', '$TA', '$FA', 'GRN/1', '$SU', '$PO', '$LOC', 'INV1', current_date, 1000, gen_random_uuid(), now(), 'check', 'Check');
  INSERT INTO grn_line (id, tenant_id, grn_id, line_no, item_id, batch_id, pack_id, qty_packs, free_packs, units, free_units, rate_paise, discount_pct, gst_rate, amount_paise, unit_cost_paise)
    VALUES (gen_random_uuid(), '$TA', '$GR', 1, '$SI', '$BAT', '$SP', 1, 0, 10, 0, 1000, 0, 0, 1000, 100);
  INSERT INTO stock_item_cost VALUES ('$TA', '$FA', '$SI', 100, now()); COMMIT;" >/dev/null
sp() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM supplier) || '/' || (SELECT count(*) FROM purchase_order) || '/' || (SELECT count(*) FROM purchase_order_line) || '/' || (SELECT count(*) FROM grn) || '/' || (SELECT count(*) FROM grn_line) || '/' || (SELECT count(*) FROM stock_item_cost); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sp "$A") $(sp "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1/1/1 0/0/0/0/0/0" ] || fail "purchases isolation: $got (want 1/1/1/1/1/1 0/0/0/0/0/0)"
for t in supplier purchase_order purchase_order_line grn grn_line stock_item_cost; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE grn SET total_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a GRN could be changed"
app -c "BEGIN; $A; UPDATE grn_line SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a GRN line could be changed"
app -c "BEGIN; $A; UPDATE purchase_order_line SET qty_packs = 9; COMMIT;" >/dev/null 2>&1 && fail "an order line's quantity could be changed"
app -c "BEGIN; $A; INSERT INTO grn (id, tenant_id, facility_id, number, supplier_id, location_id, invoice_no, invoice_date, total_paise, group_id, received_at, received_by, received_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'GRN/2', '$SU', '$LOC', 'inv1', current_date, 1, gen_random_uuid(), now(), 'c', 'C'); COMMIT;" >/dev/null 2>&1 && fail "one invoice could be received twice"
app -q -c "BEGIN; $A; UPDATE purchase_order_line SET received_units = 20; UPDATE purchase_order SET status = 'RECEIVED', version = version + 1; UPDATE stock_item_cost SET avg_unit_cost_paise = 90, updated_at = now(); COMMIT;" >/dev/null 2>&1 || fail "receipt bookkeeping could not be updated"
echo "ok  suppliers, purchase orders, GRN and average cost tenant-isolated; GRN insert-only; one invoice once; no DELETE (DEV-035)"

# DEV-037 stock_batch_recall, dispensation, dispensation_line, dispense_alert, stock_write_off
RXP='00000000-0000-7000-8000-00000000f002'; DS='00000000-0000-7000-8000-00000000b701'
app -q -c "BEGIN; $A; INSERT INTO stock_batch_recall (id, tenant_id, batch_id, reason, recalled_at, recalled_by, recalled_name) VALUES (gen_random_uuid(), '$TA', '$BAT', 'Recall', now(), 'c', 'C');
  INSERT INTO dispensation (id, tenant_id, facility_id, number, prescription_id, prescription_version, location_id, total_paise, group_id, dispensed_at, dispensed_by, dispensed_name)
    VALUES ('$DS', '$TA', '$FA', 'DSP/1', '$RXP', 1, '$LOC', 350, gen_random_uuid(), now(), 'c', 'C');
  INSERT INTO dispensation_line (id, tenant_id, dispensation_id, line_no, rx_line, item_id, item_name, schedule, batch_id, qty_units, price_paise)
    VALUES (gen_random_uuid(), '$TA', '$DS', 1, 1, '$SI', 'Paracetamol', 'NONE', '$BAT', 10, 350);
  INSERT INTO dispense_alert (id, tenant_id, facility_id, prescription_id, new_version, dispensed_version, created_at) VALUES (gen_random_uuid(), '$TA', '$FA', '$RXP', 2, 1, now());
  INSERT INTO stock_write_off (id, tenant_id, facility_id, location_id, batch_id, qty_units, reason, requested_at, requested_by, requested_name, status)
    VALUES (gen_random_uuid(), '$TA', '$FA', '$LOC', '$BAT', 1, 'Broken', now(), 'c', 'C', 'PENDING'); COMMIT;" >/dev/null
sd() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM stock_batch_recall) || '/' || (SELECT count(*) FROM dispensation) || '/' || (SELECT count(*) FROM dispensation_line) || '/' || (SELECT count(*) FROM dispense_alert) || '/' || (SELECT count(*) FROM stock_write_off); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sd "$A") $(sd "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1/1 0/0/0/0/0" ] || fail "dispensing isolation: $got (want 1/1/1/1/1 0/0/0/0/0)"
for t in stock_batch_recall dispensation dispensation_line dispense_alert stock_write_off; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE dispensation SET total_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a dispensation could be changed"
app -c "BEGIN; $A; UPDATE dispensation_line SET price_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a dispensed line could be changed"
app -c "BEGIN; $A; UPDATE stock_batch_recall SET reason = 'x'; COMMIT;" >/dev/null 2>&1 && fail "a recall could be changed"
app -c "BEGIN; $A; UPDATE stock_write_off SET qty_units = 5; COMMIT;" >/dev/null 2>&1 && fail "a write-off's quantity could be changed"
app -c "BEGIN; $A; INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'Bin', 'BIN', now(), 'c'); COMMIT;" >/dev/null 2>&1 && fail "an unknown location kind was accepted"
app -q -c "BEGIN; $A; UPDATE dispense_alert SET resolved_at = now(), resolved_by = 'c', resolved_name = 'C', resolution = 'Checked'; UPDATE stock_write_off SET status = 'REJECTED', decided_at = now(), decided_by = 'd', decided_name = 'D'; INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'Quarantine', 'QUARANTINE', now(), 'c'); COMMIT;" >/dev/null 2>&1 || fail "alerts, write-off decisions or a quarantine location could not be saved"
echo "ok  recalls, dispensations, alerts and write-offs tenant-isolated; dispensations and recalls insert-only; quarantine kind allowed; no DELETE (DEV-037)"

# DEV-038 pharmacy_setting, dispense_return, dispense_return_line, stock_count, stock_count_line
RT='00000000-0000-7000-8000-00000000b801'; SC='00000000-0000-7000-8000-00000000b802'
DL=$(app -At -c "BEGIN; $A; SELECT id FROM dispensation_line LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
app -q -c "BEGIN; $A; INSERT INTO pharmacy_setting VALUES ('$TA', 7, now(), 'c');
  INSERT INTO dispense_return (id, tenant_id, facility_id, number, dispensation_id, location_id, credit_paise, reason, group_id, returned_at, returned_by, returned_name)
    VALUES ('$RT', '$TA', '$FA', 'CN/1', '$DS', '$LOC', 100, 'Back', gen_random_uuid(), now(), 'c', 'C');
  INSERT INTO dispense_return_line (id, tenant_id, return_id, dispensation_line_id, item_id, batch_id, qty_units, credit_paise) VALUES (gen_random_uuid(), '$TA', '$RT', '$DL', '$SI', '$BAT', 10, 100);
  INSERT INTO stock_count (id, tenant_id, facility_id, location_id, status, started_at, started_by, started_name) VALUES ('$SC', '$TA', '$FA', '$LOC', 'OPEN', now(), 'c', 'C');
  INSERT INTO stock_count_line (id, tenant_id, count_id, item_id, batch_id, expected_units) VALUES (gen_random_uuid(), '$TA', '$SC', '$SI', '$BAT', 0); COMMIT;" >/dev/null
sr() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM pharmacy_setting) || '/' || (SELECT count(*) FROM dispense_return) || '/' || (SELECT count(*) FROM dispense_return_line) || '/' || (SELECT count(*) FROM stock_count) || '/' || (SELECT count(*) FROM stock_count_line); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sr "$A") $(sr "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1/1 0/0/0/0/0" ] || fail "returns and counts isolation: $got (want 1/1/1/1/1 0/0/0/0/0)"
for t in pharmacy_setting dispense_return dispense_return_line stock_count stock_count_line; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE dispense_return SET credit_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a credit note could be changed"
app -c "BEGIN; $A; UPDATE dispense_return_line SET qty_units = 1; COMMIT;" >/dev/null 2>&1 && fail "a returned line could be changed"
app -c "BEGIN; $A; UPDATE stock_count_line SET expected_units = 5; COMMIT;" >/dev/null 2>&1 && fail "a count's expected units could be changed"
app -c "BEGIN; $A; INSERT INTO stock_count (id, tenant_id, facility_id, location_id, status, started_at, started_by, started_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$LOC', 'OPEN', now(), 'c', 'C'); COMMIT;" >/dev/null 2>&1 && fail "two counts could be open at one location"
app -q -c "BEGIN; $A; UPDATE stock_count_line SET counted_units = 0; UPDATE stock_count SET status = 'CANCELLED', version = version + 1; UPDATE pharmacy_setting SET return_window_days = 3, updated_at = now(), updated_by = 'c'; COMMIT;" >/dev/null 2>&1 || fail "counts or the setting could not be updated"
echo "ok  pharmacy setting, returns and stock counts tenant-isolated; returns insert-only; one open count per location; no DELETE (DEV-038)"

# DEV-039 stock_reorder_level, pharmacy_setting.expiry_alert_days
SP1=$(app -At -c "BEGIN; $A; SELECT id FROM stock_pack WHERE item_id = '$SI' LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
app -q -c "BEGIN; $A; INSERT INTO stock_reorder_level VALUES ('$TA', '$FA', '$SI', 10, 50, '$SP1', now(), 'c'); COMMIT;" >/dev/null
sl2() { app -At -c "BEGIN; $1; SELECT count(*) FROM stock_reorder_level; COMMIT;" | grep -E '^[0-9]+$'; }
got="$(sl2 "$A") $(sl2 "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1 0" ] || fail "reorder level isolation: $got (want 1 0)"
app -c "BEGIN; $A; DELETE FROM stock_reorder_level; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete a reorder level"
app -c "BEGIN; $A; UPDATE stock_reorder_level SET target_units = 5; COMMIT;" >/dev/null 2>&1 && fail "a target below the level was accepted"
app -c "BEGIN; $A; UPDATE pharmacy_setting SET expiry_alert_days = 3; COMMIT;" >/dev/null 2>&1 && fail "an expiry alert window under 7 days was accepted"
app -q -c "BEGIN; $A; UPDATE stock_reorder_level SET min_units = 20, target_units = 60, updated_at = now(), updated_by = 'c'; UPDATE pharmacy_setting SET expiry_alert_days = 60; COMMIT;" >/dev/null 2>&1 || fail "a reorder level or the alert window could not be changed"
echo "ok  reorder levels tenant-isolated; target never below the level; alert window 7-365 days; no DELETE (DEV-039)"

# DEV-040 charge_item, bill, bill_line
PT=$(app -At -c "BEGIN; $A; SELECT patient_id FROM prescription WHERE id = '$RXP'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
CI='00000000-0000-7000-8000-00000000c901'; BL='00000000-0000-7000-8000-00000000c902'
app -q -c "BEGIN; $A; INSERT INTO charge_item (id, tenant_id, code, name, kind, price_paise, tax_category, created_at, created_by) VALUES ('$CI', '$TA', 'OPD-1', 'OPD', 'CONSULTATION', 30000, 'EXEMPT', now(), 'c');
  INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name) VALUES ('$BL', '$TA', '$FA', '$PT', 'DRAFT', now(), 'c', 'C');
  INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, charge_item_id, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise)
    VALUES (gen_random_uuid(), '$TA', '$BL', 1, 'CHARGE', '$CI', 'OPD', 1, 30000, 30000, 0, 30000, 0, 0);
  INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, dispensation_line_id, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise)
    VALUES (gen_random_uuid(), '$TA', '$BL', 2, 'DISPENSE', '$DL', 'Med', 1, 350, 350, 12, 313, 19, 18); COMMIT;" >/dev/null
sb() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM charge_item) || '/' || (SELECT count(*) FROM bill) || '/' || (SELECT count(*) FROM bill_line); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sb "$A") $(sb "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/2 0/0/0" ] || fail "billing isolation: $got (want 1/1/2 0/0/0)"
for t in charge_item bill bill_line; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE bill_line SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a bill line's amount could be changed"
app -c "BEGIN; $A; INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, charge_item_id, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise) VALUES (gen_random_uuid(), '$TA', '$BL', 3, 'CHARGE', '$CI', 'Bad', 1, 100, 100, 18, 80, 5, 5); COMMIT;" >/dev/null 2>&1 && fail "a line whose parts do not add up was accepted"
app -c "BEGIN; $A; INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, dispensation_line_id, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise) VALUES (gen_random_uuid(), '$TA', '$BL', 4, 'DISPENSE', '$DL', 'Again', 1, 350, 350, 12, 313, 19, 18); COMMIT;" >/dev/null 2>&1 && fail "a dispensed line was billed twice"
app -c "BEGIN; $A; UPDATE bill SET status = 'FINAL', number = 'B/1', payable_paise = 30355; COMMIT;" >/dev/null 2>&1 && fail "a payable that is not whole rupees was accepted"
app -c "BEGIN; $A; UPDATE bill SET status = 'FINAL'; COMMIT;" >/dev/null 2>&1 && fail "a final bill without a number was accepted"
app -q -c "BEGIN; $A; UPDATE bill SET status = 'FINAL', number = 'B/1', total_paise = 30350, round_off_paise = 50, payable_paise = 30400, version = version + 1; UPDATE bill_line SET released = true; COMMIT;" >/dev/null 2>&1 || fail "a bill could not be finalised"
echo "ok  charge master and bills tenant-isolated; line money fixed and adding up; one bill per dispensed line; whole-rupee payable; no DELETE (DEV-040)"

# DEV-041 payment, payment_ref, refund
PY='00000000-0000-7000-8000-00000000d101'
app -q -c "BEGIN; $A; INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, number, method, amount_paise, status, created_at, created_by, created_name, paid_at)
    VALUES (gen_random_uuid(), '$TA', '$FA', '$BL', '$PT', 'R/1', 'CASH', 10000, 'PAID', now(), 'c', 'C', now());
  INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, method, amount_paise, status, gateway, gateway_order_id, created_at, created_by, created_name)
    VALUES ('$PY', '$TA', '$FA', '$BL', '$PT', 'UPI', 20000, 'PENDING', 'fake', 'ACRLS1', now(), 'c', 'C');
  INSERT INTO payment_ref (gateway, gateway_order_id, tenant_id, payment_id) VALUES ('fake', 'ACRLS1', '$TA', '$PY');
  INSERT INTO refund (id, tenant_id, facility_id, number, patient_id, bill_id, method, amount_paise, reason, created_at, created_by, created_name)
    VALUES (gen_random_uuid(), '$TA', '$FA', 'RF/1', '$PT', '$BL', 'CASH', 500, 'Back', now(), 'c', 'C'); COMMIT;" >/dev/null
sp() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM payment) || '/' || (SELECT count(*) FROM refund); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sp "$A") $(sp "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "2/1 0/0" ] || fail "payment isolation: $got (want 2/1 0/0)"
for t in payment payment_ref refund; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE payment SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a payment's amount could be changed"
app -c "BEGIN; $A; UPDATE refund SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a refund could be changed"
app -c "BEGIN; $A; UPDATE payment_ref SET tenant_id = '00000000-0000-7000-8000-00000000000b'; COMMIT;" >/dev/null 2>&1 && fail "a payment reference could be moved to another hospital"
app -c "BEGIN; $A; INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, method, amount_paise, status, gateway, gateway_order_id, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$BL', '$PT', 'UPI', 100, 'PENDING', 'fake', 'ACRLS2', now(), 'c', 'C'); COMMIT;" >/dev/null 2>&1 && fail "a second UPI payment could wait on one bill"
app -c "BEGIN; $A; INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, method, amount_paise, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$BL', '$PT', 'CASH', 100, 'PENDING', now(), 'c', 'C'); COMMIT;" >/dev/null 2>&1 && fail "a cash payment without a receipt was accepted"
app -c "BEGIN; $A; UPDATE payment SET status = 'PAID' WHERE id = '$PY'; COMMIT;" >/dev/null 2>&1 && fail "a paid payment without a receipt number was accepted"
app -c "BEGIN; $A; INSERT INTO refund (id, tenant_id, facility_id, number, patient_id, method, amount_paise, reason, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'RF/2', '$PT', 'BANK_TRANSFER', 1, 'x', now(), 'c', 'C'); COMMIT;" >/dev/null 2>&1 && fail "a bank-transfer refund without an approved request was accepted"
app -q -c "BEGIN; $A; UPDATE payment SET status = 'PAID', number = 'R/2', paid_at = now(), gateway_payment_id = 'G1', checked_at = now() WHERE id = '$PY'; UPDATE payment_ref SET open = false; COMMIT;" >/dev/null 2>&1 || fail "a UPI payment could not be marked paid"
echo "ok  payments and refunds tenant-isolated; amounts fixed; one UPI payment waiting per bill; paid means a receipt number; no DELETE (DEV-041)"

# DEV-042 payment_allocation, bill_credit_note, refund_request, billing_setting
PAY0=$(app -At -c "BEGIN; $A; SELECT id FROM payment WHERE number = 'R/1'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')
CN='00000000-0000-7000-8000-00000000d201'; RQ='00000000-0000-7000-8000-00000000d202'
app -q -c "BEGIN; $A;
  INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, bill_id, amount_paise, reason, created_at, created_by)
    VALUES (gen_random_uuid(), '$TA', '$FA', '$PT', '$PAY0', '$BL', 10000, 'PAID', now(), 'c');
  INSERT INTO bill_credit_note (id, tenant_id, facility_id, bill_id, patient_id, kind, amount_paise, reason, status, requested_at, requested_by, requested_name)
    VALUES ('$CN', '$TA', '$FA', '$BL', '$PT', 'DISCOUNT', 500, 'Discount', 'REQUESTED', now(), 'u1', 'U1');
  INSERT INTO refund_request (id, tenant_id, facility_id, patient_id, amount_paise, reason, account_name, account_number, ifsc, status, requested_at, requested_by, requested_name)
    VALUES ('$RQ', '$TA', '$FA', '$PT', 100, 'Back', 'Asha', '123456789012', 'SBIN0001234', 'REQUESTED', now(), 'u1', 'U1');
  INSERT INTO billing_setting (tenant_id, facility_id, cash_refund_limit_paise, updated_at, updated_by) VALUES ('$TA', '$FA', 500000, now(), 'u1'); COMMIT;" >/dev/null
sq() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM payment_allocation) || '/' || (SELECT count(*) FROM bill_credit_note) || '/' || (SELECT count(*) FROM refund_request) || '/' || (SELECT count(*) FROM billing_setting); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sq "$A") $(sq "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1/1 0/0/0/0" ] || fail "allocation and credit note isolation: $got (want 1/1/1/1 0/0/0/0)"
for t in payment_allocation bill_credit_note bill_credit_note_rate refund_request billing_setting; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE payment_allocation SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "an allocation could be changed"
app -c "BEGIN; $A; UPDATE bill_credit_note SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a credit note's amount could be changed"
app -c "BEGIN; $A; UPDATE refund_request SET amount_paise = 1; COMMIT;" >/dev/null 2>&1 && fail "a refund request's amount could be changed"
app -c "BEGIN; $A; UPDATE refund_request SET account_number = '999999999999'; COMMIT;" >/dev/null 2>&1 && fail "a refund request's bank account could be changed"
app -c "BEGIN; $A; UPDATE bill_credit_note SET status = 'APPROVED', number = 'BCN/1', decided_at = now(), decided_by = 'u1', decided_name = 'U1' WHERE id = '$CN'; COMMIT;" >/dev/null 2>&1 && fail "a discount was approved by the person who asked"
app -c "BEGIN; $A; UPDATE refund_request SET status = 'APPROVED', decided_at = now(), decided_by = 'u1', decided_name = 'U1' WHERE id = '$RQ'; COMMIT;" >/dev/null 2>&1 && fail "a refund was approved by the person who asked"
app -c "BEGIN; $A; INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, bill_id, refund_request_id, amount_paise, reason, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$PT', '$PAY0', '$BL', '$RQ', 1, 'PAID', now(), 'c'); COMMIT;" >/dev/null 2>&1 && fail "an allocation to two places was accepted"
app -c "BEGIN; $A; INSERT INTO refund_request (id, tenant_id, facility_id, patient_id, amount_paise, reason, account_name, account_number, ifsc, status, requested_at, requested_by, requested_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$PT', 100, 'x', 'A', '12ab', 'SBIN0001234', 'REQUESTED', now(), 'u1', 'U1'); COMMIT;" >/dev/null 2>&1 && fail "a bad bank account number was accepted"
app -q -c "BEGIN; $A; UPDATE bill_credit_note SET status = 'APPROVED', number = 'BCN/1', decided_at = now(), decided_by = 'u2', decided_name = 'U2' WHERE id = '$CN'; COMMIT;" >/dev/null 2>&1 || fail "someone else could not approve a credit note"
echo "ok  allocations, credit notes, refund requests and settings tenant-isolated; amounts and accounts fixed; approver is someone else; no DELETE (DEV-042)"

# DEV-046 device, device_code, device_setting
DV='00000000-0000-7000-8000-00000000e101'
H64='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
app -q -c "BEGIN; $A;
  INSERT INTO device (id, tenant_id, facility_id, name, kind, secret_hash, status, registered_at, registered_by, registered_name, number)
    VALUES ('$DV', '$TA', '$FA', 'Desk', 'COUNTER', '$H64', 'ACTIVE', now(), 'u1', 'U1', 1);
  INSERT INTO device_code (code_hash, tenant_id, facility_id, name, kind, created_at, created_by, expires_at)
    VALUES (repeat('b', 64), '$TA', '$FA', 'Tab', 'TABLET', now(), 'u1', now() + interval '10 minutes');
  INSERT INTO device_setting (tenant_id, required, updated_at, updated_by) VALUES ('$TA', false, now(), 'u1'); COMMIT;" >/dev/null
sd() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM device) || '/' || (SELECT count(*) FROM device_code) || '/' || (SELECT count(*) FROM device_setting); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(sd "$A") $(sd "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1 0/0/0" ] || fail "device isolation: $got (want 1/1/1 0/0/0)"
for t in device device_code device_setting; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE device SET secret_hash = repeat('c', 64); COMMIT;" >/dev/null 2>&1 && fail "a device's secret could be changed"
app -c "BEGIN; $A; UPDATE device SET tenant_id = '00000000-0000-7000-8000-00000000000b'; COMMIT;" >/dev/null 2>&1 && fail "a device could be moved to another hospital"
app -c "BEGIN; $A; UPDATE device SET status = 'REVOKED'; COMMIT;" >/dev/null 2>&1 && fail "a device was revoked without a time and reason"
app -c "BEGIN; $A; INSERT INTO device (id, tenant_id, facility_id, name, kind, secret_hash, status, registered_at, registered_by, registered_name, number) VALUES (gen_random_uuid(), '$TA', '$FA', 'X', 'COUNTER', 'not-a-hash', 'ACTIVE', now(), 'u1', 'U1', 2); COMMIT;" >/dev/null 2>&1 && fail "a device secret that is not a SHA-256 was accepted"
app -q -c "BEGIN; $A; UPDATE device SET status = 'REVOKED', revoked_at = now(), revoked_by = 'u2', revoked_name = 'U2', revoke_reason = 'Lost' WHERE id = '$DV'; COMMIT;" >/dev/null 2>&1 || fail "a device could not be revoked"
echo "ok  devices, codes and settings tenant-isolated; secrets fixed and hashed; revoking needs a reason; no DELETE (DEV-046)"

# DEV-043 sync_command, sync_conflict, device numbers
SC1='00000000-0000-7000-8000-00000000e201'
app -q -c "BEGIN; $A;
  INSERT INTO sync_command (command_id, tenant_id, facility_id, device_id, seq, type, status, done_at, done_by_name, synced_at, synced_by)
    VALUES ('$SC1', '$TA', '$FA', '$DV', 1, 'patient.update', 'APPLIED', now(), 'Rita', now(), 'u1');
  INSERT INTO sync_conflict (id, tenant_id, facility_id, device_id, command_id, patient_id, kind, field, server_value, device_value, status, created_at)
    VALUES (gen_random_uuid(), '$TA', '$FA', '$DV', '$SC1', '$PT', 'FIELD', 'locality', 'Camp', 'Sai Nagar', 'OPEN', now()); COMMIT;" >/dev/null
ss() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM sync_command) || '/' || (SELECT count(*) FROM sync_conflict); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(ss "$A") $(ss "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1 0/0" ] || fail "sync isolation: $got (want 1/1 0/0)"
for t in sync_command sync_conflict; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE sync_command SET status = 'REJECTED'; COMMIT;" >/dev/null 2>&1 && fail "an applied offline command could be changed"
app -c "BEGIN; $A; UPDATE sync_conflict SET device_value = 'x'; COMMIT;" >/dev/null 2>&1 && fail "a conflict's values could be changed"
app -c "BEGIN; $A; UPDATE device SET number = 99; COMMIT;" >/dev/null 2>&1 && fail "a device's number could be changed"
app -c "BEGIN; $A; INSERT INTO sync_command (command_id, tenant_id, facility_id, device_id, seq, type, status, done_at, done_by_name, synced_at, synced_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$DV', 1, 'patient.update', 'APPLIED', now(), 'Rita', now(), 'u1'); COMMIT;" >/dev/null 2>&1 && fail "two commands with one device number were accepted"
echo "ok  offline commands and conflicts tenant-isolated; commands insert-only and one per device number; device numbers fixed; no DELETE (DEV-043)"

# DEV-044 dashboard summary tables
app -q -c "BEGIN; $A;
  INSERT INTO dash_day (tenant_id, facility_id, day, bills, billed_paise, refreshed_at) VALUES ('$TA', '$FA', '2027-01-01', 1, 37000, now());
  INSERT INTO dash_doctor_day (tenant_id, facility_id, day, doctor_id, tokens, refreshed_at)
    SELECT '$TA', '$FA', '2027-01-01', id, 3, now() FROM doctor LIMIT 1;
  INSERT INTO dash_now (tenant_id, facility_id, dues_paise, dues_bills, advances_paise, refreshed_at) VALUES ('$TA', '$FA', 30000, 1, 0, now());
  INSERT INTO dash_tenant (tenant_id) VALUES ('$TA'); COMMIT;" >/dev/null
ds() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM dash_day) || '/' || (SELECT count(*) FROM dash_now); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(ds "$A") $(ds "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1 0/0" ] || fail "dashboard isolation: $got (want 1/1 0/0)"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; INSERT INTO dash_day (tenant_id, facility_id, day, refreshed_at) VALUES ('$TA', '$FA', '2027-01-02', now()); COMMIT;" >/dev/null 2>&1 \
  && fail "a hospital could write another's dashboard"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; UPDATE dash_day SET billed_paise = 1; SELECT count(*) FROM dash_day WHERE billed_paise = 1; COMMIT;" 2>/dev/null | grep -qE '^ *[1-9]' \
  && fail "a hospital could change another's dashboard"
for t in dash_day dash_doctor_day dash_now dash_tenant; do
  app -c "BEGIN; $A; DELETE FROM $t; COMMIT;" >/dev/null 2>&1 && fail "the app role could delete from $t"
done
app -c "BEGIN; $A; UPDATE dash_day SET billed_paise = 40000, bills = 2; COMMIT;" >/dev/null 2>&1 || fail "the refresh could not recompute figures"
for sql in "UPDATE dash_day SET day = '2027-02-01'" "UPDATE dash_day SET facility_id = facility_id" "UPDATE dash_doctor_day SET doctor_id = doctor_id" "UPDATE dash_now SET facility_id = facility_id" "UPDATE dash_tenant SET tenant_id = tenant_id"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "a dashboard key could be changed: $sql"
done
[ "$(own -At -c "SELECT count(*) FROM information_schema.columns WHERE table_name = 'dash_tenant'")" = "4" ] || fail "dash_tenant holds more than ids and times"
echo "ok  dashboard summaries tenant-isolated; figures recomputed in place, keys fixed; no DELETE (DEV-044)"

# DEV-045 privacy: tenant-isolated; consent is a ledger; a request's facts never change; no DELETE
PA="$(own -At -c "ALTER TABLE patient NO FORCE ROW LEVEL SECURITY; SELECT id FROM patient WHERE tenant_id = '$TA' LIMIT 1;" | grep -E '^[0-9a-f-]{36}$')"
own -q -c "ALTER TABLE patient FORCE ROW LEVEL SECURITY" >/dev/null
[ -n "$PA" ] || fail "privacy check: no patient in hospital A"
app -q -c "BEGIN; $A;
  INSERT INTO privacy_setting (tenant_id, officer_name, officer_phone, officer_email, record_years, bill_years, processors, updated_at, updated_by, updated_name)
    VALUES ('$TA', 'Officer', '+919822000111', 'a@b.in', 3, 8, 'AmraCare', now(), 'u', 'U');
  INSERT INTO privacy_notice (tenant_id, version, lang, body, published_at, published_by, published_name)
    VALUES ('$TA', 1, 'en', repeat('notice ', 40), now(), 'u', 'U');
  INSERT INTO consent_event (id, tenant_id, patient_id, purpose, action, notice_version, notice_lang, channel, given_by, at, recorded_by, recorded_name)
    VALUES (gen_random_uuid(), '$TA', '$PA', 'CARE', 'GIVEN', 1, 'en', 'DESK', 'SELF', now(), 'u', 'U');
  INSERT INTO data_request (id, tenant_id, facility_id, patient_id, kind, details, channel, made_by, received_at, received_by, received_name, due_on, status)
    VALUES (gen_random_uuid(), '$TA', '$FA', '$PA', 'ACCESS', 'summary', 'DESK', 'SELF', now(), 'u', 'U', current_date + 90, 'OPEN'); COMMIT;" >/dev/null
pc() { app -At -c "BEGIN; $1; SELECT (SELECT count(*) FROM consent_event) || '/' || (SELECT count(*) FROM data_request) || '/' || (SELECT count(*) FROM privacy_notice); COMMIT;" | grep -E '^[0-9/]+$'; }
got="$(pc "$A") $(pc "SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'")"
[ "$got" = "1/1/1 0/0/0" ] || fail "privacy isolation: $got (want 1/1/1 0/0/0)"
for sql in "UPDATE consent_event SET action = 'WITHDRAWN'" "UPDATE privacy_notice SET body = repeat('x', 300)" \
           "UPDATE data_request SET kind = 'ERASURE'" "UPDATE data_request SET details = 'changed'" "UPDATE data_request SET due_on = due_on + 30" \
           "UPDATE data_request SET received_at = now()" "DELETE FROM consent_event" "DELETE FROM data_request" "DELETE FROM privacy_notice" "DELETE FROM privacy_setting"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -c "BEGIN; $A; UPDATE data_request SET status = 'DONE', response = 'Summary handed over', identity_check = 'Aadhaar seen', decided_at = now(), decided_by = 'u', decided_name = 'U'; COMMIT;" >/dev/null 2>&1 \
  || fail "a request could not be answered"
app -c "BEGIN; $A; UPDATE data_request SET status = 'OPEN'; COMMIT;" >/dev/null 2>&1 && fail "an answered request could be reopened without clearing the answer"
app -c "BEGIN; $A; INSERT INTO data_request (id, tenant_id, facility_id, patient_id, kind, details, channel, made_by, received_at, received_by, received_name, due_on, status, response, decided_at)
  VALUES (gen_random_uuid(), '$TA', '$FA', '$PA', 'ERASURE', 'x', 'DESK', 'SELF', now(), 'u', 'U', current_date + 90, 'DONE', 'Done without a check', now()); COMMIT;" >/dev/null 2>&1 \
  && fail "a request could be answered without an identity check"
app -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b';
  INSERT INTO consent_event (id, tenant_id, patient_id, purpose, action, channel, given_by, at, recorded_by, recorded_name)
  VALUES (gen_random_uuid(), '$TA', '$PA', 'OFFERS', 'WITHDRAWN', 'DESK', 'SELF', now(), 'u', 'U'); COMMIT;" >/dev/null 2>&1 && fail "a hospital could write another's consent"
echo "ok  privacy tenant-isolated; consent ledger and notices insert-only; requests answered once, never without an identity check; no DELETE (DEV-045)"

# DEV-047 patient pages: links found only by their own code; tenant-isolated; no DELETE; codes never changed
TK="$(own -At -c "ALTER TABLE queue_token NO FORCE ROW LEVEL SECURITY; SELECT id FROM queue_token WHERE tenant_id = '$TA' LIMIT 1;" | grep -E '^[0-9a-f-]{36}$')"
own -q -c "ALTER TABLE queue_token FORCE ROW LEVEL SECURITY" >/dev/null
H1="$(printf 'a%.0s' $(seq 64))"; H2="$(printf 'b%.0s' $(seq 64))"
if [ -n "$TK" ]; then
  app -q -c "BEGIN; $A; INSERT INTO token_link (id, tenant_id, token_id, code_hash, created_at, expires_at) VALUES (gen_random_uuid(), '$TA', '$TK', '$H1', now(), now() + interval '1 day'); COMMIT;" >/dev/null
fi
app -q -c "BEGIN; $A; INSERT INTO booking_link (id, tenant_id, facility_id, name, code_hash, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'Poster', '$H2', now(), 'u'); COMMIT;" >/dev/null
# with no hospital set, a code finds only its own link
got="$(app -At -c "BEGIN; SET LOCAL app.link_code = '$H2'; SELECT count(*) FROM booking_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "a booking link code found $got rows (want 1)"
got="$(app -At -c "BEGIN; SET LOCAL app.link_code = '$(printf 'c%.0s' $(seq 64))'; SELECT count(*) FROM booking_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "a wrong code found booking links"
got="$(app -At -c "BEGIN; SELECT count(*) FROM booking_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "booking links were visible with no hospital and no code"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM booking_link) + (SELECT count(*) FROM token_link); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw links"
for sql in "UPDATE booking_link SET code_hash = '$H1'" "UPDATE booking_link SET facility_id = facility_id" "UPDATE token_link SET expires_at = now() + interval '9 days'" \
           "UPDATE token_link SET code_hash = '$H2'" "DELETE FROM booking_link" "DELETE FROM token_link" "DELETE FROM web_booking" \
           "UPDATE web_booking SET code_hash = '$H1'" "UPDATE web_booking SET phone = '+919999999999'" "UPDATE web_booking SET expires_at = now()"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -c "BEGIN; SET LOCAL app.link_code = '$H2'; UPDATE booking_link SET revoked_at = now(), revoked_by = 'x'; COMMIT;" 2>/dev/null | grep -q "UPDATE 1" && fail "a link code alone could stop a link"
echo "ok  patient pages: links found only by their own code, tenant-isolated, codes and expiry fixed, no DELETE (DEV-047)"

# DEV-048 support access: a grant seen by its code or its own engineer only; tenant-isolated; reason, scope, code and end fixed; no DELETE
S1="$(printf 'd%.0s' $(seq 64))"
app -q -c "BEGIN; $A; INSERT INTO support_grant (id, tenant_id, reason, scope, code_hash, created_at, created_by, created_name, ends_at)
  VALUES (gen_random_uuid(), '$TA', 'Bills print twice', 'SYSTEM', '$S1', now(), 'u', 'U', now() + interval '4 hours'); COMMIT;" >/dev/null
app -c "BEGIN; $A; INSERT INTO support_grant (id, tenant_id, reason, scope, code_hash, created_at, created_by, created_name, ends_at)
  VALUES (gen_random_uuid(), '$TA', 'Too long', 'SYSTEM', '$(printf 'e%.0s' $(seq 64))', now(), 'u', 'U', now() + interval '73 hours'); COMMIT;" >/dev/null 2>&1 \
  && fail "a support grant could last more than 72 hours"
got="$(app -At -c "BEGIN; SET LOCAL app.support_code = '$S1'; SELECT count(*) FROM support_grant; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "a support code found $got grants (want 1)"
got="$(app -At -c "BEGIN; SELECT count(*) FROM support_grant; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "support grants were visible with no hospital, code or engineer"
got="$(app -At -c "BEGIN; SET LOCAL app.support_engineer = 'nobody'; SELECT count(*) FROM support_grant; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "an engineer saw grants that are not theirs"
app -q -c "BEGIN; $A; UPDATE support_grant SET claimed_at = now(), claimed_by = 'olga', claimed_name = 'Olga' WHERE code_hash = '$S1'; COMMIT;" >/dev/null
got="$(app -At -c "BEGIN; SET LOCAL app.support_engineer = 'olga'; SELECT count(*) FROM support_grant; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "the engineer could not see their own grant"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM support_grant; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw support grants"
for sql in "UPDATE support_grant SET ends_at = ends_at + interval '1 hour'" "UPDATE support_grant SET scope = 'PATIENTS'" "UPDATE support_grant SET reason = 'other'" \
           "UPDATE support_grant SET code_hash = '$H1'" "UPDATE support_grant SET tenant_id = tenant_id" "DELETE FROM support_grant"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -c "BEGIN; SET LOCAL app.support_engineer = 'olga'; UPDATE support_grant SET last_used_at = now(); COMMIT;" 2>/dev/null | grep -q "UPDATE 1" && fail "an engineer could change a grant outside the hospital's scope"
echo "ok  support access: grants found only by code or their own engineer, tenant-isolated, at most 72 hours, terms fixed, no DELETE (DEV-048)"

# DEV-049 bulk export: tenant-isolated; reason, alert number, expiry and reference fixed; downloaded once; no DELETE
app -q -c "BEGIN; $A; INSERT INTO export_setting (tenant_id, alert_name, alert_phone, alert_lang, updated_at, updated_by, updated_name)
  VALUES ('$TA', 'Owner', '+919822011111', 'en', now(), 'u', 'U'); COMMIT;" >/dev/null
app -q -c "BEGIN; $A; INSERT INTO data_export (id, tenant_id, ref, kind, with_contact, reason, created_at, created_by, created_name, expires_at, alert_phone)
  VALUES (gen_random_uuid(), '$TA', 'ABCD2345', 'PATIENTS', false, 'Moving to a new system', now(), 'u', 'U', now() + interval '15 minutes', '+919822011111'); COMMIT;" >/dev/null
app -c "BEGIN; $A; INSERT INTO data_export (id, tenant_id, ref, kind, with_contact, reason, created_at, created_by, created_name, expires_at, alert_phone)
  VALUES (gen_random_uuid(), '$TA', 'ABCD2346', 'PATIENTS', false, 'Moving to a new system', now(), 'u', 'U', now() + interval '1 hour', '+919822011111'); COMMIT;" >/dev/null 2>&1 \
  && fail "an export could stay open more than 15 minutes"
app -c "BEGIN; $A; INSERT INTO data_export (id, tenant_id, ref, kind, with_contact, reason, created_at, created_by, created_name, expires_at, alert_phone)
  VALUES (gen_random_uuid(), '$TA', 'ABCD2347', 'PATIENTS', false, 'why', now(), 'u', 'U', now() + interval '5 minutes', '+919822011111'); COMMIT;" >/dev/null 2>&1 \
  && fail "an export could be made without a reason of 10 letters"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM data_export) + (SELECT count(*) FROM export_setting); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw exports or export settings"
got="$(app -At -c "BEGIN; SELECT (SELECT count(*) FROM data_export) + (SELECT count(*) FROM export_setting); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "exports were visible with no hospital set"
for sql in "UPDATE data_export SET reason = 'nothing to see here'" "UPDATE data_export SET alert_phone = '+919999999999'" \
           "UPDATE data_export SET expires_at = expires_at + interval '5 minutes'" "UPDATE data_export SET ref = 'ZZZZ2345'" \
           "UPDATE data_export SET with_contact = true" "UPDATE data_export SET created_by = 'x'" "DELETE FROM data_export" "DELETE FROM export_setting" \
           "UPDATE data_export SET downloaded_at = now()"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
echo "ok  bulk exports tenant-isolated; at most 15 minutes, a reason required; reason, alert number and reference fixed; download recorded whole; no DELETE (DEV-049)"

# DEV-020 onboarding: a hospital is inserted only under its own id; its code never changes; departments, staff records
# and signups are tenant-isolated; signup limits are seen only for the mobile being checked; no DELETE
NT='00000000-0000-7000-8000-0000000000c1'
app -q -c "BEGIN; SET LOCAL app.tenant_id='$NT'; INSERT INTO tenant (id, name, city, code, status) VALUES ('$NT', 'New Clinic', 'Amravati', 'newclinic', 'PENDING'); COMMIT;" >/dev/null
app -c "BEGIN; SET LOCAL app.tenant_id='$NT'; INSERT INTO tenant (id, name, city, code, status) VALUES (gen_random_uuid(), 'Sneaky', 'Amravati', 'sneaky', 'ACTIVE'); COMMIT;" >/dev/null 2>&1 \
  && fail "a hospital could be inserted under another id"
app -c "BEGIN; SET LOCAL app.tenant_id='$NT'; UPDATE tenant SET code = 'other'; COMMIT;" >/dev/null 2>&1 && fail "a hospital's code could change"
app -c "BEGIN; SET LOCAL app.tenant_id='$NT'; INSERT INTO tenant (id, name, city, code) VALUES ('00000000-0000-7000-8000-0000000000c2', 'Dup', 'Amravati', 'newclinic'); COMMIT;" >/dev/null 2>&1 \
  && fail "two hospitals could share a code"
app -q -c "BEGIN; $A; INSERT INTO department (id, tenant_id, name, created_at, created_by) VALUES (gen_random_uuid(), '$TA', 'General Medicine', now(), 'u'); COMMIT;" >/dev/null
app -c "BEGIN; $A; INSERT INTO department (id, tenant_id, name, created_at, created_by) VALUES (gen_random_uuid(), '$TA', 'general medicine', now(), 'u'); COMMIT;" >/dev/null 2>&1 \
  && fail "a hospital could have two departments of the same name"
app -q -c "BEGIN; $A; INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name)
  VALUES (gen_random_uuid(), '$TA', 'kc-1', 'hosa.rita', 'Rita W', '+919822000001', ARRAY['reception'], ARRAY['$FA']::uuid[], 'ACTIVE', now(), 'u', 'U'); COMMIT;" >/dev/null
app -c "BEGIN; $A; INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name)
  VALUES (gen_random_uuid(), '$TA', 'kc-2', 'hosa.boss', 'Boss', '+919822000002', ARRAY['platform-ops'], ARRAY['$FA']::uuid[], 'ACTIVE', now(), 'u', 'U'); COMMIT;" >/dev/null 2>&1 \
  && fail "a staff record could carry a non-hospital role"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM department) + (SELECT count(*) FROM staff_member) + (SELECT count(*) FROM tenant_signup); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw departments, staff or signups"
for sql in "UPDATE staff_member SET username = 'hosa.other'" "UPDATE staff_member SET user_id = 'kc-9'" "UPDATE staff_member SET tenant_id = tenant_id" \
           "DELETE FROM staff_member" "DELETE FROM department" "UPDATE department SET tenant_id = tenant_id" "DELETE FROM tenant_signup" "DELETE FROM signup_limit"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; SET LOCAL app.signup_phone = '+919822000003'; INSERT INTO signup_limit (phone, at) VALUES ('+919822000003', now()); COMMIT;" >/dev/null
got="$(app -At -c "BEGIN; SET LOCAL app.signup_phone = '+919822000004'; SELECT count(*) FROM signup_limit; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "signup limits of another mobile were visible"
app -c "BEGIN; SET LOCAL app.signup_phone = '+919822000004'; INSERT INTO signup_limit (phone, at) VALUES ('+919822000003', now()); COMMIT;" >/dev/null 2>&1 \
  && fail "a signup could be counted against another mobile"
echo "ok  onboarding: hospitals inserted under their own id with a fixed, unique code; departments, staff records and signups tenant-isolated; staff roles only; signup limits per mobile; no DELETE (DEV-020)"

# DEV-021 staff invitations: found by their own code only; tenant-isolated; code, staff and expiry fixed; at most 72 hours; no DELETE
SI="$(app -At -c "BEGIN; $A; SELECT id FROM staff_member WHERE username = 'hosa.rita'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
H3="$(printf 'f%.0s' $(seq 64))"
app -q -c "BEGIN; $A; INSERT INTO staff_invite (id, tenant_id, staff_id, code_hash, lang, created_at, created_by, expires_at)
  VALUES (gen_random_uuid(), '$TA', '$SI', '$H3', 'mr', now(), 'u', now() + interval '72 hours'); COMMIT;" >/dev/null
app -c "BEGIN; $A; INSERT INTO staff_invite (id, tenant_id, staff_id, code_hash, lang, created_at, created_by, expires_at)
  VALUES (gen_random_uuid(), '$TA', '$SI', '$(printf 'e%.0s' $(seq 64))', 'mr', now(), 'u', now() + interval '4 days'); COMMIT;" >/dev/null 2>&1 \
  && fail "an invitation could last more than 72 hours"
got="$(app -At -c "BEGIN; SET LOCAL app.invite_code = '$H3'; SELECT count(*) FROM staff_invite; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "an invitation code found $got rows (want 1)"
got="$(app -At -c "BEGIN; SELECT count(*) FROM staff_invite; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "invitations were visible with no hospital and no code"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM staff_invite; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw invitations"
for sql in "UPDATE staff_invite SET code_hash = '$H1'" "UPDATE staff_invite SET expires_at = now() + interval '9 days'" "UPDATE staff_invite SET staff_id = staff_id" \
           "DELETE FROM staff_invite" "UPDATE staff_member SET status = 'DISABLED'"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -c "BEGIN; SET LOCAL app.invite_code = '$H3'; UPDATE staff_invite SET used_at = now(); COMMIT;" 2>/dev/null | grep -q "UPDATE 1" && fail "a code alone could spend an invitation"
echo "ok  staff invitations: found only by their own code, tenant-isolated, at most 72 hours, code and staff fixed, no DELETE; disabling needs a reason (DEV-021)"

# DEV-024 ABHA and self-registration: QR links found by their own code only; requests tenant-isolated; ABHA formats;
# every visit has a care-context id; no DELETE
H4="$(printf '9%.0s' $(seq 64))"
app -q -c "BEGIN; $A; INSERT INTO selfreg_link (id, tenant_id, facility_id, name, code_hash, created_at, created_by)
  VALUES (gen_random_uuid(), '$TA', '$FA', 'Poster', '$H4', now(), 'u'); COMMIT;" >/dev/null
got="$(app -At -c "BEGIN; SET LOCAL app.selfreg_code = '$H4'; SELECT count(*) FROM selfreg_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "a self-registration code found $got links (want 1)"
got="$(app -At -c "BEGIN; SELECT count(*) FROM selfreg_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "self-registration links were visible with no hospital and no code"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM selfreg_link) + (SELECT count(*) FROM selfreg_request); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw self-registration links or requests"
for sql in "UPDATE selfreg_link SET code_hash = '$H1'" "UPDATE selfreg_link SET facility_id = facility_id" "DELETE FROM selfreg_link" "DELETE FROM selfreg_request" \
           "UPDATE patient SET abha_number = '123' WHERE true" "UPDATE patient SET abha_address = 'Not An Address' WHERE true" \
           "UPDATE patient SET abha_status = 'VERIFIED' WHERE abha_number IS NULL AND abha_address IS NULL"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -c "BEGIN; SET LOCAL app.selfreg_code = '$H4'; UPDATE selfreg_link SET revoked_at = now(), revoked_by = 'x'; COMMIT;" 2>/dev/null | grep -q "UPDATE 1" && fail "a code alone could stop a self-registration link"
got="$(own -At -c "SELECT count(*) FROM information_schema.columns WHERE table_name = 'encounter' AND column_name = 'care_context_id' AND is_nullable = 'NO' AND column_default LIKE 'gen_random_uuid%'" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "visits do not get a care-context id by themselves"
echo "ok  self-registration: QR links found only by their own code, tenant-isolated, ABHA formats checked, every visit a care-context id, no DELETE (DEV-024)"

# DEV-050 wards and beds: tenant-isolated; a bed's state carries what it needs (a reason when blocked, a start when
# occupied); a switched-off bed cannot hold a patient; no DELETE
CI="$(app -At -c "BEGIN; $A; INSERT INTO charge_item (id, tenant_id, code, name, kind, price_paise, tax_category, created_at, created_by)
  VALUES (gen_random_uuid(), '$TA', 'RLS-ROOM', 'RLS room', 'ROOM', 150000, 'EXEMPT', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
BC="$(app -At -c "BEGIN; $A; INSERT INTO bed_class (id, tenant_id, name, charge_item_id, created_at, created_by) VALUES (gen_random_uuid(), '$TA', 'RLS class', '$CI', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
WD="$(app -At -c "BEGIN; $A; INSERT INTO ward (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'RLS ward', 'GENERAL', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
app -q -c "BEGIN; $A; INSERT INTO bed (id, tenant_id, ward_id, bed_class_id, code, status_changed_at, status_changed_by, created_at, created_by)
  VALUES (gen_random_uuid(), '$TA', '$WD', '$BC', 'R1', now(), 'u', now(), 'u'); COMMIT;" >/dev/null
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM bed_class) + (SELECT count(*) FROM ward) + (SELECT count(*) FROM bed); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw wards, beds or bed classes"
for sql in "UPDATE bed SET status = 'BLOCKED'" "UPDATE bed SET status = 'OCCUPIED'" "UPDATE bed SET expected_discharge_on = current_date" \
           "UPDATE bed SET active = false, status = 'CLEANING'" "UPDATE bed SET code = 'R2'" "UPDATE bed SET ward_id = ward_id" "UPDATE ward SET facility_id = facility_id" \
           "DELETE FROM bed" "DELETE FROM ward" "DELETE FROM bed_class"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
echo "ok  wards and beds: tenant-isolated, bed states carry their reason or start, codes and wards fixed, no DELETE (DEV-050)"

# DEV-051 admissions: tenant-isolated; one open assignment per bed and per admission (EC-32); assignments to the
# minute, never ending before they start; the patient, branch, bed and start are fixed; no DELETE
PT="$(app -At -c "BEGIN; $A; SELECT id FROM patient LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$' | head -1)"
DR="$(app -At -c "BEGIN; $A; INSERT INTO doctor (id, tenant_id, full_name, specialty) VALUES (gen_random_uuid(), '$TA', 'Dr RLS', 'General') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
BD="$(app -At -c "BEGIN; $A; SELECT id FROM bed WHERE code = 'R1'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
AD="$(app -At -c "BEGIN; $A; INSERT INTO admission (id, tenant_id, facility_id, patient_id, number, doctor_id, reason, admitted_at, admitted_by)
  VALUES (gen_random_uuid(), '$TA', '$FA', '$PT', 'IP/2627/000001', '$DR', 'RLS check', date_trunc('minute', now()), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PT" ] && [ -n "$BD" ] && [ -n "$AD" ] || fail "could not set up the admission check (patient $PT, bed $BD, admission $AD)"
app -q -c "BEGIN; $A; INSERT INTO bed_assignment (id, tenant_id, admission_id, bed_id, started_at, started_by) VALUES (gen_random_uuid(), '$TA', '$AD', '$BD', date_trunc('minute', now()), 'u'); COMMIT;" >/dev/null
for sql in "INSERT INTO bed_assignment (id, tenant_id, admission_id, bed_id, started_at, started_by) VALUES (gen_random_uuid(), '$TA', '$AD', '$BD', date_trunc('minute', now()), 'u')" \
           "INSERT INTO admission (id, tenant_id, facility_id, patient_id, number, doctor_id, reason, admitted_at, admitted_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$PT', 'IP/2627/000002', '$DR', 'Twice', now(), 'u')" \
           "UPDATE bed_assignment SET ended_at = started_at - interval '1 minute', ended_by = 'u', end_reason = 'TRANSFER'" \
           "UPDATE bed_assignment SET ended_at = started_at + interval '30 seconds', ended_by = 'u', end_reason = 'TRANSFER'" \
           "UPDATE bed_assignment SET ended_at = started_at" "UPDATE bed_assignment SET bed_id = bed_id" "UPDATE bed_assignment SET started_at = started_at" \
           "UPDATE admission SET patient_id = patient_id" "UPDATE admission SET facility_id = facility_id" "UPDATE admission SET number = 'X'" \
           "UPDATE admission SET status = 'DISCHARGED'" "DELETE FROM bed_assignment" "DELETE FROM admission"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM admission) + (SELECT count(*) FROM bed_assignment); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw admissions or bed assignments"
echo "ok  admissions: one patient per bed and one bed per patient (EC-32), to the minute, patient, bed and start fixed, tenant-isolated, no DELETE (DEV-051)"

# DEV-052 housekeeping: one open task per bed; done time and who together, never before the request; bed and request fixed; no DELETE
app -q -c "BEGIN; $A; INSERT INTO housekeeping_task (id, tenant_id, facility_id, bed_id, reason, requested_at, requested_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$BD', 'TRANSFER', now(), 'u'); COMMIT;" >/dev/null || fail "could not open a housekeeping task"
for sql in "INSERT INTO housekeeping_task (id, tenant_id, facility_id, bed_id, reason, requested_at, requested_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$BD', 'TRANSFER', now(), 'u')" \
           "UPDATE housekeeping_task SET done_at = now()" "UPDATE housekeeping_task SET done_at = requested_at - interval '1 minute', done_by = 'u'" \
           "UPDATE housekeeping_task SET bed_id = bed_id" "UPDATE housekeeping_task SET requested_at = now()" "DELETE FROM housekeeping_task"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM housekeeping_task; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw housekeeping tasks"
echo "ok  housekeeping: one open task per bed, done time and who together, request fixed, tenant-isolated, no DELETE (DEV-052)"

# DEV-053 ward medicines: orders only stopped (with who and why), doses never changed or deleted; a GIVEN dose has a
# wristband scan or a reason; a dose not given has a note; one dose per dose time; tenant-isolated
MO="$(app -At -c "BEGIN; $A; INSERT INTO ward_medication_order (id, tenant_id, facility_id, admission_id, drug, dose, route, frequency, starts_at, ordered_at, ordered_by)
  VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'Paracetamol', '500 mg', 'ORAL', 'TDS', date_trunc('minute', now()), now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$MO" ] || fail "could not set up the ward medicine check"
app -q -c "BEGIN; $A; INSERT INTO medication_administration (id, tenant_id, order_id, admission_id, slot_at, status, recorded_at, recorded_by, wristband_scanned)
  VALUES (gen_random_uuid(), '$TA', '$MO', '$AD', '2027-01-01 08:00+05:30', 'GIVEN', now(), 'u', true); COMMIT;" >/dev/null || fail "could not record a scanned dose"
for sql in "INSERT INTO medication_administration (id, tenant_id, order_id, admission_id, slot_at, status, recorded_at, recorded_by, wristband_scanned) VALUES (gen_random_uuid(), '$TA', '$MO', '$AD', '2027-01-01 14:00+05:30', 'GIVEN', now(), 'u', false)" \
           "INSERT INTO medication_administration (id, tenant_id, order_id, admission_id, slot_at, status, recorded_at, recorded_by, wristband_scanned) VALUES (gen_random_uuid(), '$TA', '$MO', '$AD', '2027-01-01 20:00+05:30', 'REFUSED', now(), 'u', false)" \
           "INSERT INTO medication_administration (id, tenant_id, order_id, admission_id, slot_at, status, recorded_at, recorded_by, wristband_scanned) VALUES (gen_random_uuid(), '$TA', '$MO', '$AD', '2027-01-01 08:00+05:30', 'GIVEN', now(), 'u', true)" \
           "UPDATE medication_administration SET status = 'HELD'" "DELETE FROM medication_administration" \
           "UPDATE ward_medication_order SET dose = '1 g'" "UPDATE ward_medication_order SET stopped_at = now()" "DELETE FROM ward_medication_order"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM ward_medication_order) + (SELECT count(*) FROM medication_administration); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw ward medicines"
echo "ok  ward medicines: doses kept as recorded, a given dose scanned or explained, one per dose time, orders only stopped, tenant-isolated (DEV-053)"

# DEV-054 in-patient charges: insert-only (a mistake is a reversing line), one line per stock movement, a reversal
# points at its line and is negative with a reason, each line reversed once; tenant-isolated
MV="$(app -At -c "BEGIN; $A; SELECT id || ' ' || item_id || ' ' || batch_id || ' ' || location_id FROM stock_movement LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36} ' | head -1)"
read -r MVID MVITEM MVBATCH MVLOC <<< "$MV"
[ -n "$MVLOC" ] || fail "could not set up the in-patient charge check"
COLS="id, tenant_id, facility_id, admission_id, kind, description, stock_item_id, batch_id, location_id, movement_id, qty_units, amount_paise, gst_rate, group_id, charged_at, charged_by, charged_name"
IC="$(app -At -c "BEGIN; $A; INSERT INTO ipd_charge ($COLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'CONSUMABLE', 'Gloves', '$MVITEM', '$MVBATCH', '$MVLOC', '$MVID', 2, 1000, 12, gen_random_uuid(), now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$IC" ] || fail "could not write an in-patient charge"
for sql in "INSERT INTO ipd_charge ($COLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'CONSUMABLE', 'Twice', '$MVITEM', '$MVBATCH', '$MVLOC', '$MVID', 2, 1000, 12, gen_random_uuid(), now(), 'u', 'U')" \
           "INSERT INTO ipd_charge ($COLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'CONSUMABLE', 'Negative', '$MVITEM', '$MVBATCH', '$MVLOC', NULL, -2, -1000, 12, gen_random_uuid(), now(), 'u', 'U')" \
           "INSERT INTO ipd_charge ($COLS, reverses) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'CONSUMABLE', 'No reason', '$MVITEM', '$MVBATCH', '$MVLOC', NULL, -2, -1000, 12, gen_random_uuid(), now(), 'u', 'U', '$IC')" \
           "INSERT INTO ipd_charge ($COLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'CONSUMABLE', 'No movement', '$MVITEM', '$MVBATCH', '$MVLOC', NULL, 1, 500, 12, gen_random_uuid(), now(), 'u', 'U')" \
           "INSERT INTO ipd_charge ($COLS) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000b', '$FA', '$AD', 'CONSUMABLE', 'Other hospital', '$MVITEM', '$MVBATCH', '$MVLOC', NULL, 1, 500, 12, gen_random_uuid(), now(), 'u', 'U')" \
           "UPDATE ipd_charge SET amount_paise = 0" "UPDATE ipd_charge SET qty_units = 1" "DELETE FROM ipd_charge"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM ipd_charge; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw in-patient charges"
echo "ok  in-patient charges: insert-only, one line per stock movement, reversals negative with a reason and pointing at their line, tenant-isolated (DEV-054)"

# DEV-055 par levels and indents: a par above its minimum and never its own supplier; one open indent per ward store
# and supplier; a closed indent says when and who, a cancelled one why; who asked and what is fixed; no DELETE
WL="$(app -At -c "BEGIN; $A; INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'RLS ward store', 'WARD', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$WL" ] || fail "could not set up the indent check"
app -q -c "BEGIN; $A; INSERT INTO substore_par (tenant_id, location_id, item_id, supply_location_id, min_units, par_units, updated_at, updated_by) VALUES ('$TA', '$WL', '$MVITEM', '$MVLOC', 5, 20, now(), 'u'); COMMIT;" >/dev/null || fail "could not set a par level"
IN="$(app -At -c "BEGIN; $A; INSERT INTO ward_indent (id, tenant_id, facility_id, number, location_id, supply_location_id, auto, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'IND/RLS/1', '$WL', '$MVLOC', true, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$IN" ] || fail "could not open an indent"
app -q -c "BEGIN; $A; INSERT INTO ward_indent_line (id, tenant_id, indent_id, item_id, requested_units, auto, added_at, added_by) VALUES (gen_random_uuid(), '$TA', '$IN', '$MVITEM', 15, true, now(), 'u'); COMMIT;" >/dev/null || fail "could not add an indent line"
for sql in "INSERT INTO substore_par (tenant_id, location_id, item_id, supply_location_id, min_units, par_units, updated_at, updated_by) VALUES ('$TA', '$MVLOC', '$MVITEM', '$WL', 5, 5, now(), 'u')" \
           "UPDATE substore_par SET supply_location_id = location_id" "UPDATE substore_par SET item_id = item_id" "DELETE FROM substore_par" \
           "INSERT INTO ward_indent (id, tenant_id, facility_id, number, location_id, supply_location_id, auto, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'IND/RLS/2', '$WL', '$MVLOC', false, now(), 'u', 'U')" \
           "UPDATE ward_indent SET status = 'ISSUED'" "UPDATE ward_indent SET status = 'CANCELLED', closed_at = now(), closed_by = 'u', closed_name = 'U'" \
           "UPDATE ward_indent SET created_by = 'x'" "UPDATE ward_indent SET location_id = location_id" "DELETE FROM ward_indent" \
           "INSERT INTO ward_indent_line (id, tenant_id, indent_id, item_id, requested_units, auto, added_at, added_by) VALUES (gen_random_uuid(), '$TA', '$IN', '$MVITEM', 1, false, now(), 'u')" \
           "UPDATE ward_indent_line SET requested_units = 0" "UPDATE ward_indent_line SET item_id = item_id" "DELETE FROM ward_indent_line"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; $A; UPDATE ward_indent SET status = 'ISSUED', closed_at = now(), closed_by = 'u', closed_name = 'U' WHERE id = '$IN'; UPDATE ward_indent_line SET issued_units = 15 WHERE indent_id = '$IN'; COMMIT;" >/dev/null || fail "could not issue an indent"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM substore_par) + (SELECT count(*) FROM ward_indent) + (SELECT count(*) FROM ward_indent_line); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw par levels or indents"
echo "ok  par levels and indents: one open indent per ward store and supplier, closing says who and when, a cancel says why, tenant-isolated, no DELETE (DEV-055)"

# DEV-056 bed days: a bed line is one day (one unit) with its bed and charge item, one live line per day and posting;
# the bed-day rule is a setting the app may change but never delete; tenant-isolated
CI="$(app -At -c "BEGIN; $A; SELECT c.id || ' ' || c.charge_item_id FROM bed_class c LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36} ' | head -1)"
read -r BCLS BITEM <<< "$CI"
[ -n "$BITEM" ] || fail "could not set up the bed day check"
BCOLS="id, tenant_id, facility_id, admission_id, kind, description, qty_units, amount_paise, gst_rate, group_id, charged_at, charged_by, charged_name, bed_day, bed_day_start, bed_seq, charge_item_id, bed_class_id"
app -q -c "BEGIN; $A; INSERT INTO ipd_charge ($BCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'BED', 'Bed day 1', 1, 150000, 0, gen_random_uuid(), now(), 'u', 'U', 1, now(), 1, '$BITEM', '$BCLS'); COMMIT;" >/dev/null || fail "could not post a bed day"
for sql in "INSERT INTO ipd_charge ($BCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'BED', 'Twice', 1, 150000, 0, gen_random_uuid(), now(), 'u', 'U', 1, now(), 1, '$BITEM', '$BCLS')" \
           "INSERT INTO ipd_charge ($BCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'BED', 'Two units', 2, 300000, 0, gen_random_uuid(), now(), 'u', 'U', 2, now(), 1, '$BITEM', '$BCLS')" \
           "INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, qty_units, amount_paise, gst_rate, group_id, charged_at, charged_by, charged_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'BED', 'No day', 1, 150000, 0, gen_random_uuid(), now(), 'u', 'U')" \
           "INSERT INTO ipd_charge ($BCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', 'ROOM', 'Kind', 1, 150000, 0, gen_random_uuid(), now(), 'u', 'U', 3, now(), 1, '$BITEM', '$BCLS')" \
           "UPDATE admission SET bed_day_rule = 'TWENTY_FOUR_HOURS'" "DELETE FROM ipd_setting" "UPDATE ipd_setting SET facility_id = facility_id" \
           "INSERT INTO ipd_setting (tenant_id, facility_id, bed_day_rule, min_stay_hours, updated_at, updated_by) VALUES ('$TA', '$FA', 'WEEKLY', 6, now(), 'u')" \
           "DELETE FROM ipd_tenant"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; $A; INSERT INTO ipd_setting (tenant_id, facility_id, bed_day_rule, min_stay_hours, updated_at, updated_by) VALUES ('$TA', '$FA', 'MINIMUM_STAY', 4, now(), 'u') ON CONFLICT (facility_id) DO UPDATE SET min_stay_hours = 4; COMMIT;" >/dev/null || fail "could not set the bed-day rule"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM ipd_setting; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw the bed-day setting"
echo "ok  bed days: one unit a day with its bed, one live line per day and posting, the rule fixed on the admission, tenant-isolated (DEV-056)"

# DEV-057 the running bill: deposit alerts insert-only (a stay's first is a drop); a family link keeps only its SHA-256,
# can be stopped but not changed, and a code finds exactly its own row before the hospital is known
app -q -c "BEGIN; $A; INSERT INTO ipd_deposit_alert (id, tenant_id, admission_id, seq, state, left_paise, level_paise, at) VALUES (gen_random_uuid(), '$TA', '$AD', 1, 'LOW', 50000, 200000, now()); COMMIT;" >/dev/null || fail "could not record a deposit alert"
FH="$(printf 'rls-family-code' | sha256sum | cut -d' ' -f1)"
app -q -c "BEGIN; $A; INSERT INTO family_link (id, tenant_id, admission_id, phone, language, code_hash, created_at, created_by, created_name, expires_at) VALUES (gen_random_uuid(), '$TA', '$AD', '+919800000001', 'en', '$FH', now(), 'u', 'U', now() + interval '30 days'); COMMIT;" >/dev/null || fail "could not make a family link"
for sql in "INSERT INTO ipd_deposit_alert (id, tenant_id, admission_id, seq, state, left_paise, level_paise, at) VALUES (gen_random_uuid(), '$TA', '$AD', 1, 'OK', 0, 0, now())" \
           "UPDATE ipd_deposit_alert SET state = 'OK'" "DELETE FROM ipd_deposit_alert" \
           "INSERT INTO family_link (id, tenant_id, admission_id, phone, language, code_hash, created_at, created_by, created_name, expires_at) VALUES (gen_random_uuid(), '$TA', '$AD', '+919800000001', 'en', 'plain-code', now(), 'u', 'U', now())" \
           "UPDATE family_link SET code_hash = '$FH'" "UPDATE family_link SET expires_at = now() + interval '1 year'" "UPDATE family_link SET revoked_at = now()" "DELETE FROM family_link"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.link_code = '$FH'; SELECT count(*) FROM family_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "1" ] || fail "a family link code did not find exactly its row (got $got)"
got="$(app -At -c "BEGIN; SET LOCAL app.link_code = '$(printf x | sha256sum | cut -d' ' -f1)'; SELECT count(*) FROM family_link; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "a wrong family link code saw a link"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM ipd_deposit_alert) + (SELECT count(*) FROM family_link); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw deposit alerts or family links"
echo "ok  running bill: deposit alerts insert-only, family links keep only the SHA-256, stoppable not changeable, a code finds only its row (DEV-057)"

# DEV-058 packages: a stay keeps a copy of its package's terms, one at a time; an absorption is insert-only, once a line
PK="$(app -At -c "BEGIN; $A; INSERT INTO ipd_package (id, tenant_id, facility_id, code, name, price_paise, tax_category, bed_days, created_at, created_by, updated_at, updated_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'RLS-PKG', 'RLS package', 2000000, 'EXEMPT', 3, now(), 'u', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PK" ] || fail "could not make a package"
PCOLS="id, tenant_id, admission_id, package_id, code, name, price_paise, tax_category, bed_days, bed_class_ids, consumable_allowance_paise, items, applied_at, applied_by, applied_name"
app -q -c "BEGIN; $A; INSERT INTO admission_package ($PCOLS) VALUES (gen_random_uuid(), '$TA', '$AD', '$PK', 'RLS-PKG', 'RLS package', 2000000, 'EXEMPT', 3, '{}', 0, '[]', now(), 'u', 'U'); COMMIT;" >/dev/null || fail "could not put a package on a stay"
BL="$(app -At -c "BEGIN; $A; SELECT id FROM ipd_charge WHERE admission_id = '$AD' LIMIT 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$' | head -1)"
app -q -c "BEGIN; $A; INSERT INTO ipd_absorption (id, tenant_id, admission_id, charge_id, reason, approved_at, approved_by, approved_name) VALUES (gen_random_uuid(), '$TA', '$AD', '$BL', 'Borne by us', now(), 'o', 'O'); COMMIT;" >/dev/null || fail "could not absorb a charge"
for sql in "INSERT INTO admission_package ($PCOLS) VALUES (gen_random_uuid(), '$TA', '$AD', '$PK', 'RLS-PKG', 'Second', 1, 'EXEMPT', 1, '{}', 0, '[]', now(), 'u', 'U')" \
           "UPDATE admission_package SET price_paise = 0" "UPDATE admission_package SET ended_at = now()" "DELETE FROM admission_package" \
           "INSERT INTO ipd_package (id, tenant_id, facility_id, code, name, price_paise, tax_category, bed_days, created_at, created_by, updated_at, updated_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'RLS-PKG', 'Twice', 1, 'EXEMPT', 1, now(), 'u', now(), 'u')" \
           "UPDATE ipd_package SET code = 'OTHER'" "DELETE FROM ipd_package" \
           "INSERT INTO ipd_absorption (id, tenant_id, admission_id, charge_id, reason, approved_at, approved_by, approved_name) VALUES (gen_random_uuid(), '$TA', '$AD', '$BL', 'Twice', now(), 'o', 'O')" \
           "UPDATE ipd_absorption SET reason = 'changed'" "DELETE FROM ipd_absorption"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM ipd_package) + (SELECT count(*) FROM admission_package) + (SELECT count(*) FROM ipd_absorption); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw packages or absorptions"
echo "ok  packages: a stay keeps a copy of its terms, one at a time; an absorption is insert-only and once a line; tenant-isolated (DEV-058)"

# DEV-059 discharge summaries: versions insert-only, one signed per stay and only with its time and layout; a death is
# recorded on the patient; tenant-isolated
DPT="$(app -At -c "BEGIN; $A; SELECT patient_id FROM admission WHERE id = '$AD'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
DCOLS="id, tenant_id, facility_id, admission_id, patient_id, seq, discharge_type, body, discharged_at, signed, template_version, written_at, written_by, written_name"
app -q -c "BEGIN; $A; INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 1, 'DAMA', '{}', NULL, false, NULL, now(), 'd', 'D'); COMMIT;" >/dev/null || fail "could not save a discharge draft"
app -q -c "BEGIN; $A; INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 2, 'DAMA', '{}', now(), true, 1, now(), 'd', 'D'); COMMIT;" >/dev/null || fail "could not sign a discharge summary"
for sql in "INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 3, 'NORMAL', '{}', now(), true, 1, now(), 'd', 'D')" \
           "INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 4, 'DEATH', '{}', NULL, true, 1, now(), 'd', 'D')" \
           "INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 1, 'NORMAL', '{}', NULL, false, NULL, now(), 'd', 'D')" \
           "INSERT INTO discharge_summary_version ($DCOLS) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$DPT', 5, 'TRANSFER', '{}', NULL, false, NULL, now(), 'd', 'D')" \
           "UPDATE discharge_summary_version SET body = '{\"diagnosis\": \"changed\"}'" "DELETE FROM discharge_summary_version" \
           "UPDATE admission SET status = 'DISCHARGED', discharged_at = now() WHERE id = '$AD'" \
           "UPDATE patient SET deceased_admission_id = '$AD' WHERE id = '$DPT'"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM discharge_summary_version; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw discharge summaries"
echo "ok  discharge summaries: insert-only versions, one signed with its time and layout, a discharged stay has its type, tenant-isolated (DEV-059)"

# DEV-060 payers, pre-authorisation and the final bill's payer share: answers and shares insert-only, whole rupees, one
# pre-authorisation and one open final bill per stay, the share never above the approval; tenant-isolated
PY="$(app -At -c "BEGIN; $A; INSERT INTO payer (id, tenant_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', 'RLS Insurer', 'INSURER', now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PY" ] || fail "could not add a payer"
PA="$(app -At -c "BEGIN; $A; INSERT INTO preauth (id, tenant_id, facility_id, admission_id, payer_id, policy_number, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$PY', 'POL-1', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PA" ] || fail "could not start a pre-authorisation"
DCOL="id, tenant_id, preauth_id, seq, status, approved_paise, reference, recorded_at, recorded_by, recorded_name"
PD="$(app -At -c "BEGIN; $A; INSERT INTO preauth_decision ($DCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 1, 'APPROVED', 400000, 'AL-1', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PD" ] || fail "could not record an approval"
FB="$(app -At -c "BEGIN; $A; INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name, admission_id) VALUES (gen_random_uuid(), '$TA', '$FA', '$DPT', 'DRAFT', now(), 'u', 'U', '$AD') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$FB" ] || fail "could not start a stay's final bill"
app -q -c "BEGIN; $A; INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise) VALUES (gen_random_uuid(), '$TA', '$FB', 1, 'IPD', 'Bed charges', 3, 150000, 450000, 0, 450000, 0, 0); COMMIT;" >/dev/null || fail "could not add a stay line"
SCOL="bill_id, tenant_id, payer_id, payer_name, preauth_decision_id, approved_paise, patient_only_paise, amount_paise, created_at, created_by"
app -q -c "BEGIN; $A; INSERT INTO bill_payer_share ($SCOL) VALUES ('$FB', '$TA', '$PY', 'RLS Insurer', '$PD', 400000, 0, 400000, now(), 'u'); COMMIT;" >/dev/null || fail "could not write the payer's share"
for sql in "INSERT INTO payer (id, tenant_id, name, kind, created_at, created_by) VALUES (gen_random_uuid(), '$TA', 'rls insurer', 'TPA', now(), 'u')" \
           "UPDATE payer SET name = 'Other'" "DELETE FROM payer" \
           "INSERT INTO preauth (id, tenant_id, facility_id, admission_id, payer_id, policy_number, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$AD', '$PY', 'POL-2', now(), 'u', 'U')" \
           "UPDATE preauth SET policy_number = 'X'" "DELETE FROM preauth" \
           "INSERT INTO preauth_decision ($DCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 1, 'APPROVED', 500000, 'AL-2', now(), 'u', 'U')" \
           "INSERT INTO preauth_decision ($DCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 2, 'APPROVED', 400050, 'AL-2', now(), 'u', 'U')" \
           "INSERT INTO preauth_decision ($DCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 2, 'REJECTED', 100000, 'RJ', now(), 'u', 'U')" \
           "UPDATE preauth_decision SET approved_paise = 900000" "DELETE FROM preauth_decision" \
           "INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name, admission_id) VALUES (gen_random_uuid(), '$TA', '$FA', '$DPT', 'DRAFT', now(), 'u', 'U', '$AD')" \
           "UPDATE bill SET admission_id = NULL WHERE id = '$FB'" \
           "INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, description, qty, unit_price_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise) VALUES (gen_random_uuid(), '$TA', '$FB', 2, 'OTHER', 'X', 1, 1, 1, 0, 1, 0, 0)" \
           "INSERT INTO bill_payer_share ($SCOL) VALUES ('$FB', '$TA', '$PY', 'RLS Insurer', '$PD', 400000, 0, 400000, now(), 'u')" \
           "UPDATE bill_payer_share SET amount_paise = 0" "DELETE FROM bill_payer_share"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
FB2="$(app -At -c "BEGIN; $A; INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$DPT', 'DRAFT', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
for amt in 500000 300050; do
  app -c "BEGIN; $A; INSERT INTO bill_payer_share ($SCOL) VALUES ('$FB2', '$TA', '$PY', 'X', '$PD', 400000, 0, $amt, now(), 'u'); COMMIT;" >/dev/null 2>&1 && fail "a payer's share of $amt paise (above the approval or not whole rupees) was written"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM payer) + (SELECT count(*) FROM preauth) + (SELECT count(*) FROM preauth_decision) + (SELECT count(*) FROM bill_payer_share); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw payers, pre-authorisations or payer shares"
echo "ok  final bill: payers, one pre-authorisation per stay with insert-only answers in whole rupees, one open final bill per stay, the payer's share once and never above the approval, tenant-isolated (DEV-060)"

# DEV-070 plans and coverage: covers are ended, never edited, and an ended one stays as it is; tenant-isolated
PL="$(app -At -c "BEGIN; $A; INSERT INTO payer_plan (id, tenant_id, payer_id, name, room_rent_limit_paise, copay_percent, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$PY', 'RLS Plan', 300000, 10, now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PL" ] || fail "could not add a plan"
CCOL="id, tenant_id, patient_id, payer_id, plan_id, member_number, relation, holder_name, created_at, created_by, created_name"
CV="$(app -At -c "BEGIN; $A; INSERT INTO patient_coverage ($CCOL) VALUES (gen_random_uuid(), '$TA', '$DPT', '$PY', '$PL', 'RLS-1', 'SELF', NULL, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$CV" ] || fail "could not add a cover"
CV2="$(app -At -c "BEGIN; $A; INSERT INTO patient_coverage ($CCOL) VALUES (gen_random_uuid(), '$TA', '$DPT', '$PY', NULL, 'RLS-4', 'PARENT', 'Ravi Son', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$CV2" ] || fail "could not add a cover held by someone else"
app -q -c "BEGIN; $A; UPDATE payer_plan SET active = false WHERE id = '$PL'; COMMIT;" >/dev/null || fail "could not turn a plan off"
app -q -c "BEGIN; $A; UPDATE patient_coverage SET ended_at = now(), ended_by = 'u', ended_name = 'U', ended_reason = 'Lapsed' WHERE id = '$CV'; COMMIT;" >/dev/null || fail "could not end a cover"
for sql in "UPDATE patient_coverage SET ended_reason = 'Changed' WHERE id = '$CV'" \
           "UPDATE patient_coverage SET member_number = 'X'" "DELETE FROM patient_coverage" "UPDATE payer_plan SET name = 'X'" "DELETE FROM payer_plan" \
           "INSERT INTO patient_coverage ($CCOL) VALUES (gen_random_uuid(), '$TA', '$DPT', '$PY', NULL, 'RLS-2', 'SELF', 'Someone', now(), 'u', 'U')" \
           "INSERT INTO patient_coverage ($CCOL) VALUES (gen_random_uuid(), '$TA', '$DPT', '$PY', NULL, 'RLS-3', 'SPOUSE', NULL, now(), 'u', 'U')" \
           "UPDATE patient_coverage SET ended_at = now() WHERE id = '$CV2'"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM payer_plan) + (SELECT count(*) FROM patient_coverage); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw plans or covers"
echo "ok  coverage: plans, covers ended never edited, an ended cover unchanged, whose cover named, tenant-isolated (DEV-070)"

# DEV-071 the pre-authorisation checklist and requests: papers ticked, requests insert-only, the first is the initial one
app -q -c "BEGIN; $A; INSERT INTO preauth_document_item (id, tenant_id, payer_id, name, required, created_at, created_by) VALUES (gen_random_uuid(), '$TA', NULL, 'RLS paper', true, now(), 'u'); COMMIT;" >/dev/null || fail "could not add a checklist paper"
PDOC="$(app -At -c "BEGIN; $A; INSERT INTO preauth_document (id, tenant_id, preauth_id, ordinal, name, required) VALUES (gen_random_uuid(), '$TA', '$PA', 1, 'RLS paper', true) RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PDOC" ] || fail "could not copy a paper to a stay"
app -q -c "BEGIN; $A; UPDATE preauth_document SET received_at = now(), received_by = 'u', received_name = 'U' WHERE id = '$PDOC'; COMMIT;" >/dev/null || fail "could not tick a paper"
PDOC2="$(app -At -c "BEGIN; $A; INSERT INTO preauth_document (id, tenant_id, preauth_id, ordinal, name, required) VALUES (gen_random_uuid(), '$TA', '$PA', 2, 'RLS second paper', true) RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
RCOL="id, tenant_id, preauth_id, seq, kind, requested_paise, submitted_at, submitted_by, submitted_name"
app -q -c "BEGIN; $A; INSERT INTO preauth_request ($RCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 1, 'INITIAL', 600000, now(), 'u', 'U'); COMMIT;" >/dev/null || fail "could not send a request"
for sql in "UPDATE preauth_document SET name = 'X'" "DELETE FROM preauth_document" "UPDATE preauth_document SET received_at = now() WHERE id = '$PDOC2'" \
           "UPDATE preauth_document_item SET name = 'X'" "DELETE FROM preauth_document_item" \
           "UPDATE preauth_request SET requested_paise = 100" "DELETE FROM preauth_request" \
           "INSERT INTO preauth_request ($RCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 2, 'INITIAL', 600000, now(), 'u', 'U')" \
           "INSERT INTO preauth_request ($RCOL) VALUES (gen_random_uuid(), '$TA', '$PA', 2, 'ENHANCEMENT', 600050, now(), 'u', 'U')" \
           "UPDATE preauth_decision SET request_id = NULL"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM preauth_document_item) + (SELECT count(*) FROM preauth_document) + (SELECT count(*) FROM preauth_request); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw pre-authorisation papers or requests"
echo "ok  pre-authorisation workflow: checklist papers ticked, requests insert-only and in whole rupees, the first the initial one, tenant-isolated (DEV-071)"

# DEV-073 claims: claims, their events, deductions and papers are insert-only; a query has a deadline, a rejection a
# reason, an answer answers once; what moves to the patient is a billing row, the bill unchanged
CL="$(app -At -c "BEGIN; $A; INSERT INTO claim (id, tenant_id, facility_id, bill_id, admission_id, patient_id, payer_id, claimed_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$FB', '$AD', '$DPT', '$PY', 400000, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$CL" ] || fail "could not make a claim"
ECOL="id, tenant_id, claim_id, seq, kind, occurred_on, recorded_at, recorded_by, recorded_name"
CQ="$(app -At -c "BEGIN; $A; INSERT INTO claim_event ($ECOL, due_on, text) VALUES (gen_random_uuid(), '$TA', '$CL', 1, 'QUERY', current_date, now(), 'u', 'U', current_date + 3, 'Papers?') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$CQ" ] || fail "could not record a query"
app -q -c "BEGIN; $A; INSERT INTO claim_event ($ECOL, answers, text) VALUES (gen_random_uuid(), '$TA', '$CL', 2, 'QUERY_ANSWERED', current_date, now(), 'u', 'U', '$CQ', 'Sent'); COMMIT;" >/dev/null || fail "could not answer a query"
CS="$(app -At -c "BEGIN; $A; INSERT INTO claim_event ($ECOL, amount_paise) VALUES (gen_random_uuid(), '$TA', '$CL', 3, 'SETTLED', current_date, now(), 'u', 'U', 300000) RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
app -q -c "BEGIN; $A; INSERT INTO claim_deduction (id, tenant_id, event_id, reason, amount_paise) VALUES (gen_random_uuid(), '$TA', '$CS', 'TDS', 10000); COMMIT;" >/dev/null || fail "could not add a deduction"
CT="$(app -At -c "BEGIN; $A; INSERT INTO claim_event ($ECOL, amount_paise) VALUES (gen_random_uuid(), '$TA', '$CL', 4, 'TO_PATIENT', current_date, now(), 'u', 'U', 5000) RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
app -q -c "BEGIN; $A; INSERT INTO bill_payer_shortfall (id, tenant_id, bill_id, claim_event_id, amount_paise, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FB', '$CT', 5000, now(), 'u'); COMMIT;" >/dev/null || fail "could not move an amount to the patient"
app -q -c "BEGIN; $A; INSERT INTO claim_document (id, tenant_id, claim_id, upload_id, name, content_type, file, file_name, sha256, uploaded_at, uploaded_by, uploaded_name) VALUES (gen_random_uuid(), '$TA', '$CL', 'up-rls-0001', 'Summary', 'application/pdf', '\x255044462d', 's.pdf', 'x', now(), 'u', 'U'); COMMIT;" >/dev/null || fail "could not keep a claim paper"
for sql in "UPDATE claim SET claimed_paise = 1" "DELETE FROM claim" "UPDATE claim_event SET amount_paise = 1" "DELETE FROM claim_event" \
           "UPDATE claim_deduction SET amount_paise = 1" "DELETE FROM claim_deduction" "UPDATE claim_document SET name = 'XX'" "DELETE FROM claim_document" \
           "UPDATE bill_payer_shortfall SET amount_paise = 1" "DELETE FROM bill_payer_shortfall" "SELECT id FROM claim FOR UPDATE" \
           "INSERT INTO claim_event ($ECOL) VALUES (gen_random_uuid(), '$TA', '$CL', 5, 'QUERY', current_date, now(), 'u', 'U')" \
           "INSERT INTO claim_event ($ECOL) VALUES (gen_random_uuid(), '$TA', '$CL', 5, 'REJECTED', current_date, now(), 'u', 'U')" \
           "INSERT INTO claim_event ($ECOL, answers, text) VALUES (gen_random_uuid(), '$TA', '$CL', 5, 'QUERY_ANSWERED', current_date, now(), 'u', 'U', '$CQ', 'Again')" \
           "INSERT INTO claim_event ($ECOL, amount_paise) VALUES (gen_random_uuid(), '$TA', '$CL', 3, 'SETTLED', current_date, now(), 'u', 'U', 1)" \
           "INSERT INTO claim (id, tenant_id, facility_id, bill_id, admission_id, patient_id, payer_id, claimed_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$FB', '$AD', '$DPT', '$PY', 400000, now(), 'u', 'U')" \
           "INSERT INTO bill_payer_shortfall (id, tenant_id, bill_id, claim_event_id, amount_paise, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FB', '$CT', 5000, now(), 'u')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM claim) + (SELECT count(*) FROM claim_event) + (SELECT count(*) FROM claim_deduction) + (SELECT count(*) FROM claim_document) + (SELECT count(*) FROM bill_payer_shortfall) + (SELECT count(*) FROM claims_setting); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw claims"
echo "ok  claims: claims, events, deductions, papers and shortfalls insert-only; a query has a deadline, a rejection a reason, an answer once; tenant-isolated (DEV-073)"

# DEV-075 payouts: rules, bases, lines and closed months are insert-only; a line never goes into a closed month
PB='00000000-0000-7000-8000-00000000c902'
PBL="$(app -At -c "BEGIN; $A; SELECT id FROM bill_line WHERE bill_id = '$PB' AND line_no = 1; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
app -q -c "BEGIN; $A; UPDATE bill_line SET doctor_id = '$DR' WHERE id = '$PBL'; COMMIT;" >/dev/null || fail "a charge line could not name its doctor"
PR="$(app -At -c "BEGIN; $A; INSERT INTO payout_rule (id, tenant_id, doctor_id, charge_kind, method, percent_bp, effective_from, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$DR', 'CONSULTATION', 'PERCENT', 6000, current_date, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$PR" ] || fail "could not add a payout rule"
PBS="$(app -At -c "BEGIN; $A; INSERT INTO payout_basis (id, tenant_id, facility_id, bill_id, bill_line_id, doctor_id, rule_id, method, full_paise, created_at) VALUES (gen_random_uuid(), '$TA', '$FA', '$PB', '$PBL', '$DR', '$PR', 'PERCENT', 18000, now()) RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
PLC="id, tenant_id, facility_id, doctor_id, bill_id, basis_id, month, amount_paise, received_paise, payable_paise, created_at"
app -q -c "BEGIN; $A; INSERT INTO payout_line ($PLC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', '$PB', '$PBS', DATE '2026-01-01', 9000, 15000, 30000, now()); COMMIT;" >/dev/null || fail "could not write a payout line"
app -q -c "BEGIN; $A; INSERT INTO payout_month (tenant_id, facility_id, month, total_paise, closed_at, closed_by, closed_name) VALUES ('$TA', '$FA', DATE '2026-01-01', 9000, now(), 'o', 'O'); COMMIT;" >/dev/null || fail "could not close a payout month"
for sql in "UPDATE payout_rule SET percent_bp = 1" "DELETE FROM payout_rule" "UPDATE payout_basis SET full_paise = 1" "DELETE FROM payout_basis" \
           "UPDATE payout_line SET amount_paise = 1" "DELETE FROM payout_line" "UPDATE payout_month SET total_paise = 1" "DELETE FROM payout_month" \
           "INSERT INTO payout_line ($PLC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', '$PB', '$PBS', DATE '2026-01-01', -9000, 0, 30000, now())" \
           "INSERT INTO payout_line ($PLC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', '$PB', '$PBS', DATE '2026-02-03', 1, 0, 30000, now())" \
           "INSERT INTO payout_line ($PLC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', '$PB', '$PBS', DATE '2026-02-01', 0, 0, 30000, now())" \
           "INSERT INTO payout_basis (id, tenant_id, facility_id, bill_id, bill_line_id, doctor_id, method, full_paise, created_at) VALUES (gen_random_uuid(), '$TA', '$FA', '$PB', '$PBL', '$DR', 'NONE', 0, now())" \
           "INSERT INTO payout_rule (id, tenant_id, doctor_id, charge_kind, method, effective_from, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$DR', 'CONSULTATION', 'PERCENT', current_date + 1, now(), 'u', 'U')" \
           "INSERT INTO payout_rule (id, tenant_id, doctor_id, charge_kind, method, percent_bp, effective_from, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$DR', 'CONSULTATION', 'PERCENT', 5000, current_date, now(), 'u', 'U')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; $A; INSERT INTO payout_line ($PLC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', '$PB', '$PBS', DATE '2026-02-01', -9000, 0, 30000, now()); COMMIT;" >/dev/null || fail "a reversal could not go in the next month"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM payout_rule) + (SELECT count(*) FROM payout_basis) + (SELECT count(*) FROM payout_line) + (SELECT count(*) FROM payout_month); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw payouts"
echo "ok  payouts: rules, bases, lines and closed months insert-only; nothing written into a closed month; tenant-isolated (DEV-075)"

# DEV-076 statements: one per doctor and month, insert-only, the sums agree; doctors' PAN and the TDS settings change in place
app -q -c "BEGIN; $A; INSERT INTO payout_doctor (tenant_id, doctor_id, engagement, pan, updated_at, updated_by) VALUES ('$TA', '$DR', 'VISITING', 'ABCDE1234F', now(), 'u');
  UPDATE payout_doctor SET engagement = 'EMPLOYEE', version = version + 1 WHERE doctor_id = '$DR';
  INSERT INTO payout_setting (tenant_id, tds_rate_bp, no_pan_rate_bp, threshold_paise, updated_at, updated_by) VALUES ('$TA', 1000, 2000, 5000000, now(), 'u');
  UPDATE payout_setting SET threshold_paise = 3000000; COMMIT;" >/dev/null || fail "could not keep a doctor's PAN or the TDS settings"
STC="id, tenant_id, facility_id, doctor_id, month, tax_year_start, engagement, pan, lines, earned_paise, year_earned_paise, tds_rate_bp, threshold_paise, tds_paise, year_tds_paise, carried_in_paise, payable_paise, carried_out_paise, created_at, created_by, created_name"
app -q -c "BEGIN; $A; INSERT INTO payout_statement ($STC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', DATE '2026-01-01', DATE '2025-04-01', 'VISITING', 'ABCDE1234F', 1, 9000, 9000, 1000, 5000000, 0, 0, 0, 9000, 0, now(), 'o', 'O'); COMMIT;" >/dev/null || fail "could not write a statement"
for sql in "UPDATE payout_statement SET tds_paise = 1" "DELETE FROM payout_statement" "DELETE FROM payout_doctor" "DELETE FROM payout_setting" \
           "UPDATE payout_doctor SET pan = 'abcde1234f'" \
           "INSERT INTO payout_statement ($STC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', DATE '2026-01-01', DATE '2025-04-01', 'VISITING', NULL, 1, 9000, 9000, 1000, 5000000, 0, 0, 0, 9000, 0, now(), 'o', 'O')" \
           "INSERT INTO payout_statement ($STC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', DATE '2026-02-01', DATE '2025-04-01', 'VISITING', NULL, 1, 9000, 9000, 1000, 5000000, 0, 0, 0, 8000, 0, now(), 'o', 'O')" \
           "INSERT INTO payout_statement ($STC) VALUES (gen_random_uuid(), '$TA', '$FA', '$DR', DATE '2026-03-01', DATE '2025-05-01', 'VISITING', NULL, 1, 9000, 9000, 1000, 5000000, 0, 0, 0, 9000, 0, now(), 'o', 'O')" \
           "INSERT INTO payout_setting (tenant_id, tds_rate_bp, no_pan_rate_bp, threshold_paise, updated_at, updated_by) VALUES ('$TA', 1000, 2000, 1, now(), 'u')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM payout_doctor) + (SELECT count(*) FROM payout_setting) + (SELECT count(*) FROM payout_statement); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw payout statements"
echo "ok  payout statements: one per doctor and month, insert-only, sums agree; PAN checked; tenant-isolated (DEV-076)"

# DEV-077 roster: shifts, duties and swaps; a duty's times never change, it is only cancelled; the swap's decider is someone else
STF="$(app -At -c "BEGIN; $A; INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', 'rls-nurse', 'rls.nurse', 'RLS Nurse', '+919800000077', ARRAY['nurse'], ARRAY['$FA'::uuid], 'ACTIVE', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
STF2="$(app -At -c "BEGIN; $A; INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', 'rls-nurse2', 'rls.nurse2', 'RLS Nurse Two', '+919800000078', ARRAY['nurse'], ARRAY['$FA'::uuid], 'ACTIVE', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
SH="$(app -At -c "BEGIN; $A; INSERT INTO shift_template (id, tenant_id, facility_id, code, name, starts_at, ends_at, break_minutes, created_at, created_by) VALUES (gen_random_uuid(), '$TA', '$FA', 'N', 'Night', '22:00', '07:00', 60, now(), 'u') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
RE="$(app -At -c "BEGIN; $A; INSERT INTO roster_entry (id, tenant_id, facility_id, staff_id, duty_date, shift_id, starts_at, ends_at, break_minutes, source, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', DATE '2030-01-05', '$SH', TIMESTAMPTZ '2030-01-05 22:00+05:30', TIMESTAMPTZ '2030-01-06 07:00+05:30', 60, 'PLAN', 'ON', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$STF" ] && [ -n "$STF2" ] && [ -n "$SH" ] && [ -n "$RE" ] || fail "could not plan a duty"
SW="$(app -At -c "BEGIN; $A; INSERT INTO shift_swap (id, tenant_id, facility_id, from_entry_id, from_staff_id, to_staff_id, reason, status, asked_at, asked_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$RE', '$STF', '$STF2', 'Exam', 'ASKED', now(), 'rls-nurse') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$SW" ] || fail "could not ask a swap"
for sql in "DELETE FROM roster_entry" "DELETE FROM shift_swap" "DELETE FROM shift_template" "UPDATE roster_entry SET starts_at = now()" "UPDATE roster_entry SET staff_id = '$STF2'" \
           "UPDATE shift_swap SET to_staff_id = '$STF'" "UPDATE shift_swap SET status = 'APPROVED', decided_at = now(), decided_by = 'rls-nurse' WHERE id = '$SW'" \
           "INSERT INTO shift_swap (id, tenant_id, facility_id, from_entry_id, from_staff_id, to_staff_id, reason, status, asked_at, asked_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$RE', '$STF', '$STF2', 'Again', 'ASKED', now(), 'rls-nurse')" \
           "INSERT INTO shift_swap (id, tenant_id, facility_id, from_entry_id, from_staff_id, to_staff_id, reason, status, asked_at, asked_by) VALUES (gen_random_uuid(), '$TA', '$FA', '$RE', '$STF', '$STF', 'Self', 'DECLINED', now(), 'rls-nurse')" \
           "INSERT INTO roster_entry (id, tenant_id, facility_id, staff_id, duty_date, shift_id, starts_at, ends_at, break_minutes, source, status, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', DATE '2030-01-07', '$SH', TIMESTAMPTZ '2030-01-07 22:00+05:30', TIMESTAMPTZ '2030-01-09 07:00+05:30', 60, 'PLAN', 'ON', now(), 'u', 'U')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; $A; UPDATE roster_entry SET status = 'CANCELLED', cancelled_at = now(), cancelled_by = 'u', cancel_reason = 'Not needed' WHERE id = '$RE'; COMMIT;" >/dev/null || fail "a duty could not be cancelled"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM shift_template) + (SELECT count(*) FROM roster_entry) + (SELECT count(*) FROM shift_swap); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw the roster"
echo "ok  roster: duties only cancelled, never moved; one open swap per duty, decided by someone else; tenant-isolated (DEV-077)"

# DEV-078 attendance: punches are kept (only the selfie is erased); one open day per person; confirmation needs a supervisor's name
AD="$(app -At -c "BEGIN; $A; INSERT INTO attendance_day (id, tenant_id, facility_id, staff_id, day, in_at, expected_end, status) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', DATE '2030-01-05', now(), now() + interval '8 hours', 'OPEN') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$AD" ] || fail "could not check in"
PCH="id, tenant_id, facility_id, staff_id, attendance_id, kind, at, latitude, longitude, accuracy_m, distance_m, upload_id, selfie"
app -q -c "BEGIN; $A; INSERT INTO attendance_punch ($PCH) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', '$AD', 'IN', now(), 20.932, 77.7523, 10, 5, 'rlspunch01', '\xffd8ff');
  UPDATE attendance_punch SET selfie = NULL, selfie_erased_at = now() WHERE attendance_id = '$AD'; COMMIT;" >/dev/null || fail "could not punch or erase a selfie"
for sql in "DELETE FROM attendance_punch" "DELETE FROM attendance_day" "UPDATE attendance_punch SET latitude = 0" "UPDATE attendance_punch SET at = now()" "UPDATE attendance_day SET in_at = now()" \
           "INSERT INTO attendance_day (id, tenant_id, facility_id, staff_id, day, in_at, expected_end, status) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', DATE '2030-01-06', now(), now(), 'OPEN')" \
           "UPDATE attendance_day SET status = 'CONFIRMED', confirmed_at = now(), confirmed_minutes = 60 WHERE id = '$AD'" \
           "UPDATE attendance_day SET status = 'CLOSED' WHERE id = '$AD'" \
           "INSERT INTO attendance_punch ($PCH) VALUES (gen_random_uuid(), '$TA', '$FA', '$STF', '$AD', 'IN', now(), 20.932, 77.7523, 10, 5, 'rlspunch02', NULL)"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM attendance_setting) + (SELECT count(*) FROM attendance_day) + (SELECT count(*) FROM attendance_punch); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw attendance"
echo "ok  attendance: punches kept, selfies erasable, one open day per person, confirmations named; tenant-isolated (DEV-078)"

# DEV-079 payroll: salaries and payslips insert-only; one live run a month; a payslip's sums agree
SS="$(app -At -c "BEGIN; $A; INSERT INTO payroll_staff (tenant_id, staff_id, sex, joined_on, updated_at, updated_by) VALUES ('$TA', '$STF', 'FEMALE', DATE '2030-01-10', now(), 'u');
  INSERT INTO salary_structure (id, tenant_id, staff_id, effective_from, basic_paise, hra_paise, other_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$STF', DATE '2030-01-01', 1200000, 480000, 120000, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
PR2="$(app -At -c "BEGIN; $A; INSERT INTO payroll_run (id, tenant_id, month, status, proration, gross_paise, net_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', DATE '2030-01-01', 'DRAFT', 'CALENDAR', 1277419, 1165619, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$SS" ] && [ -n "$PR2" ] || fail "could not prepare a payroll"
PSC="id, tenant_id, run_id, staff_id, structure_id, days_in_month, divisor, payable_days, worked_minutes, basic_paise, hra_paise, other_paise, gross_paise, pf_paise, esi_paise, pt_paise, tds_paise, net_paise"
app -q -c "BEGIN; $A; INSERT INTO payslip ($PSC) VALUES (gen_random_uuid(), '$TA', '$PR2', '$STF', '$SS', 31, 31, 22, 0, 851613, 340645, 85161, 1277419, 102200, 9600, 0, 0, 1165619); COMMIT;" >/dev/null || fail "could not write a payslip"
for sql in "UPDATE payslip SET net_paise = 1" "DELETE FROM payslip" "UPDATE salary_structure SET basic_paise = 1" "DELETE FROM salary_structure" "DELETE FROM payroll_run" \
           "UPDATE payroll_run SET net_paise = 1" "UPDATE payroll_run SET status = 'APPROVED'" \
           "INSERT INTO payroll_run (id, tenant_id, month, status, proration, gross_paise, net_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', DATE '2030-01-01', 'DRAFT', 'CALENDAR', 0, 0, now(), 'u', 'U')" \
           "INSERT INTO payslip ($PSC) VALUES (gen_random_uuid(), '$TA', '$PR2', '$STF2', '$SS', 31, 31, 22, 0, 100, 0, 0, 100, 0, 0, 0, 0, 90)" \
           "UPDATE payroll_staff SET sex = 'X'"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "BEGIN; $A; UPDATE payroll_run SET status = 'APPROVED', decided_at = now(), decided_by = 'o', decided_name = 'O' WHERE id = '$PR2'; COMMIT;" >/dev/null || fail "a payroll could not be approved"
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM payroll_staff) + (SELECT count(*) FROM salary_structure) + (SELECT count(*) FROM payroll_run) + (SELECT count(*) FROM payslip) + (SELECT count(*) FROM payroll_setting); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw payroll"
echo "ok  payroll: salaries and payslips insert-only, one live run a month, sums agree; tenant-isolated (DEV-079)"

# DEV-080 staff licences: insert-only; a hold is lifted, never deleted, and names only a licensed role
LC="$(app -At -c "BEGIN; $A; INSERT INTO staff_licence (id, tenant_id, staff_id, kind, number, council, valid_until, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$STF', 'NURSING_COUNCIL', 'MNC-1', 'Maharashtra Nursing Council', DATE '2030-03-01', now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$LC" ] || fail "could not record a licence"
app -q -c "INSERT INTO role_hold (tenant_id, user_id, role, held, since, updated_at) VALUES ('$TA', 'rlsnurse', 'nurse', true, now(), now());" >/dev/null || fail "could not hold a role"
app -q -c "UPDATE role_hold SET held = false, since = now(), updated_at = now() WHERE user_id = 'rlsnurse';" >/dev/null || fail "could not lift a hold"
for sql in "UPDATE staff_licence SET valid_until = DATE '2040-01-01'" "DELETE FROM staff_licence" "DELETE FROM role_hold" "UPDATE role_hold SET role = 'admin'" "UPDATE role_hold SET user_id = 'x'" \
           "INSERT INTO role_hold (tenant_id, user_id, role, held, since, updated_at) VALUES ('$TA', 'rlsadmin', 'owner', true, now(), now())" \
           "INSERT INTO staff_licence (id, tenant_id, staff_id, kind, number, council, valid_until, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$STF', 'DRIVING', 'X1', 'RTO', DATE '2030-03-01', now(), 'u', 'U')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM staff_licence; COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw staff licences"
echo "ok  staff licences: insert-only, holds lifted not deleted, licensed roles only; tenant-isolated (DEV-080)"

# DEV-082 Tally: exports are a log (insert-only); settings change by version; tenant-isolated
app -q -c "BEGIN; $A; INSERT INTO tally_setting (tenant_id, ledgers, updated_at, updated_by, updated_name) VALUES ('$TA', '{}'::jsonb, now(), 'u', 'U'); COMMIT;" >/dev/null || fail "could not save Tally settings"
app -q -c "BEGIN; $A; UPDATE tally_setting SET company = 'X', version = version + 1, updated_at = now(), updated_by = 'u', updated_name = 'U'; COMMIT;" >/dev/null || fail "could not change Tally settings"
TX="$(app -At -c "BEGIN; $A; INSERT INTO tally_export (id, tenant_id, facility_id, from_date, to_date, vouchers, ledgers, sales_paise, receipts_paise, purchases_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', DATE '2030-01-01', DATE '2030-01-31', 4, 6, 30000, 30000, 0, now(), 'u', 'U') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$TX" ] || fail "could not log a Tally export"
for sql in "UPDATE tally_export SET to_date = DATE '2030-02-28'" "DELETE FROM tally_export" "DELETE FROM tally_setting" "UPDATE tally_setting SET tenant_id = tenant_id" \
           "INSERT INTO tally_export (id, tenant_id, facility_id, from_date, to_date, vouchers, ledgers, sales_paise, receipts_paise, purchases_paise, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', DATE '2030-01-01', DATE '2030-12-31', 0, 0, 0, 0, 0, now(), 'u', 'U')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM tally_setting) + (SELECT count(*) FROM tally_export); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw Tally exports"
echo "ok  Tally: exports logged insert-only, at most three months; tenant-isolated (DEV-082)"

# DEV-090 login deletion requests: kept (no delete), the number and when asked never changed; one open per login
app -q -c "INSERT INTO patient_login_deletion (id, user_id, phone, requested_at) VALUES (gen_random_uuid(), 'rls-patient', '+919800000099', now());" >/dev/null || fail "could not ask to delete a login"
for sql in "DELETE FROM patient_login_deletion" "UPDATE patient_login_deletion SET phone = '+919800000098'" "UPDATE patient_login_deletion SET requested_at = now()" \
           "INSERT INTO patient_login_deletion (id, user_id, phone, requested_at) VALUES (gen_random_uuid(), 'rls-patient', '+919800000099', now())" \
           "UPDATE patient_login_deletion SET done_at = now()"; do
  app -c "$sql" >/dev/null 2>&1 && fail "the app role could: $sql"
done
app -q -c "UPDATE patient_login_deletion SET done_at = now(), done_by = 'ops', done_name = 'Ops' WHERE user_id = 'rls-patient';" >/dev/null || fail "could not mark a deletion done"
echo "ok  login deletion requests: kept, the number and time never changed, one open per login (DEV-090)"

# DEV-091 refills: the request and its steps are insert-only and tenant-isolated
RXID='00000000-0000-7000-8000-00000000f002'
if [ -n "$RXID" ]; then
  RF="$(app -At -c "BEGIN; $A; INSERT INTO refill_request (id, tenant_id, facility_id, patient_id, prescription_id, version, phone, requested_at, requested_by)
        SELECT gen_random_uuid(), tenant_id, facility_id, patient_id, id, 1, '+919800000097', now(), 'patient:x' FROM prescription WHERE id = '$RXID' RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
  [ -n "$RF" ] || fail "could not ask for a refill"
  app -q -c "BEGIN; $A; INSERT INTO refill_event (id, tenant_id, refill_id, seq, kind, at, by_id, by_name) VALUES (gen_random_uuid(), '$TA', '$RF', 1, 'APPROVED', now(), 'd', 'D'); COMMIT;" >/dev/null || fail "could not approve a refill"
  for sql in "UPDATE refill_request SET version = 2" "DELETE FROM refill_request" "UPDATE refill_event SET kind = 'READY'" "DELETE FROM refill_event" \
             "INSERT INTO refill_event (id, tenant_id, refill_id, seq, kind, at, by_id, by_name) VALUES (gen_random_uuid(), '$TA', '$RF', 1, 'READY', now(), 'd', 'D')" \
             "INSERT INTO refill_event (id, tenant_id, refill_id, seq, kind, at, by_id, by_name) VALUES (gen_random_uuid(), '$TA', '$RF', 2, 'DECLINED', now(), 'd', 'D')"; do
    app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
  done
  got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM refill_request) + (SELECT count(*) FROM refill_event); COMMIT;" | grep -E '^[0-9]+$')"
  [ "$got" = "0" ] || fail "another hospital saw refills"
  echo "ok  refills: request and steps insert-only, one step per number, a decline needs its reason; tenant-isolated (DEV-091)"
else
  fail "no prescription in the seed to try a refill on"
fi

# DEV-092 home readings: insert-only, removal by a second row, numbers checked; tenant-isolated
HR="$(app -At -c "BEGIN; $A; INSERT INTO home_reading (id, tenant_id, patient_id, kind, systolic, diastolic, measured_at, entered_at, entered_by)
      SELECT gen_random_uuid(), tenant_id, patient_id, 'BP', 150, 96, now(), now(), 'patient:x' FROM prescription WHERE id = '00000000-0000-7000-8000-00000000f002' RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$HR" ] || fail "could not log a home reading"
app -q -c "BEGIN; $A; INSERT INTO home_reading_removed (reading_id, tenant_id, removed_at, removed_by) VALUES ('$HR', '$TA', now(), 'patient:x'); COMMIT;" >/dev/null || fail "could not remove a home reading"
for sql in "UPDATE home_reading SET systolic = 120" "DELETE FROM home_reading" "DELETE FROM home_reading_removed" \
           "INSERT INTO home_reading (id, tenant_id, patient_id, kind, systolic, diastolic, measured_at, entered_at, entered_by) SELECT gen_random_uuid(), tenant_id, patient_id, 'BP', 80, 90, now(), now(), 'x' FROM home_reading WHERE id = '$HR'" \
           "INSERT INTO home_reading (id, tenant_id, patient_id, kind, glucose_mg_dl, measured_at, entered_at, entered_by) SELECT gen_random_uuid(), tenant_id, patient_id, 'SUGAR', 110, now(), now(), 'x' FROM home_reading WHERE id = '$HR'"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM home_reading) + (SELECT count(*) FROM home_reading_removed); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw home readings"
echo "ok  home readings: insert-only, removed by a second row, numbers checked; tenant-isolated (DEV-092)"

# DEV-095 teleconsultations: the start and the record are insert-only; consent is explicit unless the patient started it
DOCID="$(app -At -c "BEGIN; $A; INSERT INTO doctor (id, tenant_id, full_name, specialty, registration_number) VALUES (gen_random_uuid(), '$TA', 'Dr. Tele', 'Medicine', 'MMC 1') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
PTID="$(app -At -c "BEGIN; $A; SELECT patient_id FROM prescription WHERE id = '00000000-0000-7000-8000-00000000f002'; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
TCC="id, tenant_id, facility_id, patient_id, doctor_id, doctor_name, doctor_registration, mode, initiated_by, first_consult, identity_method, consent, started_at, started_by"
TC="$(app -At -c "BEGIN; $A; INSERT INTO teleconsult ($TCC) VALUES (gen_random_uuid(), '$TA', '$FA', '$PTID', '$DOCID', 'Dr. Tele', 'MMC 1', 'VIDEO', 'DOCTOR', false, 'KNOWN_PATIENT', 'EXPLICIT', now(), 'd') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$TC" ] || fail "could not start a teleconsultation"
app -q -c "BEGIN; $A; INSERT INTO teleconsult_end (teleconsult_id, tenant_id, ended_at, advice, outcome, ended_by) VALUES ('$TC', '$TA', now(), 'Rest', 'ADVICE_GIVEN', 'd'); COMMIT;" >/dev/null || fail "could not save a teleconsultation record"
for sql in "UPDATE teleconsult SET consent = 'IMPLIED'" "DELETE FROM teleconsult_end" "UPDATE teleconsult_end SET advice = 'x'" "DELETE FROM teleconsult" \
           "INSERT INTO teleconsult ($TCC) VALUES (gen_random_uuid(), '$TA', '$FA', '$PTID', '$DOCID', 'Dr. Tele', 'MMC 1', 'VIDEO', 'DOCTOR', false, 'KNOWN_PATIENT', 'IMPLIED', now(), 'd')" \
           "INSERT INTO teleconsult_end (teleconsult_id, tenant_id, ended_at, advice, outcome, ended_by) VALUES ('$TC', '$TA', now(), 'Again', 'ADVICE_GIVEN', 'd')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM teleconsult) + (SELECT count(*) FROM teleconsult_end); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw teleconsultations"
echo "ok  teleconsultations: start and record insert-only, explicit consent unless the patient started it; tenant-isolated (DEV-095)"

# DEV-096 lab analysers: keys only as SHA-256; messages and specimens kept as received; tenant-isolated
AN="$(app -At -c "BEGIN; $A; INSERT INTO lab_analyser (id, tenant_id, facility_id, name, model, protocol, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'Haem', 'Mindray BC-5150', 'HL7', now(), 'a', 'A') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
[ -n "$AN" ] || fail "could not add an analyser"
app -c "INSERT INTO lab_analyser_key (key_hash, tenant_id, analyser_id) VALUES ('an_plain_key', '$TA', '$AN');" >/dev/null 2>&1 && fail "a key stored in the clear"
app -q -c "INSERT INTO lab_analyser_key (key_hash, tenant_id, analyser_id) VALUES ('$(printf an_key | sha256sum | cut -c1-64)', '$TA', '$AN');" >/dev/null || fail "could not store a key's hash"
MSG="$(app -At -c "BEGIN; $A; INSERT INTO lab_analyser_message (id, tenant_id, analyser_id, received_at, raw) VALUES (gen_random_uuid(), '$TA', '$AN', now(), 'MSH|x') RETURNING id; COMMIT;" | grep -E '^[0-9a-f-]{36}$')"
for sql in "UPDATE lab_analyser_message SET raw = 'y'" "DELETE FROM lab_analyser_message" "UPDATE lab_analyser SET protocol = 'ASTM'" "DELETE FROM lab_analyser_key" "UPDATE lab_analyser_key SET key_hash = key_hash" \
           "INSERT INTO lab_analyser (id, tenant_id, facility_id, name, model, protocol, created_at, created_by, created_name) VALUES (gen_random_uuid(), '$TA', '$FA', 'X', 'Model', 'SERIAL', now(), 'a', 'A')"; do
  app -c "BEGIN; $A; $sql; COMMIT;" >/dev/null 2>&1 && fail "the app role could: $sql"
done
got="$(app -At -c "BEGIN; SET LOCAL app.tenant_id='00000000-0000-7000-8000-00000000000b'; SELECT (SELECT count(*) FROM lab_analyser) + (SELECT count(*) FROM lab_analyser_message); COMMIT;" | grep -E '^[0-9]+$')"
[ "$got" = "0" ] || fail "another hospital saw lab analysers"
echo "ok  lab analysers: keys only as SHA-256, messages kept as received; tenant-isolated (DEV-096)"
