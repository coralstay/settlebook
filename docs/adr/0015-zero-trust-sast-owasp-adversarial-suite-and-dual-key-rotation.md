---
title: 'ADR-0015: 제로트러스트 4언어 SAST · OWASP 적대적 보안 스위트 · 무중단 이중 키 회전'
description: 'CodeQL 4언어 security-extended, npm audit moderate 게이트, Checkstyle 보안 위생, OWASP Top 10 적대적 스위트 및 AES-256-GCM/HMAC 무중단 이중 키 회전 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# ADR-0015: 제로트러스트 4언어 SAST · OWASP 적대적 보안 스위트 · 무중단 이중 키 회전

<!-- [왜] ADR-0010에서 미해결 한계로 남긴 AES-256-GCM·HMAC 무중단 이중 키 회전을 구현하고, 수동 점검에 의존하던 OWASP Top 10:2021 및 API Security Top 10:2023 방어를 4언어 오염 추적 SAST·의존성 감사·적대적 통합 테스트로 상시 게이트화해야 한다. -->
<!-- [동작] CodeQL 4언어(Java 25·TypeScript·Python·Actions) security-extended, npm audit --audit-level=moderate, Checkstyle 보안 규칙(IllegalImport/EmptyCatchBlock), OwaspTop10AdversarialSecurityIntegrationTest, SecretEnvelopeReencryptionService 및 HMAC 유예 창(기본 0s)을 연결한다. -->
<!-- [확인] .github/workflows/codeql.yml, .github/workflows/security.yml, OwaspTop10AdversarialSecurityIntegrationTest, Checkstyle checkstyleMain으로 매 PR마다 검증한다. -->
<!-- [한계] 상용 외부 KMS(Cloud KMS) 자동 스케줄 회전은 Tier 1 상용 전환 시 활성화하며, Tier 0에서는 Secret Manager 이중 키 주입과 멱등 재암호화 API로 무중단 회전을 수행한다. -->

- **상태**: 채택 (Accepted)
- **결정 일자**: `2027-01-01`
- **관련 문서**: [`docs/security/owasp-audit-report.md`](../security/owasp-audit-report.md) · [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) · [`docs/specs/fitness-functions/README.md`](../specs/fitness-functions/README.md)

## 1. 왜 필요한가 (Why · 문제와 배경)

- [ADR-0010](0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) 도입 당시 `AES-256-GCM` 웹훅 비밀 키와 `HMAC-SHA256` 서명 키의 무중단 이중 키 회전은 후속 과제로 남아 있었다.
- 기존 `Trivy`·`Gitleaks`·`SonarQube`만으로는 Java 25·TypeScript·Python·GitHub Actions 간 교차 함수 오염 추적(SQL 주입, 경로 순회, 명령 주입, 오픈 리다이렉트)과 `npm` 중등급(`moderate`) 이상 취약점을 병합 전 단계에서 완전히 차단하기 어려웠다.

## 2. 어떻게 동작하는가 (How · 원리와 입출력)

1. **4언어 `CodeQL` `security-extended` 정적 애플리케이션 보안 테스트**: [`.github/workflows/codeql.yml`](../../.github/workflows/codeql.yml)과 [`.github/codeql/codeql-config.yml`](../../.github/codeql/codeql-config.yml)이 `java-kotlin`(Java 25 수동 Gradle 컴파일), `javascript-typescript`, `python`, `actions` 4언어 오염 추적을 매 PR·주간 스케줄로 실행해 SARIF를 업로드한다.
2. **프론트엔드 의존성 감사 하향 강화 및 Checkstyle 보안 규칙**: [`.github/workflows/security.yml`](../../.github/workflows/security.yml)은 `npm audit --audit-level=moderate`로 차단 기준을 강화했고, [`backend/config/checkstyle/checkstyle.xml`](../../backend/config/checkstyle/checkstyle.xml)에 `IllegalImport(java.util.Random)`과 `EmptyCatchBlock`을 추가해 예측 가능한 난수와 예외 삼킴을 컴파일 시점에 차단한다.
3. **OWASP Top 10 적대적 통합 스위트**: [`OwaspTop10AdversarialSecurityIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/OwaspTop10AdversarialSecurityIntegrationTest.java)가 실제 `PostgreSQL 18` + `MockMvc`에서 BFLA(`403`), 교차 테넌트 BOLA(`FORCE RLS`), SQL/CSV 수식 주입, `256 KiB` 초과 페이로드(`413`), `alg=none` JWT(`401`), 5분 초과 재전송(`401`), 테넌트 열거 차단(`401`)을 자동 검증한다.
4. **무중단 `AES-256-GCM` 봉투 재암호화 및 `HMAC` 유예 창 회전**: `SecretEnvelopeReencryptionService`가 기존 키(`k1`)로 암호화된 행을 신규 키(`k2`)로 멱등 재암호화하고, `webhookHmacRotationGraceWindow`는 침해 사고 즉시 절단을 위해 기본 `Duration.ZERO`(`0s`)를 유지하되 계획된 무중단 회전 시에만 유예 창 동안 직전 키를 이중 수용한다.

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `CodeQL` 4언어 워크플로(`java-kotlin`, `javascript-typescript`, `python`, `actions`) `0` 경보 및 `SUCCESS`.
- `npm --prefix frontend audit --audit-level=moderate` 종료 코드 `0`.
- `./backend/gradlew -p backend checkstyleMain :settlebook-api:test --tests '*OwaspTop10AdversarialSecurityIntegrationTest*'` 전량 통과.

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- `CodeQL` `java-kotlin` 분석은 Gradle 컴파일을 포함하므로 PR당 약 3~4분의 CI 시간이 추가된다.
- 외부 클라우드 키 관리 서비스(`Cloud KMS`) 자동 주기 회전은 월 `$10` 실부담 가드레일(Tier 0) 범위 밖이며, 상용 고객사 전환(Tier 1) 시 키 공급 어댑터를 교체해 활성화한다.
