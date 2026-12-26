-- ---
-- title: V22 PostgreSQL 스케일 복합 인덱스·DEFAULT 파티션 오염 격리 가드 및 settlebook_app 역할 강화 마이그레이션
-- description: '전표·주문·아웃박스·UX 텔레메트리 커버링 복합 인덱스를 추가하고, Cloud SQL FORCE RLS에서도 동작하는 DEFAULT 파티션 오염 격리·감시 함수와 settlebook_app 최소 권한·타임아웃 기본값을 강제한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-26'
-- updated_date: '2026-12-27'
-- ---
-- [왜] ① Cloud SQL에서 생성된 settlebook_app 역할에 잔존할 수 있는 CREATEDB·CREATEROLE·cloudsqlsuperuser 권한을
--   최소 권한 원칙으로 회수·감시해야 하고, ② Tier 2 Managed Connection Pooling(6432)에서 JDBC startup options 없이도
--   역할 기본 타임아웃을 강제해야 하며, ③ Cloud SQL 비슈퍼유저(FORCE RLS) 환경에서 DEFAULT 파티션 감시와
--   월별 파티션 자동 생성이 RLS에 가려지거나 23514 예외로 연쇄 중단되지 않도록 해야 한다.
-- [동작] S05/S06 전진 추가 전용 규칙을 준수해 settlebook_app 권한 축소·역할 기본 타임아웃 설정,
--   4종 복합·커버링 인덱스 생성, *_default RLS 내부 감사 허용 정책 및 EXCEPTION WHEN check_violation 서브트랜잭션
--   기반 ensure_monthly_partitions/ensure_upcoming_monthly_partitions, count_default_partition_rows(),
--   is_app_role_overprivileged() 함수를 추가한다.
-- [확인] InfrastructureAndScaleCycle3IntegrationTest, ProductionResilienceIntegrationTest, make sql-guard로 검증한다.
-- [한계] 이미 DEFAULT 파티션에 적재된 과거 오염 월의 물리적 행 이관은 운영 점검 창에서 별도 분할 절차가 필요하다.

-- 1. Enforce least-privilege attributes & pooler-safe baseline timeouts on settlebook_app
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        BEGIN
            ALTER ROLE settlebook_app NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
            ALTER ROLE settlebook_app SET statement_timeout = '15000';
            ALTER ROLE settlebook_app SET lock_timeout = '5000';
            ALTER ROLE settlebook_app SET idle_in_transaction_session_timeout = '30000';
        EXCEPTION
            WHEN insufficient_privilege THEN
                RAISE WARNING 'Skipping ALTER ROLE settlebook_app due to managed PostgreSQL privilege boundary';
        END;

        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cloudsqlsuperuser') THEN
            BEGIN
                REVOKE cloudsqlsuperuser FROM settlebook_app;
            EXCEPTION
                WHEN insufficient_privilege THEN
                    RAISE WARNING 'Skipping REVOKE cloudsqlsuperuser FROM settlebook_app due to privilege boundary';
            END;
        END IF;
    END IF;
END
$$;

-- 2. Scale composite & covering indexes aligned with tenant_id leading RLS predicates
CREATE INDEX IF NOT EXISTS idx_accounting_vouchers_tenant_date_status
    ON accounting_vouchers (tenant_id, business_date, status);

CREATE INDEX IF NOT EXISTS idx_normalized_orders_tenant_date_status
    ON normalized_orders (tenant_id, business_date, order_status);

CREATE INDEX IF NOT EXISTS idx_outbox_tenant_agg_status
    ON outbox_events (tenant_id, aggregate_id, status);

CREATE INDEX IF NOT EXISTS idx_ux_telemetry_tenant_exp_created_session
    ON ux_telemetry_events (tenant_id, experiment_key, created_at, session_id)
    INCLUDE (experiment_variant, event_type);

-- 3. Allow owner SECURITY DEFINER audit monitor to count *_default rows even under Cloud SQL FORCE RLS
DO $$
DECLARE
    v_default_table TEXT;
    v_default_tables TEXT[] := ARRAY[
        'raw_delivery_events_default',
        'ledger_entries_default',
        'ledger_lines_default'
    ];
BEGIN
    FOREACH v_default_table IN ARRAY v_default_tables LOOP
        EXECUTE format('DROP POLICY IF EXISTS tenant_isolation_policy ON %I', v_default_table);
        EXECUTE format(
            'CREATE POLICY tenant_isolation_policy ON %I '
            'USING (tenant_id = current_app_tenant_id() '
            '  OR (CURRENT_USER <> ''settlebook_app'' AND current_setting(''app.internal_partition_audit'', true) = ''true'')) '
            'WITH CHECK (tenant_id = current_app_tenant_id())',
            v_default_table
        );
    END LOOP;
END
$$;

-- 4. Harden ensure_monthly_partitions() with an atomic subtransaction catching check_violation (23514)
--    so BOTH Cloud SQL FORCE RLS and concurrent TOCTOU inserts into *_default never abort subsequent months.
CREATE OR REPLACE FUNCTION ensure_monthly_partitions(p_month_start DATE)
RETURNS VOID
LANGUAGE plpgsql
AS $$
DECLARE
    v_start     DATE := date_trunc('month', p_month_start)::DATE;
    v_end       DATE := (date_trunc('month', p_month_start) + INTERVAL '1 month')::DATE;
    v_suffix    TEXT := to_char(v_start, 'YYYY_MM');
    v_raw_tbl   TEXT := 'raw_delivery_events_' || v_suffix;
    v_entry_tbl TEXT := 'ledger_entries_' || v_suffix;
    v_line_tbl  TEXT := 'ledger_lines_' || v_suffix;
    v_trig_name TEXT := 'trg_verify_balance_' || v_suffix;
BEGIN
    BEGIN
        EXECUTE format(
            'CREATE TABLE IF NOT EXISTS %I PARTITION OF raw_delivery_events FOR VALUES FROM (%L) TO (%L)',
            v_raw_tbl, v_start, v_end
        );
        EXECUTE format(
            'CREATE TABLE IF NOT EXISTS %I PARTITION OF ledger_entries FOR VALUES FROM (%L) TO (%L)',
            v_entry_tbl, v_start, v_end
        );
        EXECUTE format(
            'CREATE TABLE IF NOT EXISTS %I PARTITION OF ledger_lines FOR VALUES FROM (%L) TO (%L)',
            v_line_tbl, v_start, v_end
        );
    EXCEPTION
        WHEN check_violation THEN
            RAISE WARNING 'DEFAULT partition already contains rows for month [% .. %); skipping % to keep subsequent monthly partitions unblocked',
                v_start, v_end, v_suffix;
            RETURN;
    END;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_trigger t
          JOIN pg_class c ON c.oid = t.tgrelid
         WHERE t.tgname = v_trig_name
           AND c.relname = v_line_tbl
    ) THEN
        EXECUTE format(
            'CREATE CONSTRAINT TRIGGER %I AFTER INSERT OR UPDATE OR DELETE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_ledger_entry_balance()',
            v_trig_name, v_line_tbl
        );
    END IF;

    PERFORM harden_audit_child_partition(v_raw_tbl, 'raw_delivery_events');
    PERFORM harden_audit_child_partition(v_entry_tbl, 'ledger_entries');
    PERFORM harden_audit_child_partition(v_line_tbl, 'ledger_lines');
END;
$$;

-- 5. Report ONLY actually created partitions when a poisoned month is skipped by ensure_monthly_partitions()
CREATE OR REPLACE FUNCTION ensure_upcoming_monthly_partitions(
    p_reference_month DATE DEFAULT CURRENT_DATE,
    p_months_ahead    INT  DEFAULT 3
)
RETURNS TEXT[]
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_catalog
AS $$
DECLARE
    v_base_month DATE;
    v_target     DATE;
    v_suffix     TEXT;
    v_tbl        TEXT;
    v_parent     TEXT;
    v_missing    TEXT[];
    v_created    TEXT[] := ARRAY[]::TEXT[];
    v_offset     INT;
    v_parents    TEXT[] := ARRAY['raw_delivery_events', 'ledger_entries', 'ledger_lines'];
BEGIN
    IF p_reference_month IS NULL OR p_reference_month < DATE '2020-01-01' OR p_reference_month > DATE '2100-12-31' THEN
        RAISE EXCEPTION 'p_reference_month out of allowed bounds [2020-01-01, 2100-12-31]: %', p_reference_month;
    END IF;
    IF p_months_ahead IS NULL OR p_months_ahead < 1 OR p_months_ahead > 24 THEN
        RAISE EXCEPTION 'p_months_ahead out of allowed bounds [1, 24]: %', p_months_ahead;
    END IF;

    v_base_month := date_trunc('month', p_reference_month)::DATE;

    FOR v_offset IN 0..p_months_ahead LOOP
        v_target := (v_base_month + make_interval(months => v_offset))::DATE;
        v_suffix := to_char(v_target, 'YYYY_MM');
        v_missing := ARRAY[]::TEXT[];

        FOREACH v_parent IN ARRAY v_parents LOOP
            v_tbl := v_parent || '_' || v_suffix;
            IF to_regclass(format('public.%I', v_tbl)) IS NULL THEN
                v_missing := array_append(v_missing, v_tbl);
            END IF;
        END LOOP;

        PERFORM ensure_monthly_partitions(v_target);

        FOREACH v_tbl IN ARRAY v_missing LOOP
            IF to_regclass(format('public.%I', v_tbl)) IS NOT NULL THEN
                v_created := array_append(v_created, v_tbl);
            END IF;
        END LOOP;
    END LOOP;

    RETURN v_created;
END;
$$;

-- 6. SECURITY DEFINER monitor returning total rows parked in *_default (works under Cloud SQL FORCE RLS)
CREATE OR REPLACE FUNCTION count_default_partition_rows()
RETURNS BIGINT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_catalog
AS $$
DECLARE
    v_raw_count   BIGINT := 0;
    v_entry_count BIGINT := 0;
    v_line_count  BIGINT := 0;
BEGIN
    PERFORM set_config('app.internal_partition_audit', 'true', true);
    BEGIN
        SELECT COUNT(*) INTO v_raw_count FROM raw_delivery_events_default;
        SELECT COUNT(*) INTO v_entry_count FROM ledger_entries_default;
        SELECT COUNT(*) INTO v_line_count FROM ledger_lines_default;
    EXCEPTION
        WHEN OTHERS THEN
            PERFORM set_config('app.internal_partition_audit', 'false', true);
            RAISE;
    END;
    PERFORM set_config('app.internal_partition_audit', 'false', true);
    RETURN v_raw_count + v_entry_count + v_line_count;
END;
$$;

-- 7. SECURITY DEFINER privilege audit detecting whether settlebook_app still retains overprivileged attributes/roles
CREATE OR REPLACE FUNCTION is_app_role_overprivileged()
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_catalog
AS $$
DECLARE
    v_overprivileged BOOLEAN := FALSE;
BEGIN
    SELECT COALESCE(r.rolsuper OR r.rolbypassrls OR r.rolcreatedb OR r.rolcreaterole, FALSE)
      INTO v_overprivileged
      FROM pg_roles r
     WHERE r.rolname = 'settlebook_app';

    IF v_overprivileged THEN
        RETURN TRUE;
    END IF;

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cloudsqlsuperuser') THEN
        RETURN pg_has_role('settlebook_app', 'cloudsqlsuperuser', 'MEMBER');
    END IF;

    RETURN FALSE;
END;
$$;

REVOKE ALL ON FUNCTION count_default_partition_rows() FROM PUBLIC;
REVOKE ALL ON FUNCTION is_app_role_overprivileged() FROM PUBLIC;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        GRANT EXECUTE ON FUNCTION count_default_partition_rows() TO settlebook_app;
        GRANT EXECUTE ON FUNCTION is_app_role_overprivileged() TO settlebook_app;
    END IF;
END
$$;
