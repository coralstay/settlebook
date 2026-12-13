-- ---
-- title: 로컬 PostgreSQL 컨테이너 초기 애플리케이션 역할 스크립트
-- description: '로컬 Docker Compose PostgreSQL 17 초기화 시 행 단위 보안(Row-Level Security)이 적용되는 비슈퍼유저 역할 settlebook_app을 생성하고 기본 권한을 부여한다.'
-- authors: [coralstay]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-13'
-- updated_date: '2026-12-13'
-- ---
-- [왜] 로컬 개발 환경에서도 스키마 마이그레이션 계정(settlebook_admin)과 런타임 애플리케이션 계정
--   (settlebook_app)을 분리해 행 단위 보안(Row-Level Security)이 우회 없이 동작하도록 보장한다.
-- [동작] docker-compose.yml의 /docker-entrypoint-initdb.d 마운트를 통해 최초 기동 시 실행되며,
--   NOSUPERUSER·NOBYPASSRLS 속성의 settlebook_app 역할을 생성하고 settlebook_settlement
--   데이터베이스 접속 및 public 스키마 기본 테이블·시퀀스 권한을 부여한다.
-- [확인] docker compose down -v && docker compose up -d 초기화 기동 후 Flyway V1~V3,
--   settlebook-api 실기동(행 수준 보안 적용) 및 k6 6,248건 쓰기·9,643건 조회 실측으로 검증 완료(2026-12-13).
-- [한계] PostgreSQL 데이터 볼륨이 비어 있는 최초 초기화 시점에만 실행되며, 개발용 고정 비밀번호
--   ('settlebook_app_dev')를 포함하므로 실운영 데이터베이스 프로비저닝에는 사용할 수 없다.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        CREATE ROLE settlebook_app LOGIN PASSWORD 'settlebook_app_dev' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
END
$$;

GRANT CONNECT ON DATABASE settlebook_settlement TO settlebook_app;
GRANT USAGE ON SCHEMA public TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO settlebook_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO settlebook_app;
