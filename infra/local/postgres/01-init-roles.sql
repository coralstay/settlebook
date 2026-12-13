-- Create non-superuser application role for Row-Level Security enforcement.
-- Flyway migrations run as togi_admin (schema owner), while runtime queries
-- execute as togi_app (NOSUPERUSER, NOBYPASSRLS).
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'togi_app') THEN
        CREATE ROLE togi_app LOGIN PASSWORD 'togi_app_dev' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
END
$$;

GRANT CONNECT ON DATABASE togi_settlement TO togi_app;
GRANT USAGE ON SCHEMA public TO togi_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO togi_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO togi_app;
