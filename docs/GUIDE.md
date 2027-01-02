---
title: Settlebook 상세 비용·콜드 스타트 실측·운영 명령 가이드
description: '서버리스·GKE 비용 실측, Java 25 AOT Cache 콜드 스타트 벤치마크, 마일스톤 M1~M7 요약, OpenAPI 계약 갱신 및 운영 명령 단일 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# Settlebook 상세 비용 · 실측 · 운영 명령 가이드

<!-- [왜] 루트 README.md(220줄 이하)와 업무별 안내서(START_HERE.md)에 넣기 긴 서버리스/GKE 비용 표, Java 25 AOT Cache 콜드 스타트 실측표, OpenAPI 계약 갱신 절차만 중복 없이 단일 정본으로 유지한다. -->
<!-- [동작] docsync 자동 바인딩 검증 스냅샷, ADR-0002 포인터, Infracost·실시간 단가·Java 25 AOT Cache 실측, M1~M7 이력, OpenAPI 계약 공유 및 Cloud Run 운영 명령을 제공한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict ., scripts/docs/doc_dedup_guard.py --check 및 ~/githubs/bin/source-header lint --strict .로 검증한다. -->
<!-- [한계] 기술 스택 66종은 docs/tech-stack/README.md, 배포 전략은 docs/specs/DEPLOYMENT_STRATEGY.md, 로컬 실행·업무별 절차는 README.md·START_HERE.md, 보안·하드닝 이력은 docs/adr/README.md와 docs/security/owasp-audit-report.md에 위임한다. -->

> 루트 개요: [`README.md`](../README.md) · 업무별 시작: [`START_HERE.md`](../START_HERE.md) · 전체 색인: [`docs/README.md`](README.md) · 표준 실측 리포트: [`docs/docsync/VERIFICATION.md`](docsync/VERIFICATION.md)

---

## 1. 단일 정본 위임 및 `docsync` 기계 실측 스냅샷

- **기술 스택 · 온보딩 · 배포 · 하드닝 정본**: 기술 스택 66종([`docs/tech-stack/README.md`](tech-stack/README.md)), 12개 수직 슬라이스([`docs/specs/slices/README.md`](specs/slices/README.md)), 88종 피트니스 함수([`docs/specs/fitness-functions/README.md`](specs/fitness-functions/README.md)), 아키텍처 결정 기록 `ADR-0001~0018`([`docs/adr/README.md`](adr/README.md)), 배포 전략([`docs/specs/DEPLOYMENT_STRATEGY.md`](specs/DEPLOYMENT_STRATEGY.md)), 보안 감사([`docs/security/owasp-audit-report.md`](security/owasp-audit-report.md)).
- **기계 실측 스냅샷 (`docsync` 자동 바인딩)**: `ArchUnit` <!-- ds:guide.archunit_snapshot -->`ArchUnit 49/49` 통과<!-- /ds:guide.archunit_snapshot --> · `PIT` 변이 사멸률 <!-- ds:guide.pitest_snapshot -->`83.72%` 사멸률 `792/946`, `>= 80%`<!-- /ds:guide.pitest_snapshot --> · `JaCoCo` <!-- ds:guide.jacoco_snapshot -->줄 `92.8%`·분기 `73.98%`, `>= 80%` 게이트<!-- /ds:guide.jacoco_snapshot --> — 상세 근거는 [표준 실측 리포트](docsync/VERIFICATION.md).
- **현행 런타임 요약**: `Java 25`, `Spring Boot 4.2.1`, `PostgreSQL 18` (`Flyway V1~V24`, 논리 27테이블 + `_default` 파티션 3개), `Next.js 16 + React 19 + TypeScript 6.0.3` (운영 7메뉴 · 실험실 5메뉴 · 공개 포털), `Cloud Run v2` 서버리스 기본 + `Z3` 정형 검증 게이트.
- **`PostgreSQL 18` 24만 행 쿼리 실측 포인터**: 5단계 단일 변인 소거(`3`워밍업 + `15`반복) 원시 실측표 정본은 [ADR-0002](adr/0002-postgresql-partitioning-and-keyset-benchmark.md)이며, `S0` (`p50 26.534 ms`, 버퍼 `20,674`) → `S4` (`p50 0.115 ms`, 버퍼 `69`, **`230.7배` 단축 · 버퍼 `-99.67%`**)를 달성했다.

---

## 2. 서버리스 비용 구조 · `Infracost` · 실시간 단가 및 `Java 25 AOT Cache` 실측

기본 배포 모드(`deploy_mode = "serverless"`, 100% `Google Cloud Platform`)는 **`Google Cloud Run v2` (`min_instance_count = 0`, `cpu_idle = true`, `Direct VPC Egress` `$0`) + 비공개 `Cloud SQL PostgreSQL 18` (`db-f1-micro`)** 조합으로 월 추정 정가를 **`~$15 USD/월`** (크레딧 적용 시 **`$0.00/월`**, 기존 GKE `$148.90/월` 대비 약 `90%` 절감)로 유지한다([infracost.yml](../infracost.yml), [infracost-usage.yml](../infracost-usage.yml)).

### 2.1 선택 레거시 GKE (`deploy_mode = "gke"`) `Infracost` 기준선 비교

| 리소스 (`Terraform` 주소) | 월 정가 (USD) | 비고 |
| :--- | ---: | :--- |
| `google_container_cluster.autopilot` | `$73.00` | `Google Kubernetes Engine` 무료 클러스터 크레딧(`$74.40/월`) 전액 상쇄 |
| `google_sql_database_instance.postgres` (`db-f1-micro`) | `$14.42` | 단일 존 `PostgreSQL 18`, 20GB `PD-SSD` 디스크 |
| `google_compute_global_address.ingress_ip` | `$10.95` | 전역 고정 외부 IP 보수적 정가 기준 |
| `google_secret_manager_secret_version.*` (5건) | `$0.30` | 활성 시크릿 버전 5개 × `$0.06` |
| 나머지 51개 리소스 (네트워크·권한·`Pub/Sub`·경보 등) | `$0.00` | 무료 또는 소량 사용량 기반 과금 |
| **정가 합계 (Gross) / 크레딧 적용 실부담 (Net)** | **`$98.67` / `$0.00`** | 오프라인 비용 가드(`infra/terraform/check_cost_guardrails.py`) + [cost.yml](../.github/workflows/cost.yml) 강제 |

- **서울 리전(`asia-northeast3`) 실시간 단가 시뮬레이션 ([scripts/infra/live_pricing.py](../scripts/infra/live_pricing.py))**: 순수 추가 1건당 한계 변동 원가 **`$0.00000125` (`₩0.0018/건`, 1만 건당 `₩17.56`)** · 총배부 원가(구 GKE 정가 `$148.90/월` 기준) 월 1만 건 `₩20.85/건`, 10만 건 `₩2.08/건`, 100만 건 `₩0.21/건`.

### 2.2 서버리스 콜드 스타트 최적화: `Java 25 Project Leyden Ahead-of-Time Cache` 실측 (`2026-12-20`)

- **왜 (Why)**: Cloud Run `min_instance_count=0` 스케일-투-제로 운영에서 추가 상시 인스턴스 비용 없이 중첩 Fat JAR 클래스 로딩·부트스트랩 지연을 줄여야 한다.
- **어떻게 (How)**: [backend/settlebook-api/Dockerfile](../backend/settlebook-api/Dockerfile)과 [backend/external-simulator/Dockerfile](../backend/external-simulator/Dockerfile)을 2단계 unpacked 추출(`-Djarmode=tools extract`) + `-XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:AOTCacheOutput=/app/app.aot -Dspring.context.exit=onRefresh` 학습(`JEP 483/514/515`)으로 전환하고, [application-serverless.yaml](../backend/settlebook-api/src/main/resources/application-serverless.yaml)에서 미사용 `spring.cloud.gcp.core.enabled: false`를 명시했다.
- **무엇으로 확인 (Verify)**: Cloud Run 동일 자원 한도에서 `-XX:AOTMode=on -Xlog:aot=info` 엄격 로드(오류 `0건`) 및 5라운드 교차 반복(`B,A, A,B, ...`) 중앙값 비교:

| 대상 컨테이너 (자원 한도) | 지표 (5라운드 교차 중앙값) | 기준 (`Fat JAR`) | 최적화 (`Unpacked + Java 25 AOT Cache`) | 변화 |
| :--- | :--- | ---: | ---: | ---: |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | Spring Boot 기동 완료 (`Started ...`) | `17.17 s` | `11.01 s` | **`-35.9%` (`1.56x`)** |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | 컨테이너 기동 → `/actuator/health/readiness` `200` | `19,230.0 ms` | `13,463.6 ms` | **`-30.0%` (`-5.77 s`)** |
| `settlebook-api` (`1 vCPU · 1 GiB` + PG 18) | 컨테이너 기동 → 첫 `/v3/api-docs` `200` | `20,963.0 ms` | `15,113.0 ms` | **`-27.9%` (`-5.85 s`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | Spring Boot 기동 완료 (`Started ...`) | `4.58 s` | `2.30 s` | **`-49.8%` (`1.99x`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | 컨테이너 기동 → `/actuator/health/readiness` `200` | `5,811.3 ms` | `3,783.5 ms` | **`-34.9%` (`-2.03 s`)** |
| `external-simulator` (`1 vCPU · 512 MiB`) | 첫 `/sim/chaos` `200` 응답 지연 | `55.9 ms` | `10.3 ms` | **`-81.6%`** |

- **한계·대가 (Limit & Trade-off)**: 이미지 크기(`settlebook-api` `+40.0 MiB`, `external-simulator` `+34.7 MiB`)와 빌드 학습 시간(10~20초)이 증가하며, 런타임 GC·객체 헤더 플래그를 학습 시점과 동일하게 유지해야 한다.

---

## 3. 마일스톤 (`M1` ~ `M7`) 및 하드닝 이력 요약

- **M1~M3**: `Docker Compose` · `Flyway` 월별 파티션/불변 트리거/행 수준 보안(`FORCE RLS`) · `RS256` JWT/`HMAC-SHA256` 이중 보안 · 버전 규칙/순수 복식부기 엔진 · 트랜잭션 아웃박스(`SKIP LOCKED`) → `Pub/Sub` → `@HttpExchange` + `Resilience4j` 회로 차단기.
- **M4~M6**: 3자 대사·키셋 페이지네이션([ADR-0002](adr/0002-postgresql-partitioning-and-keyset-benchmark.md), [ADR-0004](adr/0004-two-tier-external-ground-truth-reconciliation.md)) · `Next.js 16 + React 19` 콘솔([ADR-0008](adr/0008-ddd-and-bulletproof-react-structure.md)) · `OpenAPI 3.1`·`Grafana`·`k6`·`GitHub Actions` 무우회 게이트.
- **M7 및 Cycle 1~6 하드닝 (`Flyway V5~V24`)**: 상시 `GKE` 철거 후 `Cloud Run v2` 서버리스 전환(`-89.8%` 비용), `OWASP` 6건 보수([보안 감사 리포트](security/owasp-audit-report.md)), `TOTP` 2차 인증·이중 키 회전·`Nonce CSP`·실시간 JWT 회수([ADR-0010](adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md), [ADR-0015](adr/0015-zero-trust-sast-owasp-adversarial-suite-and-dual-key-rotation.md)), Pub/Sub 원시 버퍼·3대 장애 훈련([ADR-0014](adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)), `Z3` 정형 검증·4대 영역 20카오스·P6Spy SQL 관측·SSOT 피트니스 역방향 커버리지([ADR-0016](adr/0016-formal-verification-and-four-domain-chaos-engineering.md) ~ [ADR-0018](adr/0018-code-as-ssot-cochange-fitness-reverse-coverage-and-weekly-digest.md)). 세부 미완 백로그는 [15대 전략 로드맵](reference/SYSTEM_STRATEGIES_ROADMAP.md), 상용 전환 기준은 [SRE 운영 기준 제6.3절](reference/SRE_OPERATIONS_STANDARD.md#63-데모serverlessdemo--상용-고객사prod-전환cutover-체크리스트)을 참조한다.

---

## 4. API 계약 갱신 및 클라우드 운영 명령

기본 로컬 기동·검증·업무별 체크리스트는 [`README.md`](../README.md) 및 [`START_HERE.md`](../START_HERE.md)를, 배포 전략 원리는 [`docs/specs/DEPLOYMENT_STRATEGY.md`](specs/DEPLOYMENT_STRATEGY.md)를 단일 정본으로 따른다.

### 4.1 OpenAPI 3.1 계약 스냅샷 갱신 (`contracts/openapi/settlebook-v1.openapi.json`)

```bash
./backend/gradlew -p backend :settlebook-api:test --tests '*OpenApiContractSnapshotTest'   # build/openapi/live-api-docs.json 기록
python3 scripts/ci/update_openapi_contract.py                                                # 계약 파일 정규화 갱신
python3 scripts/ci/check_openapi_compat.py --base-ref origin/main                            # 하위 호환성 18규칙 검사
npm --prefix frontend test && npm --prefix frontend run test:e2e                          # 프론트엔드 계약 정합 검증
```

- 로컬 데모 계정(`dev` 프로필 `CHICKEN_KING` 자동 시딩): `admin@settlebook.dev` / `Settlebook!2026` (읽기 전용 `viewer@settlebook.dev`).
- 소스 헤더 3겹 보호(`make hooks`): `.agents/hooks.json`([guard_source_header_edit.py](../scripts/ci/guard_source_header_edit.py)) → `.githooks/pre-commit` → `ci.yml` `source-header lint --strict .`.

### 4.2 `Google Cloud Run v2` 운영 · 비용 · 인프라 점검

- **라이브 주소**: `https://settlebook-web-nwdgfa6bwq-du.a.run.app` (`asia-northeast3`, 프로젝트 `settlebook-coralstay`)
- **수동 배포 · 롤아웃 제어**: [deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml)(`dev` 0% 프리뷰 또는 `prod` 3계층 카나리 1% 개방) · [rollout-control.yml](../.github/workflows/rollout-control.yml)(승격·비상 롤백) · 선택 레거시 GKE는 `deploy_mode = "gke"` 및 [cd-image-release.yml](../.github/workflows/cd-image-release.yml)에 보존.

```bash
make deploy-status                          # Cloud Run 3종·Cloud SQL·고아 과금 자원 5종·HTTPS 격리 일괄 점검
make pricing                                # 서울 리전 실시간 서버리스 단가 및 주문 단위 원가 시뮬레이션
make pricing ORDERS=1000000                 # 월 100만 건 정산 시나리오 시뮬레이션
cd infra/terraform && cp terraform.tfvars.example terraform.tfvars && terraform init && terraform apply
```
