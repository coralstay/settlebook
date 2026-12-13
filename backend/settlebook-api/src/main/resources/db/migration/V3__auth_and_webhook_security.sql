-- ---
-- title: V3 리프레시 토큰 회전 및 테넌트별 웹훅 서명 키 스키마 마이그레이션
-- description: '리프레시 토큰 계열(family) 회전·재사용 감지용 refresh_tokens 테이블과 테넌트·플랫폼별 웹훅 해시 기반 메시지 인증 코드(HMAC) 비밀키 테이블을 생성한다.'
-- authors: [coralstay]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-13'
-- updated_date: '2026-12-13'
-- ---
-- [왜] 탈취된 리프레시 토큰의 재사용을 계열 단위로 차단하고, 외부 배달 플랫폼 웹훅 서명을
--   테넌트·플랫폼별로 독립 검증·회전할 수 있는 영속 저장소를 제공하기 위해 추가한다.
-- [동작] 토큰 해시 고유 제약과 활성 사용자 부분 인덱스를 갖춘 refresh_tokens 테이블,
--   (tenant_id, platform_code)당 활성 키 1건을 강제하는 부분 고유 인덱스를 포함한
--   tenant_webhook_secrets 테이블을 생성하고 settlebook_app 역할에 CRUD 권한을 부여한다.
-- [확인] Testcontainers PostgreSQL 17 환경에서 Flyway 적용, generateJooq 코드 생성,
--   M1FoundationIntegrationTest ~ M4ReconciliationAndQueryOptimizationTest 통합 테스트로
--   리프레시 토큰 회전 및 테넌트별 웹훅 서명 검증을 확인했다.
-- [한계] 로그인 및 웹훅 테넌트 식별 단계에서 테넌트 문맥 확정 전 조회가 필요하므로 두 테이블에는
--   행 단위 보안(Row-Level Security)을 활성화하지 않았으며, secret_key 컬럼의 외부 키 관리 시스템
--   기반 암호화 저장은 별도 운영 과제로 남긴다.

CREATE TABLE refresh_tokens (
    id          UUID         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES users(id),
    tenant_id   UUID         REFERENCES tenants(id),
    family_id   UUID         NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL UNIQUE,
    issued_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ  NOT NULL,
    rotated_at  TIMESTAMPTZ,
    revoked_at  TIMESTAMPTZ
);

CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_user_active ON refresh_tokens (user_id) WHERE revoked_at IS NULL;

CREATE TABLE tenant_webhook_secrets (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenants(id),
    platform_code VARCHAR(32)  NOT NULL,
    secret_key    VARCHAR(256) NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    rotated_at    TIMESTAMPTZ
);

CREATE UNIQUE INDEX uq_tenant_webhook_active_secret
    ON tenant_webhook_secrets (tenant_id, platform_code)
    WHERE active = TRUE;

GRANT SELECT, INSERT, UPDATE, DELETE ON refresh_tokens, tenant_webhook_secrets TO settlebook_app;
