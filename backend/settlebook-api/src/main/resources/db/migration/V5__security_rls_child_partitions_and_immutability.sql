-- ---
-- title: V5 자식 파티션 행 수준 보안 봉쇄·불변 원장 트리거·고아 헤더 차단 및 누락 인덱스 마이그레이션
-- description: '자식 파티션 직접 접근 권한 회수 및 행 수준 보안 부착, 원시·원장 테이블 UPDATE/DELETE 차단, 0행 고아 원장 헤더 커밋 차단, fail-closed 세션 함수 및 누락 인덱스를 추가한다.'
-- authors: [coralstay]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-14'
-- updated_date: '2026-12-14'
-- ---
-- [왜] PostgreSQL 선언적 파티션은 부모 테이블의 행 수준 보안을 자식 파티션에 자동 상속하지 않아 V2·V4의
--   GRANT ALL TABLES로 자식 파티션 직접 질의 시 고객사 격리가 우회될 수 있었고, 0행 원장 헤더와 사후 UPDATE/DELETE를
--   데이터베이스 커널 수준에서 봉쇄해야 했다.
-- [동작] current_app_tenant_id()를 fail-closed 예외 처리로 교체하고, 모든 기존·향후 자식 파티션에서 settlebook_app 직접
--   권한을 회수한 뒤 행 수준 보안·불변 트리거·0행 원장 차단 지연 제약 트리거를 부착하며 누락 인덱스를 생성한다.
-- [확인] ProductionResilienceIntegrationTest(자식 파티션 직접 조회 거부, 원장 UPDATE 거부, 0행 고아 원장 커밋 거부)로 검증한다.
-- [한계] 데이터베이스 슈퍼유저(settlebook_admin)는 마이그레이션·운영 점검을 위해 파티션 직접 접근 권한을 유지한다.

-- 1. Fail-closed tenant context reader (malformed UUID returns NULL instead of throwing 22P02)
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
EXCEPTION
    WHEN invalid_text_representation THEN
        RETURN NULL;
END;
$$;

-- 2. Database-enforced append-only immutability trigger for audit & double-entry tables
CREATE OR REPLACE FUNCTION prevent_immutable_audit_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Append-only audit table % cannot be mutated via %; post a REVERSAL entry instead',
        TG_TABLE_NAME, TG_OP
        USING ERRCODE = '23514';
END;
$$;

-- 3. Deferred constraint trigger rejecting orphan ledger_entries headers with fewer than 2 ledger_lines
CREATE OR REPLACE FUNCTION verify_ledger_entry_has_lines()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_line_count INTEGER;
BEGIN
    SELECT COUNT(*)
      INTO v_line_count
      FROM ledger_lines
     WHERE ledger_entry_id = NEW.id
       AND business_date = NEW.business_date;

    IF v_line_count < 2 THEN
        RAISE EXCEPTION 'Ledger entry % (%) must have at least 2 balanced ledger_lines at COMMIT, got %',
            NEW.id, NEW.business_date, v_line_count
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

-- 4. Helper hardening a single child partition (revoke direct app DML, attach RLS + immutability + header-line check)
CREATE OR REPLACE FUNCTION harden_audit_child_partition(p_child_table TEXT, p_parent_table TEXT)
RETURNS VOID
LANGUAGE plpgsql
AS $$
DECLARE
    v_imm_trig  TEXT := 'trg_immutable_' || p_child_table;
    v_line_trig TEXT := 'trg_has_lines_' || p_child_table;
BEGIN
    EXECUTE format('REVOKE ALL ON TABLE %I FROM settlebook_app', p_child_table); -- ---- 1
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', p_child_table);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', p_child_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_isolation_policy ON %I', p_child_table);
    EXECUTE format(
        'CREATE POLICY tenant_isolation_policy ON %I USING (tenant_id = current_app_tenant_id()) WITH CHECK (tenant_id = current_app_tenant_id())',
        p_child_table
    );

    IF NOT EXISTS (
        SELECT 1
          FROM pg_trigger t
          JOIN pg_class c ON c.oid = t.tgrelid
         WHERE t.tgname = v_imm_trig
           AND c.relname = p_child_table
    ) THEN
        EXECUTE format(
            'CREATE TRIGGER %I BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation()',
            v_imm_trig, p_child_table
        );
    END IF;

    IF p_parent_table = 'ledger_entries' AND NOT EXISTS (
        SELECT 1
          FROM pg_trigger t
          JOIN pg_class c ON c.oid = t.tgrelid
         WHERE t.tgname = v_line_trig
           AND c.relname = p_child_table
    ) THEN
        EXECUTE format(
            'CREATE CONSTRAINT TRIGGER %I AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_ledger_entry_has_lines()',
            v_line_trig, p_child_table
        );
    END IF;
END;
$$;

-- 5. Apply hardening to ALL existing child partitions (2026-01..2029-12 and *_default)
DO $$
DECLARE
    v_rec RECORD;
BEGIN
    FOR v_rec IN
        SELECT c.relname AS child_name, p.relname AS parent_name
          FROM pg_inherits i
          JOIN pg_class c ON c.oid = i.inhrelid
          JOIN pg_class p ON p.oid = i.inhparent
          JOIN pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
           AND p.relname IN ('raw_delivery_events', 'ledger_entries', 'ledger_lines')
    LOOP
        PERFORM harden_audit_child_partition(v_rec.child_name, v_rec.parent_name);
    END LOOP;
END;
$$;

-- 6. Update ensure_monthly_partitions() so every future partition is automatically hardened on creation
CREATE OR REPLACE FUNCTION ensure_monthly_partitions(p_month_start DATE)
RETURNS VOID
LANGUAGE plpgsql
AS $$
DECLARE
    v_start      DATE := date_trunc('month', p_month_start)::DATE;
    v_end        DATE := (date_trunc('month', p_month_start) + INTERVAL '1 month')::DATE;
    v_suffix     TEXT := to_char(v_start, 'YYYY_MM');
    v_raw_tbl    TEXT := 'raw_delivery_events_' || v_suffix;
    v_entry_tbl  TEXT := 'ledger_entries_' || v_suffix;
    v_line_tbl   TEXT := 'ledger_lines_' || v_suffix;
    v_trig_name  TEXT := 'trg_verify_balance_' || v_suffix;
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

-- 7. Remove redundant V1 outbox index & add missing indexes for voucher listing/replay and refresh token cleanup
DROP INDEX IF EXISTS idx_outbox_pending_poll;

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_revoked_at
    ON refresh_tokens (revoked_at)
    WHERE revoked_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_accounting_vouchers_tenant_status_created
    ON accounting_vouchers (tenant_id, status, created_at);

-- ======== 노트 ========
-- 1 자식 파티션 직접 접근 권한 회수
--   설명: PostgreSQL 선언적 파티션 쿼리는 부모 테이블 권한만 검사하므로, settlebook_app의 자식 파티션 직접 DML 권한을
--     회수하면 부모 경유 행 수준 보안 조회는 정상 동작하면서도 자식 파티션 직접 질의를 통한 격리 우회를 원천 차단한다.
--   관련: V2__enable_row_level_security.sql, ProductionResilienceIntegrationTest.java
--   개념: 선언적 파티션 행 수준 보안(Partitioned Table RLS Hardening)
