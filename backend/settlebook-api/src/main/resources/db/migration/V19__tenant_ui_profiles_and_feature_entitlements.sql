-- ---
-- title: V19 테넌트별 UI 프로필 및 메뉴 기능 권한(tenant_ui_profiles) 마이그레이션
-- description: '단일 일관 레이아웃 위에서 테넌트별 표시명·강조색 토큰(5종)·공개 포털 헤드라인·기본 홈 경로·메뉴 기능 권한(JSONB)을 행 수준 보안(RLS) 아래 저장하는 테이블을 S05 전진 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-22'
-- updated_date: '2026-12-22'
-- ---
-- [왜] 테넌트별 화면 분기를 프론트엔드 하드코딩 없이 설정 주도 단일 UI(Configuration-Driven Single UI)로
--   제공하고, 공개 진입 포털(/tenants/[tenantCode]) 브랜드 정보와 사이드바 메뉴 ON/OFF 권한을 데이터베이스에 저장해야 한다.
-- [동작] S05 전진 추가 원칙으로 tenant_ui_profiles 테이블, 허용 토큰 CHECK 제약, 낙관적 잠금(@Version),
--   ENABLE/FORCE RLS 정책 및 settlebook_app SELECT/INSERT/UPDATE 최소 권한을 생성한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq 및 make sql-guard로 검증한다.
-- [한계] 메뉴 기능 권한은 OpenFeature 역할·환경 상한 아래에서만 비활성화(교집합)할 수 있으며 권한 상승은 허용하지 않는다.

CREATE TABLE tenant_ui_profiles (
    tenant_id                 UUID         PRIMARY KEY REFERENCES tenants(id),
    display_name              VARCHAR(120) NOT NULL,
    brand_accent_token        VARCHAR(16)  NOT NULL DEFAULT 'indigo'
        CHECK (brand_accent_token IN ('indigo', 'emerald', 'sky', 'amber', 'rose')),
    landing_headline          VARCHAR(160) NOT NULL,
    landing_subheadline       VARCHAR(320) NOT NULL,
    default_home_route        VARCHAR(64)  NOT NULL DEFAULT '/'
        CHECK (default_home_route IN ('/', '/ledgers', '/orders', '/rules', '/reconciliation', '/vouchers')),
    feature_entitlements_json JSONB        NOT NULL DEFAULT '{}'::jsonb,
    updated_by                VARCHAR(120) NOT NULL,
    version                   BIGINT       NOT NULL DEFAULT 0,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ  NOT NULL DEFAULT now()
);

ALTER TABLE tenant_ui_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_ui_profiles FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_tenant_ui_profiles
    ON tenant_ui_profiles
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE tenant_ui_profiles FROM settlebook_app;
        GRANT SELECT, INSERT, UPDATE ON TABLE tenant_ui_profiles TO settlebook_app;
    END IF;
END
$$;
