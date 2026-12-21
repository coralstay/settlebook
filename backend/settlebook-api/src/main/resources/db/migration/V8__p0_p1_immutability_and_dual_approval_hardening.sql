-- ---
-- title: V8 P0·P1 감사 불변성 강화, 2인 승인자 영속 컬럼 및 세션·보존 정리 인덱스 마이그레이션
-- description: 'tenant_settlement_rules·reconciliation_runs 불변 트리거와 최소 권한(SELECT/INSERT), voucher_ledger_links REVOKE 보강, accounting_periods.approver_user_id 컬럼, refresh_tokens 인덱스를 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-21'
-- updated_date: '2026-12-21'
-- ---
-- [왜] 불변 스냅샷으로 설계된 tenant_settlement_rules·reconciliation_runs에 데이터베이스 수준 변조 방지 트리거와
--   최소 권한 회수가 빠져 있었고, accounting_periods는 DUAL_APPROVED 승인자 ID를 저장할 컬럼이 없었으며,
--   사용자 비활성화 시 즉시 세션 철회와 테넌트 단위 만료 토큰 정리를 지원할 인덱스가 필요하다.
-- [동작] S05 전진 추가 전용 원칙으로 accounting_periods.approver_user_id 컬럼과 refresh_tokens 인덱스 2종을 추가하고,
--   tenant_settlement_rules·reconciliation_runs에 prevent_immutable_audit_mutation() 트리거 및 UPDATE/DELETE 회수,
--   voucher_ledger_links에 UPDATE/DELETE 회수를 적용한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway·jOOQ 코드 생성·통합 테스트)로 검증한다.
-- [한계] 기존 행의 approver_user_id는 SOLO_SELF_APPROVED 이력이므로 NULL로 유지된다.

-- 1. Persist distinct approver_user_id for DUAL_APPROVED accounting period audit records (S05 additive-only)
ALTER TABLE accounting_periods
    ADD COLUMN approver_user_id UUID REFERENCES users(id);

-- 2. Enforce immutability triggers and least-privilege grants (SELECT, INSERT only) on append-only audit tables
DO $$
DECLARE
    v_table TEXT;
    v_tables TEXT[] := ARRAY[
        'tenant_settlement_rules',
        'reconciliation_runs'
    ];
BEGIN
    FOREACH v_table IN ARRAY v_tables LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
            EXECUTE format('REVOKE UPDATE, DELETE ON TABLE %I FROM settlebook_app', v_table);
        END IF;
        EXECUTE format(
            'CREATE TRIGGER trg_immutable_%I BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation()',
            v_table, v_table
        );
    END LOOP;

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE UPDATE, DELETE ON TABLE voucher_ledger_links FROM settlebook_app;
    END IF;
END
$$;

-- 3. Support fast per-user session revocation and tenant-scoped expired refresh token retention purges
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user_active
    ON refresh_tokens (user_id)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_tenant_expiry
    ON refresh_tokens (tenant_id, expires_at);
