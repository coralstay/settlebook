-- ---
-- title: db/migration/V23__query_plan_and_fk_indexes
-- description: 'Strategy 15 핵심 핫 쿼리 실행 계획 고정 및 외래키 보강 인덱스 4종 추가 (온라인 사전 생성 무잠금 가드 포함)'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2027-01-01'
-- updated_date: '2027-01-01'
-- ---
-- [왜] (1) 누진 로열티 월 누적 매출 조회는 stores FOR NO KEY UPDATE 잠금 상태에서 (tenant_id, store_id, business_date)로 필터링하지만 기존 인덱스는 business_date가 선행하여 타 매장 행까지 스캔한다.
--   (2) accounting_vouchers.ledger_entry_id 외래키 인덱스가 없어 미발행 원장 안티조인·회계 마감 차단·주문 상세 조회 시 전수 스캔 위험이 있다.
--   (3) 부분 환불 및 주문 원장 이력 조회는 ledger_entries(tenant_id, order_id, business_date) WHERE order_id IS NOT NULL 인덱스가 필요하다.
--   (4) 주문 목록 조회는 (business_date DESC, ordered_at DESC, id DESC) 정렬을 메모리 Sort 없이 인덱스 스캔해야 한다.
-- [동작] Flyway 기본 자문 락 트랜잭션(postgresql.transactional.lock=true) 내부에서 CREATE INDEX CONCURRENTLY를 직접 실행하면
--   Flyway 자체 락 세션 스냅샷 대기 자기 교착이 발생하므로, 상용 무중단 온라인 인덱스 생성 절차는 별도 사전 실행 스크립트
--   (scripts/apply_v23_indexes_online.py)로 분리하고 본 V23 마이그레이션은 SET LOCAL lock_timeout = '3s' 안전망 아래
--   to_regclass(...) IS NULL 무잠금 검사를 거쳐 사전 생성 완료 시 0ms no-op, 신규·검증 DB에서는 자동 생성한다.
-- [확인] ExplainAnalyzeQueryPlanRegressionIntegrationTest, test_apply_v23_indexes_online.py 및 sql_migration_guard.py로 검증한다.
-- [한계] 활성 쓰기 트래픽이 흐르는 상용 배포에서는 반드시 배포 전 `python3 scripts/apply_v23_indexes_online.py --dsn "$DB_URL"`
--   (비분할 3종 CREATE INDEX CONCURRENTLY + 분할 원장 ON ONLY/자식별 CONCURRENTLY/ATTACH PARTITION)을 먼저 완료해
--   본 V23이 테이블 잠금 0건으로 통과하도록 운영해야 한다.

SET LOCAL lock_timeout = '3s';

DO $$
BEGIN
    IF to_regclass('public.idx_normalized_orders_tenant_store_date') IS NULL THEN
        CREATE INDEX idx_normalized_orders_tenant_store_date
            ON normalized_orders (tenant_id, store_id, business_date);
    END IF;

    IF to_regclass('public.idx_normalized_orders_tenant_date_ordered_desc') IS NULL THEN
        CREATE INDEX idx_normalized_orders_tenant_date_ordered_desc
            ON normalized_orders (tenant_id, business_date DESC, ordered_at DESC, id DESC);
    END IF;

    IF to_regclass('public.idx_accounting_vouchers_tenant_date_ledger') IS NULL THEN
        CREATE INDEX idx_accounting_vouchers_tenant_date_ledger
            ON accounting_vouchers (tenant_id, business_date, ledger_entry_id);
    END IF;

    IF to_regclass('public.idx_ledger_entries_tenant_order_date') IS NULL THEN
        CREATE INDEX idx_ledger_entries_tenant_order_date
            ON ledger_entries (tenant_id, order_id, business_date)
            WHERE order_id IS NOT NULL;
    END IF;
END
$$;
