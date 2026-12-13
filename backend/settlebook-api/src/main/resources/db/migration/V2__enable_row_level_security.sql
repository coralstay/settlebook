-- ============================================================================
-- V2: Multi-Tenant Row-Level Security (RLS) Policies & Non-Superuser App Role
-- Enforces tenant isolation inside the PostgreSQL engine using:
--   SET LOCAL app.current_tenant_id = '<tenant-uuid>';
-- Fail-closed behavior: if app.current_tenant_id is unset/blank, 0 rows match.
-- ============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        CREATE ROLE settlebook_app LOGIN PASSWORD 'settlebook_app_dev' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO settlebook_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO settlebook_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO settlebook_app;

-- Helper returning current transaction tenant UUID (NULL when unset -> fail-closed)
CREATE OR REPLACE FUNCTION current_app_tenant_id()
RETURNS UUID
LANGUAGE plpgsql
STABLE
AS $$
DECLARE
    v_raw TEXT;
BEGIN
    v_raw := current_setting('app.current_tenant_id', true);
    IF v_raw IS NULL OR btrim(v_raw) = '' THEN
        RETURN NULL;
    END IF;
    RETURN v_raw::UUID;
END;
$$;

GRANT EXECUTE ON FUNCTION current_app_tenant_id() TO settlebook_app;

-- Enable & force RLS on every tenant-scoped table
DO $$
DECLARE
    v_table TEXT;
    v_tables TEXT[] := ARRAY[
        'stores',
        'tenant_settlement_rules',
        'raw_delivery_events',
        'normalized_orders',
        'ledger_entries',
        'ledger_lines',
        'outbox_events',
        'accounting_vouchers',
        'daily_store_settlements',
        'reconciliation_runs'
    ];
BEGIN
    FOREACH v_table IN ARRAY v_tables LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', v_table);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', v_table);
        EXECUTE format(
            'CREATE POLICY tenant_isolation_%I ON %I USING (tenant_id = current_app_tenant_id()) WITH CHECK (tenant_id = current_app_tenant_id())',
            v_table, v_table
        );
    END LOOP;
END
$$;
