---
title: Settlebook SaaS B2B 납품 계약·보안·개인정보보호·KISA 규제 준수 명세서
description: '개인정보 보호법·개인정보의 안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 가이드라인·상법·세법·전자금융거래법·RFC 6238/9116·OWASP 기준의 Settlebook SaaS B2B 납품 요구사항 및 코드·테스트 1:1 추적 명세서'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-21'
updated_date: '2027-01-02'
---

# Settlebook SaaS B2B 납품 계약 · 보안 · 규제 준수 명세서

<!-- [왜] 외식 프랜차이즈 B2B 고객사에 Software as a Service (서비스형 소프트웨어) 형태로 Settlebook을 납품할 때
  충족해야 하는 한국 법령(개인정보 보호법·안전성 확보조치 기준·클라우드컴퓨팅법·약관규제법·상법·국세기본법·전자금융거래법)과
  한국인터넷진흥원(KISA)·개인정보보호위원회 가이드라인 및 국제 보안 표준(RFC·NIST·OWASP)을 로컬 원문 스냅샷·소스코드·자동화 테스트와 1:1로 추적 고정해야 한다. -->
<!-- [동작] references/docs/ 아래에 공식 수집(HTTP 200·SHA-256 봉인, 127건)된 법령·고시·KISA/개인정보위 안내서·국제 표준을 근거로
  SaaS B2B 납품 계약 조항, 개인정보 안전성 확보조치(제4~13조, TOTP 2차 인증·월간 점검·이상행위 탐지·오프보딩 포함),
  KISA 개발보안·암호·제로트러스트·ISMS-P·CSAP 기준, 금융·세무 법정 보존 기한에 대한 구현·검증·한계 경계를 4단 프레임워크(Why·How·Verify·Limit)로 명세한다. -->
<!-- [확인] ComplianceHardeningIntegrationTest, TotpAuthenticatorTest, SecurityAuditAnomalyAnalyzerTest,
  AdminSecretMaskerPropertyTest, P0AndP1HardeningIntegrationTest, JwtKeyConfigTest, WebhookSecretCipherTest,
  ArchitectureBoundaryTest, Frontend Vitest/Playwright(Nonce CSP·COOP/CORP·security.txt·5탭 운영 콘솔),
  Terraform 8/8 테스트 및 docsync check --strict로 전 항목을 기계 검증한다. -->
<!-- [한계] 본 명세는 $0 무료 범위의 소프트웨어·클라우드 기술적 통제를 검증하며, 실제 B2B/공공 납품 시 필요한 법인 조직 요건
  (내부 관리계획 결재·개인정보 보호책임자 지정·연 1회 외부 침투테스트·유료 Cloud SQL Regional HA·CSAP 물리 망분리·KCMVP 검증 암호모듈 전환)은
  적용 경계(제6절)로 명시 분리한다. -->

- **연계 계약·운영 문서**: [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) · [사이트 신뢰성 공학(SRE) 운영 기준](SRE_OPERATIONS_STANDARD.md) · [OWASP 보안 감사 리포트](../security/owasp-audit-report.md) · [공식 법령·표준·가이드라인 로컬 원문 목차](../../references/docs/README.md)

---

## 1. 왜 필요한가 (Why · SaaS B2B 납품 규제와 기술 통제 배경)

외식 프랜차이즈 본사와 다점포 가맹점의 매출·수수료·세무 원장을 처리하는 `Software as a Service (서비스형 소프트웨어)`를 기업 고객(B2B)에 납품하려면 단순 기능 구현만으로 계약·감사를 통과할 수 없습니다.

1. **개인정보 보호법 및 개인정보의 안전성 확보조치 기준 (개인정보보호위원회고시 제2026-9호)**: 계정 권한 부여·변경·말소 내역 3년 보관(제5조 제3항), 비밀번호 작성규칙(제5조 제5항), 일정 횟수 이상 인증 실패 시 접근 제한 및 해제 통제(제5조 제6항), 외부 접속 2차 인증(제6조 제2항), 비밀번호 일방향 암호화·전송 구간 암호화(제7조), 5대 법정 항목(식별자·접속일시·접속지 IP·처리 대상·수행 업무) 접속기록 1~2년 보관·위변조 방지·월 1회 이상 점검 및 이상행위 탐지(제8조), 출력·다운로드 통제(제12조), 개인정보 파기(제13조·법 제21조)를 의무화합니다.
2. **클라우드컴퓨팅 발전 및 이용자 보호에 관한 법률 (법률 제21066호) 및 과기정통부 고시**: 서비스 품질·성능 7대 기준(제23조), 표준계약서 권고(제24조), 침해사고·유출·사전 미고지 중단 즉시 통지(제25조), 이용자 정보 저장 국가 공개(제26조), 계약·사업 종료 시 이용자 정보 반환 및 파기(제27조 제3~4항), 과실 입증 책임 전환 손해배상(제29조)을 규정합니다.
3. **한국인터넷진흥원(KISA) 개발보안·암호·제로트러스트·인증 기준**: 소프트웨어 보안약점 49종 제거, JavaScript 시큐어코딩(안전한 난수·XSS/CSP), 인증된 암호화(`AES-256-GCM`)·키 관리·`RS256` 다중 공개키 회전, 제로트러스트 내부 호출 인증(`X-Serverless-Authorization`), 시크릿별 최소 권한(`Least Privilege`), 취약점 제보 창구(`RFC 9116 security.txt`), ISMS-P 및 CSAP 통제 항목 준수가 요구됩니다.
4. **상법·국세기본법·전자금융거래법·부가가치세법**: 상업장부 10년(상법 제33조), 국세 장부·증거서류 5년(국세기본법 제85조의3), 전자금융거래기록 5년(전자금융거래법 제22조)의 보존과 위·변조 불가 원장을 요구합니다.

---

## 2. 로컬 수집 근거 원문 매핑 (`references/docs/`, 127건)

모든 기준 조항은 `references/manifest.json` 및 `references/sync_references.py`를 통해 공식 정부·표준 기관에서 직접 수집(`HTTP 200`, 원문 `SHA-256` 기록, 유료 표준 무단 복제 0건)한 로컬 문서를 근거로 삼습니다.

| 분류 | 로컬 근거 원문 (`references/docs/`) | 핵심 적용 조항·기준 |
| :--- | :--- | :--- |
| **개인정보 보호 법령·안내서** | [개인정보 보호법](../../references/docs/korean-laws-saas/pipa-act.md) · [시행령](../../references/docs/korean-laws-saas/pipa-enforcement-decree.md) · [개인정보의 안전성 확보조치 기준(2026.7.1.)](../../references/docs/korean-laws-saas/pipa-safety-measures-standard.md) · [안전성 확보조치 기준 안내서(2026.11.)](../../references/docs/kisa-pipc-guidelines/pipc-safety-measures-manual-2026.md) · [유출등 대응 안내서(2026.09.)](../../references/docs/kisa-pipc-guidelines/pipc-breach-response-manual-2026.md) | 법 제21조·제29조, 기준 제4~13조(권한 3년, 실패 잠금·해제, 2차 인증, 암호화, 5대 접속기록 1~2년·월간 점검·이상행위 탐지·위변조 방지, 출력 통제, 파기) |
| **클라우드·SaaS 계약 법령** | [클라우드컴퓨팅법](../../references/docs/korean-laws-saas/cloud-computing-act.md) · [시행령](../../references/docs/korean-laws-saas/cloud-computing-enforcement-decree.md) · [품질·성능 기준 고시](../../references/docs/korean-laws-saas/cloud-service-quality-performance-standard.md) · [CSAP 보안인증 고시](../../references/docs/korean-laws-saas/cloud-service-csap-security-notice.md) · [약관규제법](../../references/docs/korean-laws-saas/standard-contracts-regulation-act.md) · [정보통신망법](../../references/docs/korean-laws-saas/information-network-act.md) | 법 제23~29조(품질·성능 7대 지표, 표준계약서, 침해사고 통지, 저장 국가 공개, 계약 종료 반환·오프보딩 파기, 손해배상) |
| **KISA 개발보안·암호·인증** | [소프트웨어 개발보안 가이드](../../references/docs/kisa-pipc-guidelines/kisa-sw-dev-security-guide.md) · [보안약점 진단가이드](../../references/docs/kisa-pipc-guidelines/kisa-sw-weakness-diagnosis-guide.md) · [JavaScript 시큐어코딩 가이드](../../references/docs/kisa-pipc-guidelines/kisa-js-secure-coding-guide.md) · [제로트러스트 가이드라인 2.0](../../references/docs/kisa-pipc-guidelines/kisa-zero-trust-guideline-2-0.md) · [ISMS-P 인증기준 안내서](../../references/docs/kisa-pipc-guidelines/kisa-ismsp-criteria-guide.md) · [ISMS-P 고시](../../references/docs/korean-laws-saas/isms-p-certification-notice.md) · [공공시스템 구축·운영 지침](../../references/docs/korean-laws-saas/public-system-secure-dev-directive.md) · [양자내성암호 전환 가이드 2026](../../references/docs/kisa-pipc-guidelines/kisa-pqc-transition-guide-2026.md) · [SEED 검증대상 암호알고리즘](../../references/docs/kisa-pipc-guidelines/kisa-seed-kcmvp-algorithms.md) | 보안약점 49종, 안전한 난수, 비밀번호 규칙(ISMS-P 2.5.3), 암호 알고리즘·키 관리, 제로트러스트 내부 인증 |
| **회계·세무·전자금융 법령** | [상법](../../references/docs/korean-laws-saas/commercial-act.md) · [국세기본법](../../references/docs/korean-laws-saas/framework-act-on-national-taxes.md) · [전자금융거래법](../../references/docs/korean-laws-saas/electronic-financial-transactions-act.md) · [부가가치세법](../../references/docs/korean-laws-saas/value-added-tax-act.md) | 상법 제33조(10년), 국세기본법 제85조의3(5년), 전자금융거래법 제22조(5년), 부가세 과세·면세·에누리 |
| **국제 보안·인증·세션·헤더·파기 표준** | [RFC 4226 HOTP](../../references/docs/security-standards/rfc4226-hotp.md) · [RFC 6238 TOTP](../../references/docs/security-standards/rfc6238-totp.md) · [RFC 9116 security.txt](../../references/docs/security-standards/rfc9116-security-txt.md) · [RFC 7515/7517/7638](../../references/docs/security-standards/rfc7517-jwk.md) · [W3C CSP Level 3](../../references/docs/security-standards/w3c-csp-level-3.md) · [NIST SP 800-38D](../../references/docs/security-standards/nist-sp-800-38d-aes-gcm.md) · [NIST SP 800-63B-4](../../references/docs/security-standards/nist-sp-800-63b-authentication.md) · [NIST SP 800-53r5](../../references/docs/security-standards/nist-sp-800-53-r5-controls.md) · [NIST SP 800-57](../../references/docs/security-standards/nist-sp-800-57-key-management.md) · [NIST SP 800-88 파기](../../references/docs/security-standards/nist-sp-800-88-media-sanitization.md) · [OWASP Authentication](../../references/docs/security-standards/owasp-authentication-cheat-sheet.md) · [OWASP MFA](../../references/docs/security-standards/owasp-mfa-cheat-sheet.md) · [OWASP Session](../../references/docs/security-standards/owasp-session-management-cheat-sheet.md) · [OWASP HTTP Headers](../../references/docs/security-standards/owasp-http-headers-cheat-sheet.md) · [OWASP Password Storage](../../references/docs/security-standards/owasp-password-storage-cheat-sheet.md) · [Google Cloud ISO 27001/27017/27018/K-ISMS/SOC 2](../../references/docs/sla-sre-standards/gcp-compliance-iso-27017.md) | `TOTP` 2차 인증, `security.txt`, 다중 기기 세션 폐기, `COOP/CORP/Permissions-Policy/no-store`, `JWK/JWKS` 회전, `Nonce CSP`, `AES-256-GCM`, 파기·비식별화, 클라우드 공동책임 통제 |

---

## 3. SaaS B2B 납품 계약 조건 1:1 이행 매트릭스 (How · 클라우드컴퓨팅법 · 표준계약서 · 약관규제법)

| 계약 필수 조항 | 법적·표준 근거 | Settlebook 구현 및 계약 조건 | 검증 근거 (`Verify`) |
| :--- | :--- | :--- | :--- |
| **1. 서비스 수준 협약(SLA)·크레딧 보상** | 클라우드컴퓨팅법 제23~24조, [품질·성능 기준 고시](../../references/docs/korean-laws-saas/cloud-service-quality-performance-standard.md) 제4조(7대 항목), [SLA/SLO 계약서](SLA_SLO_CONTRACT.md) | Tier 1(`99.50%`), Tier 2(`99.80%`) 월간 가동률 계약(단일 리전 복합 상한 `99.85%` 이내), 미달 시 월 요금 `10% / 25% / 50%` 크레딧 차감, `SEV-1` 15분 최초 응답 | [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md), `scripts/reports/generate_ops_report.py` |
| **2. 데이터 저장 국가·리전 고지** | 클라우드컴퓨팅법 제26조 제1항 | 기본 데이터 저장 리전 대한민국 서울(`asia-northeast3`, Cloud Run · Cloud SQL · Secret Manager)을 설정(`settlebook.compliance.data-residency-region`) 및 이식성 내보내기 응답(`dataResidencyRegion`)에 명시 공개 | `application.yaml`, `TenantComplianceService.exportTenantComplianceBundle()`, `ComplianceHardeningIntegrationTest` |
| **3. 계약 종료 시 이용자 정보 반환 (Data Portability)** | 클라우드컴퓨팅법 제27조 제3~4항, 표준계약서(B2B) 이용자 정보 반환 조항 | `GET /api/v1/admin/compliance/tenant-export` (`Cache-Control: no-store, private`, `Content-Disposition: attachment`)로 고객사 메타·매장·사용자(비밀번호 해시·TOTP 비밀키 제외)·규칙 버전·최근 감사 로그·9개 테이블 레코드 건수 스냅샷을 `JSON` 반환하며, 정산 집계·원장·보안 감사 로그 `CSV` 내보내기 API 및 `/admin` 5번째 탭 다운로드 버튼 병행 | `AdminController.java`, `TenantComplianceService.java`, `ComplianceAuditTab`, `ComplianceHardeningIntegrationTest` |
| **4. 이용자 정보 목적 외 이용·제3자 제공 금지 및 다중 테넌트 격리** | 클라우드컴퓨팅법 제27조 제1항·제34조, `ISO/IEC 27017` | PostgreSQL `ENABLE/FORCE ROW LEVEL SECURITY` + `NOBYPASSRLS` 비슈퍼유저(`settlebook_app`) + 트랜잭션 로컬 `app.current_tenant_id` fail-closed 격리 + JWT `tenant_id` 고정 바인딩 | `V2`, `V5`, `V6`, `V10`, `TenantTransactionExecutor.java`, `M1FoundationIntegrationTest`, `ComplianceHardeningIntegrationTest` |
| **5. 침해사고·유출·미고지 장애 통지 및 보안 제보 창구** | 클라우드컴퓨팅법 제25조, 개인정보 보호법 제34조, [유출등 대응 안내서](../../references/docs/kisa-pipc-guidelines/pipc-breach-response-manual-2026.md), [RFC 9116](../../references/docs/security-standards/rfc9116-security-txt.md) | `SEV-1` 15분 내 최초 통지·30분 주기 공유, 72시간 내 개인정보 유출 신고 기준 준용, 다중 창 오류 예산 경보(`14.4x`·`6.0x`), `$0` 보안 이상행위 Cloud Logging 메트릭·경보(`settlebook_auth_security_anomalies`), 백엔드·프론트엔드 이중 `GET /.well-known/security.txt` 제공 | [incident-response.md](../runbooks/incident-response.md), `JwksController.java`, `frontend/src/app/.well-known/security.txt/route.ts`, `infra/terraform/monitoring.tf`, `frontend/e2e/platform.spec.ts` |
| **6. 계약 종료 테넌트 오프보딩 · 개인정보 비식별 파기 및 법정 보존 조정** | 클라우드컴퓨팅법 제27조 제3~4항, 개인정보 보호법 제21조, [NIST SP 800-88](../../references/docs/security-standards/nist-sp-800-88-media-sanitization.md), [상법](../../references/docs/korean-laws-saas/commercial-act.md) 제33조, [국세기본법](../../references/docs/korean-laws-saas/framework-act-on-national-taxes.md) 제85조의3, [전자금융거래법](../../references/docs/korean-laws-saas/electronic-financial-transactions-act.md) 제22조 | `POST /api/v1/admin/compliance/offboard`에서 확인 문구(`OFFBOARD-<테넌트코드>`) 검증 후 테넌트를 `ARCHIVED`로 전환, 모든 활성 사용자 로그인 차단·이메일 비식별화(`anonymized+<uuid>@offboarded.invalid`)·TOTP 비밀키/복구코드 소거·활성 세션 전량 폐기·웹훅 비밀키 비활성화를 원자 수행하며, 상법 10년·세법/전자금융 5년·권한 감사 3년 법정 불변 원장은 관계 법령에 따라 보존(영수증 `preservedStatutoryRecords` 반환). 운영 임시 데이터(`refresh_tokens` 30일, `outbox_events` 14일)는 `MaintenanceRetentionWorker`가 자동 파기 | `TenantComplianceService.offboardTenant()`, `UserEntity.offboardAndAnonymize()`, `ComplianceAuditTab`, `ComplianceHardeningIntegrationTest` |
| **7. 공정 약관·책임 제한·손해배상** | 클라우드컴퓨팅법 제29조, [약관규제법](../../references/docs/korean-laws-saas/standard-contracts-regulation-act.md) 제6~7조 | 고의·중과실 면책 금지, 불가항력·고객 귀책·외부 배달/ERP 장애에 한정한 합리적 SLA 제외 조항, Tier 0 데모와 Tier 1/2 상용 계약의 명시적 경계 분리 | [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) 제1·6절 |
| **8. B2B 신규 테넌트 원자 온보딩 · 월간 사용량 미터링 · 상용 전환(Cutover) 게이트** | B2B SaaS 표준계약서(이용료 산정 근거·초기 개통·비운영 데모 격리) | `POST /api/v1/admin/tenants/onboard`(`SUPER_ADMIN` 전용: 테넌트·초기 `TENANT_ADMIN`·선택 매장·AES-256-GCM 암호화 웹훅 비밀키 3종 1회 반환·기본 규칙 v1·감사 로그 원자 생성), `GET /api/v1/admin/compliance/usage-meter` + 콘솔 `UsageMeterCard`(월간 주문·부분환불·전표·원장·감사 건수·매출액·저장 리전 집계), `scripts/infra/check_prod_cutover_readiness.py`(데모 비활성·문서 비공개·내부 IAM·삭제 보호·경보 채널 자동 점검) | `TenantOnboardingService.java`, `AdminRepository.fetchTenantUsageMeter()`, `ComplianceHardeningIntegrationTest`, `scripts/infra/test_check_prod_cutover_readiness.py`, `admin/page.test.tsx` |

---

## 4. 개인정보 보호법 · 안전성 확보조치 기준(제2026-9호) · KISA · OWASP 구현 추적표

| 기준 조항 / 항목 | 요구 내용 | Settlebook 코드 구현 | 자동화 테스트 검증 (`Verify`) |
| :--- | :--- | :--- | :--- |
| **안전성 확보조치 제5조 제1~2항** (최소 권한·지체 없는 변경/말소) | 업무 최소 권한 차등 부여 및 퇴사·변경 시 즉시 말소 | `SUPER_ADMIN`·`TENANT_ADMIN`·`FINANCE_VIEWER` 3단계 `@PreAuthorize`(ArchUnit 강제), `AdminService.updateUser()` 역할 변경·비활성화 즉시 `refreshTokenRepository.revokeAllActiveByUserId()`로 활성 세션 전량 폐기, `GlobalExceptionHandler`에서 `AccessDeniedException`을 `security_audit_logs`에 영속 감사 | `ArchitectureBoundaryTest`, `AdminConsoleAndSecretRotationIntegrationTest`, `P0AndP1HardeningIntegrationTest` |
| **안전성 확보조치 제5조 제3항** (접근권한 부여·변경·말소 3년 보관) | 권한 변경 이력 기록 및 최소 3년 위·변조 방지 보관 | `V10` `security_audit_logs` 불변 테이블(`REVOKE UPDATE/DELETE`, `prevent_immutable_audit_mutation()` 트리거, `FORCE RLS`)에 `USER_CREATED`, `USER_ACCESS_UPDATED`, `USER_LOCKOUT_CLEARED`, `USER_MFA_RESET`, `STORE_CREATED/UPDATED`, `WEBHOOK_SECRET_ROTATED`, `SETTLEMENT_RULE_CREATED`, `RETENTION_PURGE_TRIGGERED`, `TENANT_OFFBOARDED` 원자 기록 | `ComplianceHardeningIntegrationTest` (UPDATE/DELETE 트리거 차단·테넌트 격리 검증) |
| **안전성 확보조치 제5조 제5항 · ISMS-P 2.5.3 · NIST SP 800-63B-4 · OWASP Password Storage** (비밀번호 작성규칙·자가 변경) | 안전한 비밀번호 복잡도(2종류 10자+ 또는 3종류 8자+), 자가 변경 및 변경 즉시 기존 세션 무효화 | 공유 커널 순수 함수 `PasswordPolicyValidator.validateStrongPassword()`에서 8~128자, 공백/제어문자 금지, 4연속 동일 문자 금지, 3종 8자+/2종 10자+, 이메일 로컬부 포함 차단 강제. `POST /api/v1/auth/change-password`는 현재 비밀번호 검증·동일 비밀번호 재사용 차단·변경 즉시 타 기기 활성 세션 전량 폐기·신규 토큰 발급. `GET /api/v1/auth/me`로 90일 변경 권고 표시 | `AdminSecretMaskerPropertyTest` (PIT 변이), `ComplianceHardeningIntegrationTest`, `account-security-modal.test.tsx` |
| **안전성 확보조치 제5조 제6항** (인증 실패 접근 제한 및 해제 통제) | 일정 횟수 이상 인증 실패 시 접근 제한 및 정당한 자 확인 후 해제 | `V10` `users.failed_login_attempts`/`locked_until`, `AuthService.login()` 5회 연속 실패 시 15분 잠금(상수 시간 `BCrypt` 선실행 + 동일 401 메시지로 계정 열거 차단, `findForUpdateById` 행 잠금), 잠금 계정의 `refresh()` 차단, `POST /api/v1/admin/users/{userId}/unlock` 관리자 확인 해제 및 `UsersTab` 잠금 배지·해제 버튼 | `ComplianceHardeningIntegrationTest`, `frontend/src/app/admin/page.test.tsx` |
| **안전성 확보조치 제6조 제2항 · RFC 4226/6238 · OWASP MFA** (2차 인증 `TOTP` · 오프라인 순수 SVG QR · 일회용 복구 코드) | 외부 인터넷망 개인정보 취급자 접속 시 안전한 인증수단(2차 인증) 적용 및 비밀키 외부 누출 차단 | `V11` `users.totp_*` + 순수 JDK `TotpAuthenticator`(Base32 160비트 난수, `HmacSHA1` 30초 6자리, ±1 스텝 허용, `MessageDigest.isEqual` 상수 시간 비교, `totp_last_used_step` 단조 증가 재전송 차단, `AES-256-GCM` 암호화 저장, 일회용 SHA-256 복구 코드 8개). 프론트엔드는 외부 QR 서버 호출 없이 순수 TypeScript ISO/IEC 18004 SVG 인코더(`src/lib/qr-svg.ts`)로 100% 오프라인 QR 코드를 렌더링하며 `frontend-architecture.test.ts`가 제3자 QR URL 유입을 차단 | `TotpAuthenticatorTest` (PIT 변이 대상), `ComplianceHardeningIntegrationTest`, `qr-svg.test.ts`, `frontend-architecture.test.ts`, `login-screen.test.tsx`, `account-security-modal.test.tsx` |
| **안전성 확보조치 제6조 제1·4항 · KISA 제로트러스트 2.0 · OWASP Session Management** (접근통제·다중 기기 세션 통제·내부 인증) | IP 속도 제한, 세션 만료, 다중 기기 활성 세션 조회·폐기, 내부 호출 제로트러스트 인증 | `ApiRateLimitFilter`(IP별 토큰 버킷 `auth 30/min`, `webhook 600/min`, `api 1,200/min`), 단기 `RS256 JWT`(15분) + 1회용 회전 리프레시 쿠키(`HttpOnly; Secure; SameSite=Strict`) + 재사용 탐지 시 패밀리 즉시 폐기, `V11` `refresh_tokens.client_ip`/`user_agent_summary` 기반 `GET /api/v1/auth/sessions`·개별 `DELETE`·`POST /api/v1/auth/logout-all`, Cloud Run `X-Serverless-Authorization` OIDC ID 토큰 프록시 | `M2SecurityAndRulesIntegrationTest`, `ProductionResilienceIntegrationTest`, `ComplianceHardeningIntegrationTest`, `account-security-modal.test.tsx`, `cloudrun-iam.test.ts`, `proxy.test.ts` |
| **안전성 확보조치 제7조 · NIST SP 800-38D · RFC 7517/7638** (암호화 및 최소 권한 키 관리) | 비밀번호 일방향 암호화, 민감 키 암호화 저장, 시크릿별 최소 권한, 안전한 알고리즘만 사용 | 비밀번호 `BCrypt` 일방향 해시, 웹훅 HMAC 비밀키·TOTP 비밀키 `AES-256-GCM` 봉투 암호화(`WebhookSecretCipher`, 이중 키 회전), `RS256`(>=2048b) `JWKS` 다중 키 무중단 회전(`/.well-known/jwks.json`, `RFC 7638` 지문 `kid`), `Terraform` 6번째 무료 `Secret Manager` 시크릿(`webhook_encryption_key`, GCP 무료 상한 6건 이내 `$0`) + 프로젝트 전역 권한 제거 후 시크릿별 개별 IAM(`google_secret_manager_secret_iam_member`) 바인딩, 취약 알고리즘(`MD5`/`SHA-1` 비밀번호·`DES`/`AES-ECB`) 0건 | `JwtKeyConfigTest`, `WebhookSecretCipherTest`, `P0AndP1HardeningIntegrationTest`, `make gcp-validate` (`8/8`) |
| **안전성 확보조치 제8조 제1~3항 · 제12조** (5대 접속기록·월간 점검·이상행위 탐지·다운로드 감사·수식 주입 방어) | 5대 항목 1~2년 보관, 월 1회 이상 점검 및 이상행위 탐지, 출력/다운로드 기록, 위변조 방지 | `SecurityAuditService`가 모든 인증·MFA·권한 변경·비밀키 회전·규칙 생성·보존 정리·다운로드·회계 마감/보정/부분 환불·오프보딩을 5대 항목으로 불변 테이블에 영속화. 순수 함수형 `SecurityAuditAnomalyAnalyzer`가 5대 이상행위(`REFRESH_TOKEN_REUSE`, `ACCOUNT_LOCKOUT_TRIGGERED`, `BULK_DATA_EXPORT`, `OFF_HOURS_PRIVILEGED_ACTIVITY` `22:00~06:00 KST`, `REPEATED_AUTH_FAILURES`) 탐지. `/api/v1/admin/audit-logs/{summary,inspections,export.csv}` + `ComplianceAuditTab` 월간 점검 서명 UI, 공유 커널 `CsvCellSanitizer` 수식 주입 방어 | `SecurityAuditAnomalyAnalyzerTest` (PIT 변이 대상), `ComplianceHardeningIntegrationTest`, `CsvExportFormatterPropertyTest`, `admin/page.test.tsx`, `e2e/admin-console.spec.ts` |
| **KISA 개발보안 · JS 시큐어코딩 · W3C CSP Level 3 · OWASP HTTP Headers** | SQLi/XSS/CSRF/SSRF/브라우저 격리·캐시 누출·안전하지 않은 난수·공급망 취약점 차단 | jOOQ·JPA 파라미터 바인딩, 요청별 128비트 `Nonce` + `'strict-dynamic'` CSP(`frontend/src/lib/csp.ts`), 백엔드·프론트엔드 `HSTS(max-age=63072000; includeSubDomains; preload)` + `COOP: same-origin` + `CORP: same-origin` + `Permissions-Policy(camera, microphone, geolocation, payment, usb)` + API 전역 `Cache-Control: no-store, private` + `settlebook.security.public-docs-enabled` 상용 문서 비공개 토글, `GlobalExceptionHandler` RFC 9457 정제, `crypto.randomUUID()`(`Math.random()` 0건), `Trivy CRITICAL 0 / HIGH 0`, `gitleaks` 0건 | `WebMvcSliceTest`, `frontend/e2e/platform.spec.ts` (Nonce CSP·HSTS preload·COOP/CORP·Permissions-Policy·security.txt), `make security`, `make sql-guard` |

---

## 5. 법정 보존 기간 및 자동 정리 경계 (`Verify`)

| 데이터 영역 | 법정 보존 기준 | DB/애플리케이션 강제 방식 | 자동 파기 대상 여부 |
| :--- | :--- | :--- | :---: |
| **복식부기 원장·회계 마감 이력** (`ledger_entries`, `ledger_lines`, `accounting_periods`) | **10년** (상법 제33조) | `V5/V6/V8` 불변 트리거 + `REVOKE UPDATE, DELETE` + `V9` 2030+ 월별 파티션 자동 생성 | **비대상** (영구 불변) |
| **전표·대사·정산 규칙 버전** (`accounting_vouchers`, `reconciliation_runs`, `external_reconciliation_diffs`, `tenant_settlement_rules`) | **5년** (국세기본법 제85조의3 · 전자금융거래법 제22조) | `V6/V8` 불변 트리거 + `REVOKE UPDATE, DELETE` (전표 상태 전이 제외) | **비대상** |
| **접근 권한 변경·보안 접속·월간 점검 감사 로그** (`security_audit_logs`) | **3년**(권한 변경, 제5조 제3항) / **2년**(접속기록, 제8조 제1항) | `V10` 불변 트리거 + `REVOKE UPDATE, DELETE` + `FORCE RLS` | **비대상** (최소 3년 보존 후 아카이브 별도 절차) |
| **만료 리프레시 토큰·발행 완료 아웃박스** (`refresh_tokens`, `outbox_events`) | 운영 임시 수명 (30일 / 14일) | `MaintenanceRetentionWorker` 테넌트 격리 제한 배치 정리(`FOR UPDATE SKIP LOCKED`) + 감사 기록 | **대상** (30일 / 14일) |

---

## 6. 적용 경계 및 상용·공공 납품 시 추가 선행 요건 (`Limit & Trade-off`)

본 저장소가 `$0` 무료 범위의 코드·인프라·테스트로 증명하는 기술적 통제와, 실제 기업·공공기관 납품 시 유료 인프라·조직·인증 차원에서 추가로 확보해야 하는 경계를 명확히 구분합니다.

1. **Tier 0 포트폴리오 구성(`$0` 무료 범위) vs Tier 1/2 유료 상용 납품 구성**:
   - 현재 라이브 데모는 월 `$10` 예산 가드레일 준수를 위해 `Cloud SQL db-f1-micro ZONAL`, `min_instance_count=0`, `Secret Manager` 무료 6개 활성 버전, `demo` 프로필을 유지합니다. 상용 고객사 납품 시 `enable_demo_profile=false`, `settlebook.security.public-docs-enabled=false`, `cloud_run_deletion_protection=true`, `restrict_internal_run_invoker=true`, `Cloud SQL REGIONAL HA`, 외부 관리형 `Cloud KMS` 키 래핑을 활성화해야 합니다.
2. **하드웨어 인증 수단 및 네트워크 접근 통제 (선택 상용 확장)**:
   - 소프트웨어 무료 범위에서 `RFC 6238 TOTP` 2차 인증과 일회용 복구 코드를 구현 완료했습니다. 고객사가 피싱 저항(Phishing-Resistant) 하드웨어 키(`WebAuthn / FIDO2 Passkey`) 또는 사내망 전용 접속(`VPN / Identity-Aware Proxy`)을 추가 요구할 경우 상용 계약 범위에서 확장합니다.
3. **공공기관 납품 (`CSAP` 보안인증 고시) 및 암호모듈검증 (`KCMVP`)**:
   - 민간 B2B 프랜차이즈 납품에는 국제 표준 암호(`AES-256-GCM`, `RS256`, `HMAC-SHA256`, `SHA-256`, `BCrypt`)와 Google Cloud `K-ISMS`/`ISO 27001`/`ISO 27017` 기반 인프라가 적합합니다. 다만 행정·공공기관 납품(`CSAP` 상·중·하 등급)을 수주할 경우에는 [클라우드컴퓨팅서비스 보안인증에 관한 고시](../../references/docs/korean-laws-saas/cloud-service-csap-security-notice.md)에 따라 물리적/논리적 망분리, 국내 물리 위치 고정, KISA 인증 `KCMVP` 검증필 암호모듈 탑재 및 사전 취약점·침투테스트 수검이 별도 필수입니다.
4. **관리적·물리적 안전조치 (조직 의무)**:
   - 개인정보 내부 관리계획 수립·연 1회 점검(제4조), 개인정보 보호책임자(CPO) 지정, 취급자 정기 보안 교육, 계약 종료 후 백업 스냅샷 포함 물리적·복구 불가 파기 확인서 발급(제13조)은 소프트웨어 코드만으로 대체할 수 없는 운영 법인의 관리적 책임 영역입니다.
5. **유료 국제 표준 원문 비수록 경계**:
   - 저작권이 있는 유료 `ISO/IEC 20000-1`, `25010`, `27001`, `27017` 원문 PDF는 무단 복제하지 않았으며, 공식 무료 공개 자료(`iso25000.com`, Google Cloud 공식 `ISO/IEC 27001/27017/27018/K-ISMS/SOC 2` 준수 명세, Google SRE Book/Workbook, IETF RFC 4226/6238/7515/7517/7638/9116, W3C CSP, NIST SP 800-38D/53r5/57/63B-4/88, OWASP Cheat Sheets, 대한민국 국가법령정보센터 및 KISA·개인정보위 공식 공개 문서)만 `references/docs/`에 수집(`127건`)해 근거로 삼습니다.
