-- ---
-- title: V24 Cloud SQL 비슈퍼유저 권한 경계 대응 settlebook_app 역할 타임아웃 분리 마이그레이션
-- description: 'V22에서 NOSUPERUSER 변경 실패(42501)와 같은 예외 블록에 묶여 건너뛰어질 수 있던 settlebook_app 역할 기본 타임아웃(statement/lock/idle_in_transaction)을 독립 블록으로 분리 적용한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2027-01-01'
-- updated_date: '2027-01-01'
-- ---
-- [왜] Cloud SQL의 settlebook_admin(cloudsqlsuperuser)은 PostgreSQL SUPERUSER가 아니므로
--   V22의 단일 BEGIN..EXCEPTION 블록에서 ALTER ROLE settlebook_app NOSUPERUSER 구문이 SQLSTATE 42501을 던지면
--   후속 ALTER ROLE settlebook_app SET statement_timeout/lock_timeout/idle_in_transaction_session_timeout이 모두 건너뛰어지는 결함(BREAK-06)을 해소해야 한다.
-- [동작] S05/S06 전진 추가 전용 규칙을 준수해 각 ALTER ROLE SET 타임아웃과 NOCREATEDB/NOCREATEROLE 회수를
--   서로 독립된 BEGIN..EXCEPTION WHEN insufficient_privilege 블록으로 분리 실행한다.
-- [확인] InfrastructureAndScaleCycle3IntegrationTest(pg_db_role_setting 및 비슈퍼유저 CREATEROLE 회귀 검증)와 make sql-guard로 검증한다.
-- [한계] 이미 실행 중인 기존 세션의 GUC는 다음 연결 체크아웃 시점부터 반영되며, 트랜잭션 단위 set_config 보강은 JdbcTenantTransactionExecutor가 병행 유지한다.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'settlebook_app') THEN
        BEGIN
            ALTER ROLE settlebook_app SET statement_timeout = '15000';
        EXCEPTION
            WHEN insufficient_privilege THEN
                RAISE WARNING 'Skipping ALTER ROLE settlebook_app SET statement_timeout due to privilege boundary';
        END;

        BEGIN
            ALTER ROLE settlebook_app SET lock_timeout = '5000';
        EXCEPTION
            WHEN insufficient_privilege THEN
                RAISE WARNING 'Skipping ALTER ROLE settlebook_app SET lock_timeout due to privilege boundary';
        END;

        BEGIN
            ALTER ROLE settlebook_app SET idle_in_transaction_session_timeout = '30000';
        EXCEPTION
            WHEN insufficient_privilege THEN
                RAISE WARNING 'Skipping ALTER ROLE settlebook_app SET idle_in_transaction_session_timeout due to privilege boundary';
        END;

        BEGIN
            ALTER ROLE settlebook_app NOCREATEDB NOCREATEROLE;
        EXCEPTION
            WHEN insufficient_privilege THEN
                RAISE WARNING 'Skipping ALTER ROLE settlebook_app NOCREATEDB NOCREATEROLE due to privilege boundary';
        END;
    END IF;
END
$$;
