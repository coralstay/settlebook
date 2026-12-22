-- ---
-- title: V13 퍼스트파티 UX 태깅 텔레메트리 및 OpenFeature A/B 실험 귀속 원장 마이그레이션
-- description: '개인정보(PII) 미수집·불변·행 수준 보안(RLS) 격리 ux_telemetry_events 테이블을 전진 추가(S05)해 클릭·스크롤·Web Vitals·분노 클릭·전환을 백엔드 OpenFeature A/B 변형과 결합 집계한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 외부 유료 분석 SaaS나 제3자 트래커(개인정보 제3자 제공·CSP 완화 위험) 없이 프론트엔드 클릭·스크롤·
--   Web Vitals·전환 이벤트를 수집하고 백엔드 OpenFeature A/B 실험 변형(control vs treatment)별 통계 리포트를 생성해야 한다.
-- [동작] S05 전진 추가 원칙으로 ux_telemetry_events 테이블, 복합 조회 인덱스 3종, 테넌트 행 수준 보안(ENABLE/FORCE RLS),
--   수정·삭제 차단 불변 트리거(prevent_immutable_audit_mutation), settlebook_app SELECT/INSERT 최소 권한을 생성한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq :settlebook-api:check 및 make sql-guard로 검증한다.
-- [한계] 입력 필드 값·이메일·IP 주소 등 개인정보 컬럼을 의도적으로 배제했으며 90일 초과 보존 정리 정책은 후속 유지보수 작업 대상이다.

CREATE TABLE ux_telemetry_events (
    id                 UUID         PRIMARY KEY,
    tenant_id          UUID         NOT NULL REFERENCES tenants(id),
    actor_user_id      UUID         REFERENCES users(id),
    session_id         VARCHAR(64)  NOT NULL,
    cohort_id          VARCHAR(64)  NOT NULL,
    route_path         VARCHAR(160) NOT NULL,
    event_type         VARCHAR(32)  NOT NULL CHECK (
        event_type IN ('PAGE_VIEW', 'UI_CLICK', 'SCROLL_DEPTH', 'WEB_VITAL', 'RAGE_CLICK', 'CTA_CONVERSION')
    ),
    track_id           VARCHAR(96),
    track_section      VARCHAR(64),
    element_role       VARCHAR(32),
    scroll_depth_pct   SMALLINT     CHECK (scroll_depth_pct IS NULL OR scroll_depth_pct IN (25, 50, 75, 100)),
    vital_name         VARCHAR(16)  CHECK (vital_name IS NULL OR vital_name IN ('LCP', 'INP', 'CLS', 'FCP', 'TTFB')),
    vital_value_millis BIGINT       CHECK (vital_value_millis IS NULL OR vital_value_millis >= 0),
    experiment_key     VARCHAR(64)  NOT NULL,
    experiment_variant VARCHAR(32)  NOT NULL,
    viewport_bucket    VARCHAR(16)  NOT NULL CHECK (viewport_bucket IN ('MOBILE', 'TABLET', 'DESKTOP')),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_ux_telemetry_tenant_exp_created
    ON ux_telemetry_events (tenant_id, experiment_key, created_at DESC, id DESC);

CREATE INDEX idx_ux_telemetry_tenant_created
    ON ux_telemetry_events (tenant_id, created_at DESC);

CREATE INDEX idx_ux_telemetry_tenant_route_type
    ON ux_telemetry_events (tenant_id, route_path, event_type, created_at DESC);

ALTER TABLE ux_telemetry_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE ux_telemetry_events FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_ux_telemetry_events
    ON ux_telemetry_events
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

CREATE TRIGGER trg_immutable_ux_telemetry_events
    BEFORE UPDATE OR DELETE ON ux_telemetry_events
    FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE ux_telemetry_events FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE ux_telemetry_events TO settlebook_app;
    END IF;
END
$$;
