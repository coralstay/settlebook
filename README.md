---
title: Settlebook 플랫폼 개요
description: '배달 매출 통합 정산 및 회계 자동 전표화 백엔드 플랫폼 아키텍처·실행·배포 안내'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-19'
---

# Settlebook

[![검증 체계](docs/badges/verification.svg)](docs/docsync/VERIFICATION.md)
[![커버리지](docs/badges/coverage.svg)](docs/docsync/VERIFICATION.md)
[![변이 테스트](docs/badges/mutation.svg)](docs/docsync/VERIFICATION.md)

<!-- docsync:start id="verification.summary" -->
> **표준 문서일치 요약 (`docsync v1`)**: 종합 판정 **`PASS`** · `JUnit 89/89` (`20 스위트`) · 현행 `ArchUnit 23규칙` · `JaCoCo 줄 86.06% / 분기 68.29%` · `PIT 변이 91.14% (288/316)` · `Vitest 72/72` · 기술 스택 `63종` — [표준 실측 리포트](docs/docsync/VERIFICATION.md) · [구 리포트 아카이브(`.legacy`)](docs/.legacy/README.md)
<!-- docsync:end id="verification.summary" -->

외식 프랜차이즈·다점포 기업을 위한 **배달 매출 통합 정산 및 회계 자동 전표화 백엔드 플랫폼**입니다.

복수 배달 플랫폼에서 들어오는 주문·취소·쿠폰·배달비 이벤트를 수집·정규화하고, 고객사별로 버전 관리되는 정산 규칙에 따라 수수료·로열티·부가가치세를 계산해 불변 복식부기 원장을 생성합니다. 이후 트랜잭션 아웃박스와 `Google Cloud Pub/Sub` 파이프라인을 거쳐 외부 회계 전사적 자원 관리 시스템에 전표를 자동 발행하고 3자 차액 대사를 수행합니다.

---

## 시스템 아키텍처

```mermaid
flowchart LR
    Web["운영 콘솔 · 게이트웨이 (Cloud Run v2 · Next.js 16 + React 19)"] -->|"Direct VPC Egress ($0 · 비공개 내부 호출)"| Api["정산 본체 서버 (Cloud Run v2 · ingress=internal)"]
    SimDel["배달 플랫폼 시뮬레이터 A·B (external-simulator)"] -->|"외부 이벤트 콜백 + HMAC-SHA256"| Api

    Api -->|"트랜잭션 쓰기 + PostgreSQL 행 수준 보안"| Pg["PostgreSQL 18 (Cloud SQL 비공개 VPC)"]
    Api -->|"복잡 대사·키셋 집계 조회 (jOOQ)"| Pg

    Pg -->|"트랜잭션 아웃박스 (SKIP LOCKED)"| PubSub["Google Cloud Pub/Sub"]
    PubSub -->|"전표 전송 구독자 (Workload Identity)"| Worker["비동기 워커 (settlebook-api)"]
    PubSub -->|"재시도 한도 초과"| Dlt["실패 메시지 보관 토픽"]

    Worker -->|"선언형 @HttpExchange + Resilience4j 회로 차단기"| SimErp["회계 전사적 자원 관리 시뮬레이터"]
    Worker -->|"전송 결과·일별 집계 기록"| Pg

    Api -->|"OpenTelemetry 지표·로그·추적"| Obs["Managed Prometheus · Cloud Monitoring · Grafana"]
```

---

## 확정 기술 스택

| 영역 | 기술 스택 |
| :--- | :--- |
| **백엔드 런타임** | `Java 25 (장기 지원 버전)`, `Spring Boot 4.2.0`, `Gradle 9.9.4` (`Kotlin` 빌드 스크립트), `Java` 가상 스레드 |
| **데이터베이스·접근** | `PostgreSQL 18` (제3정규형 상한 설계, [ADR-0001](docs/adr/0001-architecture-and-tech-stack.md)), **`DDD`(도메인 규칙 보호) + `Spring Data JPA`(단건 상태·잠금·트랜잭션 쓰기, `Hibernate 7`, `Persistable`, `ddl-auto=validate`, `open-in-view=false`, `FetchType.LAZY`) + `jOOQ`(대량 3자 대사·집합 집계·키셋 페이지네이션·`FOR UPDATE SKIP LOCKED` 배치 선점)**, `Flyway` |
| **피처 플래그 표준** | **클라우드 네이티브 컴퓨팅 재단(`CNCF`) `OpenFeature` (`dev.openfeature:sdk:1.23.0`)**: `$0/월` 인프로세스 `ProgrammableOpenFeatureProvider`, Java 25 `sealed interface ActivationRule`(합성 규칙·`SHA-256` 단조 비율), `AuditTelemetryHook`(`SLF4J`+`Micrometer`), `FeatureStrategyRouter<T>`, `FlagLifecycleAuditor` |
| **원장·격리·최적화** | 불변 복식부기 원장(역분개 + 지연 균형 검증 트리거), 영업일 월별 `RANGE` 파티셔닝, `Row-Level Security (행 수준 보안)` |
| **인증·보안** | 이중 `Spring Security` 체인 (`RS256` 제이슨 웹 토큰·역할 기반 접근 제어·리프레시 로테이션 재사용 탐지 / 외부 콜백 `HMAC-SHA256` + 5분 재전송 차단), `Google Cloud Armor` 웹 방화벽, `Secret Manager` |
| **비동기·회복 탄력성** | `PostgreSQL` 트랜잭션 아웃박스(단건 쓰기 `JPA`, 배치 `FOR UPDATE SKIP LOCKED` 선점 `jOOQ`), `Google Cloud Pub/Sub` (`Spring Framework on Google Cloud 9.0.0`), `@HttpExchange` + `Resilience4j` |
| **아키텍처 경계 강제** | `ArchUnit 1.5.1` (<!-- ds:archunit.rules -->`23`<!-- /ds:archunit.rules -->개 경계 규칙: 공유 커널 무의존, 풍부한 도메인 모델 무영속성, 응용 서비스 원시 `jOOQ`·`JdbcTemplate`·`EntityManager` 차단, `LedgerPostingRepository` 순수 `JPA` 전용 쓰기, 저장소 `JdbcTemplate` 차단, `OpenFeature` 계층 영속성 무의존, 부동소수점 화폐 금지, 모든 관리 엔드포인트 `@PreAuthorize` 필수, `JPA` 연관관계 `FetchType.LAZY` 강제, 순환 의존성 0) <!-- docsync:ignore claim="archunit_rules" reason="ArchUnit version 1.5.1 precedes rule count" --> |
| **9계층 테스트·비용 게이트** | `QuickTheories` 속성 기반 테스트(2,500건), `ArchUnit` <!-- ds:archunit.rules -->`23`<!-- /ds:archunit.rules -->규칙, `WebMvc` 슬라이스, `OpenAPI 3` 계약 스냅샷(`contracts/openapi/`), `Testcontainers` `PostgreSQL 18` + `Pub/Sub` + 동시성 11종, 라이브 `HTTPS` 종단 검증, `gitleaks`·`Trivy`·`k6`, `PIT` 변이 테스트(`91%` 사멸률 `288/316`, `>= 80%`), `JaCoCo` 커버리지 검증(`>= 80%` 게이트), `Terraform` 오프라인·`Infracost`·실운영 `15,000 KRW`(`~$10 USD` 크레딧 차감 실부담) 비용 게이트 — [표준 실측 리포트](docs/docsync/VERIFICATION.md) |
| **프론트엔드** | `Next.js 16` + `React 19` + `TypeScript` <!-- ds:ts.version -->`6.0.3`<!-- /ds:ts.version --> + `Tailwind CSS 4` + `Recharts` (6개 업무 화면, 비루트 `standalone` 컨테이너 분리 배포) |
| **관측성·계약·부하** | `OpenTelemetry`, `Micrometer`, `Managed Service for Prometheus`, `Cloud Monitoring`, `Grafana`, `springdoc-openapi 3.2.1`, `Testcontainers`, `k6` |
| **클라우드·배포** | **기본 서버리스(`deploy_mode = "serverless"`, 100% `Google Cloud Platform`)**: `Google Cloud Run v2` 3종(`settlebook-web` 공개 게이트웨이 · `settlebook-api` 비공개 내부 · `external-simulator` 비공개 내부, 최소 인스턴스 0·요청 시 과금) + `$0 Direct VPC Egress`(`settlebook-run-subnet`) + 비공개 `Cloud SQL PostgreSQL 18` + `Artifact Registry` + `Secret Manager` + `GitHub Actions` 수동 `dev`/`prod` 배포([deploy-cloudrun.yml](.github/workflows/deploy-cloudrun.yml)) + `coralstay/canary-rollout-lab` 서버리스 카나리(`1% → 5% → 25% → 50%`)·`50:50` A/B 테스트 정지 창·`production` 사람 승인 게이트([배포 전략 명세서](docs/DEPLOYMENT_STRATEGY.md))<br>**선택 상시 클러스터(`deploy_mode = "gke"`)**: `Google Kubernetes Engine Autopilot` + `Cloud SQL PostgreSQL 18` + `Cloud Armor` + `Cloud Pub/Sub` + `Helm` + `Argo CD` + `Cloud Deploy` |

---

## `PostgreSQL 17` 대용량 쿼리 최적화 실측 결과 ([ADR-0002](docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md))

240,000건(12개월 균등 분산) 합성 원장에서 2026년 12월 15,000번째 이후 20건 조회 `EXPLAIN (ANALYZE, BUFFERS)` 실측 결과:

| 지표 | 비파티션 + 깊은 `OFFSET 15000` | 월별 `RANGE` 파티션 프루닝 + 복합 인덱스 + 키셋 탐색 + 행 수준 보안 | 개선 폭 |
| :--- | ---: | ---: | ---: |
| **실행 시간** | `34.182 ms` | `0.230 ms` | **`148.6배` 단축** |
| **공유 버퍼 스캔 블록** | `20,788 blocks` (`~162 MiB`) | `69 blocks` (`~552 KiB`) | **`301.3배` (`99.67%`) 절감** |

---

## 서버리스 기본 비용 구조 및 `Infracost` 실측 (`infra/terraform`, `asia-northeast3`)

기본 배포 모드(`deploy_mode = "serverless"`, 100% `Google Cloud Platform`)는 요청이 있을 때만 과금되는 **`Google Cloud Run v2` (`min_instance_count = 0`, `cpu_idle = true`, `Direct VPC Egress` `$0`) + 비공개 `Cloud SQL PostgreSQL 18` (`db-f1-micro`)** 조합으로, 상시 `Google Kubernetes Engine Autopilot`과 전역 고정 외부 주소를 제거해 월 추정 정가를 **`~$15 USD/월`**(크레딧 적용 시 **`$0.00/월`**, 기존 `$148.90/월` 대비 **~90% 절감**)로 유지합니다([infracost.yml](infracost.yml), [infracost-usage.yml](infracost-usage.yml)).

기존 상시 클러스터 참고 구성(`deploy_mode = "gke"`)의 `Infracost` 실측 기준은 다음과 같습니다:

| 리소스 (`Terraform` 주소) | 월 정가 (USD) | 비고 |
| :--- | ---: | :--- |
| `google_container_cluster.autopilot` | `$73.00` | `Google Kubernetes Engine` 무료 클러스터 크레딧(`$74.40/월`) 전액 상쇄 |
| `google_sql_database_instance.postgres` (`db-f1-micro`) | `$14.42` | 단일 존 `PostgreSQL 18`, 20GB `PD-SSD` 디스크 |
| `google_compute_global_address.ingress_ip` | `$10.95` | 전역 고정 외부 IP 보수적 정가 기준 |
| `google_secret_manager_secret_version.*` (5건) | `$0.30` | 활성 시크릿 버전 5개 × `$0.06` |
| 나머지 51개 리소스 (네트워크·권한·`Pub/Sub`·경보 등) | `$0.00` | 무료 또는 소량 사용량 기반 과금 |
| **정가 합계 (Gross)** | **`$98.67`** | 정적 코드 산정 기준(`Autopilot` 파드 실행 사용량 제외) |
| **크레딧 차감 후 월 실부담 추정액 (Net)** | **`$0.00`** | 무료 클러스터(`$74.40`) + `Google AI Ultra` 크레딧(`$100.00`) 적용, 상한 `$10.00` 이내 |

> 오프라인 정적 `Terraform` 비용 가드레일(`infra/terraform/check_cost_guardrails.py`)은 매 푸시·풀 리퀘스트마다 항상 실행되며, `GitHub` 시크릿에 `INFRACOST_CLI_AUTHENTICATION_TOKEN` (`Infracost` v2) 또는 `INFRACOST_API_KEY` (v0.10)를 등록하면 [cost.yml](.github/workflows/cost.yml)에서 실시간 단가 검증까지 자동 강제합니다.

### 실시간 공식 단가 조회 및 주문 단위 원가 시뮬레이터 (`make pricing`)

`Infracost`가 커버하지 못하는 `Helm` 배포 `Google Kubernetes Engine Autopilot` 파드 실행비와 서울 리전(`asia-northeast3`) 최신 공식 `Stock Keeping Unit (SKU, 과금 품목)` 단가·주문량별 단위 원가(Unit Cost)를 무료 `Google Cloud Billing Catalog API`로 실시간 산출하고 로컬 `Infracost` 리소스 분해표와 병합합니다([scripts/live_pricing.py](scripts/live_pricing.py)).

```bash
make pricing                    # 서울 리전(asia-northeast3) 실시간 단가 + 10만 건 시뮬레이션 + Infracost 병합
make pricing ORDERS=1000000     # 월 100만 건 정산 시나리오 시뮬레이션
make verify-cost                # 오프라인 Terraform 비용 가드레일 + 단가 파서·환산 단위 테스트(7건)
```

- **서울 리전(`asia-northeast3`) 실측 통합 원가 (`2026-12-14` 기준)**: `Terraform` 인프라 + `Autopilot` 파드 3종(`1.00 vCPU · 1.75 GiB RAM · 3.0 GiB` 임시 디스크, `$49.91/월`) 합계 정가 **`$148.90/월`**, 크레딧(`$174.40/월`) 차감 후 **월 실부담 `$0.00`**.
- **정산 주문 단위 원가**: 순수 추가 1건당 한계 변동 원가 **`$0.00000125` (`₩0.0018/건`, 1만 건당 `₩17.56`)** · 총배부 원가(정가 기준) 월 1만 건 `₩20.85/건`, 10만 건 `₩2.08/건`, 100만 건 `₩0.21/건`.

---

## 저장소 구조

```text
settlebook/
├── backend/
│   ├── settings.gradle.kts          # Gradle 멀티 모듈 루트
│   ├── settlebook-api/              # 정산·복식부기·보안·아웃박스·대사 본체 (+ Dockerfile)
│   └── external-simulator/          # 배달앱 2종 + 회계 시스템 + 장애 주입 시뮬레이터 (+ Dockerfile)
├── frontend/                        # Next.js 16 + React 19 + TypeScript 운영 콘솔 (+ 비루트 standalone Dockerfile)
├── infra/
│   ├── local/                       # 로컬 PostgreSQL 역할 초기화 및 Grafana 대시보드 JSON
│   └── terraform/                   # Google Cloud Platform (VPC·GKE Autopilot·Cloud SQL 18·Secret Manager·Cloud Armor·Cloud Monitoring·Pub/Sub·WIF·예산 경보)
├── deploy/
│   ├── helm/                        # Helm 차트 3종 (settlebook-api, external-simulator, settlebook-web)
│   ├── clouddeploy/                 # Google Cloud Deploy 전달 파이프라인 및 타깃 매니페스트
│   └── argocd/                      # Argo CD AppProject 및 자동 동기화 Application 매니페스트
├── cloudbuild.yaml                  # Google Cloud Build 컨테이너 빌드·Cloud Deploy 릴리즈 파이프라인
├── skaffold.yaml                    # Cloud Deploy용 Helm 렌더링·배포 매니페스트
├── loadtest/k6/                     # k6 웹훅 유입·키셋 원장 조회·무중단 롤링 배포 검증 스크립트
├── docs/
│   ├── DEPLOYMENT_STRATEGY.md       # 서버리스 카나리 배포(1%->5%->25%->50%) 및 50:50 A/B 테스트 결합 전략·1차 출처 검증 링크
│   ├── adr/                         # 아키텍처 결정 기록·PostgreSQL 벤치마크·HTTP/1.1~3 REST API 설계 명세
│   ├── reports/                     # 기계 생성 실측 검증 리포트(JUnit XML 19종·JaCoCo XML·PIT mutations.xml·Vitest JSON·Trivy·gitleaks·Terraform·Helm·비용 가드 원시 파일 및 SHA-256)
│   ├── security/                    # OWASP Top 10 및 API Security Top 10 보안 감사·조치 리포트
│   └── runbooks/                    # 운영 장애 대응 런북
├── .github/workflows/               # 지속적 통합(ci.yml), 보안·공급망(security.yml), 품질(sonar.yml), 비용(cost.yml), 서버리스 수동 배포(deploy-cloudrun.yml), 선택 GKE GitOps(cd-image-release.yml), 주간 검증/운영/리뷰(weekly-*.yml) + dependabot.yml
├── contracts/openapi/               # 고정된 OpenAPI 3.1 계약 스냅샷 (계약 드리프트 검증)
├── scripts/                         # 실시간 서버리스 단가(live_pricing.py)·배포/고아 과금 자원 점검(check_deploy_status.py)·주간 리포트/리뷰 자동화 및 단위 테스트
├── Makefile                         # make help · lint · security · pricing · cost · verify-cost · report · ops-report · deploy-status 실행 진입점
├── references/                      # 확정 기술 스택 공식 문서·HTTP RFC·Roy Fielding 논문·OWASP 64건 스냅샷 및 오픈소스 동기화 도구
└── docker-compose.yml               # PostgreSQL 18 + Pub/Sub Emulator + Grafana LGTM
```

---

## 마일스톤 진행 현황

- [x] **M1. 기반 인프라·스키마·테스트 토대**: `Docker Compose`, `Flyway` V1·V2(12개 테이블, 월별 범위 파티셔닝, 지연 복식부기 균형 트리거, 비슈퍼유저 행 수준 보안), `jOOQ` 자동 코드 생성, `Testcontainers` 통합 검증
- [x] **M2. 이중 보안 체인·버전 관리 규칙 엔진·복식부기 분개 엔진**: `Flyway` V3, `RS256` 제이슨 웹 토큰·리프레시 토큰 가족 폐기, 역할 기반 접근 제어, `HMAC-SHA256` 웹훅 필터, 전략 레지스트리(정률·구간 누진·정액 로열티 및 반올림), 순수 함수형 복식부기 분개·역분개 엔진
- [x] **M3. 외부 시뮬레이터·비동기 파이프라인·`ArchUnit` 경계 강제**: 배달앱 2종·회계 시스템·장애 주입 시뮬레이터, 원시 수집·정규화·아웃박스 릴레이(`FOR UPDATE SKIP LOCKED` 8스레드 경합 검증) → `Google Cloud Pub/Sub Emulator` → `@HttpExchange` + `Resilience4j` 회로 차단기 전표 전송·재처리, `ArchUnit` <!-- ds:archunit.rules -->`23`<!-- /ds:archunit.rules -->개 경계 규칙(`DDD + JPA + jOOQ` 분리 및 `OpenFeature` 격리 포함) 및 극단 경계값·교차 테넌트 침투·다중 스레드 동시성 11종 테스트
- [x] **M4. 3자 차액 대사·집계·대용량 쿼리 최적화**: 3자 대사 API, 점포별 집계, 키셋 페이지네이션(`N+1` 0건), 24만 행 `PostgreSQL 17` 실측 벤치마크([ADR-0002](docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md))
- [x] **M5. 프론트엔드 운영 콘솔**: `Next.js 16 + React 19 + TypeScript + Tailwind CSS 4 + Recharts` 6개 업무 화면 및 프로덕션 비루트 `standalone` 컨테이너
- [x] **M6. 관측성·계약 문서·부하 테스트·지속적 통합**: `OpenAPI 3` (`/v3/api-docs`), `Grafana` 대시보드, `k6` 스크립트 3종 실측 완료, `GitHub Actions` 지속적 통합 및 장애 대응 런북
- [x] **M7. `Google Cloud Platform` 100% 서버리스 전환 · OWASP 보안 감사 · HTTP RFC API 고도화**: 구 상시 `GKE Autopilot` + 전역 고정 IP(`8.232.76.212`, 월 `$148.90`)를 영구 철거하고 **`Google Cloud Run v2` 스케일-투-제로 서버리스(`https://settlebook-web-nwdgfa6bwq-du.a.run.app`, 월 정가 `~$15.25` / 크레딧 적용 실부담 `$0.00`, 89.8% 절감)**로 전환 완료. `settlebook-web` 단일 공개 진입점 + `settlebook-api`·`external-simulator` 내부 격리(`ingress=internal`) + `$0 Direct VPC Egress`(`settlebook-run-subnet`) + 비공개 `Cloud SQL PostgreSQL 18` + `Secret Manager` + `Google` 관리형 `TLS 1.3`·`HSTS`·`Secure` 쿠키·`HTTP/2·HTTP/3` + 컨테이너 3종·IaC `Trivy HIGH/CRITICAL 0건`, `scripts/check_deploy_status.py` 고아 과금 자원 0건 감시, [OWASP 보안 감사·STRIDE 리포트](docs/security/owasp-audit-report.md) 및 [HTTP/1.1·2·3·REST API 설계 명세](docs/adr/0003-http-rfc-and-rest-api-design.md) 완료

---

## 프로덕션 준비 수준 정밀 진단 및 Priority 0 보수 결과 (4개 영역 전수 감사 · 2026-12-14)

전체 소스 코드(백엔드 핵심 77개 파일, 원장·파이프라인·시뮬레이터·마이그레이션 73개 파일, 프런트엔드 31개 파일, 인프라·자동화·테스트 21개 스위트)를 파일 단위로 전수 감사한 뒤, **코드·데이터베이스·프런트엔드 영역의 치명(Priority 0) 결함을 일괄 보수(`v1.0.8` / `v2.0.5` · `Flyway V5`)**했습니다. 아래는 4개 영역별 조치 완료 항목과 상용 전환 시 남는 인프라·운영 한계입니다.

### 1. 백엔드 핵심 · 보안 · 정산 엔진 (`settlebook-api` 코어)
- **강점 및 보수 완료 (`A안` 반영)**:
  - **정지 고객사 콘솔 차단 및 타이밍 오라클 제거 (`AuthService.java`)**: 로그인·리프레시 갱신 시 `TenantRepository`로 소속 고객사 `ACTIVE` 상태를 검증하고, `BCrypt` 비교를 계정·테넌트 상태 판별보다 항상 선행 실행하며 로그 이메일을 마스킹함.
  - **표준 `4xx` 오류 보존 (`GlobalExceptionHandler.java`)**: `ResponseEntityExceptionHandler` 상속으로 `404`·`405`·`415`·타입 불일치 `400`이 `500`으로 오분류되던 결함을 제거하고, `DeadlockLoserDataAccessException`·`CannotGetJdbcConnectionException`을 `503 Retry-After: 2`로, `ArithmeticException`을 `400`으로 매핑함.
  - **암호화·스케줄러·타임아웃 보강 (`JwtKeyConfig.java`, `SchedulingConfig.java`, `application.yaml`)**: `prod` 프로필 `RSA` 개인키 누락 시 즉시 기동 실패, `iss` 클레임 검증 추가, 전용 `@Primary` 4스레드 `taskScheduler` 등록(단일 스레드 기아·경고 제거), `socketTimeout(20s)`·`leak-detection-threshold(25s)`를 `statement_timeout(15s)`보다 크게 정렬함.
  - **정산 계산·입력 경계 보수 (`SettlementCalculationEngine.java`, `SettlementOrderInput.java`, `SettlementRuleSpec.java`)**: `FLOOR_KRW` + 플랫폼 분담률 `0%` 조건의 `1원` 누수 제거, `100%` 가맹점 쿠폰·수수료 `0원` 주문의 균형 대조 분개(`4090`/`4010`) 생성, 쿠폰 합계 `Math.addExact` 오버플로 차단 및 상한 부여, 소문자 플랫폼 키 정규화·`null` 수수료율·중복 로열티 구간 거부.
- **남는 상용화 과제**: 무중단 다중 `HMAC`·`JWKS` 키 회전, 웹훅 비밀 키 `KMS` 봉투 암호화, 미구현 `DAILY_STORE_BATCH` 옵션 제거. (`domain/` 내 미사용 `JPA` 껍데기는 `DDD + JPA(단건 상태/트랜잭션) + jOOQ(대량 3자 대사/집합 쿼리)` 실운영 전환으로 2026-12-18 해소 완료.)

### 2. 원장 · 적재 파이프라인 · 아웃박스 · 대사 · 데이터베이스 · 시뮬레이터
- **강점 및 보수 완료 (`A안` 반영)**:
  - **실제 3자 일치 대사 및 자정 경계 정합성 (`ReconciliationSnapshot.java`, `ReconciliationRepository.java`)**: 영업일 완료 주문 순결제액에서 당일 역분개 주문을 차감한 `platformNetTotal`을 `ledger_lines`의 플랫폼 정산 계정 순이동(`ledgerPlatformNetTotal`)과 직접 비교하고, 동시에 `ledgerNetTotal == erpVoucherNetTotal`과 미완료 전표 `0건`을 모두 강제해 자정 경계 익일 취소와 주문-원장 누락을 정확히 검증함.
  - **`Flyway V5` 자식 파티션 행 수준 보안 봉쇄·불변성 강제 (`V5__security_rls_child_partitions_and_immutability.sql`)**: 모든 기존·신규 자식 파티션에서 `settlebook_app` 직접 권한을 회수하고 자식 파티션 행 수준 보안·`BEFORE UPDATE OR DELETE` 불변 트리거·0행 고아 원장 헤더 커밋 차단 지연 트리거·fail-closed `current_app_tenant_id()`·누락 인덱스를 적용함.
  - **회로 차단기 개방 시 전표 보호 및 취소·아웃박스 보강 (`AccountingVoucher.java`, `VoucherDispatchService.java`, `VoucherRepository.java`, `OutboxMessageRepository.java`, `DeliveryEventIngestionService.java`, `BaeminSimNormalizer.java`, `CoupangEatsSimNormalizer.java`)**: 회로 차단기 `OPEN`·격벽 포화·종료 인터럽트 시 `attemptCount`를 소모하지 않는 `recordTransientDeferral()` 도입, 외부 전송 성공 후 데이터베이스 저장 오류 분리, 재전송 대상에서 `PENDING` 제외, 아웃박스 `saveState` `PENDING` 조건부 갱신, 취소 웹훅 `storeCode == order.storeId()` 검증 및 원분개 `ruleVersion` 보존, 정규화기 엄격 정수·타임스탬프 파싱 적용.
- **남는 상용화 과제**: 외부 회계 전사적 자원 관리 시스템 원격 잔액 조회 연동, 월말 주문 익월 취소 시 누진 로열티 소급 정산 정책, 다중 파드 보존 배치 분산 락 및 `2030년` 이후 파티션 자동 생성 스케줄러.

### 3. 프런트엔드 운영 콘솔 (`Next.js 16 + React 19 + TypeScript`)
- **강점 및 보수 완료 (`A안` 반영)**:
  - **정적 린트·타입 검사·화면 회귀 테스트 및 지속적 통합 연결**: `ESLint`(`eslint-config-next` + `typescript-eslint` `strictTypeChecked`·`stylisticTypeChecked`, `--max-warnings 0`), `TypeScript` `strict` + `noUncheckedIndexedAccess`·`exactOptionalPropertyTypes` 등 7개 추가 플래그, `Vitest` + `@testing-library/react` 72개 회귀 테스트(메뉴·카드·표 열/행 순서, 차변/대변 T-계정 분리, 키셋 커서 앞뒤 이동, 권한별 버튼 잠금, 토스트 순서, 테스트 중 `console.error`·`warn` 발생 시 실패)와 커버리지 하한(줄 80%·분기 67%), `Playwright` 20개 브라우저 종단간 테스트(운영 컨테이너와 같은 standalone 서버 + 네트워크 모의 백엔드, 데스크톱·모바일 Chromium, 로그인·메뉴 순서 aria 스냅숏·Recharts 축/범례/막대 순서·키셋 커서 요청·쓰기 동작·보안 헤더, 콘솔 오류·미모의 API 0건 강제)를 `.github/workflows/ci.yml`에서 매 푸시마다 `lint → typecheck → test(coverage) → build → e2e`로 강제함.
  - **런타임 버그 5종 및 보안·접근성 보수 (`client.ts`, `auth-provider.tsx`, `ledgers/page.tsx`, `rule-version-create-form.tsx`, `simulator/page.tsx`, `format.ts`, `error.tsx`)**: ① `401` 재시도 후 하위 `403`/`500` 오류 보존, ② `syncKnownSession()`으로 탭 간 리프레시 중복 방지 연결, ③ `userId` 기준 조회로 13.5분 선제 갱신 시 `/ledgers` 커서 초기화·재조회 폭주 차단 및 `AbortController`·오류 시 커서 미변경 적용, ④ 규칙 생성 시 기존 타 플랫폼·정책·`0`값(`??`) 승계, ⑤ `/simulator` `canWrite` 역할 가드, `X-Requested-With` 헤더, `voucherId` 경로 인코딩, `HTML 502` 오류 정제, 키보드 접근 원장 행(`tabIndex`/`Enter`/`Space`), 구 `frontend/dist` 정리.
- **남는 상용화 과제**: 실제 백엔드까지 띄운 전체 스택 브라우저 종단간 테스트(현재 `Playwright`는 네트워크 모의 기반), 서버 미들웨어 기반 라우트 보호, `Content-Security-Policy` `Nonce` 전환, 실제 고객사 운영 전환 시 데모 로그인·`/simulator` 번들 분리.

### 4. 인프라 · 지속적 통합/전달 · 관측성 · 테스트 피라미드
- **강점**: 공인 `HTTPS` `TLS 1.3`, `Google Cloud Armor` 웹 애플리케이션 방화벽, 워크로드 신원 연합, 실제 `PostgreSQL 18` 동시성 11종 + `Flyway V5` 보안·불변성·3자 대사 회귀 테스트 포함 백엔드 82개 전량 통과(`PIT` 변이 사멸률 `91%`·미커버 `0건`), `Helm values-prod.yaml` 지속적 통합 린트 강제.
- **남는 상용화 과제 (비용 `$10` 예산 게이트 및 데모 검수 경계로 유지 중)**:
  - **실운영 데모·서버리스 경계**: 현재 월 실부담 `$10` 비용 게이트 준수와 검수 편의상 `SPRING_PROFILES_ACTIVE=serverless,demo`, Cloud Run `min=0` 스케일-투-제로(`https://settlebook-web-nwdgfa6bwq-du.a.run.app`), `Cloud SQL` 단일 존 `db-f1-micro`·삭제 보호 `false`, `/sim`·`/swagger-ui` 경로를 유지함. 상용 고객사 오픈 시 `prod` 프로필·지역 고가용성 데이터베이스·자체 도메인·별도 워커 전환 필요.
  - **인프라·관측성 고도화 대상**: `Terraform` 원격 `Google Cloud Storage` 상태 백엔드 이전, `Secret Manager` 시크릿별 최소 권한 및 자동 동기화, 가변 태그 대신 다이제스트 고정, `Continuous Delivery (지속적 전달)` 3갈래(`cd-image-release`·`Argo CD`·`Cloud Deploy`) 단일화, `Google Cloud Trace` 실제 분산 추적 수출 및 `Cloud Monitoring` 알림 채널 연결, `OpenAPI` 본문 필드 단위 계약 검사·실제 `Pub/Sub` 스트리밍 구독자 통합 테스트 확장.

---

## 로컬 실행 및 검증

### 0. 소스 헤더 보호 3겹 연결 (클론 직후 1회)
```bash
make hooks   # git pre-commit 훅(.githooks/pre-commit): source-header fix --staged → lint --staged --strict
```
- 파일 머리 YAML 헤더와 `[왜] [동작] [확인] [한계]` 4절은 세 겹으로 지킨다: ① `.agents/hooks.json` Antigravity `PreToolUse` 훅([guard_source_header_edit.py](scripts/guard_source_header_edit.py))이 헤더 요소를 지우는 `edit_file`·`write_file`과 `git commit --no-verify`를 실행 전에 거부, ② git pre-commit 훅이 커밋을 차단, ③ `ci.yml` `source-header` 잡이 고정 커밋의 `source-header lint --strict .`로 병합을 차단.

### 1. 백엔드 전체 검증 (9계층 테스트: `QuickTheories` + `ArchUnit` 23규칙 + `WebMvc` + `OpenAPI` 스냅샷 + `Testcontainers` + `JaCoCo` + `PIT` 변이 테스트)
```bash
cd backend
./gradlew check pitest bootJar
```

### 2. 프론트엔드 타입 검사 및 프로덕션 빌드
```bash
cd frontend
npm ci && npm run verify          # lint(0건) → typecheck → Vitest+커버리지 → next build
npx playwright install chromium   # 최초 1회
npm run test:e2e                  # next build → standalone 서버 → Playwright 데스크톱·모바일
```

### 2-1. API 계약 공유 테스트 (`contracts/openapi/settlebook-v1.openapi.json`)
- **백엔드**: `OpenApiContractSnapshotTest`가 실서버 `/v3/api-docs`와 계약 파일을 경로·파라미터·요청 본문·응답 코드·스키마 필드(타입·형식·필수·열거값·범위)까지 비교합니다.
- **프론트엔드**: [contract.ts](frontend/src/test/contract.ts)가 같은 계약 파일로 Vitest 픽스처(`builders.contract.test.ts`)와 Playwright 모의 백엔드의 모든 `/api` 요청·응답을 필드 단위로 검사합니다. 백엔드 없이 계약 파일만 있으면 프론트엔드 테스트가 돌아갑니다.
- **의도적인 API 변경 시**:
```bash
./backend/gradlew -p backend :settlebook-api:test --tests '*OpenApiContractSnapshotTest'   # build/openapi/live-api-docs.json 기록
python3 scripts/update_openapi_contract.py                                                # 계약 파일을 정해진 형식으로 갱신
npm --prefix frontend test && npm --prefix frontend run test:e2e                          # 프론트엔드가 새 계약을 따르는지 확인
```

### 3. 로컬 통합 실행 (`dev` 프로필로 데모 프랜차이즈 `CHICKEN_KING` 자동 시딩)
```bash
cp .env.example .env
docker compose up -d
# 터미널 1: SPRING_PROFILES_ACTIVE=dev ./backend/gradlew -p backend :settlebook-api:bootRun
# 터미널 2: ./backend/gradlew -p backend :external-simulator:bootRun
# 터미널 3: npm --prefix frontend run dev
# 로그인: admin@settlebook.dev / Settlebook!2026 (또는 읽기 전용 viewer@settlebook.dev)
```

---

## `Google Cloud Platform` 실운영 배포 전략 및 상태 점검 절차 (`Cloud Run v2` 서버리스 기본)

> 전체 설계 근거(1차 공식 출처 실시간 검증 링크 포함), 아키텍처 흐름, A/B 판정 규칙 및 실행 검증 명령은 **[`docs/DEPLOYMENT_STRATEGY.md`](docs/DEPLOYMENT_STRATEGY.md)**를 정본으로 삼습니다.

### 배포 전략: 3계층 서버리스 카나리 배포 (`1% → 5% → 25% → 50%`) + `50:50` A/B 테스트 결합

1. **공급망·사람 승인 게이트 선행**: `main` 병합 후 수동 실행([deploy-cloudrun.yml](.github/workflows/deploy-cloudrun.yml)) 시 `GitHub Environment: production` (`coralstay` 승인 필수)을 통과해야 하며, `Trivy 0-CVE` · `CycloneDX` 소프트웨어 자재 명세서 · `SPDX` 라이선스 검증 · 불변 `@sha256` 다이제스트 고정(`S14`) · `SLSA v1.0` 출처 증명을 거친 이미지만 배포합니다.
2. **내부 계층 선행 승격 + 공개 게이트웨이 카나리 분할**:
   - **Tier 1 (`external-simulator`) · Tier 2 (`settlebook-api`, `ingress: internal`)**: 불변 `@sha256` 검증 → `--no-traffic` 기동·`Ready` 확인 → `--update-tags="stable=NEW,prev-stable=OLD"` (`dev` 프리뷰 태그 유지)로 직전 안정 리비전을 보존한 채 `100%` 선행 전환합니다.
   - **Tier 3 (`settlebook-web`, `ingress: all`, `session_affinity: true`)**: 고정된 `coralstay/canary-rollout-lab` 엔진이 워밍업 3회 + 읽기 전용 합성 프로브 15건(`min_canary_requests: 15`, `S01` 맹목 승격 차단) 검증 후 **`99% stable : 1% canary`**를 개방하고 120초 집중 관찰합니다. 실패 시 3계층 전체를 `prev-stable=100%`로 자동 연쇄 롤백(`S11`)합니다.
3. **단계적 승격 및 `50:50` A/B 테스트 정지 창**:
   - **`1% → 5% → 25%` (안전성 가드레일 구간)**: [rollout-control.yml](.github/workflows/rollout-control.yml) (`production` 승인)으로 빌드 없이 10~20초 만에 트래픽을 승격하며, [canary-watchdog.yml](.github/workflows/canary-watchdog.yml)이 30분마다 대조군(`stable`) 대비 오류율·95번째 백분위수 지연·크래시를 감시해 이상 시 자동 롤백합니다.
   - **`50% : 50%` (A/B 실험 판정 창)**: `50%` 도달 후 즉시 `promote`하지 않고 동일 시간 창에서 Cloud Run `K_REVISION` 기준으로 A(`stable`) vs B(`canary`) 지표를 비교한 뒤 `promote (100%)` 또는 `rollback (prev-stable 100%)`을 확정합니다. 회계 원장 스키마·정산 차액 계산 불변식은 A/B 대상에서 제외하며 데이터베이스 변경은 확장-전환-축소(`S05`)와 `Flyway *:future` (`S06`)만 허용합니다.

- **라이브 서비스 주소**: `https://settlebook-web-nwdgfa6bwq-du.a.run.app` (`asia-northeast3`, 프로젝트 `settlebook-coralstay`)
- **수동 배포 (`workflow_dispatch`)**: GitHub `Actions` → **`Deploy Cloud Run Serverless (Manual)`**([`.github/workflows/deploy-cloudrun.yml`](.github/workflows/deploy-cloudrun.yml))에서 `deploy_env=dev`(외부 트래픽 0% 프리뷰 태그) 또는 `deploy_env=prod`(3계층 카나리 1% 개방)를 선택 실행하고, 이후 승격·비상 롤백은 [`.github/workflows/rollout-control.yml`](.github/workflows/rollout-control.yml)로 제어합니다.
- **실시간 배포 상태 · 고아 과금 자원 0건 점검**:
  ```bash
  make deploy-status                          # Cloud Run 3종·Cloud SQL·고아 과금 자원 5종·HTTPS 격리 일괄 점검
  python3 scripts/check_deploy_status.py --json
  make pricing                                # 서울 리전 실시간 서버리스 단가 및 주문 단위 원가 시뮬레이션
  ```
- **클라우드 인프라 변경 (`Terraform`)**:
  ```bash
  cd infra/terraform
  cp terraform.tfvars.example terraform.tfvars  # project_id, billing_account_id 입력 (기본 deploy_mode = "serverless")
  terraform init
  terraform apply
  ```
- *(선택 레거시)* 상시 `Google Kubernetes Engine Autopilot` + `Argo CD` 모드는 `deploy_mode = "gke"`와 [`.github/workflows/cd-image-release.yml`](.github/workflows/cd-image-release.yml)에 보존되어 있으나 기본 운영에서는 비용 절감을 위해 비활성화합니다.

---

## 운영 문서 및 자동화 파이프라인 지도

| 문서 | 내용 |
| :--- | :--- |
| [배포 전략 — 서버리스 카나리 배포 및 A/B 테스트 결합 명세 (`DEPLOYMENT_STRATEGY.md`)](docs/DEPLOYMENT_STRATEGY.md) | 카나리·A/B 결합 1차 공식 출처 검증 링크, 3계층 Cloud Run 카나리(`1% → 5% → 25% → 50%`), `50:50` A/B 판정 창, `production` 승인 게이트 및 10~20초 롤백 전략 정본 |
| [지속적 통합·배포 파이프라인 및 주간 코드 리뷰 운영 가이드](docs/runbooks/cicd-and-code-review.md) | `GitHub Actions` 워크플로(`ci` · `security` · `cost` · `drift-check` · `deploy-cloudrun` · `canary-watchdog` 등), `act` 로컬 검증, `Dependabot`, 매주 월요일 기계 실측·서비스 운영 리포트 및 개인 구독 기반 `GitHub Copilot` 증분 코드 리뷰 동작·설정 절차 |
| [적용 도구 및 명령줄 인터페이스(CLI) 인벤토리](docs/runbooks/applied-tools-and-cli-inventory.md) | `terraform` (`test`·`drift-check`) · `tflint` · `checkov` · `trivy` · `infracost` · `gitleaks` · `actionlint` · `source-header` 등 적용 도구 전체 목록, 실행 위치, 로컬 재검증 명령 모음 및 미적용 도구 사유 |
| [기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브 (`docs/tech-stack/`)](docs/tech-stack/README.md) | 백엔드·데이터·프론트엔드·인프라·지속적 통합·지속적 배포·관측성 <!-- ds:tech.count -->`63종`<!-- /ds:tech.count --> 기술의 **우리 코드 → 공식 문서 세부 절 → 오픈소스 구현 원리 고정 퍼머링크** 4단 추적 지도 및 [`catalog.json`](docs/tech-stack/catalog.json) 자동 검증 |
| [표준 기계 실측 검증 리포트 (`docsync v1`)](docs/docsync/VERIFICATION.md) | `docsync` 단일 사실 원장([`facts.v1.json`](docs/docsync/facts.v1.json)) 기반 통일 포맷 실측 리포트 및 [구 리포트 아카이브(`.legacy`)](docs/.legacy/README.md) |
| [주간 서비스 운영 기계 실측 리포트 (`OPS_REPORT.md`)](docs/ops-reports/OPS_REPORT.md) | 라이브 가용성·`TLS` 인증서 만료·보안 헤더·서울 리전 실시간 단가·의존성 공급망·주간 활동 원시 JSON 및 `SHA-256` 무결성 대조 |
| [주간 GitHub Copilot 코드 리뷰 (`LATEST.md`)](docs/reviews/LATEST.md) | 매주 월요일 증분 변경분 읽기 전용 코드 리뷰 누적 인덱스 ([안내](docs/reviews/README.md)) |
| [기계 생성 실측 검증 리포트](docs/reports/VERIFICATION_REPORT.md) | 백엔드 9계층 검증·프론트엔드·인프라·보안 도구 원시 출력 파싱 결과 및 `SHA-256` 무결성 대조 |
| [실시간 배포 및 고아 과금 자원 점검 도구 (`check_deploy_status.py`)](scripts/check_deploy_status.py) | `gcloud` 읽기 전용 JSON과 HTTPS 프로브로 Cloud Run 스케일-투-제로·내부 격리·고아 과금 자원 5종 0건 상시 감시 |
| [운영 장애 대응 런북](docs/runbooks/incident-response.md) | 외부 회계 전사적 자원 관리 시스템 장애·3자 대사 불일치·무중단 롤백 대응 절차 |
