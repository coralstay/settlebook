-- ---
-- title: db/migration/V23__query_plan_and_fk_indexes
-- description: 'Strategy 15 핵심 핫 쿼리 실행 계획 고정 및 외래키·파티션 프루닝 보강 인덱스 4종 추가 (비파괴 확장 마이그레이션)'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2027-01-01'
-- updated_date: '2027-01-01'
-- ---
-- [왜] (1) 누진 로열티 월 누적 매출 조회는 stores FOR NO KEY UPDATE 잠금 상태에서 (tenant_id, store_id, business_date)로 필터링하지만 기존 인덱스는 business_date가 선행하여 타 매장 행까지 스캔한다.
--   (2) accounting_vouchers.ledger_entry_id 외래키 인덱스가 없어 미발행 원장 안티조인·회계 마감 차단·주문 상세 조회 시 전수 스캔 위험이 있다.
--   (3) 부분 환불 및 주문 원장 이력 조회는 ledger_entries(tenant_id, order_id, business_date) 인덱스가 필요하다.
--   (4) 주문 목록 조회는 (business_date DESC, ordered_at DESC, id DESC) 정렬을 메모리 Sort 없이 인덱스 스캔해야 한다.
-- [동작] 4개 비파괴 CREATE INDEX IF NOT EXISTS를 추가해 기존 스키마·N-1 롤백 호환성을 유지하면서 실행 계획을 고정한다.
-- [확인] ExplainAnalyzeQueryPlanRegressionIntegrationTest 및 sql_migration_guard.py로 검증한다.
-- [한계] Flyway 트랜잭션 마이그레이션 내부이므로 CONCURRENTLY 키워드를 사용하지 않으며, 초대형 상용 테이블 증설 시 운영 창에서 별도 CONCURRENTLY 인덱싱을 병행한다.

CREATE INDEX IF NOT EXISTS idx_normalized_orders_tenant_store_date
    ON normalized_orders (tenant_id, store_id, business_date);

CREATE INDEX IF NOT EXISTS idx_normalized_orders_tenant_date_ordered_desc
    ON normalized_orders (tenant_id, business_date DESC, ordered_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_accounting_vouchers_tenant_date_ledger
    ON accounting_vouchers (tenant_id, business_date, ledger_entry_id);

CREATE INDEX IF NOT EXISTS idx_ledger_entries_tenant_order_date
    ON ledger_entries (tenant_id, order_id, business_date)
    WHERE order_id IS NOT NULL;
