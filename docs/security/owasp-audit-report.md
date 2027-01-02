---
title: Settlebook OWASP 보안 감사 및 조치 리포트
description: 'OWASP Top 10:2021 및 OWASP API Security Top 10:2023 기준 백엔드·프론트엔드·컨테이너·Google Cloud Platform 인프라 보안 감사 및 보강 검증 보고서'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2027-01-02'
---

# Settlebook OWASP 보안 감사 및 조치 리포트

- **감사 일자**: `2026-12-14`
- **감사 기준**: `OWASP Top 10:2021` ([스냅샷](../../references/docs/security-owasp/owasp-top-10-2021.md)), `OWASP API Security Top 10:2023` ([스냅샷](../../references/docs/security-owasp/owasp-api-security-top-10-2023.md))
- **감사 범위**:
  - 백엔드 본체 (`backend/settlebook-api`: Java 25, Spring Boot 4.2, Spring Security 7, PostgreSQL 18 행 수준 보안)
  - 외부 시뮬레이터 (`backend/external-simulator`: 배달앱 웹훅 발송기, 회계 전사적 자원 관리 시스템 모사기, 장애 주입기)
  - 운영 콘솔 (`frontend/`: Next.js 16.5.1, React 19, TypeScript 5.8, standalone 비루트 컨테이너)
  - 클라우드·컨테이너 인프라 (`infra/terraform/`, `deploy/helm/`, `Google Cloud Platform` `asia-northeast3` 실운영 환경)
- **최종 판정**: **조치 완료 및 배포 승인 (식별된 치명 1건·높음 4건·중간 1건 전량 수정, 컨테이너·코드형 인프라 `Trivy` HIGH/CRITICAL `0건`, 실운영 공인 주소 검증 통과)**

---

## 1. 감사 배경 및 목표 (`Why`)

다중 고객사 매출 정산 및 복식부기 회계 플랫폼은 금전 원장의 무결성과 고객사 간 데이터 격리가 침해될 경우 직접적인 재무·법적 피해로 이어집니다. 실운영 `Google Kubernetes Engine Autopilot` 공인 `HTTPS` 도메인(`https://settlebook.8-232-76-212.sslip.io`, 고정 공인 IP `8.232.76.212`) 최종 검수 직전에 코드 정적 검토, `STRIDE` 위협 모델링(『모던 API 아키텍처 설계 전략』 6장 적용), 컨테이너 이미지·의존성 취약점 스캔(`Trivy`, `npm audit`), 인프라 구성 감사, 그리고 실운영 공인 주소 대상 모의 공격 검증을 수행해 잔여 취약점을 제거했습니다.

---

## 2. 식별된 취약점 및 조치 내역 (`How`)

| 번호 | 심각도 | OWASP 분류 | 발견 위치 및 취약점 내용 | 적용한 보강 조치 | 상태 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **F1** | **치명 (CRITICAL)** | `A10:2021` 서버 측 요청 위조(`SSRF`) · `API7:2023` · `API4:2023` | `DeliveryWebhookDispatcherController`(`/sim/delivery/dispatch`)가 외부에서 임의의 `targetBaseUrl`을 허용해 `169.254.169.254` 클라우드 메타데이터나 내부 클러스터 서비스를 호출·응답 반환할 수 있었고, `duplicateCount` 상한과 HTTP 타임아웃이 부재함 | `simulator.allow-custom-target-url=false` 기본 강제로 사용자 `targetBaseUrl` 즉시 `400` 거부, `duplicateCount` `@Max(5)` 상한 강제, `RestClient` 연결 3초·읽기 5초 타임아웃 적용 | **완료** |
| **F2** | **높음 (HIGH)** | `A04:2021` · `API4:2023` 무제한 자원 소비(메모리 고갈 DoS) | `CachedBodyHttpServletRequest`가 `readAllBytes()`로 요청 본문 크기 제한 없이 JVM 힙에 적재해 대용량 웹훅으로 `OutOfMemoryError` 유발 가능. `ChaosControlState`의 `latencyMs`·`failNextCount` 상한 부재 | `CachedBodyHttpServletRequest` 본문 상한 `256 KiB`(`262,144`바이트) 강제 및 초과 시 `413 Payload Too Large` 반환, `ChaosControlState` 지연 `0~5,000 ms`·실패 횟수 `-1~50` 제한 | **완료** |
| **F3** | **높음 (HIGH)** | `A06:2021` 취약하고 오래된 구성요소 (컨테이너 공급망) | `Trivy` 실이미지 스캔 결과 백엔드 `alpine 3.24.4` OS 패키지(`openssl`, `libssl3`, `busybox`) HIGH **9건**, 프론트엔드 런타임 이미지 내 불필요한 번들 `npm`(`node-tar`) HIGH 취약점 다수 검출 *(애플리케이션 `app.jar`와 `app/node_modules` 자체는 0건)* | 백엔드 2종 `Dockerfile`에 `apk upgrade --no-cache` 적용, 프론트엔드 `Dockerfile`에 `npm ci` 고정·`apk upgrade --no-cache`·런타임 불필요 패키지 관리자(`npm`, `npx`, `yarn`, `corepack`) 제거 | **완료 (`0건`)** |
| **F4** | **높음 (HIGH)** | `A02:2021` 암호화 오류 · 다중 파드 인증 장애 | `JwtKeyConfig`가 외부 개인키 미주입 시 기동마다 임시 `RSA` 키 쌍을 생성해 수평 파드 자동 확장(`HPA 1~4`) 또는 재기동 시 타 파드가 발급한 액세스 토큰이 `401` 거부됨 | `Terraform` `tls_private_key`(RSA 2048비트) + `Google Cloud Secret Manager`(`settlebook-jwt-private-key`, `settlebook-jwt-public-key`) 생성 및 `GKE` 시크릿 동기화로 영속 키 주입 | **완료** |
| **F5** | **높음 (HIGH)** | `A05:2021` 보안 설정 오류 · `A07:2021` 무차별 대입 · `A08:2021` 공급망 | 1) `Cloud Armor` 웹 방화벽이 `settlebook-api`에만 부착되어 있고 JSON 본문 파싱 미설정으로 정상 로그인 요청이 `id942200-sqli` 오탐 `403` 차단됨. 2) `Next.js`·`Spring Security` 보안 응답 헤더 미흡. 3) `settlebook-web`·`external-simulator`의 쿠버네티스 서비스 계정 토큰 자동 마운트 허용. 4) `GitHub OIDC` 조건에 `main` 브랜치 고정 누락 | 1) `Cloud Armor`에 `json_parsing = "STANDARD"`·`Paranoia Level 1`(`sqli`/`xss`/`lfi`/`rce`)·`/api/v1/auth/login` 분당 30회 제한 추가 및 3개 서비스 전체 `BackendConfig` 연결. 2) `Next.js`·`Spring Security`에 `CSP`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy` 적용. 3) `automountServiceAccountToken: false` 설정. 4) `GitHub OIDC`에 `assertion.ref == 'refs/heads/main'` 조건 추가 | **완료** |
| **F6** | **중간 (MEDIUM)** | `A05:2021` 정보 노출 · `A07:2021` 계정 열거 · `A09:2021` 보안 로깅 | `GlobalExceptionHandler`가 `JacksonException` 원문(내부 자바 클래스명)을 그대로 노출하고 `500` 포괄 핸들러가 부재함. `WebhookSignatureVerificationFilter`가 테넌트 미존재/키 미설정/서명 불일치를 서로 다른 오류 문구로 반환해 테넌트 열거 가능. `AuthService` 미존재 이메일 로그인 시 더미 `BCrypt` 비교 및 실패 감사 로그 부재 | `Jackson` 오류 고정 문구 치환 및 최상위 `500` 핸들러 추가, 웹훅 `401` 응답 통일 + 서버 `WARN` 감사 로그 기록, 미존재 계정 로그인 시 상수 시간 더미 `BCrypt` 비교 및 실패 `WARN` 감사 로그 추가, 외부 링크 `rel="noopener noreferrer"` 보강 | **완료** |

---

## 3. OWASP Top 10:2021 및 API Security Top 10:2023 준수 매트릭스

| 범주 | 핵심 방어 통제 (Settlebook 구현 근거) | 판정 |
| :--- | :--- | :--- |
| **A01 / API1 / API5** 취약한 접근 제어·객체/기능 수준 인가 | `Spring Security` 이중 체인 + 모든 보호 엔드포인트 `@PreAuthorize`(`ArchUnit` 16규칙 빌드 강제) + `PostgreSQL 18` 비슈퍼유저(`settlebook_app`, `NOBYPASSRLS`) `FORCE ROW LEVEL SECURITY` 트랜잭션 로컬 격리(`SET LOCAL`) | **적합** |
| **A02** 암호화 오류 | `Google` 관리형 `TLS 1.3` 인증서(`settlebook-managed-cert`) + `settlebook-tls-policy`(`TLS_1_2` 최소·`MODERN`) + `HTTP→HTTPS 301` + `HSTS`, `Secure; HttpOnly; SameSite=Strict` 쿠키, `Cloud SQL` `ENCRYPTED_ONLY` + `sslmode=require`, `RS256` 영속 키(`Secret Manager`), `BCrypt`, `SHA-256` 리프레시 토큰 해시, 상수 시간 `HMAC-SHA256` | **적합** |
| **A03 / API8** 인젝션 | 전 구간 `jOOQ`·`Spring Data JPA` 바인딩 파라미터 쿼리(동적 문자열 SQL 조합 0건), React/Next.js 자동 이스케이프(`dangerouslySetInnerHTML` 0건), `Cloud Armor` OWASP CRS(`sqli`/`xss`/`lfi`/`rce`) | **적합** |
| **A04 / API4** 안전하지 않은 설계·자원 소비 | 웹훅 본문 `256 KiB` 상한(`413`), 원장 키셋 조회 `limit <= 100`·일별 정산 `500`건 상한, 시뮬레이터 `duplicateCount <= 5`·지연 `<= 5,000 ms`, `Cloud Armor` 전역 `1,000 req/min` 및 로그인 `30 req/min` 제한 | **적합** |
| **A05 / API8** 보안 설정 오류 | `Next.js`·`Spring Security` 전 경로 보안 응답 헤더(`CSP`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`), `RFC 9457` 오류 정제, 비루트·읽기 전용 루트 파일시스템·`capabilities.drop: ALL`·`automountServiceAccountToken: false` | **적합** |
| **A06** 취약하고 오래된 구성요소 | `Java 25 LTS`, `Spring Boot 4.2.0`, `PostgreSQL 18.7`, `Next.js 16.5.1`, `React 19`, `Trivy` 컨테이너 이미지 3종·IaC 25대상·`npm audit` 모두 `HIGH/CRITICAL 0건` | **적합** |
| **A07 / API2** 식별 및 인증 오류 | 15분 단기 `RS256` 액세스 토큰 + `HttpOnly`/`SameSite=Strict` 리프레시 토큰 1회용 회전 및 재사용 탐지 시 `REQUIRES_NEW` 세션 패밀리 전체 즉시 폐기 + 상수 시간 더미 `BCrypt` + `Cloud Armor` 로그인 속도 제한 + 웹훅 5분 타임스탬프 재전송 차단 | **적합** |
| **A08** 소프트웨어·데이터 무결성 오류 | `PostgreSQL` 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`) 차변=대변 불변식 강제, 수정 금지 역분개 원장, `npm ci` 락파일 고정, `GitHub OIDC` `refs/heads/main` 브랜치 고정 | **적합** |
| **A09** 보안 로깅 및 모니터링 오류 | `ECS` 구조화 JSON 로그(`traceId`, `spanId`, `tenantId` MDC), 인증 실패·리프레시 토큰 재사용·웹훅 거부 `WARN` 감사 로그(비밀번호·토큰 평문 미기록), `Cloud Armor` `VERBOSE` 로깅, `Managed Prometheus` + `Cloud Monitoring` 경보 정책 2종 | **적합** |
| **A10 / API7** 서버 측 요청 위조(`SSRF`) | 외부 ERP 호출 URL 서버 설정 고정(`SETTLEBOOK_ERP_BASE_URL`), 시뮬레이터 `targetBaseUrl` 기본 비활성화(`400` 거부) + `Cloud Armor` 엣지 차단 이중 방어 | **적합** |

---

## 3.1 STRIDE 위협 모델링 요약 (『모던 API 아키텍처 설계 전략』 6장 적용)

| STRIDE 위협 범주 | 식별된 공격 시나리오 | Settlebook 완화 통제 및 검증 근거 |
| :--- | :--- | :--- |
| **Spoofing (위장)** | 배달 플랫폼 웹훅 사칭, JWT 위조·세션 탈취 | 테넌트별 `HMAC-SHA256` + 5분 재전송 창, `Secret Manager` 영속 `RS256` 비대칭 키, `Secure; HttpOnly; SameSite=Strict` 리프레시 토큰 1회용 회전 및 재사용 시 세션 패밀리 즉시 폐기 |
| **Tampering (변조)** | 웹훅 금액 변조, 원장 금액 사후 수정, 중간자 변조 | `CachedBodyHttpServletRequest` 원문 바이트 서명 검증, `PostgreSQL` 지연 균형 트리거 + 역분개 불변 원장, `TLS 1.3` + `HSTS` + `Cloud SQL ENCRYPTED_ONLY` |
| **Repudiation (부인)** | 정산 규칙 무단 변경, 인증 실패·웹훅 거부 추적 불가 | 정산 규칙 불변 버전 이력(`created_by` 행위자 기록), `ECS` JSON 감사 로그(`traceId`, `tenantId`), 인증/웹훅 실패 `WARN` 감사 로그, `Cloud Armor VERBOSE` 로깅 |
| **Information Disclosure (정보 노출)** | 타 고객사 원장·전표 조회(BOLA), 오류 스택·내부 클래스 노출, 계정 열거 | `PostgreSQL 18` 비슈퍼유저 `FORCE ROW LEVEL SECURITY`, `GlobalExceptionHandler` 오류 정제, 웹훅 `401` 문구 통일, 미존재 계정 상수 시간 더미 `BCrypt`, `Cache-Control: no-store` |
| **Denial of Service (서비스 거부)** | 초대형 웹훅 힙 고갈(OOM), 로그인 무차별 대입, 시뮬레이터 증폭 | 웹훅 `256 KiB` 상한(`413`), `Cloud Armor` 전역 `1,000 req/min` + 로그인 `30 req/min` 제한, 시뮬레이터 `duplicateCount <= 5`·`latencyMs <= 5,000`, `Resilience4j` 회로 차단기 |
| **Elevation of Privilege (권한 상승)** | `FINANCE_VIEWER`의 규칙·대사·전표 변경 시도, SSRF를 통한 클라우드 메타데이터 탈취, K8s 토큰 악용 | 전 엔드포인트 `@PreAuthorize`(`ArchUnit` 빌드 강제), 시뮬레이터 `targetBaseUrl` 기본 차단(`400`), `automountServiceAccountToken: false`, `Workload Identity` 최소 권한, `GitHub OIDC main` 고정 |

---

## 4. 실측 검증 결과 (`Verify`)

1. **컨테이너 이미지 취약점 재스캔 (`Trivy v0.74.0`, `--severity HIGH,CRITICAL --ignore-unfixed --exit-code 1`)**:
   - `settlebook-api:v1.0.8` (`alpine 3.24.4` + `app/app.jar`): 조치 전 `HIGH 9건` → **조치 후 `0건` (PASS)**
   - `external-simulator:v1.0.5` (`alpine 3.24.4` + `app/app.jar`): 조치 전 `HIGH 9건` → **조치 후 `0건` (PASS)**
   - `settlebook-web:v2.0.5` (`alpine 3.25.0` + `Next.js 16` standalone): 조치 전 런타임 번들 `npm` `node-tar` HIGH 다수 → **조치 후 `0건` (PASS)**
2. **코드·의존성·코드형 인프라 보안 스캔**:
   - `trivy config --severity HIGH,CRITICAL --exit-code 1`: **25개 대상 `0건` (PASS)**
   - `gitleaks detect --source . --no-banner`, `trivy fs --scanners vuln,secret`, `npm --prefix frontend audit --omit=dev`: **취약점 `0건`, 유출 비밀키 `0건` (PASS)**
3. **9계층 자동화 테스트 피라미드 (`./backend/gradlew -p backend check pitest` + 프런트엔드 `ESLint`·`Vitest`)**:
   - 백엔드 82개 전량 통과: `QuickTheories` 속성 기반 테스트(2,500건) + `ArchUnit` 16개 경계 규칙 + `WebMvc` 슬라이스(`404`/`405`/`400` 표준 오류 보존) + `OpenAPI 3` 계약 스냅샷 + `PostgreSQL 18` `Flyway V5`(자식 파티션 직접 권한 회수·행 수준 보안·불변 트리거·0행 고아 원장 차단)·동시성 11종 + 실무 장애 복원력 회귀 테스트 12종(정지 고객사 로그인·리프레시 차단, 자정 경계 진짜 3자 대사 일치, 회로 차단기 개방 시 전표 `attemptCount` 미차감) + `PIT` 변이 사멸률 `91%`(미커버 변이 `0건`) + `JaCoCo` 통과
   - 프런트엔드: `ESLint`(`eslint-config-next`, 오류·경고 `0건`) + `Vitest` 9개 회귀 테스트(`401` 재시도 오류 보존, 탭 간 동기화 중복 방지, `X-Requested-With` 헤더, 경로 인코딩, 규칙 폼 승계) + `TypeScript`·`Next.js` 빌드 통과
4. **실운영 `Google Cloud Platform` 공인 `HTTPS` (`https://settlebook.8-232-76-212.sslip.io`) 재배포 및 추가 검수 (`v1.0.8` / `v1.0.5` / `v2.0.5`)**:
   - `TLSv1.3` 관리형 인증서(`settlebook-managed-cert`, 발급자 `Google Trust Services WR3`, 만료 `2027-01-27`), `HTTP→HTTPS 301` 영구 리다이렉트, `HSTS`(`max-age=31536000; includeSubDomains`), `Secure; HttpOnly; SameSite=Strict` 리프레시 쿠키, `HTTP/2` 및 `HTTP/3(Alt-Svc: h3=":443")` 활성화 실측 확인
   - `Cloud Armor` OWASP CRS 차단 실측: SQLi `403`, XSS `403`, LFI `403` 확인 + `json_parsing = "STANDARD"` 적용 후 정상 JSON 로그인 `200 OK` 확인
   - `SSRF`(`169.254.169.254`, `https://example.com`) `400` 차단, `duplicateCount=99` `400` 차단, 극단 웹훅 타임스탬프(`±999999999999999999`·비숫자) `401 RFC 9457` 차단, 없는 경로 `404`·미지원 메서드 `405`·잘못된 UUID `400` 표준 오류 보존 확인
   - 실운영 `Cloud SQL PostgreSQL 18.7` `Flyway V5` 적용(`0.621s`), 주문 완료(`ORIGINAL`)→취소 역분개(`REVERSAL`, 파티션 프루닝 조회)→실제 Google Cloud Pub/Sub 전표 발송(`20/20 SENT`)→진짜 3자 대사 `MATCHED`(`platformTotalKrw == ledgerPlatformNetTotalKrw == 165,000원`, `discrepancyKrw: 0`), 키셋 페이지네이션(`RFC 8288 Link`), 로그아웃(`204` + `Max-Age=0`) 후 구 리프레시 쿠키 재사용 `401` 거부 확인
   - `Next.js` 7경로 및 `API` 보안 응답 헤더(`CSP`, `HSTS`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`) 실응답 및 전 파드 오류 로그·`TaskSchedulerRouter` 경고 `0건` 확인
   - `k6` 실운영 `HTTPS` 스모크 부하 검증(5 VU, 15초, `v1.0.8`+`v1.0.5`+`v2.0.5`): `322` 요청(`644/644` 체크 `100.00%` 통과, 실패율 `0.00%`, 평균 `30.46 ms`, 중앙값 `20.25 ms`, `p(95) 59.69 ms`)

---

## 5. 잔여 한계 및 상용 전환 체크리스트 (`Limit & Trade-off`)

- **와일드카드 IP 도메인(`sslip.io`) → 자체 보유 도메인 전환**: 현재 `HTTPS`는 고정 공인 IP(`8.232.76.212`)에 매핑된 `settlebook.8-232-76-212.sslip.io`로 무료 공개 신뢰 `TLS 1.3` 인증서를 자동 발급해 운영 중입니다. 회사 자체 도메인 연결 시 DNS `A` 레코드만 `8.232.76.212`로 지정하고 `values-prod.yaml`의 `ingress.host`를 교체하면 됩니다.
- **데모 시드 및 시뮬레이터 경로 격리**: 현재 검수 편의를 위해 `SPRING_PROFILES_ACTIVE=demo`와 `/sim/**`·`/swagger-ui/**` 인그레스 경로가 열려 있습니다. 실제 고객사 운영 전환 시 `prod` 프로필(`LocalDemoDataSeeder` 비활성화)로 전환하고 `/sim`·`/swagger-ui`·`/v3/api-docs`는 사내 VPN 또는 `Identity-Aware Proxy` 내부 경로로 제한해야 합니다.
- **Next.js `CSP` `'unsafe-inline'`**: Next.js 16 정적 하이드레이션과 차트 인라인 스타일 호환을 위해 `script-src`/`style-src`에 `'unsafe-inline'`을 유지했습니다. 추후 동적 미들웨어 기반 요청별 암호학적 `Nonce` 방식으로 고도화할 수 있습니다.
- **컨테이너 서명 및 쿠버네티스 `NetworkPolicy`**: 이미지 다이제스트 고정과 `Cosign`/`Binary Authorization` 서명 검증, 네임스페이스 내부 포드 간 `NetworkPolicy` 세분화는 2단계 보안 고도화 범위로 남겨둡니다.

---

## 6. 2차 보안·규제 준수 감사 업데이트 (`2026-12-21` ~ `2026-12-22` · Cloud Run 서버리스 · `Flyway V9~V11`)

1차 감사(`2026-12-14` GKE Autopilot) 이후 서버리스 아키텍처 전환(`Cloud Run v2`)과 무료(`$0`) 범위의 법령·보안 심화 강화를 완료해 1차 잔여 항목 상당수를 해소했습니다. 상세 법령·KISA 추적표는 [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)를 단일 정본으로 삼습니다.

| 1차 잔여 과제 또는 신규 기준 | 2차 보강 구현 내역 | 검증 근거 (`Verify`) |
| :--- | :--- | :--- |
| **Next.js `CSP` `'unsafe-inline'` 제거** | 요청별 128비트 암호학적 `Nonce` + `'strict-dynamic'` `Content Security Policy (콘텐츠 보안 정책)` 적용(`frontend/src/lib/csp.ts`, `frontend/src/proxy.ts`), `HSTS preload`, `Cross-Origin-Opener-Policy: same-origin`, `Cross-Origin-Resource-Policy: same-origin`, `Permissions-Policy(usb=())` 추가 | `frontend/e2e/platform.spec.ts` (2회 로드 Nonce 유일성 및 전 헤더 단언) |
| **데모·문서 경로 상용 격리 및 내부 IAM** | `Terraform` `enable_demo_profile=false` 연동으로 비데모 `serverless` 프로필 및 `SETTLEBOOK_SECURITY_PUBLIC_DOCS_ENABLED=false` 자동 전환, `restrict_internal_run_invoker=true` 시 `X-Serverless-Authorization` OIDC ID 토큰 프록시 강제 | `infra/terraform/cloudrun.tf`, `gcp_stack.tftest.hcl`, `frontend/src/proxy.test.ts` |
| **다중 키 회전 및 저장 키 암호화** | `RFC 7517/7638` 다중 `JWKS kid` 무중단 키 회전(`GET /.well-known/jwks.json`), 웹훅 비밀키·TOTP 비밀키 `AES-256-GCM` 봉투 암호화(`WebhookSecretCipher`), `Secret Manager` 6번째 무료 시크릿 + 시크릿별 개별 IAM 최소 권한(`google_secret_manager_secret_iam_member`) | `JwtKeyConfigTest`, `WebhookSecretCipherTest`, `make gcp-validate` (`8/8`) |
| **계정 잠금 · 2차 인증(TOTP) · 세션 통제 · 비밀번호 사전** | `V10/V11` 5회 연속 실패 15분 계정 잠금·관리자 해제, `RFC 4226/6238` `TOTP` 2차 인증 + 일회용 SHA-256 복구 코드, 자가 비밀번호 변경(타 기기 세션 폐기) + `NIST SP 800-63B-4` 오프라인 흔한 비밀번호·순차문자·키보드 패턴 차단(`PasswordPolicyValidator`), 다중 기기 활성 세션 조회·개별/전체 폐기 | `TotpAuthenticatorTest`, `AdminSecretMaskerPropertyTest`, `ComplianceHardeningIntegrationTest`, `frontend/e2e/account-security.spec.ts` |
| **불변 접속기록 · 월간 이상행위 점검 · 오프보딩 · `security.txt`** | `V10` `security_audit_logs` 불변 RLS 테이블, 5대 이상행위 자동 탐지(`SecurityAuditAnomalyAnalyzer`), 월간 점검 서명·수식 방어 CSV 내보내기, 클라우드컴퓨팅법 데이터 이식성 JSON 및 확인 문구 기반 테넌트 오프보딩(`TenantComplianceService`), `RFC 9116 /.well-known/security.txt`(백엔드·프론트엔드 이중 제공), `ArchUnit` `23/23` | `SecurityAuditAnomalyAnalyzerTest`, `ComplianceHardeningIntegrationTest`, `ArchitectureBoundaryTest`, `make security` (`Gitleaks 0`, `Trivy 0/24`) |

---

## 7. 3차 OWASP 자동화 · CodeQL 4개 언어 SAST · 이중 키 무중단 회전 강화 (`2027-01-01`)

| 보안 강화 영역 | 구현 및 워크플로 변경 내역 | 검증 근거 (`Verify`) |
| :--- | :--- | :--- |
| **CodeQL 4개 언어 SAST (`security-extended`)** | `.github/workflows/codeql.yml` 및 `.github/codeql/codeql-config.yml` 신설 — `java-kotlin`(Java 25 Gradle 수동 빌드 추출)·`javascript-typescript`·`python`·`actions` 4개 언어 데이터 흐름 오염 추적(SQLi·SSRF·XSS·경로 탐색·Actions 스크립트 인젝션) 상시 분석 및 GitHub Code Scanning SARIF 보고 | `actionlint`, `scripts/reports/test_pipeline_and_reports.py`, Pull Request `CodeQL` 4개 잡 |
| **프론트엔드 의존성 감사 상향 (`moderate`)** | `.github/workflows/security.yml`의 `npm audit --audit-level=high`를 `--audit-level=moderate`로 상향(`minimatch` 보안 경보 `#1` 해소 이후 0건 기준선 고정) | `npm --prefix frontend audit --audit-level=moderate` (`0 vulnerabilities`) |
| **Checkstyle 보안 위생 2규칙 추가** | `backend/config/checkstyle/checkstyle.xml`에 `IllegalImport(java.util.Random)` 및 `EmptyCatchBlock` 추가해 비암호학적 난수 사용과 예외 묵살을 컴파일 단계에서 차단 | `./backend/gradlew -p backend checkstyleMain` (`0 violations`) |
| **AES-256-GCM 재암호화 · HMAC 유예 창 이중 키 회전** | `WebhookSecretCipher.needsReencryption/reencrypt`, `SecretEnvelopeReencryptionService`(웹훅·TOTP 봉투 `k1 -> k2` 재암호화 후 `k1` 폐기), `SecuritySettings.webhookHmacRotationGraceWindow`(기본 `0초` 즉시 절단 유지 + 계획 회전 유예 창 이중 키 수용·만료 차단) 구현 | `WebhookSecretCipherTest`, `OwaspTop10AdversarialSecurityIntegrationTest`, `AdminConsoleAndSecretRotationIntegrationTest` |
| **OWASP Top 10:2021 + API Security Top 10:2023 적대적 통합 스위트** | `OwaspTop10AdversarialSecurityIntegrationTest` 신설 — BOLA/BFLA, 권한 상승, SQLi·CSV 수식 주입, 256 KiB 초과 413, 응답 헤더·RFC 9457 정제, `alg=none` 위조 JWT·재전송 창·테넌트 열거 차단, 본문 변조 차단, 비밀 미노출, 이중 키 회전 일괄 회귀 검증 | `./backend/gradlew -p backend :settlebook-api:test --tests '*OwaspTop10AdversarialSecurityIntegrationTest*'` |
