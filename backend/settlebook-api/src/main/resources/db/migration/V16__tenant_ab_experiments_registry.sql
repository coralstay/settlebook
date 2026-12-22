-- ---
-- title: V16 테넌트별 동적 A/B 실험 설계 레지스트리 테이블
-- description: '각 테넌트 ID가 코드 수정·재배포 없이 자체 A/B 실험(키·가설·대상 경로·전환 CTA·변형명·트래픽 비율·만료일)을 독립 설계·등록·실행할 수 있는 행 수준 보안(RLS)·낙관적 잠금(@Version) 테이블을 전진 추가(S05)한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 정적 카탈로그의 단일 기본 실험(dashboard_insight_layout)만으로는 B2B 테넌트 ID별로 서로 다른
--   UX 가설과 A/B 실험을 독립 설계·추적·집계할 수 없다.
-- [동작] S05 전진 추가 원칙으로 tenant_ab_experiments 테이블, (tenant_id, experiment_key) 유니크 제약,
--   @Version 낙관적 잠금 컬럼, ENABLE/FORCE RLS 정책, settlebook_app CRUD 최소 권한을 생성한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq :settlebook-api:check 및 make sql-guard로 검증한다.
-- [한계] 테넌트당 등록 가능한 커스텀 A/B 실험 수는 응용 계층에서 최대 50개로 제한해 평가 지연을 통제한다.

CREATE TABLE tenant_ab_experiments (
    id                          UUID         PRIMARY KEY,
    tenant_id                   UUID         NOT NULL REFERENCES tenants(id),
    experiment_key              VARCHAR(64)  NOT NULL,
    name                        VARCHAR(120) NOT NULL,
    hypothesis                  VARCHAR(400) NOT NULL,
    target_route                VARCHAR(160) NOT NULL DEFAULT '/',
    primary_conversion_track_id VARCHAR(96),
    control_variant             VARCHAR(32)  NOT NULL DEFAULT 'control',
    treatment_variant           VARCHAR(32)  NOT NULL DEFAULT 'treatment',
    rollout_percentage          SMALLINT     NOT NULL DEFAULT 50 CHECK (rollout_percentage BETWEEN 0 AND 100),
    status                      VARCHAR(24)  NOT NULL DEFAULT 'RUNNING' CHECK (
        status IN ('DRAFT', 'RUNNING', 'PROMOTED_TREATMENT', 'ROLLED_BACK_CONTROL', 'PAUSED', 'ARCHIVED')
    ),
    expires_at                  DATE,
    created_by                  VARCHAR(120) NOT NULL,
    updated_by                  VARCHAR(120) NOT NULL,
    version                     BIGINT       NOT NULL DEFAULT 0,
    created_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tenant_ab_experiments_tenant_key UNIQUE (tenant_id, experiment_key),
    CONSTRAINT chk_tenant_ab_variants_distinct CHECK (control_variant <> treatment_variant)
);

CREATE INDEX idx_tenant_ab_experiments_tenant_status
    ON tenant_ab_experiments (tenant_id, status, created_at DESC);

ALTER TABLE tenant_ab_experiments ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_ab_experiments FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_tenant_ab_experiments
    ON tenant_ab_experiments
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE tenant_ab_experiments FROM settlebook_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE tenant_ab_experiments TO settlebook_app;
    END IF;
END
$$;
