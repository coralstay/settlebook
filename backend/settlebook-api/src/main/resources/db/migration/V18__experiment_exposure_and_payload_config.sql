-- ---
-- title: V18 실험 노출 2단계(ASSIGNED·VIEWED) 및 변형별 구성 페이로드(JSONB) 확장 마이그레이션
-- description: 'ux_telemetry_events에 EXPERIMENT_EXPOSURE 유형과 exposure_stage 컬럼을 추가하고, tenant_ab_experiments에 변형별 구성 페이로드(control_payload_json·treatment_payload_json)를 S05 전진 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 노출 희석 없는 A/B 실험 분모(ASSIGNED·VIEWED 2단계 노출)를 기록하고, 추후 Server-Driven UI로 확장할 수 있는
--   양방향 문(Two-Way Door) 이음매로 변형별 JSONB 페이로드를 테넌트 실험 레지스트리에 저장해야 한다.
-- [동작] ux_telemetry_events에 nullable exposure_stage 컬럼을 추가하고 event_type CHECK 제약을 확장하며,
--   tenant_ab_experiments에 DEFAULT '{}'::jsonb인 control_payload_json·treatment_payload_json 컬럼을 전진 추가한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq 및 make sql-guard로 검증한다.
-- [한계] 기존 구 리비전 호환성을 위해 exposure_stage는 NULL 허용으로 유지하고 페이로드 크기는 응용 계층에서 제한한다.

ALTER TABLE ux_telemetry_events
    ADD COLUMN exposure_stage VARCHAR(16)
        CHECK (exposure_stage IS NULL OR exposure_stage IN ('ASSIGNED', 'VIEWED'));

ALTER TABLE ux_telemetry_events
    DROP CONSTRAINT IF EXISTS ux_telemetry_events_event_type_check;

ALTER TABLE ux_telemetry_events
    ADD CONSTRAINT ux_telemetry_events_event_type_check CHECK (
        event_type IN (
            'PAGE_VIEW',
            'UI_CLICK',
            'SCROLL_DEPTH',
            'WEB_VITAL',
            'RAGE_CLICK',
            'CTA_CONVERSION',
            'EXPERIMENT_EXPOSURE'
        )
    );

CREATE INDEX idx_ux_telemetry_tenant_exp_exposure
    ON ux_telemetry_events (tenant_id, experiment_key, exposure_stage, created_at DESC)
    WHERE event_type = 'EXPERIMENT_EXPOSURE';

ALTER TABLE tenant_ab_experiments
    ADD COLUMN control_payload_json   JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN treatment_payload_json JSONB NOT NULL DEFAULT '{}'::jsonb;
