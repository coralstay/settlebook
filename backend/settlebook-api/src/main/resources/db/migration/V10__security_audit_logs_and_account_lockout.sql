-- ---
-- title: V10 불변 보안 감사 로그(접속·권한변경·다운로드 기록) 및 연속 인증 실패 계정 잠금 마이그레이션
-- description: '개인정보의 안전성 확보조치 기준 제5조·제8조 및 클라우드컴퓨팅법 준수를 위해 users 계정 잠금 컬럼과 불변·행 수준 보안 적용 security_audit_logs 테이블을 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-21'
-- updated_date: '2026-12-21'
-- ---
-- [왜] 개인정보의 안전성 확보조치 기준 제5조(접근 권한 부여·변경·말소 내역 3년 보관 및 인증 실패 횟수 초과 시
--   접근 제한)와 제8조(식별자·접속일시·접속지 IP·처리 대상·수행 업무 5대 항목 1~2년 보관 및 위·변조 방지)를
--   데이터베이스 엔진 수준에서 강제해야 한다.
-- [동작] S05 전진 추가 전용 원칙으로 users에 failed_login_attempts·locked_until·password_changed_at 컬럼을 추가하고,
--   security_audit_logs 테이블에 SELECT/INSERT 최소 권한, 테넌트 격리 행 수준 보안(ENABLE/FORCE RLS) 및
--   prevent_immutable_audit_mutation() 불변 트리거를 적용한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway·jOOQ 코드 생성·ComplianceHardeningIntegrationTest) 및 sql_migration_guard.py로 검증한다.
-- [한계] 미인증 알 수 없는 이메일 로그인 실패와 SUPER_ADMIN 전역 이벤트는 tenant_id가 NULL로 적재되며,
--   테넌트 조회 정책(tenant_id = current_app_tenant_id())에 의해 일반 고객사에서는 열람할 수 없다.

-- 1. Account lockout and password rotation tracking columns on users (S05 additive-only)
ALTER TABLE users
    ADD COLUMN failed_login_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_login_attempts >= 0),
    ADD COLUMN locked_until          TIMESTAMPTZ,
    ADD COLUMN password_changed_at   TIMESTAMPTZ;

-- 2. Immutable Security Audit & Access Privilege Log (PIPA Safety Measures Articles 5 & 8)
CREATE TABLE security_audit_logs (
    id                 UUID         PRIMARY KEY,
    tenant_id          UUID         REFERENCES tenants(id),
    actor_user_id      UUID,
    actor_email_masked VARCHAR(160) NOT NULL,
    actor_role         VARCHAR(32)  NOT NULL,
    event_category     VARCHAR(32)  NOT NULL
                       CHECK (event_category IN (
                           'AUTH',
                           'ACCESS_CONTROL',
                           'SECRET_MANAGEMENT',
                           'DATA_EXPORT',
                           'ACCOUNTING_CONTROL'
                       )),
    action             VARCHAR(64)  NOT NULL,
    target_type        VARCHAR(48),
    target_id          VARCHAR(128),
    outcome            VARCHAR(24)  NOT NULL
                       CHECK (outcome IN ('SUCCESS', 'FAILURE', 'LOCKED', 'DENIED')),
    client_ip          VARCHAR(64)  NOT NULL,
    detail             VARCHAR(500),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_security_audit_logs_tenant_created
    ON security_audit_logs (tenant_id, created_at DESC, id DESC);

CREATE INDEX idx_security_audit_logs_tenant_cat_created
    ON security_audit_logs (tenant_id, event_category, created_at DESC);

CREATE INDEX idx_security_audit_logs_actor_created
    ON security_audit_logs (actor_user_id, created_at DESC);

-- 3. Enforce least-privilege append-only grants, fail-closed RLS, and anti-tampering trigger
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE security_audit_logs FROM settlebook_app;
        GRANT SELECT, INSERT ON TABLE security_audit_logs TO settlebook_app;
    END IF;
END
$$;

ALTER TABLE security_audit_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE security_audit_logs FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_select_security_audit_logs
    ON security_audit_logs
    FOR SELECT
    USING (tenant_id = current_app_tenant_id());

CREATE POLICY tenant_isolation_insert_security_audit_logs
    ON security_audit_logs
    FOR INSERT
    WITH CHECK (tenant_id IS NULL OR tenant_id = current_app_tenant_id());

CREATE TRIGGER trg_immutable_security_audit_logs
    BEFORE UPDATE OR DELETE ON security_audit_logs
    FOR EACH ROW EXECUTE FUNCTION prevent_immutable_audit_mutation();
