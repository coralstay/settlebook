-- ---
-- title: V17 사용자 유입 귀속(UTM·Referrer) 및 익명->로그인 신원 연결 테이블
-- description: '공개 유입 경로 매개변수(UTM)와 유입 호스트(referrer_host)를 테넌트 격리(RLS) 추가 전용 테이블에 기록하고, 로그인 커밋 시 익명 방문자 식별자를 인증 사용자와 연결하는 테이블과 90일 보존 주기 파기 확장을 전진 추가(S05)한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 로그인 전 공개 유입(UTM·Referrer)과 로그인 후 테넌트 사용자 행동을 연결하지 못하면
--   유입 채널별 전환 퍼널과 테넌트별 획득 성과를 측정할 수 없다.
-- [동작] S05 전진 추가 원칙으로 acquisition_touches(추가 전용 + RLS + UPDATE/직접 DELETE 차단 트리거)와
--   visitor_identity_links(유니크 신원 연결 + RLS)를 생성하고, V15 purge_expired_ux_telemetry_events()가
--   90일 경과 acquisition_touches도 동일한 제한 배치로 함께 파기하도록 확장한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq :settlebook-api:check 및 make sql-guard로 검증한다.
-- [한계] 개인정보(IP 원문·이메일·쿼리 토큰)는 저장하지 않으며 허용 문자 정규식을 통과한 UTM·호스트명만 보관한다.

CREATE TABLE acquisition_touches (
    id                   UUID         PRIMARY KEY,
    tenant_id            UUID         NOT NULL REFERENCES tenants(id),
    anonymous_visitor_id VARCHAR(64)  NOT NULL,
    landing_route        VARCHAR(160) NOT NULL DEFAULT '/',
    utm_source           VARCHAR(64)  NOT NULL DEFAULT 'direct',
    utm_medium           VARCHAR(64)  NOT NULL DEFAULT 'none',
    utm_campaign         VARCHAR(96),
    utm_content          VARCHAR(96),
    utm_term             VARCHAR(96),
    referrer_host        VARCHAR(120),
    viewport_bucket      VARCHAR(16)  NOT NULL DEFAULT 'DESKTOP' CHECK (viewport_bucket IN ('MOBILE', 'TABLET', 'DESKTOP')),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_acquisition_touches_tenant_created
    ON acquisition_touches (tenant_id, created_at DESC, id DESC);

CREATE INDEX idx_acquisition_touches_tenant_visitor
    ON acquisition_touches (tenant_id, anonymous_visitor_id, created_at ASC, id ASC);

ALTER TABLE acquisition_touches ENABLE ROW LEVEL SECURITY;
ALTER TABLE acquisition_touches FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_acquisition_touches
    ON acquisition_touches
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

CREATE OR REPLACE TRIGGER trg_immutable_acquisition_touches
    BEFORE UPDATE OR DELETE ON acquisition_touches
    FOR EACH ROW EXECUTE FUNCTION prevent_ux_telemetry_mutation();

CREATE TABLE visitor_identity_links (
    id                   UUID        PRIMARY KEY,
    tenant_id            UUID        NOT NULL REFERENCES tenants(id),
    anonymous_visitor_id VARCHAR(64) NOT NULL,
    user_id              UUID        NOT NULL,
    session_family_id    UUID        NOT NULL,
    linked_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_visitor_identity_links_tenant_visitor_user
        UNIQUE (tenant_id, anonymous_visitor_id, user_id)
);

CREATE INDEX idx_visitor_identity_links_tenant_user
    ON visitor_identity_links (tenant_id, user_id, linked_at DESC);

ALTER TABLE visitor_identity_links ENABLE ROW LEVEL SECURITY;
ALTER TABLE visitor_identity_links FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_visitor_identity_links
    ON visitor_identity_links
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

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
    v_tenant_id        UUID;
    v_deleted_ux       INT := 0;
    v_deleted_acq      INT := 0;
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
    GET DIAGNOSTICS v_deleted_ux = ROW_COUNT;

    DELETE FROM acquisition_touches
    WHERE id IN (
        SELECT id
        FROM acquisition_touches
        WHERE tenant_id = v_tenant_id
          AND created_at < p_cutoff
        ORDER BY created_at ASC, id ASC
        LIMIT p_batch_limit
        FOR UPDATE SKIP LOCKED
    );
    GET DIAGNOSTICS v_deleted_acq = ROW_COUNT;

    PERFORM set_config('app.allow_ux_retention_purge', 'false', true);
    RETURN v_deleted_ux + v_deleted_acq;
END;
$$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE acquisition_touches FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE acquisition_touches TO settlebook_app;
        REVOKE ALL ON TABLE visitor_identity_links FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE visitor_identity_links TO settlebook_app;
    END IF;
END
$$;
