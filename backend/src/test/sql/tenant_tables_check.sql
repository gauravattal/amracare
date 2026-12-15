-- Row-level security on tenant tables added after V1 (one row as hospital A; hospital B must see none).
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO notification_message (id, tenant_id, phone, template_code, language, category, status)
  VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '+919822041112', 'otp.login', 'en', 'otp', 'queued');
INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, method, path, state)
  VALUES ('00000000-0000-7000-8000-00000000000a', 'u1', 'key-12345678', 'h', 'POST', '/x', 'completed');
SELECT count(*) FROM notification_message;   -- expect 1
SELECT count(*) FROM idempotency_key;        -- expect 1
COMMIT;
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
SELECT count(*) FROM notification_message;   -- expect 0
SELECT count(*) FROM idempotency_key;        -- expect 0
SELECT count(*) FROM number_series_config;   -- expect 0
COMMIT;
