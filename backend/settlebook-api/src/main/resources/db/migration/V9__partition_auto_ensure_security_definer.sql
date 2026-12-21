-- ---
-- title: V9 2030년 이후 월별 파티션 자동 보장용 SECURITY DEFINER 안전 래퍼 함수
-- description: '비특권 settlebook_app 역할에 임의 DDL 권한을 주지 않고도 MaintenanceRetentionWorker가 향후 월별 감사 파티션을 자동 생성·강화할 수 있는 범위 제한 SECURITY DEFINER 함수를 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-21'
-- updated_date: '2026-12-21'
-- ---
-- [왜] V4에서 사전 생성한 월별 파티션은 2029-12까지이며, 2030년 이후 누락을 수동 DDL에만 의존하면
--   DEFAULT 파티션 비대화와 파티션 프루닝 저하 위험이 남는다.
-- [동작] S05 전진 추가 전용으로 ensure_upcoming_monthly_partitions(p_reference_month, p_months_ahead)를
--   SECURITY DEFINER + 고정 search_path로 생성하고 날짜(2020~2100)·개월 수(1~24) 상한을 강제한 뒤
--   ensure_monthly_partitions()로 누락 파티션을 생성·RLS/트리거 강화한다. PUBLIC 권한은 회수하고 settlebook_app에만 EXECUTE를 부여한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway V1~V9 · jOOQ · PartitionAutoEnsureIntegrationTest)로 검증한다.
-- [한계] 과거 파티션 아카이브·분리(DETACH)는 의도적으로 허용하지 않으며 추가 생성만 수행한다.

CREATE OR REPLACE FUNCTION ensure_upcoming_monthly_partitions(
    p_reference_month DATE DEFAULT CURRENT_DATE,
    p_months_ahead    INT  DEFAULT 3
)
RETURNS TEXT[]
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_catalog
AS $$
DECLARE
    v_base_month DATE;
    v_target     DATE;
    v_suffix     TEXT;
    v_tbl        TEXT;
    v_parent     TEXT;
    v_created    TEXT[] := ARRAY[]::TEXT[];
    v_offset     INT;
    v_parents    TEXT[] := ARRAY['raw_delivery_events', 'ledger_entries', 'ledger_lines'];
BEGIN
    IF p_reference_month IS NULL OR p_reference_month < DATE '2020-01-01' OR p_reference_month > DATE '2100-12-31' THEN
        RAISE EXCEPTION 'p_reference_month out of allowed bounds [2020-01-01, 2100-12-31]: %', p_reference_month;
    END IF;
    IF p_months_ahead IS NULL OR p_months_ahead < 1 OR p_months_ahead > 24 THEN
        RAISE EXCEPTION 'p_months_ahead out of allowed bounds [1, 24]: %', p_months_ahead;
    END IF;

    v_base_month := date_trunc('month', p_reference_month)::DATE;

    FOR v_offset IN 0..p_months_ahead LOOP
        v_target := (v_base_month + make_interval(months => v_offset))::DATE;
        v_suffix := to_char(v_target, 'YYYY_MM');

        FOREACH v_parent IN ARRAY v_parents LOOP
            v_tbl := v_parent || '_' || v_suffix;
            IF to_regclass(format('public.%I', v_tbl)) IS NULL THEN
                v_created := array_append(v_created, v_tbl);
            END IF;
        END LOOP;

        PERFORM ensure_monthly_partitions(v_target);
    END LOOP;

    RETURN v_created;
END;
$$;

REVOKE ALL ON FUNCTION ensure_upcoming_monthly_partitions(DATE, INT) FROM PUBLIC;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        GRANT EXECUTE ON FUNCTION ensure_upcoming_monthly_partitions(DATE, INT) TO settlebook_app;
    END IF;
END
$$;
