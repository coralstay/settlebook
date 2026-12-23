-- ---
-- title: V20 독립 주문 취소 감사 원장(order_cancellation_events) 마이그레이션
-- description: '전액 주문 취소의 1계층·2계층 대사 원장 자기참조를 제거하고 교차월 누진 로열티 모수 격리를 완성하는 불변 RLS 테이블 order_cancellation_events를 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-23'
-- updated_date: '2026-12-23'
-- ---
-- [왜] V12에서 부분 환불은 order_refund_events로 원장 자기참조를 제거했으나, 전액 취소(REVERSAL)는 여전히
--   ledger_entries를 참조해 역분개 누락·중복 시 3자 대사 오탐(거짓 일치)이 발생하고, 다음 달 취소된 주문이
--   전월 누진 로열티 매출 모수에서 소급 탈락하는 결함이 남아 있었다.
-- [동작] S05 전진 추가 전용 원칙으로 불변 RLS 테이블 order_cancellation_events(0원 쿠폰 주문 취소 허용)를 생성하고,
--   기존 REVERSAL 원장 행을 테넌트별 RLS 컨텍스트 루프(Cloud SQL rolbypassrls=false 호환)로 멱등 백필한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:check 및 make sql-guard(파괴적 SQL 0건)로 검증한다.
-- [한계] 전액 취소 1주문당 1건의 불변 이벤트(UNIQUE tenant_id, order_id)만 기록하며 부분 환불은 order_refund_events가 담당한다.

CREATE TABLE order_cancellation_events (
    id                        UUID         PRIMARY KEY,
    tenant_id                 UUID         NOT NULL REFERENCES tenants(id),
    order_id                  UUID         NOT NULL REFERENCES normalized_orders(id),
    store_id                  UUID         NOT NULL REFERENCES stores(id),
    business_date             DATE         NOT NULL,
    order_business_date       DATE         NOT NULL,
    cancelled_net_payment_krw BIGINT       NOT NULL CHECK (cancelled_net_payment_krw >= 0),
    idempotency_key           VARCHAR(128) NOT NULL,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_order_cancellation_events_date_order
        CHECK (business_date >= order_business_date),
    CONSTRAINT uq_order_cancellation_events_order
        UNIQUE (tenant_id, order_id),
    CONSTRAINT uq_order_cancellation_events_idem
        UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_order_cancellation_events_tenant_date
    ON order_cancellation_events (tenant_id, business_date);

CREATE INDEX idx_order_cancellation_events_store_order_date
    ON order_cancellation_events (tenant_id, store_id, order_business_date);

ALTER TABLE order_cancellation_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_cancellation_events FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_order_cancellation_events
    ON order_cancellation_events
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

CREATE TRIGGER trg_immutable_order_cancellation_events
    BEFORE UPDATE OR DELETE ON order_cancellation_events
    FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE order_cancellation_events FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE order_cancellation_events TO settlebook_app;
    END IF;
END
$$;

-- Backfill pre-V20 full cancellations per tenant under RLS (Cloud SQL rolbypassrls=false safe)
DO $$
DECLARE
    v_tenant RECORD;
BEGIN
    FOR v_tenant IN SELECT id FROM tenants ORDER BY id ASC LOOP
        PERFORM set_config('app.current_tenant_id', v_tenant.id::TEXT, true);

        INSERT INTO order_cancellation_events (
            id,
            tenant_id,
            order_id,
            store_id,
            business_date,
            order_business_date,
            cancelled_net_payment_krw,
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
            GREATEST(o.net_payment_krw, 0),
            'v20-backfill-' || le.id::TEXT,
            le.posted_at
        FROM ledger_entries le
        JOIN normalized_orders o
          ON o.id = le.order_id
         AND o.tenant_id = le.tenant_id
        WHERE le.tenant_id = v_tenant.id
          AND le.entry_type = 'REVERSAL'
          AND le.order_id IS NOT NULL
          AND le.business_date >= o.business_date
        ON CONFLICT DO NOTHING;
    END LOOP;
END
$$;
