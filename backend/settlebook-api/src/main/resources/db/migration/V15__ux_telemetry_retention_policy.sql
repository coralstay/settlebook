-- ---
-- title: V15 UX 텔레메트리 90일 보존 주기 제한 배치 정리 SECURITY DEFINER 함수
-- description: 'ux_telemetry_events의 수정(UPDATE)과 임의 삭제(DELETE)는 계속 차단하면서, 90일 경과 비개인정보 행동 로그만 테넌트 행 수준 보안(RLS) 하에서 제한 배치로 안전하게 파기하는 SECURITY DEFINER 함수를 전진 추가(S05)한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] ux_telemetry_events는 상법·세법·접속기록 법정 보존 대상이 아닌 비개인정보 UX 행동 로그이므로,
--   90일 경과 데이터를 주기적으로 정리하지 않으면 Cloud SQL 20 GB 저장소가 팽창한다.
-- [동작] prevent_ux_telemetry_mutation() 트리거 함수로 UPDATE는 영구 차단하고 DELETE는 트랜잭션 로컬 플래그
--   app.allow_ux_retention_purge='true'일 때만 허용하며, SECURITY DEFINER 함수 purge_expired_ux_telemetry_events()가
--   current_app_tenant_id()와 30일 이상 경과 컷오프·FOR UPDATE SKIP LOCKED 제한 배치를 강제한 뒤 안전하게 삭제한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq :settlebook-api:check 및 make sql-guard로 검증한다.
-- [한계] 주간 500만 행을 초과하는 대규모 트래픽 구간에서는 별도 월별 레인지 파티셔닝 전환이 필요하다.

CREATE OR REPLACE FUNCTION prevent_ux_telemetry_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'ux_telemetry_events is append-only (UPDATE forbidden)';
    END IF;
    IF TG_OP = 'DELETE' AND current_setting('app.allow_ux_retention_purge', true) = 'true' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'ux_telemetry_events is immutable: direct % forbidden (use purge_expired_ux_telemetry_events)', TG_OP;
END;
$$;

CREATE OR REPLACE TRIGGER trg_immutable_ux_telemetry_events
    BEFORE UPDATE OR DELETE ON ux_telemetry_events
    FOR EACH ROW EXECUTE FUNCTION prevent_ux_telemetry_mutation();

CREATE OR REPLACE FUNCTION purge_expired_ux_telemetry_events(
    p_cutoff      TIMESTAMPTZ,
    p_batch_limit INT
)
RETURNS INT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tenant_id UUID;
    v_deleted   INT := 0;
BEGIN
    v_tenant_id := current_app_tenant_id();
    IF v_tenant_id IS NULL THEN
        RAISE EXCEPTION 'Tenant RLS context (app.current_tenant_id) is required for UX telemetry retention purge';
    END IF;
    IF p_cutoff IS NULL OR p_cutoff > now() - interval '30 days' THEN
        RAISE EXCEPTION 'UX telemetry purge cutoff must be older than 30 days (received: %)', p_cutoff;
    END IF;
    IF p_batch_limit IS NULL OR p_batch_limit < 1 OR p_batch_limit > 5000 THEN
        RAISE EXCEPTION 'p_batch_limit must be between 1 and 5000 (received: %)', p_batch_limit;
    END IF;

    PERFORM set_config('app.allow_ux_retention_purge', 'true', true);
    DELETE FROM ux_telemetry_events
    WHERE id IN (
        SELECT id
        FROM ux_telemetry_events
        WHERE tenant_id = v_tenant_id
          AND created_at < p_cutoff
        ORDER BY created_at ASC, id ASC
        LIMIT p_batch_limit
        FOR UPDATE SKIP LOCKED
    );
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    PERFORM set_config('app.allow_ux_retention_purge', 'false', true);
    RETURN v_deleted;
END;
$$;

REVOKE ALL ON FUNCTION purge_expired_ux_telemetry_events(TIMESTAMPTZ, INT) FROM PUBLIC;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        GRANT EXECUTE ON FUNCTION purge_expired_ux_telemetry_events(TIMESTAMPTZ, INT) TO settlebook_app;
    END IF;
END
$$;
