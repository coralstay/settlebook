-- ---
-- title: V14 런타임 A/B 실험 트래픽 비율 제어 및 승격·롤백 오버라이드 테이블
-- description: '재배포 없이 테넌트별 OpenFeature A/B 실험 트래픽 비율(0~100%) 조정·treatment 승격(100%)·control 즉시 롤백(0%)을 저장하는 행 수준 보안(RLS)·낙관적 잠금(@Version) 테이블을 전진 추가(S05)한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 정적 환경 변수 기반 A/B 비율 설정은 리포트에서 승자를 확인하거나 회귀를 탐지했을 때 재배포 없이는
--   비율 변경·승격·롤백이 불가능하므로, 테넌트 격리된 런타임 제어면 저장소가 필요하다.
-- [동작] S05 전진 추가 원칙으로 experiment_rollout_overrides 테이블, (tenant_id, experiment_key) 유니크 제약,
--   낙관적 잠금용 version BIGINT 컬럼, ENABLE/FORCE RLS 정책, settlebook_app CRUD 최소 권한을 생성한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq :settlebook-api:check 및 make sql-guard로 검증한다.
-- [한계] 실험 상태 변경 이력의 불변 감사는 기존 security_audit_logs 테이블과 원자 트랜잭션으로 연동해 보관한다.

CREATE TABLE experiment_rollout_overrides (
    id                 UUID         PRIMARY KEY,
    tenant_id          UUID         NOT NULL REFERENCES tenants(id),
    experiment_key     VARCHAR(64)  NOT NULL,
    rollout_percentage SMALLINT     NOT NULL CHECK (rollout_percentage BETWEEN 0 AND 100),
    status             VARCHAR(24)  NOT NULL CHECK (
        status IN ('RUNNING', 'PROMOTED_TREATMENT', 'ROLLED_BACK_CONTROL', 'PAUSED')
    ),
    reason             VARCHAR(240),
    updated_by         VARCHAR(120) NOT NULL,
    version            BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_experiment_rollout_tenant_key UNIQUE (tenant_id, experiment_key)
);

CREATE INDEX idx_experiment_rollout_tenant_updated
    ON experiment_rollout_overrides (tenant_id, updated_at DESC);

ALTER TABLE experiment_rollout_overrides ENABLE ROW LEVEL SECURITY;
ALTER TABLE experiment_rollout_overrides FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_experiment_rollout_overrides
    ON experiment_rollout_overrides
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE experiment_rollout_overrides FROM settlebook_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE experiment_rollout_overrides TO settlebook_app;
    END IF;
END
$$;
