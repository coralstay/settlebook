-- ---
-- title: db/migration/V7__daily_store_batch_vouchers
-- description: '일별 매장 합산 전표(DAILY_STORE_BATCH) 지원 컬럼 추가 및 불변 전표-원장 연결 테이블(voucher_ledger_links) 생성'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-20'
-- updated_date: '2026-12-20'
-- ---
-- [왜] VoucherGrouping.DAILY_STORE_BATCH 규칙에서 한 매장의 당일 다수 원장 분개를 1건의 합산 ERP 전표로
--   안전하게 통합 전송하고 1계층·2계층 3자 대사(0원 오차)와 중복 포함 차단을 보장해야 한다.
-- [동작] accounting_vouchers에 비파괴 추가 전용(S05) 배치 메타 컬럼 5종을 추가하고,
--   행 수준 보안과 불변 트리거(prevent_immutable_audit_mutation)가 적용된 voucher_ledger_links 테이블을 생성한다.
-- [확인] DailyBatchVoucherAndYogiyoIntegrationTest, sql_migration_guard.py(S05/S06) 및 jOOQ 코드 생성으로 검증한다.
-- [한계] 합산 전표는 ORIGINAL 원장 분개를 대상으로 하며, 취소(REVERSAL) 및 보정(ADJUSTMENT)은 개별 감사 전표로 발행한다.

-- 1. Additive-only batch consolidation metadata columns on accounting_vouchers (S05 safe)
ALTER TABLE accounting_vouchers
    ADD COLUMN batch_grouping VARCHAR(32) NOT NULL DEFAULT 'PER_ORDER'
        CHECK (batch_grouping IN ('PER_ORDER', 'DAILY_STORE_BATCH')),
    ADD COLUMN batch_store_id UUID REFERENCES stores(id),
    ADD COLUMN batch_total_debit_krw BIGINT
        CHECK (batch_total_debit_krw IS NULL OR batch_total_debit_krw > 0),
    ADD COLUMN batch_entry_count INTEGER NOT NULL DEFAULT 1
        CHECK (batch_entry_count >= 1),
    ADD COLUMN batch_lines JSONB;

CREATE INDEX idx_accounting_vouchers_batch_store_date
    ON accounting_vouchers (tenant_id, business_date, batch_store_id)
    WHERE batch_grouping = 'DAILY_STORE_BATCH';

-- 2. Immutable 1:N join table linking each DAILY_STORE_BATCH voucher to all consolidated ledger entries
CREATE TABLE voucher_ledger_links (
    voucher_id      UUID        NOT NULL REFERENCES accounting_vouchers(id),
    ledger_entry_id UUID        NOT NULL,
    business_date   DATE        NOT NULL,
    tenant_id       UUID        NOT NULL REFERENCES tenants(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (voucher_id, ledger_entry_id, business_date),
    CONSTRAINT uq_voucher_ledger_links_entry
        UNIQUE (tenant_id, ledger_entry_id, business_date),
    CONSTRAINT fk_voucher_ledger_links_entry
        FOREIGN KEY (ledger_entry_id, business_date) REFERENCES ledger_entries (id, business_date)
);

CREATE INDEX idx_voucher_ledger_links_tenant_date
    ON voucher_ledger_links (tenant_id, business_date, voucher_id);

-- 3. Row-Level Security + Immutability Trigger + Least-Privilege Grants
ALTER TABLE voucher_ledger_links ENABLE ROW LEVEL SECURITY;
ALTER TABLE voucher_ledger_links FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_voucher_ledger_links
    ON voucher_ledger_links
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

CREATE TRIGGER trg_voucher_ledger_links_immutable
    BEFORE UPDATE OR DELETE ON voucher_ledger_links
    FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        GRANT SELECT, INSERT ON voucher_ledger_links TO settlebook_app;
    END IF;
END $$;
