-- Runs once when the database is created (before Flyway).
-- amracare_owner owns the schema and runs migrations; amracare_app is what the running app uses.
-- Neither role may bypass row-level security.
CREATE ROLE amracare_owner LOGIN PASSWORD 'amracare' NOBYPASSRLS;
CREATE ROLE amracare_app   LOGIN PASSWORD 'amracare' NOBYPASSRLS;
CREATE DATABASE amracare OWNER amracare_owner;
