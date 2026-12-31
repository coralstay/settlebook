# 확정 기술 스택 · 표준 · 법령 · KISA 가이드라인 공식 문서 로컬 스냅샷 목차 (209건)

> 모든 문서는 `references/manifest.json` 기준으로 `references/sync_references.py --docs`로 수집되었으며, 각 파일 상단에 원문 주소(`source_url`), 수집 시각(`fetched_at`), 형식(`content_format`) 및 원문 `SHA-256` 해시가 기록되어 있습니다.

## `caching-strategy` (45건 — 브라우저~PostgreSQL 6계층 · 글로벌 금융 API 근거 · Valkey/CDN Key-Only 원문)
- 전용 상세 목차 및 계층별 매핑: [caching-strategy/README.md](caching-strategy/README.md)
- 포함 범위: `RFC 5861/6749/8246/9211/9213`, OpenID `FAPI 2.0`, UK Open Banking `v3.1.10`, Stripe Ledger·Idempotency, Square Books, Adyen Idempotency, MDN HTTP Caching, web.dev `bfcache`, OWASP `WSTG-ATHN-06`, Next.js 16 캐싱·헤더·프록시, React 19 `cache`, Google Cloud CDN(`Cache-Tag`)·Fastly(`Surrogate-Key`)·Cloudflare(`Purge by Tags`)·Cloud Run·Memorystore Valkey·Cloud SQL 복제본, Valkey/Redis `CLIENT TRACKING`, Spring Framework 7·Spring Boot 4.2·Spring Security 7 캐시, Caffeine(`README`/`Eviction`/`Statistics`), Micrometer 캐시 메트릭, Hibernate 1·2차 캐시, jOOQ 페칭, `pgjdbc` 서버 준비문, PostgreSQL 18 `shared_buffers`·구체화 뷰·`pg_buffercache`·`pg_stat_database`

## `http-rest-useful-patterns` (27건 — PRG · REST 실무 패턴 · SEO/GEO 크롤러 동작 원문)
- 전용 상세 목차 및 패턴별 매핑: [http-rest-useful-patterns/README.md](http-rest-useful-patterns/README.md)
- 포함 범위: MDN 리다이렉션·`303 See Other (PRG)`·`307`·`308`·조건부 요청(`If-Match`/`ETag`), `RFC 5789/6585/6902/7240/7396/8594/9309/9745`, IETF `RateLimit` 헤더, Google `AIP-151/154/155/158/193`, Zalando RESTful API 가이드라인, Google Search Central SEO 5종(`Redirects`, `HTTP Status Codes`, `Canonicalization`, `Crawl Budget`, `Robots Meta/X-Robots-Tag`), Sitemaps `0.9`, `llmstxt.org`

## `chaos-engineering` (8건 — 카오스 엔지니어링 1차 원칙 · 실험 명세 · Google SRE · AWS · CNCF)
- [principles-of-chaos-engineering.md](chaos-engineering/principles-of-chaos-engineering.md) — `Principles of Chaos Engineering` 공식 영문 원문 (4단계 실험 방법론 · 5대 심화 원칙)
- [principles-of-chaos-engineering-ko.md](chaos-engineering/principles-of-chaos-engineering-ko.md) — `Principles of Chaos Engineering` 공식 한국어 번역 (정상 상태 가설 · 반증 · 위험 범위 최소화)
- [chaos-toolkit-experiment-spec.md](chaos-engineering/chaos-toolkit-experiment-spec.md) — `Chaos Toolkit` 오픈 API 실험 명세 (`steady-state-hypothesis`, `tolerance`, `method`, `rollbacks`, `controls`, `contributions`)
- [google-sre-book-ch17-testing-reliability.md](chaos-engineering/google-sre-book-ch17-testing-reliability.md) — Google SRE Book Ch. 17: 신뢰성 테스트 (`Zero MTTR` · 스트레스 · 카나리 · 회귀 테스트)
- [google-sre-book-ch22-addressing-cascading-failures.md](chaos-engineering/google-sre-book-ch22-addressing-cascading-failures.md) — Google SRE Book Ch. 22: 연쇄 장애(Cascading Failures) 원인 및 차단
- [aws-well-architected-reliability-testing.md](chaos-engineering/aws-well-architected-reliability-testing.md) — `AWS Well-Architected Reliability Pillar`: `REL12` 신뢰성 테스트 · 카오스 엔지니어링 · 게임 데이
- [aws-well-architected-failure-management.md](chaos-engineering/aws-well-architected-failure-management.md) — `AWS Well-Architected Reliability Pillar`: 장애 격리 · 장애 복구 · 백업 검증
- [cncf-chaos-mesh-overview.md](chaos-engineering/cncf-chaos-mesh-overview.md) — `CNCF Chaos Mesh` 개요 및 분산 장애 주입 유형·제어 평면 아키텍처

## `sla-sre-standards` (16건 — SLA · SLO · SRE · Google Cloud SLA · ISO/SOC 2)
- [google-sre-book-ch03-embracing-risk.md](sla-sre-standards/google-sre-book-ch03-embracing-risk.md) — Google SRE Book Ch. 3: 위험 수용·오류 예산·복합 가용성
- [google-sre-book-ch04-service-level-objectives.md](sla-sre-standards/google-sre-book-ch04-service-level-objectives.md) — Google SRE Book Ch. 4: 서비스 수준 지표·목표·계약 (`SLI/SLO/SLA`)
- [google-sre-book-ch06-monitoring-distributed-systems.md](sla-sre-standards/google-sre-book-ch06-monitoring-distributed-systems.md) — Google SRE Book Ch. 6: 분산 시스템 모니터링 (4대 황금 신호)
- [google-sre-book-ch21-handling-overload.md](sla-sre-standards/google-sre-book-ch21-handling-overload.md) — Google SRE Book Ch. 21: 과부하 제어·용량 한계·부하 차단
- [google-sre-workbook-ch02-implementing-slos.md](sla-sre-standards/google-sre-workbook-ch02-implementing-slos.md) — Google SRE Workbook Ch. 2: SLO 구현 절차
- [google-sre-workbook-ch05-alerting-on-slos.md](sla-sre-standards/google-sre-workbook-ch05-alerting-on-slos.md) — Google SRE Workbook Ch. 5: 다중 창 오류 예산 소진율 경보
- [google-sre-workbook-appendix-b-error-budget-policy.md](sla-sre-standards/google-sre-workbook-appendix-b-error-budget-policy.md) — Google SRE Workbook Appendix B: 오류 예산 정책 표본
- [gcp-cloud-run-sla.md](sla-sre-standards/gcp-cloud-run-sla.md) — Google Cloud Run 공식 서비스 수준 계약 (`99.95%`)
- [gcp-cloud-sql-sla.md](sla-sre-standards/gcp-cloud-sql-sla.md) — Google Cloud SQL 공식 서비스 수준 계약 (`Regional HA 99.95%`, `Zonal` 비대상)
- [gcp-secret-manager-sla.md](sla-sre-standards/gcp-secret-manager-sla.md) — Google Cloud Secret Manager 공식 서비스 수준 계약 (`99.95%`)
- [iso-iec-25010-quality-model.md](sla-sre-standards/iso-iec-25010-quality-model.md) — `ISO/IEC 25010` 시스템·소프트웨어 품질 모델 (공개 포털)
- [gcp-compliance-iso-27001.md](sla-sre-standards/gcp-compliance-iso-27001.md) — Google Cloud `ISO/IEC 27001` 정보보호 관리체계 준수 명세
- [gcp-compliance-iso-27017.md](sla-sre-standards/gcp-compliance-iso-27017.md) — Google Cloud `ISO/IEC 27017` 클라우드 보안 통제 준수 명세
- [gcp-compliance-iso-27018.md](sla-sre-standards/gcp-compliance-iso-27018.md) — Google Cloud `ISO/IEC 27018` 퍼블릭 클라우드 개인정보 보호 명세
- [gcp-compliance-k-isms.md](sla-sre-standards/gcp-compliance-k-isms.md) — Google Cloud `K-ISMS` 한국 정보보호 관리체계 준수 명세
- [gcp-compliance-soc-2.md](sla-sre-standards/gcp-compliance-soc-2.md) — Google Cloud `SOC 2` 신뢰 서비스 기준 준수 명세

## `security-standards` (21건 — IETF RFC · W3C CSP3 · NIST SP · OWASP)
- [rfc7515-jws.md](security-standards/rfc7515-jws.md) — `RFC 7515`: JSON Web Signature (`JWS`)
- [rfc7517-jwk.md](security-standards/rfc7517-jwk.md) — `RFC 7517`: JSON Web Key (`JWK / JWKS`)
- [rfc7638-jwk-thumbprint.md](security-standards/rfc7638-jwk-thumbprint.md) — `RFC 7638`: JSON Web Key (`JWK`) 지문 (`kid`)
- [rfc4226-hotp.md](security-standards/rfc4226-hotp.md) — `RFC 4226`: `HOTP` HMAC 기반 일회용 비밀번호 알고리즘
- [rfc6238-totp.md](security-standards/rfc6238-totp.md) — `RFC 6238`: `TOTP` 시간 기반 일회용 비밀번호 (`2FA/MFA`)
- [rfc9116-security-txt.md](security-standards/rfc9116-security-txt.md) — `RFC 9116`: 취약점 공개 파일 형식 (`/.well-known/security.txt`)
- [w3c-csp-level-3.md](security-standards/w3c-csp-level-3.md) — `W3C` Content Security Policy Level 3 (`Nonce` · `'strict-dynamic'`)
- [nist-sp-800-38d-aes-gcm.md](security-standards/nist-sp-800-38d-aes-gcm.md) — `NIST SP 800-38D`: `AES-GCM` 인증된 암호화 표준
- [nist-sp-800-53-r5-controls.md](security-standards/nist-sp-800-53-r5-controls.md) — `NIST SP 800-53 Rev. 5`: 정보시스템 보안·프라이버시 통제
- [nist-sp-800-57-key-management.md](security-standards/nist-sp-800-57-key-management.md) — `NIST SP 800-57 Part 1 Rev. 5`: 암호 키 관리 권고안
- [nist-sp-800-63b-authentication.md](security-standards/nist-sp-800-63b-authentication.md) — `NIST SP 800-63B-4`: 디지털 신원 인증 및 인증기 관리
- [nist-sp-800-88-media-sanitization.md](security-standards/nist-sp-800-88-media-sanitization.md) — `NIST SP 800-88 Rev. 2`: 데이터 파기·매체 소거 가이드라인
- [owasp-authentication-cheat-sheet.md](security-standards/owasp-authentication-cheat-sheet.md) — `OWASP` 인증 보안 치트시트
- [owasp-mfa-cheat-sheet.md](security-standards/owasp-mfa-cheat-sheet.md) — `OWASP` 다중 인증 (`MFA`) 치트시트
- [owasp-session-management-cheat-sheet.md](security-standards/owasp-session-management-cheat-sheet.md) — `OWASP` 세션 관리 치트시트
- [owasp-password-storage-cheat-sheet.md](security-standards/owasp-password-storage-cheat-sheet.md) — `OWASP` 비밀번호 저장 치트시트
- [owasp-http-headers-cheat-sheet.md](security-standards/owasp-http-headers-cheat-sheet.md) — `OWASP` HTTP 보안 헤더 치트시트
- [owasp-cryptographic-storage-cheat-sheet.md](security-standards/owasp-cryptographic-storage-cheat-sheet.md) — `OWASP` 암호학적 저장 보안 치트시트
- [owasp-csp-cheat-sheet.md](security-standards/owasp-csp-cheat-sheet.md) — `OWASP` 콘텐츠 보안 정책 (`CSP`) 치트시트
- [owasp-logging-cheat-sheet.md](security-standards/owasp-logging-cheat-sheet.md) — `OWASP` 보안 감사 로깅 치트시트
- [owasp-rest-security-cheat-sheet.md](security-standards/owasp-rest-security-cheat-sheet.md) — `OWASP` REST API 보안 치트시트

## `korean-laws-saas` (15건 — 국가법령정보센터 현행 법령·행정규칙 전문)
- [pipa-act.md](korean-laws-saas/pipa-act.md) — 개인정보 보호법 (현행 전문)
- [pipa-enforcement-decree.md](korean-laws-saas/pipa-enforcement-decree.md) — 개인정보 보호법 시행령 (현행 전문)
- [pipa-safety-measures-standard.md](korean-laws-saas/pipa-safety-measures-standard.md) — 개인정보의 안전성 확보조치 기준 (개인정보보호위원회고시 제2026-9호)
- [cloud-computing-act.md](korean-laws-saas/cloud-computing-act.md) — 클라우드컴퓨팅 발전 및 이용자 보호에 관한 법률 (제23~29조)
- [cloud-computing-enforcement-decree.md](korean-laws-saas/cloud-computing-enforcement-decree.md) — 클라우드컴퓨팅 발전 및 이용자 보호에 관한 법률 시행령
- [cloud-service-quality-performance-standard.md](korean-laws-saas/cloud-service-quality-performance-standard.md) — 클라우드컴퓨팅서비스 품질·성능에 관한 기준 (과기정통부 고시)
- [cloud-service-csap-security-notice.md](korean-laws-saas/cloud-service-csap-security-notice.md) — 클라우드컴퓨팅서비스 보안인증에 관한 고시 (`CSAP`)
- [isms-p-certification-notice.md](korean-laws-saas/isms-p-certification-notice.md) — 정보보호 및 개인정보보호 관리체계 인증 등에 관한 고시 (`ISMS-P`)
- [public-system-secure-dev-directive.md](korean-laws-saas/public-system-secure-dev-directive.md) — 행정기관 및 공공기관 정보시스템 구축·운영 지침 (소프트웨어 개발보안 기준)
- [standard-contracts-regulation-act.md](korean-laws-saas/standard-contracts-regulation-act.md) — 약관의 규제에 관한 법률 (SaaS 계약·면책·해지 한계)
- [information-network-act.md](korean-laws-saas/information-network-act.md) — 정보통신망 이용촉진 및 정보보호 등에 관한 법률
- [electronic-financial-transactions-act.md](korean-laws-saas/electronic-financial-transactions-act.md) — 전자금융거래법 (거래기록 5년 보존 및 안전성 기준)
- [framework-act-on-national-taxes.md](korean-laws-saas/framework-act-on-national-taxes.md) — 국세기본법 (제85조의3 장부·증거서류 5년 보존)
- [commercial-act.md](korean-laws-saas/commercial-act.md) — 상법 (제33조 상업장부 10년 보존)
- [value-added-tax-act.md](korean-laws-saas/value-added-tax-act.md) — 부가가치세법 (과세·면세 매출 및 에누리 기준)

## `kisa-pipc-guidelines` (11건 — KISA · 개인정보보호위원회 공식 PDF 추출 및 안내서)
- [kisa-sw-dev-security-guide.md](kisa-pipc-guidelines/kisa-sw-dev-security-guide.md) — KISA·행정안전부 소프트웨어 개발보안 가이드 (PDF 추출)
- [kisa-sw-weakness-diagnosis-guide.md](kisa-pipc-guidelines/kisa-sw-weakness-diagnosis-guide.md) — KISA·행정안전부 소프트웨어 보안약점 진단가이드 (PDF 추출)
- [kisa-js-secure-coding-guide.md](kisa-pipc-guidelines/kisa-js-secure-coding-guide.md) — KISA JavaScript 시큐어코딩 가이드 2023년 개정본 (PDF 추출)
- [kisa-zero-trust-guideline-2-0.md](kisa-pipc-guidelines/kisa-zero-trust-guideline-2-0.md) — KISA 제로트러스트 가이드라인 2.0 (PDF 추출)
- [kisa-ismsp-criteria-guide.md](kisa-pipc-guidelines/kisa-ismsp-criteria-guide.md) — KISA 정보보호 및 개인정보보호 관리체계(`ISMS-P`) 인증기준 안내서 (PDF 추출)
- [kisa-pqc-transition-guide-2026.md](kisa-pipc-guidelines/kisa-pqc-transition-guide-2026.md) — KISA 민간 양자내성암호 전환 가이드 2026.12. (암호·키 길이 기준 PDF 추출)
- [kisa-seed-kcmvp-algorithms.md](kisa-pipc-guidelines/kisa-seed-kcmvp-algorithms.md) — KISA 암호이용활성화(`SEED`) 암호모듈검증 검증대상 암호알고리즘 목록
- [kisa-crypto-algorithm-key-length-guide.md](kisa-pipc-guidelines/kisa-crypto-algorithm-key-length-guide.md) — KISA 암호 알고리즘 및 키 길이 이용 안내서 (공식 안내 페이지)
- [kisa-crypto-key-management-guide.md](kisa-pipc-guidelines/kisa-crypto-key-management-guide.md) — KISA 암호 키 관리 안내서 (공식 안내 페이지)
- [pipc-safety-measures-manual-2026.md](kisa-pipc-guidelines/pipc-safety-measures-manual-2026.md) — 개인정보보호위원회 개인정보의 안전성 확보조치 기준 안내서 2026.11. (PDF 추출)
- [pipc-breach-response-manual-2026.md](kisa-pipc-guidelines/pipc-breach-response-manual-2026.md) — 개인정보보호위원회 개인정보 유출등 대응 안내서 2026.09. (PDF 추출)

## `http-rest-rfc` (15건) 및 `security-owasp` (2건)
- `http-rest-rfc`: `RFC 9110~9114`, `RFC 9000`, `RFC 9457`, `RFC 7538`([rfc7538-http-status-308.md](http-rest-rfc/rfc7538-http-status-308.md)), `RFC 7838`, `RFC 8288`, `RFC 7519`, `RFC 6750`, IETF `Idempotency-Key`, Fielding 2000 REST Ch. 5·6
- `security-owasp`: [owasp-top-10-2021.md](security-owasp/owasp-top-10-2021.md), [owasp-api-security-top-10-2023.md](security-owasp/owasp-api-security-top-10-2023.md)

## `spring-boot-4.2` (8건)
- [web-servlet.md](spring-boot-4.2/web-servlet.md) — Spring Boot 4.2 서블릿 웹 개발
- [spring-application.md](spring-boot-4.2/spring-application.md) — SpringApplication 및 가상 스레드
- [data-sql.md](spring-boot-4.2/data-sql.md) — 관계형 데이터베이스 (`Spring Data JPA`, `jOOQ`, `Flyway`)
- [rest-client.md](spring-boot-4.2/rest-client.md) — `RestClient` 및 선언형 `HTTP` 인터페이스
- [security.md](spring-boot-4.2/security.md) — Spring Boot `Spring Security` 통합
- [actuator-metrics.md](spring-boot-4.2/actuator-metrics.md) — `Actuator` 지표 및 `Prometheus`
- [actuator-tracing.md](spring-boot-4.2/actuator-tracing.md) — 분산 추적 및 `OpenTelemetry`
- [testcontainers.md](spring-boot-4.2/testcontainers.md) — `Testcontainers` 통합 테스트

## `spring-framework-7` (3건)
- [rest-clients.md](spring-framework-7/rest-clients.md) — `RestClient` 및 `@HttpExchange` 선언형 클라이언트
- [resilience.md](spring-framework-7/resilience.md) — `Spring Framework 7` 내장 회복 탄력성 (`@Retryable`, `@ConcurrencyLimit`)
- [transactions.md](spring-framework-7/transactions.md) — 선언적·프로그래밍 방식 트랜잭션 관리

## `spring-security-7` (2건)
- [oauth2-resource-server-jwt.md](spring-security-7/oauth2-resource-server-jwt.md) — `OAuth 2.0` 리소스 서버 제이슨 웹 토큰 검증
- [servlet-architecture.md](spring-security-7/servlet-architecture.md) — 서블릿 다중 보안 필터 체인 아키텍처

## `java-gradle` (3건)
- [java-25-virtual-threads.md](java-gradle/java-25-virtual-threads.md) — `Java 25` 가상 스레드 가이드
- [gradle-multi-project.md](java-gradle/gradle-multi-project.md) — `Gradle` 멀티 모듈 빌드 구성
- [gradle-kotlin-dsl.md](java-gradle/gradle-kotlin-dsl.md) — `Gradle` `Kotlin` 도메인 특화 언어 입문

## `postgresql` (6건)
- [partitioning.md](postgresql/partitioning.md) — 테이블 범위 파티셔닝(`RANGE`)
- [row-level-security.md](postgresql/row-level-security.md) — 행 수준 보안 정책(`Row-Level Security`)
- [using-explain.md](postgresql/using-explain.md) — `EXPLAIN (ANALYZE, BUFFERS)` 실행 계획 분석
- [explicit-locking.md](postgresql/explicit-locking.md) — 명시적 잠금 및 `FOR UPDATE SKIP LOCKED`
- [datatype-json.md](postgresql/datatype-json.md) — `JSON` 및 이진 제이슨(`JSONB`) 자료형
- [indexes-multicolumn.md](postgresql/indexes-multicolumn.md) — 복합 인덱스 설계 규칙

## `jooq-flyway` (4건)
- [jooq-in-7-steps.md](jooq-flyway/jooq-in-7-steps.md) — `jOOQ` `DSLContext` 시작 가이드
- [jooq-code-generation.md](jooq-flyway/jooq-code-generation.md) — `jOOQ` 스키마 기반 코드 생성
- [flyway-migrations.md](jooq-flyway/flyway-migrations.md) — `Flyway` 버전·반복 마이그레이션 개념
- [flyway-postgresql.md](jooq-flyway/flyway-postgresql.md) — `Flyway` `PostgreSQL` 드라이버·문법 지원

## `resilience-pubsub` (4건)
- [spring-cloud-circuitbreaker-resilience4j.md](resilience-pubsub/spring-cloud-circuitbreaker-resilience4j.md) — `Spring Cloud Circuit Breaker` `Resilience4j` 통합
- [resilience4j-circuitbreaker.md](resilience-pubsub/resilience4j-circuitbreaker.md) — `Resilience4j` 회로 차단기 가이드
- [resilience4j-ratelimiter.md](resilience-pubsub/resilience4j-ratelimiter.md) — `Resilience4j` 요청 속도 제한기 가이드
- [spring-cloud-gcp-pubsub.md](resilience-pubsub/spring-cloud-gcp-pubsub.md) — `Spring Framework on Google Cloud` `Pub/Sub` 레퍼런스

## `testcontainers` (2건)
- [postgresql-module.md](testcontainers/postgresql-module.md) — `Testcontainers` `PostgreSQL` 모듈
- [gcloud-module.md](testcontainers/gcloud-module.md) — `Testcontainers` `Google Cloud Pub/Sub Emulator` 모듈

## `observability-k6` (4건)
- [opentelemetry-java.md](observability-k6/opentelemetry-java.md) — `OpenTelemetry` `Java` 계측 가이드
- [micrometer-overview.md](observability-k6/micrometer-overview.md) — `Micrometer` 관측성 개요
- [prometheus-instrumentation.md](observability-k6/prometheus-instrumentation.md) — `Prometheus` 지표 계측 모범 사례
- [k6-thresholds.md](observability-k6/k6-thresholds.md) — `Grafana k6` 부하 테스트 임계치 및 합불 판정

## `gcp-kubernetes-gitops` (9건)
- [gke-autopilot-overview.md](gcp-kubernetes-gitops/gke-autopilot-overview.md) — `Google Kubernetes Engine Autopilot` 개요
- [cloud-sql-from-gke.md](gcp-kubernetes-gitops/cloud-sql-from-gke.md) — `Google Kubernetes Engine`에서 `Cloud SQL (PostgreSQL)` 연결
- [pubsub-dead-letter-topics.md](gcp-kubernetes-gitops/pubsub-dead-letter-topics.md) — `Google Cloud Pub/Sub` 실패 메시지 보관 토픽
- [workload-identity-federation.md](gcp-kubernetes-gitops/workload-identity-federation.md) — `Google Cloud` 워크로드 신원 연합
- [github-actions-oidc-gcp.md](gcp-kubernetes-gitops/github-actions-oidc-gcp.md) — `GitHub Actions` 오픈아이디 커넥트 구글 클라우드 인증
- [argocd-helm.md](gcp-kubernetes-gitops/argocd-helm.md) — `Argo CD` `Helm` 차트 배포 가이드
- [argocd-auto-sync.md](gcp-kubernetes-gitops/argocd-auto-sync.md) — `Argo CD` 자동 동기화 및 자가 치유 정책
- [helm-best-practices.md](gcp-kubernetes-gitops/helm-best-practices.md) — `Helm` 차트 모범 사례
- [terraform-language.md](gcp-kubernetes-gitops/terraform-language.md) — `Terraform` 구성 언어 공식 문서

## `frontend` (4건)
- [nextjs-redirects.md](frontend/nextjs-redirects.md) — `Next.js` `next.config.js` `redirects` (`307 Temporary` vs `308 Permanent`)
- [vite-guide.md](frontend/vite-guide.md) — `Vite` 시작 가이드
- [react-learn.md](frontend/react-learn.md) — `React` 핵심 개념
- [typescript-handbook.md](frontend/typescript-handbook.md) — `TypeScript` 공식 핸드북
