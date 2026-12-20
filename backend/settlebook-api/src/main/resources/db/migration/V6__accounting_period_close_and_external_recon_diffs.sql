-- ---
-- title: V6 회계 기간 마감 잠금 및 2계층 외부 정본 대사 차집합 영속 이력 마이그레이션
-- description: '고객사별 불변 회계 기간 마감/해제 감사 원장(accounting_periods)과 2계층 외부 정본 대사 차집합 영속 테이블(external_reconciliation_diffs) 및 행 수준 보안·불변 트리거를 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-20'
-- updated_date: '2026-12-20'
-- ---
-- [왜] ADR-0004의 회계 기간 마감 잠금(마감 영업일 지연 취소를 개방 영업일 역분개로 전기)과 2계층 외부 정본 대사
--   차집합(누락 주문·외부 누락 전표·고아 전표)을 일회성 응답으로 흘리지 않고 테넌트 격리된 불변 감사 원장으로 영속화해야 한다.
-- [동작] S05 전진 전용 원칙으로 accounting_periods 및 external_reconciliation_diffs 테이블·인덱스를 생성하고,
--   ENABLE/FORCE ROW LEVEL SECURITY, prevent_immutable_audit_mutation() 불변 트리거, settlebook_app SELECT/INSERT 최소 권한을 부여한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway·jOOQ 생성·AccountingPeriodAndExternalReconIntegrationTest) 및 sql_migration_guard.py로 검증한다.
-- [한계] 1인 운영자 환경 기본값은 SOLO_SELF_APPROVED 즉시 승인이므로, 다인 조직 2인 승인(DUAL_APPROVED)은 OpenFeature 플래그 전환 시 활성화한다.

-- 15. Immutable Accounting Period Close / Reopen Audit Log (latest row per tenant = current close watermark)
CREATE TABLE accounting_periods (
    id                           UUID         PRIMARY KEY,
    tenant_id                    UUID         NOT NULL REFERENCES tenants(id),
    action                       VARCHAR(24)  NOT NULL CHECK (action IN ('CLOSED', 'REOPENED')),
    closed_through_date          DATE,
    previous_closed_through_date DATE,
    reason                       VARCHAR(500) NOT NULL,
    actor_user_id                UUID         REFERENCES users(id),
    actor_email                  VARCHAR(160) NOT NULL,
    approval_mode                VARCHAR(32)  NOT NULL DEFAULT 'SOLO_SELF_APPROVED'
                                 CHECK (approval_mode IN ('SOLO_SELF_APPROVED', 'DUAL_APPROVED')),
    created_at                   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_accounting_periods_closed_date
        CHECK ((action = 'CLOSED' AND closed_through_date IS NOT NULL) OR action = 'REOPENED')
);

CREATE INDEX idx_accounting_periods_tenant_created
    ON accounting_periods (tenant_id, created_at DESC, id DESC);

-- 16. Immutable 2-Tier External Ground-Truth Reconciliation Audit Log & Key-Level Set Differences
CREATE TABLE external_reconciliation_diffs (
    id                            UUID         PRIMARY KEY,
    tenant_id                     UUID         NOT NULL REFERENCES tenants(id),
    business_date                 DATE         NOT NULL,
    status                        VARCHAR(32)  NOT NULL CHECK (status IN ('MATCHED', 'MISMATCHED')),
    alertable                     BOOLEAN      NOT NULL DEFAULT false,
    reason_codes                  JSONB        NOT NULL DEFAULT '[]'::jsonb,
    internal_run_id               UUID         NOT NULL REFERENCES reconciliation_runs(id),
    external_platform_order_count INTEGER      NOT NULL CHECK (external_platform_order_count >= 0),
    internal_order_count          INTEGER      NOT NULL CHECK (internal_order_count >= 0),
    external_erp_voucher_count    INTEGER      NOT NULL CHECK (external_erp_voucher_count >= 0),
    internal_sent_voucher_count   INTEGER      NOT NULL CHECK (internal_sent_voucher_count >= 0),
    missing_in_settlebook_count   INTEGER      NOT NULL CHECK (missing_in_settlebook_count >= 0),
    extra_in_settlebook_count     INTEGER      NOT NULL CHECK (extra_in_settlebook_count >= 0),
    platform_amount_drift_count   INTEGER      NOT NULL CHECK (platform_amount_drift_count >= 0),
    missing_in_erp_count          INTEGER      NOT NULL CHECK (missing_in_erp_count >= 0),
    orphan_in_erp_count           INTEGER      NOT NULL CHECK (orphan_in_erp_count >= 0),
    erp_amount_drift_count        INTEGER      NOT NULL CHECK (erp_amount_drift_count >= 0),
    details                       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    executed_by_email             VARCHAR(160) NOT NULL,
    executed_at                   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_external_recon_diffs_tenant_date
    ON external_reconciliation_diffs (tenant_id, business_date DESC, executed_at DESC);

-- Enforce Row-Level Security, append-only immutability triggers, and least-privilege DML (SELECT/INSERT only)
DO $$
DECLARE
    v_table TEXT;
    v_tables TEXT[] := ARRAY[
        'accounting_periods',
        'external_reconciliation_diffs'
    ];
BEGIN
    FOREACH v_table IN ARRAY v_tables LOOP
        EXECUTE format('REVOKE ALL ON TABLE %I FROM settlebook_app', v_table);
        EXECUTE format('GRANT SELECT, INSERT ON TABLE %I TO settlebook_app', v_table);
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', v_table);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', v_table);
        EXECUTE format(
            'CREATE POLICY tenant_isolation_%I ON %I USING (tenant_id = current_app_tenant_id()) WITH CHECK (tenant_id = current_app_tenant_id())',
            v_table, v_table
        );
        EXECUTE format(
            'CREATE TRIGGER trg_immutable_%I BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation()',
            v_table, v_table
        );
    END LOOP;
END
$$;
