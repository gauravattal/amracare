-- DEV-017 CI test environment only: the same roles as production (role dbserver), with throw-away passwords.
CREATE ROLE amracare_owner LOGIN PASSWORD 'ci-owner' NOBYPASSRLS;
CREATE ROLE amracare_app   LOGIN PASSWORD 'ci-app' NOBYPASSRLS;
CREATE ROLE keycloak       LOGIN PASSWORD 'ci-keycloak';
CREATE DATABASE amracare OWNER amracare_owner;
CREATE DATABASE keycloak OWNER keycloak;
