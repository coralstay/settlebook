-- ---
-- title: V11 TOTP 2차 인증(RFC 6238) 및 다중 디바이스 세션 메타데이터 마이그레이션
-- description: '개인정보의 안전성 확보조치 기준 제6조 제2항(외부 접속 2차 인증)과 OWASP 세션 관리 기준을 충족하기 위해 users TOTP 컬럼과 refresh_tokens 세션 메타데이터 컬럼을 전진 추가한다.'
-- authors: [coralstay, ai-antigravity]
-- license: Apache-2.0
-- status: draft
-- created_date: '2026-12-21'
-- updated_date: '2026-12-21'
-- ---
-- [왜] 개인정보의 안전성 확보조치 기준 제6조 제2항은 외부 망에서 개인정보처리시스템에 접속할 때 안전한
--   인증수단(2차 인증)을 요구하며, OWASP 세션 관리 기준은 사용자가 자신의 활성 세션을 조회하고 개별·전체
--   폐기할 수 있는 디바이스 가시성을 요구한다.
-- [동작] S05 전진 추가 전용 원칙으로 users에 TOTP 비밀키(AES-256-GCM 암호문)·활성 여부·검증 시각·
--   재전송 방지용 마지막 사용 스텝·1회용 복구코드 SHA-256 해시 배열을 추가하고, refresh_tokens에
--   발급 시점 클라이언트 IP와 User-Agent 요약을 추가한다.
-- [확인] ./gradlew :settlebook-api:check(Flyway·jOOQ 코드 생성·ComplianceHardeningIntegrationTest) 및 sql_migration_guard.py로 검증한다.
-- [한계] 기존 V1~V10 사용자 행은 totp_enabled=FALSE로 호환 유지되며, TOTP 활성화는 사용자 자가 등록 또는
--   운영 정책에 따른 등록 후 적용된다.

ALTER TABLE users
    ADD COLUMN totp_secret_encrypted  VARCHAR(512),
    ADD COLUMN totp_enabled           BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN totp_verified_at       TIMESTAMPTZ,
    ADD COLUMN totp_last_used_step    BIGINT,
    ADD COLUMN totp_backup_codes_hash TEXT;

ALTER TABLE refresh_tokens
    ADD COLUMN client_ip              VARCHAR(64),
    ADD COLUMN user_agent_summary     VARCHAR(128);
