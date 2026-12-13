-- ---
-- title: V2 다중 테넌트 행 단위 보안 정책 및 애플리케이션 역할 마이그레이션
-- description: '비슈퍼유저 애플리케이션 역할(settlebook_app)과 fail-closed 테넌트 식별 함수, 10개 테넌트 테이블의 행 단위 보안(Row-Level Security) 강제 정책을 설정한다.'
-- authors: [coralstay]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-13'
-- updated_date: '2026-12-13'
-- ---
-- [왜] 애플리케이션 쿼리에서 tenant_id 조건이 누락되더라도 타 고객사 데이터가 유출되지 않도록
--   PostgreSQL 엔진 내부에서 테넌트 격리를 강제하기 위해 행 단위 보안(Row-Level Security)을 도입한다.
-- [동작] NOSUPERUSER·NOBYPASSRLS 속성의 settlebook_app 역할과 기본 권한을 보장하고,
--   트랜잭션 지역 변수(app.current_tenant_id)를 읽는 current_app_tenant_id() 함수를 생성한 뒤
--   stores, ledger_entries 등 10개 테넌트 테이블에 ENABLE/FORCE ROW LEVEL SECURITY 정책을 부착한다.
-- [확인] Testcontainers PostgreSQL 17 환경에서 Flyway 적용, generateJooq 코드 생성,
--   M1FoundationIntegrationTest ~ M4ReconciliationAndQueryOptimizationTest 통합 테스트로
--   테넌트 간 교차 조회 차단과 세션 변수 미설정 시 fail-closed(0건 반환)를 검증했다.
-- [한계] 역할이 없을 때 사용하는 개발 기본 비밀번호('settlebook_app_dev')는 실운영에서 별도 회전이
--   필요하며, 전역 메타 테이블(tenants, users)과 V3에서 추가되는 보안 테이블에는 본 정책을 적용하지 않는다.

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
    v_raw := current_setting('app.current_tenant_id', true); -- ---- 1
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
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', v_table); -- ---- 2
        EXECUTE format(
            'CREATE POLICY tenant_isolation_%I ON %I USING (tenant_id = current_app_tenant_id()) WITH CHECK (tenant_id = current_app_tenant_id())',
            v_table, v_table
        );
    END LOOP;
END
$$;

-- ======== 노트 ========
-- 1 세션 변수 미설정 시 fail-closed(0건 반환) 처리
--   설명: current_setting(..., true)의 두 번째 인자 missing_ok=true를 지정해 app.current_tenant_id가 미설정이면 예외 대신 NULL을 반환하게 한다. 정책 조건 tenant_id = NULL은 항상 UNKNOWN이 되어 조회는 0건, 쓰기는 거부로 안전하게 닫힌다.
--   관련: JwtTenantContextFilter.java, M1FoundationIntegrationTest.java, docs/adr/0001-architecture-and-tech-stack.md
--   개념: 실패 시 차단(Fail-Closed), 트랜잭션 범위 세션 설정(SET LOCAL)
-- 2 테이블 소유자 우회 차단을 위한 FORCE ROW LEVEL SECURITY
--   설명: ENABLE ROW LEVEL SECURITY만 선언하면 테이블 소유자 역할은 정책을 우회한다. FORCE ROW LEVEL SECURITY를 함께 적용해 소유자 연결에서도 테넌트 격리가 강제되도록 잠근다.
--   관련: infra/local/postgres/01-init-roles.sql, M1FoundationIntegrationTest.java, docs/adr/0001-architecture-and-tech-stack.md
--   개념: 행 단위 보안 강제(FORCE ROW LEVEL SECURITY), 비우회 역할(NOBYPASSRLS)
