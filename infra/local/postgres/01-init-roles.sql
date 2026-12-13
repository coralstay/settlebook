-- Create non-superuser application role for Row-Level Security enforcement.
-- Flyway migrations run as settlebook_admin (schema owner), while runtime queries
-- execute as settlebook_app (NOSUPERUSER, NOBYPASSRLS).
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        CREATE ROLE settlebook_app LOGIN PASSWORD 'settlebook_app_dev' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
END
$$;

GRANT CONNECT ON DATABASE settlebook_settlement TO settlebook_app;
GRANT USAGE ON SCHEMA public TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO settlebook_app;
