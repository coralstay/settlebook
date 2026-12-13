-- ---
-- title: V4 운영 장애 예방 인덱스·확장 월별 파티션·DEFAULT 안전 파티션 마이그레이션
-- description: '취소 웹훅 파티션 프루닝 인덱스, 다중 테넌트 아웃박스 폴링 인덱스, 만료 정리 인덱스, 2028~2029 월별 파티션 및 범위 외 날짜 DEFAULT 파티션을 추가한다.'
-- authors: [coralstay]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-14'
-- updated_date: '2026-12-14'
-- ---
-- [왜] 취소 웹훅의 원분개 조회가 order_id 인덱스와 파티션 키 없이 전체 파티션을 순차 스캔하던 장애 요인과,
--   2028-01 이후 또는 범위 외 영업일 유입 시 파티션 미존재로 500 오류가 발생하는 시한폭탄을 제거해야 한다.
-- [동작] 2028-01~2029-12 월별 파티션을 선행 생성한 뒤 3개 파티션 테이블의 DEFAULT 파티션과 지연 대차 균형
--   트리거를 부착하고, 취소·아웃박스 폴링·만료 정리용 복합·부분 인덱스를 생성한 후 settlebook_app 권한을 보장한다.
-- [확인] Testcontainers PostgreSQL 18에서 Flyway V1~V4 적용, jOOQ 코드 생성, 취소 EXPLAIN ANALYZE 1파티션
--   인덱스 스캔 및 범위 외 영업일(2030년·2025년) DEFAULT 파티션 삽입·균형 검증 테스트로 확인한다.
-- [한계] DEFAULT 파티션에 이미 행이 적재된 월은 추후 개별 월 파티션 분할 전 행 이관이 필요하므로,
--   2029년 하반기 전에 ensure_monthly_partitions()로 2030년 이후 파티션을 사전 생성하는 운영 절차를 유지한다.

-- 1. Provision additional monthly RANGE partitions for 2028-01 through 2029-12 BEFORE creating DEFAULT partitions
DO $$
DECLARE
    v_m DATE := DATE '2028-01-01';
BEGIN
    WHILE v_m <= DATE '2029-12-01' LOOP
        PERFORM ensure_monthly_partitions(v_m);
        v_m := (v_m + INTERVAL '1 month')::DATE;
    END LOOP;
END;
$$;

-- 2. Attach fail-safe DEFAULT partitions so out-of-range business_date events never crash ingestion with 500
CREATE TABLE IF NOT EXISTS raw_delivery_events_default
    PARTITION OF raw_delivery_events DEFAULT;

CREATE TABLE IF NOT EXISTS ledger_entries_default
    PARTITION OF ledger_entries DEFAULT;

CREATE TABLE IF NOT EXISTS ledger_lines_default
    PARTITION OF ledger_lines DEFAULT;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_trigger t
          JOIN pg_class c ON c.oid = t.tgrelid
         WHERE t.tgname = 'trg_verify_balance_default'
           AND c.relname = 'ledger_lines_default'
    ) THEN
        CREATE CONSTRAINT TRIGGER trg_verify_balance_default
            AFTER INSERT OR UPDATE OR DELETE ON ledger_lines_default
            DEFERRABLE INITIALLY DEFERRED
            FOR EACH ROW EXECUTE FUNCTION verify_ledger_entry_balance(); -- ---- 1
    END IF;
END;
$$;

-- 3. Partition-pruned cancellation lookup index (eliminates full-partition sequential scans under store FOR UPDATE lock)
CREATE INDEX IF NOT EXISTS idx_ledger_entries_tenant_date_order
    ON ledger_entries (tenant_id, business_date, order_id)
    WHERE order_id IS NOT NULL; -- ---- 2

-- 4. Multi-tenant RLS-aligned pending outbox polling index (tenant_id leading column)
CREATE INDEX IF NOT EXISTS idx_outbox_tenant_pending_poll
    ON outbox_events (tenant_id, next_attempt_at, created_at)
    WHERE status = 'PENDING';

-- 5. Retention cleanup partial/date indexes for bounded batch purging
CREATE INDEX IF NOT EXISTS idx_outbox_published_at
    ON outbox_events (tenant_id, published_at)
    WHERE status = 'PUBLISHED';

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_expires_at
    ON refresh_tokens (expires_at);

-- 6. Ensure non-superuser application role retains DML privileges on all newly provisioned partitions
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO settlebook_app;

-- ======== 노트 ========
-- 1 DEFAULT 파티션 대차 균형 지연 트리거 부착
--   설명: 월별 범위 밖 영업일 데이터가 ledger_lines_default로 유입되더라도 일반 월 파티션과 동일한 커밋 시점 차변=대변 불변식을 강제한다.
--   관련: V1__init_settlement_ledger.sql, ProductionResilienceIntegrationTest.java
--   개념: 선언적 DEFAULT 파티션(PostgreSQL DEFAULT Partition), 지연 제약 트리거
-- 2 취소 원분개 조회용 부분 복합 인덱스
--   설명: LedgerPostingRepository.findOriginalLedgerForOrder가 (business_date, order_id)로 조회할 때 단일 월 파티션 내 인덱스 스캔만 수행해 매장 잠금 점유 시간을 최소화한다.
--   관련: LedgerPostingRepository.java, DeliveryEventIngestionService.java
--   개념: 파티션 프루닝(Partition Pruning), 부분 복합 인덱스(Partial Composite Index)
