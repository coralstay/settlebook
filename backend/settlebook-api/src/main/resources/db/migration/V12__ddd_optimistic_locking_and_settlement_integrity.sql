-- ---
-- title: V12 도메인 주도 설계 낙관적 잠금(@Version)·회계 기간 단조 시퀀스·독립 부분환불 감사 원장·합산 전표 체크 제약 마이그레이션
-- description: '가변 애그리거트 8종 낙관적 잠금(@Version), accounting_periods 단조 sequence_no, 독립 부분환불 order_refund_events 테이블, accounting_vouchers 배치 정합 CHECK 제약, 파티션 목록 STABLE 함수를 전진 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 다중 경로 갱신 시 분실 갱신(Lost Update)을 차단할 @Version 컬럼이 8개 가변 테이블에 빠져 있었고,
--   accounting_periods는 시계 오차·동일 시각 UUID 역전 시 최신 마감 상태가 꼬일 위험(C3)이 있었으며,
--   부분 환불의 1계층·2계층 대사 및 교차월 누진 로열티 산정이 ledger_entries에 자기참조로 의존(M1·C2·H1)하고 있었다.
-- [동작] S05 전진 추가 전용 원칙으로 8개 가변 테이블에 version(DEFAULT 0), accounting_periods에 sequence_no(DEFAULT 0)와
--   부분 유일 인덱스, normalized_orders에 refunded_amount_krw(DEFAULT 0), 불변 RLS 테이블 order_refund_events,
--   accounting_vouchers 배치 정합 CHECK 제약, jOOQ Routines용 list_existing_audit_partitions() 함수를 추가한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway V1~V12·jOOQ 코드 생성·통합 테스트) 및 sql_migration_guard.py로 검증한다.
-- [한계] 기존 accounting_periods 이력 행은 불변 트리거를 존중해 sequence_no=0으로 유지하고 신규 이벤트부터 1 이상 단조 증가한다.

-- 1. Optimistic locking version column on all 8 mutable aggregate tables (S05 additive-only)
ALTER TABLE tenants
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE stores
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE users
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE normalized_orders
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN refunded_amount_krw BIGINT NOT NULL DEFAULT 0 CHECK (refunded_amount_krw >= 0);

ALTER TABLE accounting_vouchers
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE outbox_events
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE refresh_tokens
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE tenant_webhook_secrets
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

-- 2. Monotonic per-tenant sequence number on immutable accounting_periods (prevents clock-skew / UUID tie-break bugs)
ALTER TABLE accounting_periods
    ADD COLUMN sequence_no BIGINT NOT NULL DEFAULT 0 CHECK (sequence_no >= 0);

CREATE UNIQUE INDEX uq_accounting_periods_tenant_seq
    ON accounting_periods (tenant_id, sequence_no)
    WHERE sequence_no > 0;

CREATE INDEX idx_accounting_periods_tenant_seq_desc
    ON accounting_periods (tenant_id, sequence_no DESC, created_at DESC, id DESC);

-- 3. Independent immutable order-book audit log for partial refunds (breaks Tier-1 self-reference & fixes Tier-2 / cross-month MTD)
CREATE TABLE order_refund_events (
    id                      UUID         PRIMARY KEY,
    tenant_id               UUID         NOT NULL REFERENCES tenants(id),
    order_id                UUID         NOT NULL REFERENCES normalized_orders(id),
    store_id                UUID         NOT NULL REFERENCES stores(id),
    business_date           DATE         NOT NULL,
    order_business_date     DATE         NOT NULL,
    refund_amount_krw       BIGINT       NOT NULL CHECK (refund_amount_krw > 0),
    goods_refund_krw        BIGINT       NOT NULL CHECK (goods_refund_krw >= 0),
    delivery_fee_refund_krw BIGINT       NOT NULL CHECK (delivery_fee_refund_krw >= 0),
    idempotency_key         VARCHAR(128) NOT NULL,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_order_refund_events_sum
        CHECK (goods_refund_krw + delivery_fee_refund_krw = refund_amount_krw),
    CONSTRAINT chk_order_refund_events_date_order
        CHECK (business_date >= order_business_date),
    CONSTRAINT uq_order_refund_events_idem
        UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_order_refund_events_tenant_date
    ON order_refund_events (tenant_id, business_date);

CREATE INDEX idx_order_refund_events_store_order_date
    ON order_refund_events (tenant_id, store_id, order_business_date);

CREATE INDEX idx_order_refund_events_order
    ON order_refund_events (tenant_id, order_id);

ALTER TABLE order_refund_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_refund_events FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_order_refund_events
    ON order_refund_events
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

CREATE TRIGGER trg_immutable_order_refund_events
    BEFORE UPDATE OR DELETE ON order_refund_events
    FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE order_refund_events FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE order_refund_events TO settlebook_app;
    END IF;
END
$$;

-- Backfill pre-V12 partial refund adjustments per tenant under RLS (Cloud SQL rolbypassrls=false safe)
-- matching each tenant's versioned deliveryFeePayable account code (default '2510').
DO $$
DECLARE
    v_tenant RECORD;
BEGIN
    FOR v_tenant IN SELECT id FROM tenants ORDER BY id ASC LOOP
        PERFORM set_config('app.current_tenant_id', v_tenant.id::TEXT, true);

        INSERT INTO order_refund_events (
            id,
            tenant_id,
            order_id,
            store_id,
            business_date,
            order_business_date,
            refund_amount_krw,
            goods_refund_krw,
            delivery_fee_refund_krw,
            idempotency_key,
            created_at
        )
        SELECT
            le.id,
            le.tenant_id,
            le.order_id,
            le.store_id,
            le.business_date,
            o.business_date,
            le.total_debit_krw,
            GREATEST(le.total_debit_krw - COALESCE(df.delivery_fee_refund_krw, 0), 0),
            LEAST(COALESCE(df.delivery_fee_refund_krw, 0), le.total_debit_krw),
            'v12-backfill-' || le.id::TEXT,
            le.posted_at
        FROM ledger_entries le
        JOIN normalized_orders o
          ON o.id = le.order_id
         AND o.tenant_id = le.tenant_id
        LEFT JOIN tenant_settlement_rules tsr
          ON tsr.tenant_id = le.tenant_id
         AND tsr.version = le.rule_version
        LEFT JOIN LATERAL (
            SELECT COALESCE(SUM(ll.amount_krw), 0)::BIGINT AS delivery_fee_refund_krw
            FROM ledger_lines ll
            WHERE ll.tenant_id = le.tenant_id
              AND ll.ledger_entry_id = le.id
              AND ll.business_date = le.business_date
              AND ll.entry_side = 'DEBIT'
              AND ll.account_code = COALESCE(tsr.rule_spec->'accounts'->>'deliveryFeePayable', '2510')
        ) df ON TRUE
        WHERE le.tenant_id = v_tenant.id
          AND le.entry_type = 'ADJUSTMENT'
          AND le.order_id IS NOT NULL
          AND le.total_debit_krw > 0
          AND le.business_date >= o.business_date
        ON CONFLICT (tenant_id, idempotency_key) DO NOTHING;

        UPDATE normalized_orders o
           SET refunded_amount_krw = agg.total_refunded
          FROM (
              SELECT tenant_id, order_id, SUM(refund_amount_krw)::BIGINT AS total_refunded
              FROM order_refund_events
              WHERE tenant_id = v_tenant.id
              GROUP BY tenant_id, order_id
          ) agg
         WHERE o.tenant_id = v_tenant.id
           AND o.tenant_id = agg.tenant_id
           AND o.id = agg.order_id
           AND o.refunded_amount_krw <> agg.total_refunded;
    END LOOP;
END
$$;

-- 4. Cross-column parity invariant between PER_ORDER and DAILY_STORE_BATCH voucher columns
ALTER TABLE accounting_vouchers
    ADD CONSTRAINT chk_accounting_vouchers_batch_parity
        CHECK (
            (batch_grouping = 'PER_ORDER'
                AND batch_store_id IS NULL
                AND batch_total_debit_krw IS NULL
                AND batch_lines IS NULL)
            OR
            (batch_grouping = 'DAILY_STORE_BATCH'
                AND batch_store_id IS NOT NULL
                AND batch_total_debit_krw IS NOT NULL
                AND batch_total_debit_krw > 0
                AND batch_entry_count >= 1
                AND batch_lines IS NOT NULL)
        );

-- 5. Type-safe jOOQ Routine for listing existing monthly audit child partitions (replaces raw pg_catalog SQL in Java)
CREATE OR REPLACE FUNCTION list_existing_audit_partitions()
RETURNS TEXT[]
LANGUAGE sql
STABLE
AS $$
    SELECT COALESCE(array_agg(c.relname::TEXT ORDER BY c.relname), ARRAY[]::TEXT[])
      FROM pg_inherits i
      JOIN pg_class c ON c.oid = i.inhrelid
      JOIN pg_class p ON p.oid = i.inhparent
      JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
       AND p.relname IN ('raw_delivery_events', 'ledger_entries', 'ledger_lines');
$$;

REVOKE ALL ON FUNCTION list_existing_audit_partitions() FROM PUBLIC;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        GRANT EXECUTE ON FUNCTION list_existing_audit_partitions() TO settlebook_app;
    END IF;
END
$$;
