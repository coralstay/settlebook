-- ---
-- title: V21 다중 인스턴스 Key-Only 캐시 무효화 버전 에포크(cache_versions) 마이그레이션
-- description: 'Tier 0 서버리스(Cloud Run cpu_idle=true) 환경에서 페이로드 Push 없이 8바이트 버전 에포크 키만으로 다중 인스턴스 L4a 캐시 무효화를 동기화하는 테이블을 S05 전진 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-24'
-- updated_date: '2026-12-24'
-- ---
-- [왜] Cloud Run cpu_idle=true 환경에서는 백그라운드 PG LISTEN 스레드가 유휴 시 스로틀링될 수 있고 db-f1-micro의
--   커넥션 예산(25개)을 상시 점유하므로, 쓰기 트랜잭션 커밋과 원자적으로 증가하는 8바이트 경량 버전 키 테이블이 필요하다.
-- [동작] S05 전진 추가 원칙으로 cache_versions(tenant_id, namespace, version_epoch, updated_at) 테이블,
--   허용 네임스페이스 CHECK 제약, ENABLE/FORCE RLS 정책 및 settlebook_app SELECT/INSERT/UPDATE 최소 권한을 생성한다.
-- [확인] ./backend/gradlew -p backend :settlebook-api:generateJooq 및 make sql-guard로 검증한다.
-- [한계] Tier 1(Memorystore for Valkey) 전환 시에는 Valkey Key-Only Pub/Sub 또는 CLIENT TRACKING이 주 채널이 되며 이 테이블은 폴백 안전망 역할을 한다.

CREATE TABLE cache_versions (
    tenant_id      UUID         NOT NULL REFERENCES tenants(id),
    namespace      VARCHAR(48)  NOT NULL
        CHECK (namespace IN (
            'tenant_ui_profile',
            'ab_rollout_override',
            'closed_month_summary',
            'rule_version_snapshot'
        )),
    version_epoch  BIGINT       NOT NULL DEFAULT 1,
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, namespace)
);

ALTER TABLE cache_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE cache_versions FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_cache_versions
    ON cache_versions
    USING (tenant_id = current_app_tenant_id())
    WITH CHECK (tenant_id = current_app_tenant_id());

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        REVOKE ALL ON TABLE cache_versions FROM settlebook_app;
        GRANT SELECT, INSERT, UPDATE ON TABLE cache_versions TO settlebook_app;
    END IF;
END
$$;
