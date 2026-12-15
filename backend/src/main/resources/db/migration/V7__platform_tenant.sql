-- The platform tenant: AmraCare itself. Used for things that belong to no hospital, such as login codes sent to
-- patients (who sign in to the patient app, not to one hospital) and AmraCare's own operations staff.
-- Fixed id so code and Keycloak can refer to it: 00000000-0000-7000-8000-000000000001.
ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY;
INSERT INTO tenant (id, name, city) VALUES ('00000000-0000-7000-8000-000000000001', 'AmraCare platform', 'Amravati')
  ON CONFLICT (id) DO NOTHING;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
