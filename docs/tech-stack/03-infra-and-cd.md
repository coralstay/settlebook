---
title: settlebook 기술 스택 추적 — 03. 인프라 · 지속적 배포(CD) · 공급망
description: 'Google Cloud Run, Cloud SQL, Artifact Registry, Secret Manager/VPC, Cloud Billing, Terraform 1.16, Docker/Compose, Helm, Argo CD, 카나리 롤아웃 엔진, Workload Identity Federation, CycloneDX SBOM, SLSA v1.0'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-19'
---

# 03. 인프라 · 지속적 배포(CD) · 공급망 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

Google Cloud Run, Cloud SQL, Artifact Registry, Secret Manager/VPC, Cloud Billing, Terraform 1.16, Docker/Compose, Helm, Argo CD, 카나리 롤아웃 엔진, Workload Identity Federation, CycloneDX SBOM, SLSA v1.0

## 목차

- [Google Cloud Run (v2) (`Cloud Run v2 (hashicorp/google ~> 6.12)` — 서버리스 컨테이너 런타임 (CD 타깃))](#google-cloud-run-v2-cloud-run-v2-hashicorpgoogle-612)
- [Google Cloud SQL (PostgreSQL 18) (`POSTGRES_18 · ENTERPRISE · db-f1-micro` — 관리형 관계형 데이터베이스)](#google-cloud-sql-postgresql-18-postgres_18-enterprise-db-f1-micro)
- [Google Artifact Registry (`Docker Format · asia-northeast3` — 컨테이너 이미지 레지스트리)](#google-artifact-registry-docker-format-asia-northeast3)
- [Google Cloud Secret Manager & VPC (`GCP Managed (hashicorp/google ~> 6.12)` — 비밀 관리 · 사설 네트워크)](#google-cloud-secret-manager-vpc-gcp-managed-hashicorpgoogle-612)
- [Google Cloud Billing Budget & Catalog API (`Billing Budgets · Catalog API v1` — 클라우드 비용 통제 · 단가 실측)](#google-cloud-billing-budget-catalog-api-billing-budgets-catalog-api-v1)
- [Terraform (IaC · Test · Check · Drift) (`1.16.0` — 코드형 인프라 (Infrastructure as Code))](#terraform-iac-test-check-drift-1160)
- [Docker & Docker Compose (`Multi-stage · Compose v5` — 컨테이너 패키징 · 로컬 오케스트레이션)](#docker-docker-compose-multi-stage-compose-v5)
- [Helm (`Chart API v2 · Helm v4.3.3` — Kubernetes 패키지 매니저 (선택 GKE 모드))](#helm-chart-api-v2-helm-v433)
- [Argo CD (GitOps) (`argoproj.io/v1alpha1 · v3.x` — 선언적 GitOps 지속적 배포 (선택 GKE 모드))](#argo-cd-gitops-argoprojiov1alpha1-v3x)
- [Progressive Delivery & Canary Rollout (canary-rollout-lab) (`pinned SHA a5539614c402` — 점진적 배포 · 자동 롤백 · SQL 마이그레이션 가드)](#progressive-delivery-canary-rollout-canary-rollout-lab-pinned-sha-a5539614c402)
- [Workload Identity Federation (Keyless OIDC) (`google-github-actions/auth v3 (SHA 고정)` — 무키 클라우드 인증 (CD 보안))](#workload-identity-federation-keyless-oidc-google-github-actionsauth-v3-sha-고정)
- [CycloneDX SBOM (`1.6 (Trivy 생성)` — 소프트웨어 자재 명세서 (공급망 투명성))](#cyclonedx-sbom-16-trivy-생성)
- [SLSA v1.0 Build Provenance (`actions/attest-build-provenance v4` — 빌드 출처 암호화 증명 (공급망 무결성))](#slsa-v10-build-provenance-actionsattest-build-provenance-v4)

---

## Google Cloud Run (v2) (`Cloud Run v2 (hashicorp/google ~> 6.12)`)

- **분류 · 역할**: `서버리스 컨테이너 런타임 (CD 타깃)` — 3개 서비스(web·api·simulator) 스케일-투-제로 운영, 내부 전용 인그레스 격리, 무트래픽 dev 프리뷰 및 카나리 트래픽 분할
- **공식 문서 루트**: [https://cloud.google.com/run/docs](https://cloud.google.com/run/docs)
- **오픈소스 저장소 (고정 기준 `v8.12.0`)**: [https://github.com/hashicorp/terraform-provider-google](https://github.com/hashicorp/terraform-provider-google)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/cloudrun.tf`](../../infra/terraform/cloudrun.tf) | min=0, cpu_idle=true, $0 Direct VPC Egress, API/Simulator INTERNAL_ONLY 격리 |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | dev 0% 태그 프리뷰(--no-traffic --tag=dev) 및 prod 계층 순차 카나리 배포 |
| [`deploy/rollout.json`](../../deploy/rollout.json) | simulator -> api -> web 3계층 Cloud Run 카나리 매니페스트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **리비전 및 트래픽 분할·태그 라우팅** | [바로가기](https://cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration) | 불변 컨테이너 다이제스트 리비전을 0% 태그 URL로 사전 검수한 뒤 1→5→25→50→100% 분할 |
| **Direct VPC Egress (커넥터 비용 $0)** | [바로가기](https://cloud.google.com/run/docs/configuring/vpc-direct-vpc) | 유료 Serverless VPC Access 커넥터 없이 Cloud Run에서 사설 Cloud SQL로 직접 통신 |
| **인그레스 격리 제어 (INGRESS_TRAFFIC_INTERNAL_ONLY)** | [바로가기](https://cloud.google.com/run/docs/securing/ingress) | 백엔드 API와 시뮬레이터의 외부 인터넷 직접 호출을 차단하고 내부 VPC/웹 경유만 허용 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform Google Provider Cloud Run v2 리소스** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/cloudrunv2/resource_cloud_run_v2_service.go#L96-L126) | google_cloud_run_v2_service 스키마·스케일링·인그레스·Direct VPC 필드를 API 요청으로 변환 |

---

## Google Cloud SQL (PostgreSQL 18) (`POSTGRES_18 · ENTERPRISE · db-f1-micro`)

- **분류 · 역할**: `관리형 관계형 데이터베이스` — 사설 IP 전용(공인 IP 없음), TLS 암호화 강제, 7일 PITR, Query Insights 기반 원장 데이터베이스 운영
- **공식 문서 루트**: [https://cloud.google.com/sql/docs/postgres](https://cloud.google.com/sql/docs/postgres)
- **오픈소스 저장소 (고정 기준 `v8.12.0`)**: [https://github.com/hashicorp/terraform-provider-google](https://github.com/hashicorp/terraform-provider-google)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/cloudsql.tf`](../../infra/terraform/cloudsql.tf) | ipv4_enabled=false, ssl_mode=ENCRYPTED_ONLY, PITR 7일, ZONAL, lifecycle postcondition |
| [`infra/terraform/checks.tf`](../../infra/terraform/checks.tf) | 커넥션 수학(max_instances*4+2 <= 25) 및 디스크 <=20GB 연속 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Cloud Run에서 사설 IP Cloud SQL 연결** | [바로가기](https://cloud.google.com/sql/docs/postgres/connect-run) | Direct VPC Egress와 Private Service Access 피어링으로 공인 IP 노출 없이 DB 접속 |
| **시점 복구 (Point-in-Time Recovery)** | [바로가기](https://cloud.google.com/sql/docs/postgres/backup-recovery/pitr) | 연속 WAL 아카이빙으로 원장 장애 시 초 단위 특정 시점으로 데이터베이스 복원 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform Google Provider Cloud SQL 인스턴스 구현** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/sql/resource_sql_database_instance.go#L218-L248) | google_sql_database_instance의 ip_configuration·backup_configuration·SSL 정책을 관리 |

---

## Google Artifact Registry (`Docker Format · asia-northeast3`)

- **분류 · 역할**: `컨테이너 이미지 레지스트리` — 서울 리전 불변 컨테이너 이미지(@sha256) 저장 및 최근 5개 버전 유지 자동 정리 정책
- **공식 문서 루트**: [https://cloud.google.com/artifact-registry/docs](https://cloud.google.com/artifact-registry/docs)
- **오픈소스 저장소 (고정 기준 `v8.12.0`)**: [https://github.com/hashicorp/terraform-provider-google](https://github.com/hashicorp/terraform-provider-google)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/gke.tf`](../../infra/terraform/gke.tf) | google_artifact_registry_repository + keep_count=5 cleanup_policies 선언 |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | 이미지 푸시 직후 RepoDigests @sha256 다이제스트 추출 및 불변 배포(S14) |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Artifact Registry 정리 정책 (Cleanup Policies)** | [바로가기](https://cloud.google.com/artifact-registry/docs/repositories/cleanup-policy) | 최근 N개 버전만 남기고 구형 이미지를 자동 삭제해 월간 스토리지 과금 누적 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform Google Provider Artifact Registry 구현** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/artifactregistry/resource_artifact_registry_repository.go#L253-L283) | 저장소 포맷·정리 정책·암호화 구성을 Artifact Registry API에 동기화 |

---

## Google Cloud Secret Manager & VPC (`GCP Managed (hashicorp/google ~> 6.12)`)

- **분류 · 역할**: `비밀 관리 · 사설 네트워크` — DB 자격 증명·RS256 JWT 키 버전 관리 주입 및 사설 VPC/Direct VPC Egress/Private Service Access 격리
- **공식 문서 루트**: [https://cloud.google.com/secret-manager/docs](https://cloud.google.com/secret-manager/docs)
- **오픈소스 저장소 (고정 기준 `v8.12.0`)**: [https://github.com/hashicorp/terraform-provider-google](https://github.com/hashicorp/terraform-provider-google)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/secrets.tf`](../../infra/terraform/secrets.tf) | 5종 비밀(DB 관리자/앱 비밀번호, JDBC URL, RSA 개인/공개키) 자동 복제 저장 |
| [`infra/terraform/network.tf`](../../infra/terraform/network.tf) | 커스텀 VPC, 10.40.0.0/24 Direct VPC Egress 서브넷, Cloud SQL 사설 서비스 피어링 |
| [`infra/terraform/cloudarmor.tf`](../../infra/terraform/cloudarmor.tf) | 선택 GKE 모드용 Cloud Armor OWASP CRS WAF 및 로그인 속도 제한 정책 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Cloud Run과 Secret Manager 안전 연동** | [바로가기](https://cloud.google.com/run/docs/configuring/services/secrets) | 환경 변수 평문 대신 런타임 서비스 계정 최소 권한으로 최신 비밀 버전을 메모리 주입 |
| **Private Services Access (사설 서비스 액세스)** | [바로가기](https://cloud.google.com/vpc/docs/private-services-access) | VPC 피어링으로 Google 관리형 Cloud SQL과 내부 RFC 1918 대역 전용 통신 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform Secret Manager 리소스 구현** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/secretmanager/resource_secret_manager_secret.go#L122-L152) | 복제 정책·IAM 바인딩·버전 수명주기를 Secret Manager API로 선언적 관리 |
| **Terraform VPC 네트워크 리소스 구현** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/compute/resource_compute_network.go#L96-L126) | 자동 서브넷 생성을 비활성화한 커스텀 VPC 네트워크를 프로비저닝 |
| **Terraform Cloud Armor 보안 정책 리소스** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/compute/resource_compute_security_policy.go#L65-L95) | WAF 규칙 표현식과 IP당 속도 제한 임계치를 Compute Security Policy에 반영 |

---

## Google Cloud Billing Budget & Catalog API (`Billing Budgets · Catalog API v1`)

- **분류 · 역할**: `클라우드 비용 통제 · 단가 실측` — 크레딧 포함 월간 예산 경보(50/80/100%)와 서울 리전 실시간 SKU 단가·주문당 원가 시뮬레이션
- **공식 문서 루트**: [https://cloud.google.com/billing/docs/how-to/budgets](https://cloud.google.com/billing/docs/how-to/budgets)
- **오픈소스 저장소 (고정 기준 `v8.12.0`)**: [https://github.com/hashicorp/terraform-provider-google](https://github.com/hashicorp/terraform-provider-google)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/iam_wif.tf`](../../infra/terraform/iam_wif.tf) | google_billing_budget.monthly_guard (INCLUDE_ALL_CREDITS, 50/80/100% 알림) |
| [`scripts/live_pricing.py`](../../scripts/live_pricing.py) | Google Cloud Billing Catalog API v1 서울 리전 실시간 단가 조회 및 원가 모델링 |
| [`.github/workflows/weekly-ops-report.yml`](../../.github/workflows/weekly-ops-report.yml) | 주간 서비스 운영 리포트에서 실시간 단가 스냅샷 자동 수집 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Cloud Billing 예산 및 알림 임계치** | [바로가기](https://cloud.google.com/billing/docs/how-to/budgets) | 실제 지출 및 예측 지출이 예산 임계치에 도달하면 즉시 경보를 발행해 과금 폭주 차단 |
| **Cloud Billing Catalog API SKU 단가 조회** | [바로가기](https://cloud.google.com/billing/docs/apis) | 리전별 공개 SKU 요율표를 프로그래밍 방식으로 조회해 주문 단위 원가 산정 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform Billing Budget 리소스 구현** | [소스 코드 보기](https://github.com/hashicorp/terraform-provider-google/blob/v8.12.0/google/services/billingbudgets/resource_billing_budget.go#L107-L137) | 예산 범위·크레딧 포함 방식·임계치 규칙을 Cloud Billing Budgets API에 선언 |

---

## Terraform (IaC · Test · Check · Drift) (`1.16.0`)

- **분류 · 역할**: `코드형 인프라 (Infrastructure as Code)` — 전체 GCP 리소스 선언적 관리, GCS 원격 상태, 생명주기 조건·연속 check·오프라인 mock 테스트·일일 읽기 전용 드리프트 감지
- **공식 문서 루트**: [https://developer.hashicorp.com/terraform/docs](https://developer.hashicorp.com/terraform/docs)
- **오픈소스 저장소 (고정 기준 `b32cc59736f35b2498b267aa683ae043cbb05a59`)**: [https://github.com/hashicorp/terraform](https://github.com/hashicorp/terraform)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/versions.tf`](../../infra/terraform/versions.tf) | backend 'gcs' 원격 상태 및 프로바이더 버전·user_project_override 고정 |
| [`infra/terraform/checks.tf`](../../infra/terraform/checks.tf) | 연속 검증 check 블록 3종(서버리스 0원·Cloud SQL 커넥션 예산·WIF 브랜치 잠금) |
| [`infra/terraform/tests/gcp_stack.tftest.hcl`](../../infra/terraform/tests/gcp_stack.tftest.hcl) | mock_provider + override_data 오프라인 단위 테스트 5종(expect_failures 포함) |
| [`.github/workflows/drift-check.yml`](../../.github/workflows/drift-check.yml) | 매일 09:30 KST 읽기 전용 plan -detailed-exitcode -lock=false 드리프트 감지 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Terraform 테스트 프레임워크 (terraform test & mock_provider)** | [바로가기](https://developer.hashicorp.com/terraform/language/tests) | 클라우드 과금·인증 없이 HCL 단위 테스트로 긍정 플랜과 expect_failures 경계 불변식 검증 |
| **연속 검증 check 블록 (Checks)** | [바로가기](https://developer.hashicorp.com/terraform/language/checks) | 매 plan/apply/드리프트 점검 시 인프라 전체 불변식을 경고로 평가해 침묵 회귀 방지 |
| **사전/사후 조건 (precondition · postcondition)** | [바로가기](https://developer.hashicorp.com/terraform/language/expressions/custom-conditions) | 리소스 생성 전후에 비공개 IP·TLS·스케일-투-제로 같은 하드 계약을 강제 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Terraform test 실행 커맨드 (command/test.go)** | [소스 코드 보기](https://github.com/hashicorp/terraform/blob/b32cc59736f35b2498b267aa683ae043cbb05a59/internal/command/test.go#L108-L138) | .tftest.hcl 파일을 파싱해 mock_provider와 expect_failures 단언을 순차 실행하는 엔진 |
| **연속 검증 check 노드 실행기 (node_check.go)** | [소스 코드 보기](https://github.com/hashicorp/terraform/blob/b32cc59736f35b2498b267aa683ae043cbb05a59/internal/terraform/node_check.go#L153-L183) | DAG 평가 그래프 말단에서 assert 조건식을 평가하고 진단 경고를 수집하는 구현 |

---

## Docker & Docker Compose (`Multi-stage · Compose v5`)

- **분류 · 역할**: `컨테이너 패키징 · 로컬 오케스트레이션` — 비루트 최소 Alpine 멀티스테이지 이미지 빌드 및 로컬 PostgreSQL 18·Pub/Sub·OTEL 통합 기동
- **공식 문서 루트**: [https://docs.docker.com/](https://docs.docker.com/)
- **오픈소스 저장소 (고정 기준 `v27.5.0`)**: [https://github.com/moby/moby](https://github.com/moby/moby)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/Dockerfile`](../../frontend/Dockerfile) | 3단계 빌드(deps->builder->runtime), 비루트 nextjs(UID 1001), HEALTHCHECK |
| [`backend/settlebook-api/Dockerfile`](../../backend/settlebook-api/Dockerfile) | Alpine JRE 25 + apk upgrade + 비루트 appuser + Actuator readiness HEALTHCHECK |
| [`docker-compose.yml`](../../docker-compose.yml) | PostgreSQL 18 + Pub/Sub 에뮬레이터 + Grafana OTEL LGTM 로컬 개발 스택 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **멀티스테이지 빌드 (Multi-stage builds)** | [바로가기](https://docs.docker.com/build/building/multi-stage/) | 빌드 도구와 런타임 레이어를 분리해 최종 이미지 공격 표면과 크기를 최소화 |
| **Docker Compose 서비스 명세** | [바로가기](https://docs.docker.com/reference/compose-file/) | 헬스체크 기반 의존 순서와 볼륨 마운트로 개발 환경을 단일 파일로 재현 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Moby BuildKit 빌더 진입점 (builder.go)** | [소스 코드 보기](https://github.com/moby/moby/blob/v27.5.0/builder/builder-next/builder.go#L242-L272) | Dockerfile 스테이지 그래프를 LLB로 변환해 레이어 캐시와 병렬 빌드를 실행 |
| **Docker Compose Up 오케스트레이터 (up.go)** | [소스 코드 보기](https://github.com/docker/compose/blob/ed976f1cd44706721029ef2b9e02371e558b5228/pkg/compose/up.go#L45-L75) | 서비스 의존성 그래프 순서대로 컨테이너를 생성·기동하고 헬스체크 대기를 수행 |

---

## Helm (`Chart API v2 · Helm v4.3.3`)

- **분류 · 역할**: `Kubernetes 패키지 매니저 (선택 GKE 모드)` — 3개 서비스 차트 템플릿화, 무중단 RollingUpdate·preStop 드레인·보안 컨텍스트·HPA·PodMonitoring 선언
- **공식 문서 루트**: [https://helm.sh/docs/](https://helm.sh/docs/)
- **오픈소스 저장소 (고정 기준 `v4.3.3`)**: [https://github.com/helm/helm](https://github.com/helm/helm)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`deploy/helm/settlebook-api/Chart.yaml`](../../deploy/helm/settlebook-api/Chart.yaml) | settlebook-api Chart API v2 메타데이터 및 values-prod.yaml |
| [`deploy/helm/settlebook-api/templates/deployment.yaml`](../../deploy/helm/settlebook-api/templates/deployment.yaml) | maxUnavailable: 0, preStop 10s, readOnlyRootFilesystem, seccompProfile RuntimeDefault |
| [`deploy/helm/settlebook-web/templates/ingress.yaml`](../../deploy/helm/settlebook-web/templates/ingress.yaml) | GCE Ingress + ManagedCertificate + FrontendConfig 라우팅 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | 3개 차트 대상 helm lint 자동 문법 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Helm 차트 템플릿 및 values 병합** | [바로가기](https://helm.sh/docs/chart_template_guide/) | Go 템플릿과 환경별 values 파일을 결합해 재현 가능한 Kubernetes 매니페스트 생성 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Helm Lint 정적 검증기 (pkg/action/lint.go)** | [소스 코드 보기](https://github.com/helm/helm/blob/v4.3.3/pkg/action/lint.go#L56-L86) | Chart.yaml·values·렌더링된 Kubernetes YAML 구조를 검사해 배포 전 오류 차단 |
| **Helm Upgrade 릴리스 엔진 (pkg/action/upgrade.go)** | [소스 코드 보기](https://github.com/helm/helm/blob/v4.3.3/pkg/action/upgrade.go#L164-L194) | 이전 릴리스와 신규 매니페스트의 3-way 전략적 병합 및 실패 시 자동 롤백 처리 |

---

## Argo CD (GitOps) (`argoproj.io/v1alpha1 · v3.x`)

- **분류 · 역할**: `선언적 GitOps 지속적 배포 (선택 GKE 모드)` — Git 저장소와 클러스터 상태 자동 동기화(selfHeal, prune), AppProject 권한 경계, 불변 태그 PR 릴리스
- **공식 문서 루트**: [https://argo-cd.readthedocs.io/en/stable/](https://argo-cd.readthedocs.io/en/stable/)
- **오픈소스 저장소 (고정 기준 `v3.6.7`)**: [https://github.com/argoproj/argo-cd](https://github.com/argoproj/argo-cd)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`deploy/argocd/applications.yaml`](../../deploy/argocd/applications.yaml) | 3개 Helm Application(automated: prune=true, selfHeal=true) |
| [`deploy/argocd/project-settlebook.yaml`](../../deploy/argocd/project-settlebook.yaml) | 허용 sourceRepos 및 대상 네임스페이스 제한 AppProject |
| [`.github/workflows/cd-image-release.yml`](../../.github/workflows/cd-image-release.yml) | CVE·SBOM·SLSA 통과 후 values-prod.yaml 이미지 태그를 커밋 SHA로 갱신하는 GitOps PR |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Argo CD 자동 동기화 및 Self-Heal** | [바로가기](https://argo-cd.readthedocs.io/en/stable/user-guide/auto_sync/) | 클러스터 수동 변경(드리프트)을 감지하면 Git 선언 상태로 자동 복구해 일관성 유지 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **ApplicationController 조정 루프 (appcontroller.go)** | [소스 코드 보기](https://github.com/argoproj/argo-cd/blob/v3.6.7/controller/appcontroller.go#L1956-L1986) | Git 목표 매니페스트와 라이브 클러스터 리소스의 차이를 비교하고 동기화 큐를 처리 |

---

## Progressive Delivery & Canary Rollout (canary-rollout-lab) (`pinned SHA a5539614c402`)

- **분류 · 역할**: `점진적 배포 · 자동 롤백 · SQL 마이그레이션 가드` — 3계층 순차 카나리(1→5→25→50→100%), 30분 감시 자동 롤백, 10초 비상 수동 롤백, 파괴적 SQL 차단(S05/S06)
- **공식 문서 루트**: [https://github.com/coralstay/canary-rollout-lab](https://github.com/coralstay/canary-rollout-lab)
- **오픈소스 저장소 (고정 기준 `a5539614c402d0f6f22ab72b8574348c93c4350f`)**: [https://github.com/coralstay/canary-rollout-lab](https://github.com/coralstay/canary-rollout-lab)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`deploy/rollout.json`](../../deploy/rollout.json) | 1,5,25,50 단계·불변 다이제스트 필수·오류율/p95/크래시 롤백 임계치 매니페스트 |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | simulator->api 선행 승격 후 web 카나리 1단계 개방 + 실패 시 S11 자동 롤백 |
| [`.github/workflows/rollout-control.yml`](../../.github/workflows/rollout-control.yml) | 빌드 없이 10~20초 만에 실행하는 사람 승인 advance/promote 및 비상 rollback |
| [`.github/workflows/canary-watchdog.yml`](../../.github/workflows/canary-watchdog.yml) | 30분 주기 Cloud Monitoring 기준선 대비 카나리 퇴행 감시 및 자동 롤백 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **14대 점진적 배포 시나리오 단일 정본 (canary-rollout-lab)** | [바로가기](https://github.com/coralstay/canary-rollout-lab/blob/a5539614c402d0f6f22ab72b8574348c93c4350f/README.md) | S01 맹목 승격 차단·S05 파괴적 SQL 차단·S07 계층 순차 승격·S11 자동 롤백·S14 불변 다이제스트 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **카나리 롤아웃 엔진 (canary_rollout.py)** | [소스 코드 보기](https://github.com/coralstay/canary-rollout-lab/blob/a5539614c402d0f6f22ab72b8574348c93c4350f/engine/canary_rollout.py#L52-L82) | 매니페스트 검증·0% 합성 프로브·트래픽 분할·Cloud Monitoring 비교 자동 롤백 로직 |
| **SQL 마이그레이션 안전성 가드 (sql_migration_guard.py)** | [소스 코드 보기](https://github.com/coralstay/canary-rollout-lab/blob/a5539614c402d0f6f22ab72b8574348c93c4350f/engine/sql_migration_guard.py#L72-L102) | 주석을 제거한 SQL에서 DROP/ALTER 파괴적 DDL(S05)과 Flyway *:future 누락(S06)을 정적 차단 |

---

## Workload Identity Federation (Keyless OIDC) (`google-github-actions/auth v3 (SHA 고정)`)

- **분류 · 역할**: `무키 클라우드 인증 (CD 보안)` — 장기 JSON 서비스 계정 키 없이 GitHub Actions OIDC 단기 토큰을 GCP IAM 단기 액세스 토큰으로 교환
- **공식 문서 루트**: [https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines](https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines)
- **오픈소스 저장소 (고정 기준 `7c6bc770dae815cd3e89ee6cdf493a5fab2cc093`)**: [https://github.com/google-github-actions/auth](https://github.com/google-github-actions/auth)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`infra/terraform/iam_wif.tf`](../../infra/terraform/iam_wif.tf) | OIDC 풀·프로바이더 및 repository_owner/repository/refs/heads/main attribute_condition 잠금 |
| [`infra/terraform/checks.tf`](../../infra/terraform/checks.tf) | wif_repository_owner_guard 연속 검증 |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | id-token: write 기반 무키 GCP 인증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **배포 파이프라인용 Workload Identity Federation** | [바로가기](https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines) | GitHub OIDC JWT 클레임(repository, ref)을 STS가 검증해 단기 가장(Impersonation) 토큰 발급 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **google-github-actions/auth 토큰 교환 진입점** | [소스 코드 보기](https://github.com/google-github-actions/auth/blob/7c6bc770dae815cd3e89ee6cdf493a5fab2cc093/src/main.ts#L62-L92) | GitHub Actions OIDC ID 토큰을 받아 GCP STS 교환 후 서비스 계정 액세스 토큰으로 변환 |

---

## CycloneDX SBOM (`1.6 (Trivy 생성)`)

- **분류 · 역할**: `소프트웨어 자재 명세서 (공급망 투명성)` — 컨테이너 3종의 OS·앱 패키지 구성 요소를 기계 판독 가능한 JSON으로 추출해 라이선스·취약점 추적
- **공식 문서 루트**: [https://cyclonedx.org/specification/overview/](https://cyclonedx.org/specification/overview/)
- **오픈소스 저장소 (고정 기준 `1.7.2`)**: [https://github.com/CycloneDX/specification](https://github.com/CycloneDX/specification)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/security.yml`](../../.github/workflows/security.yml) | 3종 컨테이너 CycloneDX SBOM 생성·라이선스 정책 검증·아티팩트 보관 |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | 릴리스 직전 이미지 3종 SBOM 생성 및 오픈소스 라이선스 컴플라이언스 게이트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **OWASP CycloneDX SBOM 표준 명세** | [바로가기](https://cyclonedx.org/specification/overview/) | PURL(Package URL)과 SPDX 라이선스 식을 표준 JSON 스키마로 기록해 공급망 취약점·라이선스 감사 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **CycloneDX 1.6 공식 JSON 스키마** | [소스 코드 보기](https://github.com/CycloneDX/specification/blob/1.7.2/schema/bom-1.6.schema.json#L2-L32) | components·dependencies·licenses·metadata 구조를 정의하는 공식 JSON Schema Draft-07 |

---

## SLSA v1.0 Build Provenance (`actions/attest-build-provenance v4`)

- **분류 · 역할**: `빌드 출처 암호화 증명 (공급망 무결성)` — Artifact Registry에 푸시된 @sha256 컨테이너 다이제스트에 서명된 SLSA v1.0 빌드 출처 증명서 부착
- **공식 문서 루트**: [https://slsa.dev/spec/v1.0/provenance](https://slsa.dev/spec/v1.0/provenance)
- **오픈소스 저장소 (고정 기준 `v4.2.2`)**: [https://github.com/actions/attest-build-provenance](https://github.com/actions/attest-build-provenance)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`.github/workflows/deploy-cloudrun.yml`](../../.github/workflows/deploy-cloudrun.yml) | settlebook-api/external-simulator/settlebook-web @sha256 SLSA v1.0 출처 증명 |
| [`.github/workflows/cd-image-release.yml`](../../.github/workflows/cd-image-release.yml) | GitOps 릴리스 PR 생성 전 3종 이미지 다이제스트 증명 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **SLSA v1.0 Provenance 명세** | [바로가기](https://slsa.dev/spec/v1.0/provenance) | in-toto 증명 봉투에 빌드 소스 커밋·워크플로·산출물 SHA-256을 Sigstore OIDC 키로 서명 |
| **GitHub Artifact Attestations 가이드** | [바로가기](https://docs.github.com/en/actions/security-for-github-actions/using-artifact-attestations/using-artifact-attestations-to-establish-provenance-for-builds) | gh attestation verify로 배포 이미지가 공식 워크플로에서 변조 없이 빌드되었는지 검증 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **actions/attest-build-provenance 액션 명세** | [소스 코드 보기](https://github.com/actions/attest-build-provenance/blob/v4.2.2/action.yml#L1-L36) | subject-name/subject-digest 입력을 받아 Sigstore Fulcio 인증서로 SLSA 증명서 발급 |
