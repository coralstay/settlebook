---
title: Settlebook 상세 아키텍처·비용·마일스톤·운영 가이드
description: '확정 기술 스택 전수 명세, PostgreSQL 24만 행 실측, Infracost 및 실시간 단가 시뮬레이션, 마일스톤 M1~M7, Priority 0 감사 보수 및 로컬·클라우드 실행 상세 가이드'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-01'
---

# Settlebook 상세 운영 · 비용 · 감사 가이드

<!-- [왜] 루트 README.md를 5단 요약과 통일 5절(220줄 이하)로 간결하게 유지하면서, 확정 기술 스택·비용 실측·마일스톤·전수 감사 보수·로컬/클라우드 실행 상세 사실을 손실 없이 보존한다. -->
<!-- [동작] 기술 스택 11개 영역 표, PostgreSQL 18.7 5단계 단일 변인 소거 실측 요약, 서버리스·GKE 비용 표, M1~M7 이력, 2026-12-14 Priority 0 보수 결과, 로컬 계약 테스트 및 Cloud Run 카나리 배포 절차를 정리한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 로 상대 링크·표 정합성을, ~/githubs/bin/source-header lint --strict 로 헤더 규격을 검증한다. -->
<!-- [한계] 기계 실측 수치 정본은 docs/docsync/VERIFICATION.md에, 배포 전략 1차 출처는 docs/specs/DEPLOYMENT_STRATEGY.md에, 벤치마크 원시 로그는 docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md에 위임한다. -->

> 루트 개요: [`README.md`](../README.md) · 전체 문서 색인: [`docs/README.md`](README.md) · SRE 운영 기준: [`docs/reference/SRE_OPERATIONS_STANDARD.md`](reference/SRE_OPERATIONS_STANDARD.md) · SLA/SLO 계약: [`docs/reference/SLA_SLO_CONTRACT.md`](reference/SLA_SLO_CONTRACT.md) · SaaS 납품·규제 준수: [`docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`](reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) · 표준 기계 실측 리포트: [`docs/docsync/VERIFICATION.md`](docsync/VERIFICATION.md)

---

## 1. 확정 기술 스택 전체 명세

| 영역 | 기술 스택 |
| :--- | :--- |
| **백엔드 런타임** | `Java 25 (장기 지원 버전)`, `Spring Boot 4.2.0`, `Gradle 9.9.4` (`Kotlin` 빌드 스크립트), `Java` 가상 스레드 |
| **데이터베이스·접근** | `PostgreSQL 18` (제3정규형 상한 설계, [ADR-0001](adr/0001-architecture-and-tech-stack.md)), `Domain-Driven Design (도메인 주도 설계)` + `Spring Data JPA` (단건 상태·잠금·트랜잭션 쓰기, `Hibernate 7`, `Persistable`, `ddl-auto=validate`, `open-in-view=false`, `FetchType.LAZY`) + `jOOQ` (대량 3자 대사·집합 집계·키셋 페이지네이션·`FOR UPDATE SKIP LOCKED` 배치 선점), `Flyway` |
| **피처 플래그 표준** | 클라우드 네이티브 컴퓨팅 재단(`CNCF`) `OpenFeature` (`dev.openfeature:sdk:1.23.0`): `$0/월` 인프로세스 `ProgrammableOpenFeatureProvider`, Java 25 `sealed interface ActivationRule` (합성 규칙·`SHA-256` 단조 비율), `AuditTelemetryHook` (`SLF4J`+`Micrometer`), `FeatureStrategyRouter<T>`, `FlagLifecycleAuditor` |
| **원장·격리·최적화** | 불변 복식부기 원장(역분개 + 지연 균형 검증 트리거), 영업일 월별 `RANGE` 파티셔닝, `Row-Level Security (행 수준 보안)` |
| **인증·보안** | 이중 `Spring Security` 체인 (`RS256` 제이슨 웹 토큰·역할 기반 접근 제어·리프레시 로테이션 재사용 탐지 / 외부 콜백 `HMAC-SHA256` + 5분 재전송 차단), `Google Cloud Armor` 웹 방화벽, `Secret Manager` |
| **비동기·회복 탄력성** | `PostgreSQL` 트랜잭션 아웃박스(단건 쓰기 `JPA`, 배치 `FOR UPDATE SKIP LOCKED` 선점 `jOOQ`), `Google Cloud Pub/Sub` (`Spring Framework on Google Cloud 9.0.0`), `@HttpExchange` + `Resilience4j` |
| **아키텍처 경계 강제** | `ArchUnit 1.5.1` (커밋된 JUnit 원시 스냅샷 <!-- ds:guide.archunit_snapshot -->`ArchUnit 49/49` 통과<!-- /ds:guide.archunit_snapshot -->: 공유 커널 무의존, 풍부한 도메인 모델 무영속성, 응용 서비스 원시 `jOOQ`·`JdbcTemplate`·`EntityManager` 차단, `LedgerPostingRepository` 순수 `JPA` 전용 쓰기, 저장소 `JdbcTemplate` 차단, `OpenFeature` 계층 영속성 무의존, 부동소수점 화폐 금지, 모든 관리 엔드포인트 `@PreAuthorize` 필수, `JPA` 연관관계 `FetchType.LAZY` 강제, 순환 의존성 0) |
| **9계층 테스트·비용 게이트** | `QuickTheories` 속성 기반 테스트(2,500건), `ArchUnit`, `WebMvc` 슬라이스, `OpenAPI 3` 계약 스냅샷(`contracts/openapi/`), `Testcontainers` `PostgreSQL 18` + `Pub/Sub` + 동시성 11종, 라이브 `HTTPS` 종단 검증, `gitleaks`·`Trivy`·`k6`, `PIT` 변이 테스트(<!-- ds:guide.pitest_snapshot -->`83.72%` 사멸률 `792/946`, `>= 80%`<!-- /ds:guide.pitest_snapshot -->), `JaCoCo` 커버리지 검증(<!-- ds:guide.jacoco_snapshot -->줄 `92.8%`·분기 `73.98%`, `>= 80%` 게이트<!-- /ds:guide.jacoco_snapshot -->), `Terraform` 오프라인·`Infracost`·실운영 `15,000 KRW` (`~$10 USD` 크레딧 차감 실부담) 비용 게이트 — [표준 실측 리포트](docsync/VERIFICATION.md) |
| **프론트엔드** | `Next.js 16` + `React 19` + `TypeScript 6.0.3` + `Tailwind CSS 4` + `Recharts` (6개 업무 화면, 비루트 `standalone` 컨테이너 분리 배포) |
| **관측성·계약·부하** | `OpenTelemetry`, `Micrometer`, `Managed Service for Prometheus`, `Cloud Monitoring`, `Grafana`, `springdoc-openapi 3.2.1`, `Testcontainers`, `k6` |
| **클라우드·배포** | 기본 서버리스(`deploy_mode = "serverless"`, 100% `Google Cloud Platform`): `Google Cloud Run v2` 3종(`settlebook-web` 공개 게이트웨이 · `settlebook-api` 비공개 내부 · `external-simulator` 비공개 내부, 최소 인스턴스 0·요청 시 과금) + `$0 Direct VPC Egress` (`settlebook-run-subnet`) + 비공개 `Cloud SQL PostgreSQL 18` + `Artifact Registry` + `Secret Manager` + `GitHub Actions` 수동 `dev`/`prod` 배포([deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml)) + `coralstay/canary-rollout-lab` 서버리스 카나리(`1% → 5% → 25% → 50%`)·`50:50` A/B 테스트 정지 창·`production` 사람 승인 게이트([배포 전략 명세서](specs/DEPLOYMENT_STRATEGY.md)). 선택 상시 클러스터(`deploy_mode = "gke"`): `Google Kubernetes Engine Autopilot` + `Cloud SQL PostgreSQL 18` + `Cloud Armor` + `Cloud Pub/Sub` + `Helm` + `Argo CD` + `Cloud Deploy` |

---

## 2. `PostgreSQL 18` 대용량 쿼리 최적화 실측 요약 ([ADR-0002](adr/0002-postgresql-partitioning-and-keyset-benchmark.md))

240,000건(12개월 균등 분산) 대칭 `LOGGED` 합성 원장에서 2026년 12월 15,000번째 이후 20건 조회 `EXPLAIN (ANALYZE, BUFFERS)` 5단계 단일 변인 소거(`3`회 워밍업 + `15`회 반복) 실측 요약입니다. 상세 표준편차·과거 단발 이력(`2026-12-15`·`2026-12-13`) 및 핫 캐시·행 수준 보안 경계는 [ADR-0002](adr/0002-postgresql-partitioning-and-keyset-benchmark.md)를 참조합니다.

| 단계 | 구성 (`PostgreSQL 18.7` · `LOGGED` 24만 행) | 중앙값 (`p50`) | `p95` | 공유 버퍼 블록 | 비고 |
| :--- | :--- | ---: | ---: | ---: | :--- |
| **`S0`** | 비파티션 · 무인덱스 · `OFFSET 15000` | `26.534 ms` | `56.225 ms` | `20,674` | 기준선(전체 힙 스캔) |
| **`S1`** | 비파티션 · **+복합 인덱스** · `OFFSET 15000` | `5.538 ms` | `8.251 ms` | `30,260` | 복합 인덱스 단독 `4.8배` 단축 |
| **`S2`** | 비파티션 · +복합 인덱스 · **+키셋 탐색** | `0.039 ms` | `0.247 ms` | `46` | 키셋 단독 `142.0배` 단축·버퍼 `-99.85%` |
| **`S3`** | **월별 `RANGE` 파티션** · +복합 인덱스 · `OFFSET 15000` · 행 수준 보안 | `10.040 ms` | `18.364 ms` | `45,426` | 11/12 파티션 프루닝 확인 |
| **`S4`** | **월별 `RANGE` 파티션** · +복합 인덱스 · **+키셋 탐색** · 행 수준 보안 | `0.115 ms` | `0.717 ms` | `69` | 운영 구성 (`S0` 대비 `230.7배`·버퍼 `-99.67%`) |

---

## 3. 서버리스 기본 비용 구조 및 `Infracost` · 실시간 단가 실측 (`infra/terraform`, `asia-northeast3`)

기본 배포 모드(`deploy_mode = "serverless"`, 100% `Google Cloud Platform`)는 요청이 있을 때만 과금되는 **`Google Cloud Run v2` (`min_instance_count = 0`, `cpu_idle = true`, `Direct VPC Egress` `$0`) + 비공개 `Cloud SQL PostgreSQL 18` (`db-f1-micro`)** 조합으로, 상시 `Google Kubernetes Engine Autopilot`과 전역 고정 외부 주소를 제거해 월 추정 정가를 **`~$15 USD/월`** (크레딧 적용 시 **`$0.00/월`**, 기존 `$148.90/월` 대비 약 `90%` 절감)로 유지합니다([infracost.yml](../infracost.yml), [infracost-usage.yml](../infracost-usage.yml)).

기존 상시 클러스터 참고 구성(`deploy_mode = "gke"`)의 `Infracost` 실측 기준은 다음과 같습니다.

| 리소스 (`Terraform` 주소) | 월 정가 (USD) | 비고 |
| :--- | ---: | :--- |
| `google_container_cluster.autopilot` | `$73.00` | `Google Kubernetes Engine` 무료 클러스터 크레딧(`$74.40/월`) 전액 상쇄 |
| `google_sql_database_instance.postgres` (`db-f1-micro`) | `$14.42` | 단일 존 `PostgreSQL 18`, 20GB `PD-SSD` 디스크 |
| `google_compute_global_address.ingress_ip` | `$10.95` | 전역 고정 외부 IP 보수적 정가 기준 |
| `google_secret_manager_secret_version.*` (5건) | `$0.30` | 활성 시크릿 버전 5개 × `$0.06` |
| 나머지 51개 리소스 (네트워크·권한·`Pub/Sub`·경보 등) | `$0.00` | 무료 또는 소량 사용량 기반 과금 |
| **정가 합계 (Gross)** | **`$98.67`** | 정적 코드 산정 기준(`Autopilot` 파드 실행 사용량 제외) |
| **크레딧 차감 후 월 실부담 추정액 (Net)** | **`$0.00`** | 무료 클러스터(`$74.40`) + `Google AI Ultra` 크레딧(`$100.00`) 적용, 상한 `$10.00` 이내 |

> 오프라인 정적 `Terraform` 비용 가드레일(`infra/terraform/check_cost_guardrails.py`)은 매 푸시·풀 리퀘스트마다 항상 실행되며, `GitHub` 시크릿에 `INFRACOST_CLI_AUTHENTICATION_TOKEN` (`Infracost` v2) 또는 `INFRACOST_API_KEY` (v0.10)를 등록하면 [cost.yml](../.github/workflows/cost.yml)에서 실시간 단가 검증까지 자동 강제합니다.

### 실시간 공식 단가 조회 및 주문 단위 원가 시뮬레이터 (`make pricing`)

`Infracost`가 커버하지 못하는 `Helm` 배포 `Google Kubernetes Engine Autopilot` 파드 실행비와 서울 리전(`asia-northeast3`) 최신 공식 `Stock Keeping Unit (과금 품목)` 단가·주문량별 단위 원가(Unit Cost)를 무료 `Google Cloud Billing Catalog API`로 실시간 산출하고 로컬 `Infracost` 리소스 분해표와 병합합니다([scripts/live_pricing.py](../scripts/live_pricing.py)).

```bash
make pricing                    # 서울 리전(asia-northeast3) 실시간 단가 + 10만 건 시뮬레이션 + Infracost 병합
make pricing ORDERS=1000000     # 월 100만 건 정산 시나리오 시뮬레이션
make verify-cost                # 오프라인 Terraform 비용 가드레일 + 단가 파서·환산 단위 테스트
```

- **서울 리전(`asia-northeast3`) 실측 통합 원가 (`2026-12-14` 기준)**: `Terraform` 인프라 + `Autopilot` 파드 3종(`1.00 vCPU · 1.75 GiB RAM · 3.0 GiB` 임시 디스크, `$49.91/월`) 합계 정가 **`$148.90/월`**, 크레딧(`$174.40/월`) 차감 후 **월 실부담 `$0.00`**.
- **정산 주문 단위 원가**: 순수 추가 1건당 한계 변동 원가 **`$0.00000125` (`₩0.0018/건`, 1만 건당 `₩17.56`)** · 총배부 원가(정가 기준) 월 1만 건 `₩20.85/건`, 10만 건 `₩2.08/건`, 100만 건 `₩0.21/건`.

### 서버리스 콜드 스타트 최적화: Java 25 Project Leyden Ahead-of-Time Cache 실측 (`2026-12-20`)

- **왜 (Why)**: Cloud Run `min_instance_count=0` 스케일-투-제로 운영에서 유휴 후 첫 요청 시 중첩 Fat JAR 클래스 로딩과 Hibernate·Spring Security 부트스트랩 지연(`openapi` 첫 호출 최대 `27.9초`)이 발생하며, 추가 상시 인스턴스 비용(`$0` 예산 초과) 없이 기동 시간을 줄여야 합니다.
- **어떻게 (How)**: [backend/settlebook-api/Dockerfile](../backend/settlebook-api/Dockerfile)과 [backend/external-simulator/Dockerfile](../backend/external-simulator/Dockerfile)을 2단계 빌드로 전환해 `java -Djarmode=tools -jar /tmp/app.jar extract --destination /app`으로 Fat JAR 중첩 클래스로더를 제거하고, 빌드 시점 동일 경로(`/app/app.jar`)에서 `-XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:AOTCacheOutput=/app/app.aot -Dspring.context.exit=onRefresh`로 Java 25 사전 컴파일 캐시(`JEP 483/514/515`)를 생성합니다. 또한 [application-serverless.yaml](../backend/settlebook-api/src/main/resources/application-serverless.yaml)에서 미사용 `spring.cloud.gcp.core.enabled: false`를 명시해 기동 중 불필요한 메타데이터 자격 증명 조회를 제거했습니다.
- **무엇으로 확인 (Verify)**: Cloud Run과 동일한 컨테이너 자원 한도(`settlebook-api`: `1 vCPU · 1 GiB` + 실제 PostgreSQL 18 `serverless,demo`, `external-simulator`: `1 vCPU · 512 MiB`)에서 `-XX:AOTMode=on -Xlog:aot=info` 엄격 로드(`Using AOT-linked classes: true`, 오류 `0건`)와 기준 대비 5라운드 교차 반복(`B,A, A,B, ...`) 실측을 수행했습니다.

| 대상 컨테이너 (자원 한도) | 지표 (5라운드 교차 중앙값) | 기준 (`Fat JAR`) | 최적화 (`Unpacked + Java 25 AOT Cache`) | 변화 |
| :--- | :--- | ---: | ---: | ---: |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | Spring Boot 기동 완료 (`Started ...`) | `17.17 s` | `11.01 s` | **`-35.9%` (`1.56x`)** |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | 컨테이너 기동 → `/actuator/health/readiness` `200` | `19,230.0 ms` | `13,463.6 ms` | **`-30.0%` (`-5.77 s`)** |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | 컨테이너 기동 → 첫 `/v3/api-docs` `200` | `20,963.0 ms` | `15,113.0 ms` | **`-27.9%` (`-5.85 s`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | Spring Boot 기동 완료 (`Started ...`) | `4.58 s` | `2.30 s` | **`-49.8%` (`1.99x`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | 컨테이너 기동 → `/actuator/health/readiness` `200` | `5,811.3 ms` | `3,783.5 ms` | **`-34.9%` (`-2.03 s`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | 첫 `/sim/chaos` `200` 응답 지연 | `55.9 ms` | `10.3 ms` | **`-81.6%`** |

- **한계·대가 (Limit & Trade-off)**: 컨테이너 이미지 크기(`settlebook-api` `493.3 → 533.3 MiB`, `+40.0 MiB`; `external-simulator` `291.2 → 325.9 MiB`, `+34.7 MiB`)와 빌드 시간(학습 약 10~20초)이 소폭 증가하며, 런타임 가비지 수집기(`-XX:+UseG1GC`)와 객체 헤더(`-XX:+UseCompactObjectHeaders`) 플래그는 AOT 학습 시점과 동일하게 유지해야 합니다. Cloud Run 실운영 `min_instance_count=0` 환경에서는 네트워크·데이터베이스 첫 연결 지연이 별도로 남습니다.

---

## 4. 마일스톤 진행 현황 (`M1` ~ `M7`)

- [x] **M1. 기반 인프라·스키마·테스트 토대**: `Docker Compose`, `Flyway` V1·V2(12개 테이블, 월별 범위 파티셔닝, 지연 복식부기 균형 트리거, 비슈퍼유저 행 수준 보안), `jOOQ` 자동 코드 생성, `Testcontainers` 통합 검증
- [x] **M2. 이중 보안 체인·버전 관리 규칙 엔진·복식부기 분개 엔진**: `Flyway` V3, `RS256` 제이슨 웹 토큰·리프레시 토큰 가족 폐기, 역할 기반 접근 제어, `HMAC-SHA256` 웹훅 필터, 전략 레지스트리(정률·구간 누진·정액 로열티 및 반올림), 순수 함수형 복식부기 분개·역분개 엔진
- [x] **M3. 외부 시뮬레이터·비동기 파이프라인·`ArchUnit` 경계 강제**: 배달앱 2종·회계 시스템·장애 주입 시뮬레이터, 원시 수집·정규화·아웃박스 릴레이(`FOR UPDATE SKIP LOCKED` 8스레드 경합 검증) → `Google Cloud Pub/Sub Emulator` → `@HttpExchange` + `Resilience4j` 회로 차단기 전표 전송·재처리, `ArchUnit` 23개 경계 규칙(`DDD + JPA + jOOQ` 분리 및 `OpenFeature` 격리 포함) 및 극단 경계값·교차 테넌트 침투·다중 스레드 동시성 11종 테스트
- [x] **M4. 3자 차액 대사·집계·대용량 쿼리 최적화**: 3자 대사 API, 점포별 집계, 키셋 페이지네이션(`N+1` 0건), 24만 행 `PostgreSQL` 결합 실측 기록([ADR-0002](adr/0002-postgresql-partitioning-and-keyset-benchmark.md))
- [x] **M5. 프론트엔드 운영 콘솔**: `Next.js 16 + React 19 + TypeScript + Tailwind CSS 4 + Recharts` 6개 업무 화면 및 프로덕션 비루트 `standalone` 컨테이너
- [x] **M6. 관측성·계약 문서·부하 테스트·지속적 통합**: `OpenAPI 3` (`/v3/api-docs`), `Grafana` 대시보드, `k6` 스크립트 3종 실측 완료, `GitHub Actions` 지속적 통합 및 장애 대응 런북
- [x] **M7. `Google Cloud Platform` 100% 서버리스 전환 · OWASP 보안 감사 · HTTP RFC API 고도화**: 구 상시 `GKE Autopilot` + 전역 고정 IP(`8.232.76.212`, 월 `$148.90`)를 영구 철거하고 **`Google Cloud Run v2` 스케일-투-제로 서버리스(`https://settlebook-web-nwdgfa6bwq-du.a.run.app`, 월 정가 `~$15.25` / 크레딧 적용 실부담 `$0.00`, 89.8% 절감)**로 전환 완료. `settlebook-web` 단일 공개 진입점 + `settlebook-api`·`external-simulator` 내부 격리(`ingress=internal`) + `$0 Direct VPC Egress` (`settlebook-run-subnet`) + 비공개 `Cloud SQL PostgreSQL 18` + `Secret Manager` + `Google` 관리형 `TLS 1.3`·`HSTS`·`Secure` 쿠키·`HTTP/2·HTTP/3` + 컨테이너 3종·IaC `Trivy HIGH/CRITICAL 0건`, `scripts/check_deploy_status.py` 고아 과금 자원 0건 감시, [OWASP 보안 감사·STRIDE 리포트](security/owasp-audit-report.md) 및 [HTTP/1.1·2·3·REST API 설계 명세](adr/0003-http-rfc-and-rest-api-design.md) 완료

---

## 5. 프로덕션 준비 수준 정밀 진단 및 Priority 0 보수 결과 (4개 영역 전수 감사 · 2026-12-14)

전체 소스 코드(백엔드 핵심 77개 파일, 원장·파이프라인·시뮬레이터·마이그레이션 73개 파일, 프런트엔드 31개 파일, 인프라·자동화·테스트 21개 스위트)를 파일 단위로 전수 감사한 뒤, **코드·데이터베이스·프런트엔드 영역의 치명(Priority 0) 결함을 일괄 보수(`v1.0.8` / `v2.0.5` · `Flyway V5`)**했습니다.

### 5.1 백엔드 핵심 · 보안 · 정산 엔진 (`settlebook-api` 코어)
- **강점 및 보수 완료**:
  - **정지 고객사 콘솔 차단 및 타이밍 오라클 제거 (`AuthService.java`)**: 로그인·리프레시 갱신 시 `TenantRepository`로 소속 고객사 `ACTIVE` 상태를 검증하고, `BCrypt` 비교를 계정·테넌트 상태 판별보다 항상 선행 실행하며 로그 이메일을 마스킹함.
  - **표준 `4xx` 오류 보존 (`GlobalExceptionHandler.java`)**: `ResponseEntityExceptionHandler` 상속으로 `404`·`405`·`415`·타입 불일치 `400`이 `500`으로 오분류되던 결함을 제거하고, `DeadlockLoserDataAccessException`·`CannotGetJdbcConnectionException`을 `503 Retry-After: 2`로, `ArithmeticException`을 `400`으로 매핑함.
  - **암호화·스케줄러·타임아웃 보강 (`JwtKeyConfig.java`, `SchedulingConfig.java`, `application.yaml`)**: `prod` 프로필 `RSA` 개인키 누락 시 즉시 기동 실패, `iss` 클레임 검증 추가, 전용 `@Primary` 4스레드 `taskScheduler` 등록(단일 스레드 기아·경고 제거), `socketTimeout(20s)`·`leak-detection-threshold(25s)`를 `statement_timeout(15s)`보다 크게 정렬함.
  - **정산 계산·입력 경계 보수 (`SettlementCalculationEngine.java`, `SettlementOrderInput.java`, `SettlementRuleSpec.java`)**: `FLOOR_KRW` + 플랫폼 분담률 `0%` 조건의 `1원` 누수 제거, `100%` 가맹점 쿠폰·수수료 `0원` 주문의 균형 대조 분개(`4090`/`4010`) 생성, 쿠폰 합계 `Math.addExact` 오버플로 차단 및 상한 부여, 소문자 플랫폼 키 정규화·`null` 수수료율·중복 로열티 구간 거부.
- **남는 상용화 과제**: 무중단 다중 `HMAC`·`JWKS` 키 회전, 웹훅 비밀 키 `KMS` 봉투 암호화. (`domain/` 내 미사용 `JPA` 껍데기는 `DDD + JPA(단건 상태/트랜잭션) + jOOQ(대량 3자 대사/집합 쿼리)` 실운영 전환으로 2026-12-18 해소 완료, `DAILY_STORE_BATCH` 합산 전표 및 주문 드릴다운은 `Flyway V7`·`V8`로 구현 완료.)

### 5.2 원장 · 적재 파이프라인 · 아웃박스 · 대사 · 데이터베이스 · 시뮬레이터
- **강점 및 보수 완료**:
  - **실제 3자 일치 대사 및 자정 경계 정합성 (`ReconciliationSnapshot.java`, `ReconciliationRepository.java`)**: 영업일 완료 주문 순결제액에서 당일 역분개 주문을 차감한 `platformNetTotal`을 `ledger_lines`의 플랫폼 정산 계정 순이동(`ledgerPlatformNetTotal`)과 직접 비교하고, 동시에 `ledgerNetTotal == erpVoucherNetTotal`과 미완료 전표 `0건`을 모두 강제해 자정 경계 익일 취소와 주문-원장 누락을 정확히 검증함.
  - **`Flyway V5` 자식 파티션 행 수준 보안 봉쇄·불변성 강제 (`V5__security_rls_child_partitions_and_immutability.sql`)**: 모든 기존·신규 자식 파티션에서 `settlebook_app` 직접 권한을 회수하고 자식 파티션 행 수준 보안·`BEFORE UPDATE OR DELETE` 불변 트리거·0행 고아 원장 헤더 커밋 차단 지연 트리거·fail-closed `current_app_tenant_id()`·누락 인덱스를 적용함.
  - **회로 차단기 개방 시 전표 보호 및 취소·아웃박스 보강 (`AccountingVoucher.java`, `VoucherDispatchService.java`, `VoucherRepository.java`, `OutboxMessageRepository.java`, `DeliveryEventIngestionService.java`, `BaeminSimNormalizer.java`, `CoupangEatsSimNormalizer.java`)**: 회로 차단기 `OPEN`·격벽 포화·종료 인터럽트 시 `attemptCount`를 소모하지 않는 `recordTransientDeferral()` 도입, 외부 전송 성공 후 데이터베이스 저장 오류 분리, 재전송 대상에서 `PENDING` 제외, 아웃박스 `saveState` `PENDING` 조건부 갱신, 취소 웹훅 `storeCode == order.storeId()` 검증 및 원분개 `ruleVersion` 보존, 정규화기 엄격 정수·타임스탬프 파싱 적용.
- **남는 상용화 과제**: 외부 회계 전사적 자원 관리 시스템 원격 잔액 조회 연동, 월말 주문 익월 취소 시 누진 로열티 소급 정산 정책, 다중 파드 보존 배치 분산 락 및 `2030년` 이후 파티션 자동 생성 스케줄러.

### 5.3 프런트엔드 운영 콘솔 (`Next.js 16 + React 19 + TypeScript`)
- **강점 및 보수 완료**:
  - **정적 린트·타입 검사·화면 회귀 테스트 및 지속적 통합 연결**: `ESLint` (`eslint-config-next` + `typescript-eslint` `strictTypeChecked`·`stylisticTypeChecked`, `--max-warnings 0`), `TypeScript` `strict` + `noUncheckedIndexedAccess`·`exactOptionalPropertyTypes` 등 7개 추가 플래그, `Vitest` + `@testing-library/react` 72개 회귀 테스트(메뉴·카드·표 열/행 순서, 차변/대변 T-계정 분리, 키셋 커서 앞뒤 이동, 권한별 버튼 잠금, 토스트 순서, 테스트 중 `console.error`·`warn` 발생 시 실패)와 커버리지 하한(줄 80%·분기 67%), `Playwright` 20개 브라우저 종단간 테스트(운영 컨테이너와 같은 standalone 서버 + 네트워크 모의 백엔드, 데스크톱·모바일 Chromium, 로그인·메뉴 순서 aria 스냅숏·Recharts 축/범례/막대 순서·키셋 커서 요청·쓰기 동작·보안 헤더, 콘솔 오류·미모의 API 0건 강제)를 `.github/workflows/ci.yml`에서 매 푸시마다 `lint → typecheck → test(coverage) → build → e2e`로 강제함.
  - **런타임 버그 5종 및 보안·접근성 보수 (`client.ts`, `auth-provider.tsx`, `ledgers/page.tsx`, `rule-version-create-form.tsx`, `simulator/page.tsx`, `format.ts`, `error.tsx`)**: ① `401` 재시도 후 하위 `403`/`500` 오류 보존, ② `syncKnownSession()`으로 탭 간 리프레시 중복 방지 연결, ③ `userId` 기준 조회로 13.5분 선제 갱신 시 `/ledgers` 커서 초기화·재조회 폭주 차단 및 `AbortController`·오류 시 커서 미변경 적용, ④ 규칙 생성 시 기존 타 플랫폼·정책·`0`값(`??`) 승계, ⑤ `/simulator` `canWrite` 역할 가드, `X-Requested-With` 헤더, `voucherId` 경로 인코딩, `HTML 502` 오류 정제, 키보드 접근 원장 행(`tabIndex`/`Enter`/`Space`), 구 `frontend/dist` 정리.
- **남는 상용화 과제**: 실제 백엔드까지 띄운 전체 스택 브라우저 종단간 테스트(현재 `Playwright`는 네트워크 모의 기반), 서버 미들웨어 기반 라우트 보호, `Content-Security-Policy` `Nonce` 전환, 실제 고객사 운영 전환 시 데모 로그인·`/simulator` 번들 분리.

### 5.4 인프라 · 지속적 통합/전달 · 관측성 · 테스트 피라미드
- **강점**: 공인 `HTTPS` `TLS 1.3`, `Google Cloud Armor` 웹 애플리케이션 방화벽, 워크로드 신원 연합, 실제 `PostgreSQL 18` 동시성 11종 + `Flyway V5` 보안·불변성·3자 대사 회귀 테스트 포함 백엔드 전량 통과(`PIT` 변이 사멸률 `91.14%`·미커버 `0건`), `Helm values-prod.yaml` 지속적 통합 린트 강제.
- **남는 상용화 과제 (비용 `$10` 예산 게이트 및 데모 검수 경계로 유지 중)**:
  - **실운영 데모·서버리스 경계**: 현재 월 실부담 `$10` 비용 게이트 준수와 검수 편의상 `SPRING_PROFILES_ACTIVE=serverless,demo`, Cloud Run `min=0` 스케일-투-제로(`https://settlebook-web-nwdgfa6bwq-du.a.run.app`), `Cloud SQL` 단일 존 `db-f1-micro`·삭제 보호 변수(`var.db_deletion_protection`, 기본 `false`), `SIM_MUTATION_REQUIRE_AUTH=true`(`/sim/*` 쓰기 관리자 JWT 필수), `ApiRateLimitFilter` 3등급 토큰 버킷(`HTTP 429`), `OTEL_TRACING_PROBABILITY=0.1` 추적 상관관계, 주간 서버리스 보존 API(`POST /api/v1/admin/maintenance/retention`) 및 `scripts/run_cloudsql_restore_drill.py` PITR 훈련 도구를 적용했습니다. 상용 고객사 오픈 전환 기준은 [SRE 운영 기준 명세서 제6.3절](reference/SRE_OPERATIONS_STANDARD.md#63-데모serverlessdemo--상용-고객사prod-전환cutover-체크리스트)을 참조합니다.
  - **인프라·관측성 고도화 대상**: `Terraform` 원격 `Google Cloud Storage` 상태 백엔드 유지·보강, `Secret Manager` 시크릿별 최소 권한 및 자동 동기화, 가변 태그 대신 다이제스트 고정, `Continuous Delivery (지속적 전달)` 3갈래(`cd-image-release`·`Argo CD`·`Cloud Deploy`) 단일화, `Google Cloud Trace` 실제 분산 추적 수출 및 `Cloud Monitoring` 알림 채널 연결, `OpenAPI` 본문 필드 단위 계약 검사·실제 `Pub/Sub` 스트리밍 구독자 통합 테스트 확장.

### 5.5 2026-12-21 Priority 0·Priority 1 하드닝 보수 (`Flyway V8`)
- **적재·보존 격리 (Priority 0)**: 월초 익월 취소로 월 누적 매출이 음수가 되어도 누진 로열티 구간 계산 입력을 `0`으로 하한 고정(`DeliveryEventIngestionRepository`, `DeliveryEventIngestionService`)했고, `TENANT_ADMIN`의 보존 정리(`POST /api/v1/admin/maintenance/retention`)가 타 고객사의 만료 토큰·발행 완료 아웃박스를 삭제하지 못하도록 테넌트 단위 실행 경로를 분리했습니다(`MaintenanceController`, `MaintenanceRetentionWorker`, `MaintenanceRetentionRepository`).
- **부분 환불·3자 대사·합산 전표 (Priority 1)**: 혼합 면세 비율·누적 부가세 상한·배달비(`2510`) 분해·교차 영업일 멱등성·3자 대사 부분 환불 차감 부호(`ReconciliationSnapshot`, `ReconciliationRepository`) 및 `DAILY_STORE_BATCH` 비대표 주문 드릴다운(`OrderRepository`)을 보강했습니다.
- **감사 불변성·2인 승인·보안·아웃박스 (Priority 1)**: `Flyway V8`로 `tenant_settlement_rules`·`reconciliation_runs` 불변 트리거와 `voucher_ledger_links` 수정·삭제 권한 회수, `accounting_periods.approver_user_id` 컬럼, `refresh_tokens` 인덱스 2종을 추가했습니다. 2인 승인(`DUAL_APPROVED`) 시 승인자 실존·활성·관리자 권한을 검증하고, 사용자 비활성화 시 활성 리프레시 토큰을 즉시 폐기하며, 교차 테넌트 이메일 중복 오류에서 타 고객사 이메일 노출을 제거했습니다. 또한 회로 차단기 개방 등 일시 유예(`VoucherDispatchDeferredException`) 시 아웃박스 재시도 예산을 차감하지 않도록 분리했고, 비데모 `serverless` 프로파일의 영구 `RS256` 키 누락 시 즉시 기동 실패를 강제했습니다.
- **프론트엔드·인프라 (Priority 1)**: `401` 거절 토큰과 동일한 캐시 세션의 갱신 단락 차단, CSV 다운로드 `401` 단일 갱신 재시도·Safari Object URL 해제 지연, `frontend/proto/experiment_lab.proto` 컨테이너 번들링, Terraform 운영 전환 변수 4종(`enable_demo_profile`, `cloud_run_deletion_protection`, `enable_otlp_export`, `restrict_internal_run_invoker`), Cloud Monitoring 5xx·지연 경보의 `external-simulator` 제외, Helm `SIM_MUTATION_REQUIRE_AUTH` 기본 강제를 반영했습니다.
- **상용화 보안·운영 확장 및 SLA/SLO 계약 (`Flyway V9`)**: Cloud Run 내부 호출 `X-Serverless-Authorization` OIDC ID 토큰 프록시(`frontend/src/lib/cloudrun-iam.ts` · `src/proxy.ts` · `INTERNAL_IAM_AUTH_ENABLED`), 요청별 128비트 `Nonce` 기반 `Content-Security-Policy`(`script-src 'unsafe-inline'` 제거), `RFC 7517` 다중 `JWKS kid` 무중단 키 회전 및 `GET /.well-known/jwks.json`, `AES-256-GCM` 웹훅 비밀 키 봉투 암호화(`WebhookSecretCipher`), `V9` `SECURITY DEFINER` 기반 2030년 이후 월별 파티션 자동 보장(`ensure_upcoming_monthly_partitions`), 그리고 산업 표준 [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](reference/SLA_SLO_CONTRACT.md)를 추가했습니다.
- **무료(`$0`) 법령·보안 전수 반영 및 `doctree` 기반 가독성 리팩터링 (`Flyway V10~V11`)**: 개인정보 보호법·안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 가이드라인·`RFC 4226/6238/9116`·`NIST SP 800-88`·`OWASP` 무료 표준 127건을 `references/docs/`에 수집하고, `V10` 불변 보안 감사 로그·5회 실패 잠금·테넌트 이식 내보내기에 더해 `V11` `RFC 6238 TOTP` 2차 인증(일회용 복구 코드·관리자 MFA 초기화), 자가 비밀번호 변경 및 다중 기기 활성 세션 관리·전체 로그아웃, 개인정보 안전성 확보조치 제8조 월간 접속기록 점검 서명·5대 이상행위 자동 탐지(`SecurityAuditAnomalyAnalyzer`)·감사 CSV 내보내기, 클라우드컴퓨팅법 제27조 확인 문구 기반 테넌트 오프보딩·개인정보 비식별 파기(`TenantComplianceService`), `/.well-known/security.txt`, `COOP/CORP/Permissions-Policy/no-store` 헤더, `Terraform` 6번째 무료 시크릿(`webhook_encryption_key`)·시크릿별 최소 권한 IAM·`$0` 보안 이상행위 로그 경보를 반영했습니다. 동시에 `doctree` 소프트웨어 공학 도서 원칙(함수형 코어·명령형 셸, 단일 추상화 수준, 매개변수 객체, 얕은 중첩)에 따라 공유 커널(`PasswordPolicyValidator`, `CsvCellSanitizer`), `PartialRefundCalculator`, `AuditEventCommand`, `TenantContext.resolveRequired`, 프론트엔드 `/admin` 5탭 컴포넌트·`AccountSecurityModal`·`LedgerTAccountRow`·`OrderDetailPanel`·`useStableAccessToken` 훅으로 구조화했습니다.

---

## 6. 로컬 실행 · API 계약 공유 테스트 · 검증 상세 절차

### 6.1 소스 헤더 보호 3겹 연결 (클론 직후 1회)
```bash
make hooks   # git pre-commit 훅(.githooks/pre-commit): source-header fix --staged → lint --staged --strict
```
- 파일 머리 YAML 헤더와 `[왜] [동작] [확인] [한계]` 4절은 세 겹으로 보호합니다: ① `.agents/hooks.json` Antigravity `PreToolUse` 훅([guard_source_header_edit.py](../scripts/guard_source_header_edit.py))이 헤더 요소를 지우는 `edit_file`·`write_file`과 `git commit --no-verify`를 실행 전에 거부, ② git pre-commit 훅이 커밋을 차단, ③ `ci.yml` `source-header` 잡이 고정 커밋의 `source-header lint --strict .`로 병합을 차단.

### 6.2 백엔드 전체 검증 (9계층 테스트)
```bash
cd backend
./gradlew check pitest bootJar
```

### 6.3 프론트엔드 타입 검사 및 프로덕션 빌드
```bash
cd frontend
npm ci && npm run verify          # lint(0건) → typecheck → Vitest+커버리지 → next build
npx playwright install chromium   # 최초 1회
npm run test:e2e                  # next build → standalone 서버 → Playwright 데스크톱·모바일
```

### 6.4 API 계약 공유 테스트 (`contracts/openapi/settlebook-v1.openapi.json`)
- **백엔드**: `OpenApiContractSnapshotTest`가 실서버 `/v3/api-docs`와 계약 파일을 경로·파라미터·요청 본문·응답 코드·스키마 필드(타입·형식·필수·열거값·범위)까지 비교합니다.
- **프론트엔드**: [contract.ts](../frontend/src/test/contract.ts)가 같은 계약 파일로 Vitest 픽스처(`builders.contract.test.ts`)와 Playwright 모의 백엔드의 모든 `/api` 요청·응답을 필드 단위로 검사합니다.
```bash
./backend/gradlew -p backend :settlebook-api:test --tests '*OpenApiContractSnapshotTest'   # build/openapi/live-api-docs.json 기록
python3 scripts/update_openapi_contract.py                                                # 계약 파일을 정해진 형식으로 갱신
npm --prefix frontend test && npm --prefix frontend run test:e2e                          # 프론트엔드가 새 계약을 따르는지 확인
```

### 6.5 로컬 통합 실행 (`dev` 프로필로 데모 프랜차이즈 `CHICKEN_KING` 자동 시딩)
```bash
cp .env.example .env
docker compose up -d
# 터미널 1: SPRING_PROFILES_ACTIVE=dev ./backend/gradlew -p backend :settlebook-api:bootRun
# 터미널 2: ./backend/gradlew -p backend :external-simulator:bootRun
# 터미널 3: npm --prefix frontend run dev
# 로그인: admin@settlebook.dev / Settlebook!2026 (또는 읽기 전용 viewer@settlebook.dev)
```

---

## 7. `Google Cloud Platform` 실운영 배포 전략 및 상태 점검 절차 (`Cloud Run v2` 서버리스 기본)

> 전체 설계 근거(1차 공식 출처 실시간 검증 링크 포함), 아키텍처 흐름, A/B 판정 규칙 및 실행 검증 명령은 **[`docs/specs/DEPLOYMENT_STRATEGY.md`](specs/DEPLOYMENT_STRATEGY.md)**를 정본으로 삼습니다.

### 7.1 배포 전략: 3계층 서버리스 카나리 배포 (`1% → 5% → 25% → 50%`) + `50:50` A/B 테스트 결합

1. **공급망·사람 승인 게이트 선행**: `main` 병합 후 수동 실행([deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml)) 시 `GitHub Environment: production` (`coralstay` 승인 필수)을 통과해야 하며, `Trivy 0-CVE` · `CycloneDX` 소프트웨어 자재 명세서 · `SPDX` 라이선스 검증 · 불변 `@sha256` 다이제스트 고정(`S14`) · `SLSA v1.0` 출처 증명을 거친 이미지만 배포합니다.
2. **내부 계층 선행 승격 + 공개 게이트웨이 카나리 분할**:
   - **Tier 1 (`external-simulator`) · Tier 2 (`settlebook-api`, `ingress: internal`)**: 불변 `@sha256` 검증 → `--no-traffic` 기동·`Ready` 확인 → `--update-tags="stable=NEW,prev-stable=OLD"` (`dev` 프리뷰 태그 유지)로 직전 안정 리비전을 보존한 채 `100%` 선행 전환합니다.
   - **Tier 3 (`settlebook-web`, `ingress: all`, `session_affinity: true`)**: 고정된 `coralstay/canary-rollout-lab` 엔진이 워밍업 3회 + 읽기 전용 합성 프로브 15건(`min_canary_requests: 15`, `S01` 맹목 승격 차단) 검증 후 **`99% stable : 1% canary`**를 개방하고 120초 집중 관찰합니다. 실패 시 3계층 전체를 `prev-stable=100%`로 자동 연쇄 롤백(`S11`)합니다.
3. **단계적 승격 및 `50:50` A/B 테스트 정지 창**:
   - **`1% → 5% → 25%` (안전성 가드레일 구간)**: [rollout-control.yml](../.github/workflows/rollout-control.yml) (`production` 승인)으로 빌드 없이 10~20초 만에 트래픽을 승격하며, [canary-watchdog.yml](../.github/workflows/canary-watchdog.yml)이 30분마다 대조군(`stable`) 대비 오류율·95번째 백분위수 지연·크래시를 감시해 이상 시 자동 롤백합니다.
   - **`50% : 50%` (A/B 실험 판정 창)**: `50%` 도달 후 즉시 `promote`하지 않고 동일 시간 창에서 Cloud Run `K_REVISION` 기준으로 A(`stable`) vs B(`canary`) 지표를 비교한 뒤 `promote (100%)` 또는 `rollback (prev-stable 100%)`을 확정합니다. 회계 원장 스키마·정산 차액 계산 불변식은 A/B 대상에서 제외하며 데이터베이스 변경은 확장-전환-축소(`S05`)와 `Flyway *:future` (`S06`)만 허용합니다.

### 7.2 운영 진입점 및 상태 점검 명령

- **라이브 서비스 주소**: `https://settlebook-web-nwdgfa6bwq-du.a.run.app` (`asia-northeast3`, 프로젝트 `settlebook-coralstay`)
- **수동 배포 (`workflow_dispatch`)**: GitHub `Actions` → `Deploy Cloud Run Serverless (Manual)` ([deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml))에서 `deploy_env=dev` (외부 트래픽 0% 프리뷰 태그) 또는 `deploy_env=prod` (3계층 카나리 1% 개방) 선택 실행, 승격·비상 롤백은 [rollout-control.yml](../.github/workflows/rollout-control.yml)로 제어.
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
- *(선택 레거시)* 상시 `Google Kubernetes Engine Autopilot` + `Argo CD` 모드는 `deploy_mode = "gke"`와 [cd-image-release.yml](../.github/workflows/cd-image-release.yml)에 보존되어 있으나 기본 운영에서는 비용 절감을 위해 비활성화합니다.
