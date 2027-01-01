"use strict";
window.SETTLEBOOK_SHOWCASE_DATA = {
  "schema_version": 1,
  "project_name": "settlebook",
  "api_version": "1.0.0",
  "license": "Apache-2.0",
  "repo_url": "https://github.com/coralstay/settlebook",
  "live_app_url": "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
  "pages_url": "https://coralstay.github.io/settlebook/",
  "counts": {
    "backend_java_main": 342,
    "backend_java_test": 85,
    "flyway_migrations": 24,
    "simulator_java_files": 20,
    "frontend_src_files": 306,
    "frontend_e2e_files": 16,
    "frontend_files": 322,
    "terraform_files": 18,
    "deploy_files": 29,
    "loadtest_files": 6,
    "script_files": 80,
    "infra_scripts_files": 133,
    "core_java_files": 51,
    "persistence_files": 139,
    "security_caching_files": 158,
    "adr_files": 18,
    "openapi_paths": 76,
    "openapi_operations": 82,
    "tech_domains": 5,
    "tech_stack_total": 66,
    "experiments": 8,
    "anatomy_chapters": 9,
    "reference_pillars": 15,
    "onboarding_actors": 7,
    "onboarding_viewpoints": 4,
    "onboarding_slices": 12,
    "flyway_tables": 27,
    "workflows": 19,
    "frontend_routes": 14
  },
  "verification_summary": {
    "overall_status": "PASS",
    "junit_passed": 523,
    "junit_total": 523,
    "junit_suites": 71,
    "archunit_passed": 49,
    "archunit_total": 49,
    "jacoco_line_percent": 92.8,
    "jacoco_branch_percent": 73.98,
    "pitest_score_percent": 83.72,
    "pitest_killed": 792,
    "pitest_total": 946,
    "vitest_passed": 307,
    "vitest_total": 307,
    "vitest_suites": 95,
    "trivy_critical": 0,
    "trivy_high": 0,
    "trivy_passed_checks": 303,
    "gitleaks_findings": 0,
    "helm_passed": 3,
    "helm_total": 3,
    "monthly_gross_usd": 15.04,
    "monthly_net_usd": 0.0
  },
  "ops_summary": {
    "overall_status": "PASS",
    "service_url": "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
    "checks_passed": 5,
    "checks_total": 5,
    "tls_version": "TLSv1.3",
    "hsts_present": true,
    "availability_sli_30d_pct": 100.0,
    "slo_target_pct": 99.5,
    "monthly_gross_usd": 15.04,
    "monthly_net_usd": 0.0,
    "net_cash_cap_usd": 10.0
  },
  "use_case_onboarding": {
    "catalog_path": "docs/specs/use-cases/catalog.json",
    "catalog_github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/use-cases/catalog.json",
    "hub_path": "docs/specs/slices/README.md",
    "hub_github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/README.md",
    "tla_spec_path": "formal/tla/PubSubOutboxVoucherProtocol.tla",
    "tla_spec_github_url": "https://github.com/coralstay/settlebook/blob/main/formal/tla/PubSubOutboxVoucherProtocol.tla",
    "z3_verifier_path": "scripts/verify_formal_invariants_z3.py",
    "z3_verifier_github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/verify_formal_invariants_z3.py",
    "actors": [
      {
        "id": "super_admin",
        "role_token": "ROLE_SUPER_ADMIN",
        "title": "플랫폼 총괄 관리자 (SUPER_ADMIN)",
        "auth_boundary": "RS256 JWT + TOTP MFA + X-Tenant-Id 전환",
        "summary": "신규 프랜차이즈 고객사 온보딩, 전체 테넌트 전환, 보안·규제 감사, 전표·대사·실험 운영을 총괄한다.",
        "primary_slices": [
          "B5",
          "B4",
          "R1",
          "R3",
          "P2"
        ]
      },
      {
        "id": "tenant_admin",
        "role_token": "ROLE_TENANT_ADMIN",
        "title": "고객사 정산·보안 관리자 (TENANT_ADMIN)",
        "auth_boundary": "RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS",
        "summary": "소속 프랜차이즈의 점포·사용자·정산 규칙 버전·부분 환불·전표 재전송·3자 대사·회계 마감·보안 감사를 수행한다.",
        "primary_slices": [
          "B1",
          "B2",
          "B3",
          "B4",
          "B5",
          "P1"
        ]
      },
      {
        "id": "finance_viewer",
        "role_token": "ROLE_FINANCE_VIEWER",
        "title": "재무 읽기 전용 검토자 (FINANCE_VIEWER)",
        "auth_boundary": "RS256 JWT + 읽기 전용 @PreAuthorize 가드",
        "summary": "정산 대시보드, 복식부기 원장, 주문·환불 이력, 대사 결과, A/B 통계를 조회하고 CSV로 내보낸다(모든 쓰기 차단).",
        "primary_slices": [
          "B1",
          "B2",
          "B4",
          "R2",
          "R3"
        ]
      },
      {
        "id": "delivery_platform_webhook",
        "role_token": "ROLE_WEBHOOK",
        "title": "배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)",
        "auth_boundary": "HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한",
        "summary": "배달의민족·쿠팡이츠·요기요 주문 완료 및 취소 이벤트를 /webhooks/{platform}/events로 전송한다.",
        "primary_slices": [
          "B1",
          "R1",
          "P2"
        ]
      },
      {
        "id": "pubsub_push_broker",
        "role_token": "ROLE_PUBSUB_PUSH",
        "title": "Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)",
        "auth_boundary": "Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)",
        "summary": "데이터베이스·WAS 장애 중 엣지 버퍼에 적재된 원시 웹훅 바이트를 /internal/pubsub/webhooks/raw로 무손실 드레인한다.",
        "primary_slices": [
          "B1",
          "B3",
          "R1",
          "O2"
        ]
      },
      {
        "id": "external_erp_simulator",
        "role_token": "EXTERNAL_ERP_SIMULATOR",
        "title": "외부 회계 ERP · 배달 시뮬레이터 (external-simulator)",
        "auth_boundary": "Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기",
        "summary": "배달 플랫폼 HMAC 웹훅을 생성하고, 외부 회계 전표 수락·조회(Read-Before-Retry)·503/504·삭제·고아 장애를 시뮬레이션한다.",
        "primary_slices": [
          "B1",
          "B3",
          "B4",
          "O2"
        ]
      },
      {
        "id": "public_and_ops_automation",
        "role_token": "PUBLIC_AND_CICD",
        "title": "공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)",
        "auth_boundary": "비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)",
        "summary": "공개 테넌트 진입 포털·유입 귀속을 사용하고, 18개 GitHub Actions 워크플로로 빌드·테스트·배포·출시·드리프트·주간 통합 리포트를 수행한다.",
        "primary_slices": [
          "B5",
          "R3",
          "O1",
          "O2",
          "P1"
        ]
      }
    ],
    "reader_personas": [
      {
        "id": "backend_engineer",
        "title": "신규 백엔드 개발자 (5분 코드 진입)",
        "goal": "Spring 요청 체인부터 순수 복식부기 코어, PostgreSQL 18 행 수준 보안, 3자 대사까지 핵심 코드 경로를 파악한다.",
        "slice_path": [
          "R1",
          "B1",
          "R2",
          "B2",
          "B4",
          "P2"
        ]
      },
      {
        "id": "frontend_engineer",
        "title": "프론트엔드 개발자 (계약·화면·실험)",
        "goal": "OpenAPI 3.1 계약, 역할별 화면 접근, 공개 포털·UX/A·B 통계 및 6계층 캐싱 경계를 파악한다.",
        "slice_path": [
          "R1",
          "B5",
          "R3",
          "P1"
        ]
      },
      {
        "id": "sre_operator",
        "title": "운영 · SRE · 배포 담당자",
        "goal": "Cloud Native CI 2단계(빌드·테스트), CD 2단계(배포·출시), 출시 후 4대 메트릭·드리프트·3대 장애 복구 절차를 파악한다.",
        "slice_path": [
          "O1",
          "O2",
          "B3",
          "P1",
          "P2"
        ]
      },
      {
        "id": "security_auditor",
        "title": "보안 · 회계 감사 리뷰어",
        "goal": "역할 기반 접근 제어(Z3 증명), 행 수준 보안, 1원 오차 불허 3자 대사, 개인정보 보호 감사 및 공급망 게이트를 점검한다.",
        "slice_path": [
          "P2",
          "B4",
          "B5",
          "R2",
          "O1"
        ]
      },
      {
        "id": "ai_coding_agent",
        "title": "AI 코딩 에이전트 컨텍스트 라우터",
        "goal": "전체 문서 60여 개를 읽지 않고 수정 대상 파일·테이블·API가 속한 1~2개 수직 슬라이스 정본과 검증 명령으로 직행한다.",
        "slice_path": [
          "R1",
          "B1",
          "R2",
          "O1",
          "O2"
        ]
      }
    ],
    "viewpoints": [
      {
        "id": "business",
        "order": 1,
        "title": "1. 비즈니스 유즈케이스 관점",
        "subtitle": "배달 매출 수집 → 부분 환불 → 아웃박스 전표 → 3자 대사·회계 마감 → 다중 테넌트 운영",
        "description": "프랜차이즈 배달 정산 도메인에서 액터가 수행하는 핵심 업무 흐름 5개 수직 슬라이스."
      },
      {
        "id": "runtime_data",
        "order": 2,
        "title": "2. 런타임 · 데이터베이스 · 통계 쿼리 관점",
        "subtitle": "Spring Boot 4단 보안·트랜잭션 → PostgreSQL 18 27테이블·파티션·RLS → jOOQ 통계·A/B 쿼리",
        "description": "요청이 서버를 통과해 데이터베이스 스키마와 집계·실험 통계 쿼리로 실행되는 내부 원리 3개 슬라이스."
      },
      {
        "id": "operations_cicd",
        "order": 3,
        "title": "3. 운영 · CI/CD 관점 (Cloud Native 기준)",
        "subtitle": "CI 2단계(빌드·테스트) · CD 2단계(배포·출시) · 출시 후 운영(4대 메트릭·드리프트·3대 장애 훈련)",
        "description": "Cloud Native 도서 그림 5-6과 6장 모범 사례에 맞춰 코드 검증부터 무중단 출시·장애 복구까지 정리한 2개 슬라이스."
      },
      {
        "id": "cross_cutting_policies",
        "order": 4,
        "title": "4. 횡단 아키텍처 정책 관점",
        "subtitle": "6계층 단일 권위 캐싱 · 동시성 전역 락 · 과부하 역압(503) · 제로 트러스트 보안",
        "description": "캐싱 전략과 동등한 층위(L1~L6)에서 전 유즈케이스를 관통하는 성능·정합성·보안 정책 2개 슬라이스."
      }
    ],
    "slices": [
      {
        "id": "B1",
        "slug": "b1-webhook-ingestion-and-ledger",
        "viewpoint": "business",
        "order": 1,
        "title": "B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장",
        "subtitle": "HMAC-SHA256 멱등 수집 → Pub/Sub 내구 버퍼 → 정수 원화 차대변 균형 분개",
        "summary": "배달 플랫폼 3사 주문·취소 웹훅을 상수 시간 서명 검증과 복합 유니크 키로 중복 차단하고, 순수 함수형 정산 엔진이 계산한 차대변 균형 분개를 PostgreSQL 18 월별 파티션 원장과 일별 정산 투영·아웃박스에 단일 트랜잭션으로 기록한다.",
        "why": "배달 플랫폼 재전송으로 인한 중복 적재, 부동소수점 반올림 1원 오차, DB·WAS 장애 시 웹훅 유실을 원천 차단해야 한다.",
        "how_steps": [
          "WebhookSignatureVerificationFilter가 HMAC-SHA256 서명·5분 재전송 창·IP 속도 제한을 통과한 요청에 ROLE_WEBHOOK 권한을 부여한다.",
          "Pub/Sub 원시 버퍼 활성 시 엣지 원문 바이트를 토픽에 먼저 적재(202 Accepted)하고 BufferedWebhookConsumerService가 /internal/pubsub/webhooks/raw로 드레인한다.",
          "플랫폼별 정규화기(배민·쿠팡이츠·요기요)가 NormalizedDeliveryCommand로 변환하고 복합 유니크 키로 멱등 선차단한다.",
          "SettlementCalculationEngine이 정수 원화(MoneyKrw)와 만분율(BasisPoints)로 수수료·쿠폰·누진 로열티·부가가치세를 계산하고 SUM(DEBIT) == SUM(CREDIT)을 검증한다.",
          "TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 원장·일별 정산 투영·트랜잭션 아웃박스를 원자 커밋한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'"
        ],
        "limits": "상용 배달사 비공개 계약 인증 대신 external-simulator 컨테이너로 3사 전문을 재현한다.",
        "actors": [
          "delivery_platform_webhook",
          "pubsub_push_broker",
          "tenant_admin",
          "finance_viewer",
          "external_erp_simulator"
        ],
        "api_paths": [
          "/webhooks/{platform}/events",
          "/internal/pubsub/webhooks/raw"
        ],
        "tables": [
          "raw_delivery_events",
          "normalized_orders",
          "ledger_entries",
          "ledger_lines",
          "daily_store_settlements"
        ],
        "workflows": [],
        "frontend_routes": [
          "/",
          "/ledgers",
          "/labs/simulator"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java"
        ],
        "canonical_docs": [
          "docs/adr/0001-architecture-and-tech-stack.md",
          "docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
          "docs/anatomy/01_core_pure_domain_and_ddd.md"
        ],
        "formal_checks": [
          "Z3:royalty_tier_monotonicity_and_disjointness",
          "Z3:coupon_split_exact_10000_bps",
          "TLA+:PubSubOutboxVoucherProtocol.NoWebhookLoss",
          "ArchUnit:PureCoreZeroIoAndNoFloatingPointMoney"
        ],
        "book_references": [
          "On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 차대변 군 구조·역분개 불변식",
          "데이터 중심 애플리케이션 설계 (DDIA) — 멱등성·트랜잭션 아웃박스·파생 데이터",
          "Design Patterns for Cloud Native Applications — Ch.5 이벤트 주도 아키텍처(5.1.1 딱 한 번만 처리 · 5.5.7 Google Cloud Pub/Sub)"
        ],
        "mermaid_diagram": "flowchart LR\n  Platform[\"배달 플랫폼 3사 (ROLE_WEBHOOK)\"] -->|\"HMAC-SHA256\"| Edge[\"DeliveryWebhookController\"]\n  Edge -->|\"원시 바이트 선적재\"| PubSub[\"Google Cloud Pub/Sub\"]\n  PubSub -->|\"ROLE_PUBSUB_PUSH\"| Consumer[\"BufferedWebhookConsumerService\"]\n  Consumer -->|\"정규화 · 멱등 선차단\"| Engine[\"SettlementCalculationEngine (MoneyKrw)\"]\n  Engine -->|\"FORCE RLS 단일 트랜잭션\"| Pg[\"PostgreSQL 18 (ledger + projection + outbox)\"]",
        "path": "docs/specs/slices/b1-webhook-ingestion-and-ledger.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/b1-webhook-ingestion-and-ledger.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java",
            "basename": "DeliveryWebhookController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java",
            "basename": "PubSubWebhookPushController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java",
            "basename": "BufferedWebhookConsumerService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java",
            "basename": "DeliveryEventIngestionService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java",
            "basename": "SettlementCalculationEngine.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java",
            "basename": "TieredProgressiveRoyaltyStrategy.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java",
            "basename": "MoneyKrw.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/adr/0001-architecture-and-tech-stack.md",
            "basename": "0001-architecture-and-tech-stack.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0001-architecture-and-tech-stack.md"
          },
          {
            "path": "docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
            "basename": "0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md"
          },
          {
            "path": "docs/anatomy/01_core_pure_domain_and_ddd.md",
            "basename": "01_core_pure_domain_and_ddd.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/01_core_pure_domain_and_ddd.md"
          }
        ],
        "markdown": "# B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장\n\n<\!-- [왜] 배달 플랫폼 재전송으로 인한 중복 적재, 부동소수점 반올림 1원 오차, DB·WAS 장애 시 웹훅 유실을 원천 차단해야 한다. -->\n<\!-- [동작] 배달 플랫폼 3사 주문·취소 웹훅을 상수 시간 서명 검증과 복합 유니크 키로 중복 차단하고, 순수 함수형 정산 엔진이 계산한 차대변 균형 분개를 PostgreSQL 18 월별 파티션 원장과 일별 정산 투영·아웃박스에 단일 트랜잭션으로 기록한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 상용 배달사 비공개 계약 인증 대신 external-simulator 컨테이너로 3사 전문을 재현한다. -->\n\n> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 배달 플랫폼 3사 주문·취소 웹훅을 상수 시간 서명 검증과 복합 유니크 키로 중복 차단하고, 순수 함수형 정산 엔진이 계산한 차대변 균형 분개를 PostgreSQL 18 월별 파티션 원장과 일별 정산 투영·아웃박스에 단일 트랜잭션으로 기록한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Platform[\"배달 플랫폼 3사 (ROLE_WEBHOOK)\"] -->|\"HMAC-SHA256\"| Edge[\"DeliveryWebhookController\"]\n  Edge -->|\"원시 바이트 선적재\"| PubSub[\"Google Cloud Pub/Sub\"]\n  PubSub -->|\"ROLE_PUBSUB_PUSH\"| Consumer[\"BufferedWebhookConsumerService\"]\n  Consumer -->|\"정규화 · 멱등 선차단\"| Engine[\"SettlementCalculationEngine (MoneyKrw)\"]\n  Engine -->|\"FORCE RLS 단일 트랜잭션\"| Pg[\"PostgreSQL 18 (ledger + projection + outbox)\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 배달 플랫폼 재전송으로 인한 중복 적재, 부동소수점 반올림 1원 오차, DB·WAS 장애 시 웹훅 유실을 원천 차단해야 한다.\n- **동작 순서**:\n  1. WebhookSignatureVerificationFilter가 HMAC-SHA256 서명·5분 재전송 창·IP 속도 제한을 통과한 요청에 ROLE_WEBHOOK 권한을 부여한다.\n  2. Pub/Sub 원시 버퍼 활성 시 엣지 원문 바이트를 토픽에 먼저 적재(202 Accepted)하고 BufferedWebhookConsumerService가 /internal/pubsub/webhooks/raw로 드레인한다.\n  3. 플랫폼별 정규화기(배민·쿠팡이츠·요기요)가 NormalizedDeliveryCommand로 변환하고 복합 유니크 키로 멱등 선차단한다.\n  4. SettlementCalculationEngine이 정수 원화(MoneyKrw)와 만분율(BasisPoints)로 수수료·쿠폰·누진 로열티·부가가치세를 계산하고 SUM(DEBIT) == SUM(CREDIT)을 검증한다.\n  5. TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 원장·일별 정산 투영·트랜잭션 아웃박스를 원자 커밋한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한\n- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`DeliveryWebhookController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/DeliveryWebhookController.java`)\n- [`PubSubWebhookPushController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java`)\n- [`BufferedWebhookConsumerService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java`)\n- [`DeliveryEventIngestionService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java`)\n- [`SettlementCalculationEngine.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java`)\n- [`TieredProgressiveRoyaltyStrategy.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java`)\n- [`MoneyKrw.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/webhooks/{platform}/events`, `/internal/pubsub/webhooks/raw` |\n| **PostgreSQL 18 테이블** | `raw_delivery_events`, `normalized_orders`, `ledger_entries`, `ledger_lines`, `daily_store_settlements` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/`, `/ledgers`, `/labs/simulator` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:royalty_tier_monotonicity_and_disjointness`\n  - `Z3:coupon_split_exact_10000_bps`\n  - `TLA+:PubSubOutboxVoucherProtocol.NoWebhookLoss`\n  - `ArchUnit:PureCoreZeroIoAndNoFloatingPointMoney`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*SettlementEnginePropertyJqwikTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/adr/0001-architecture-and-tech-stack.md`](../../../docs/adr/0001-architecture-and-tech-stack.md)\n  - [`docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md`](../../../docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)\n  - [`docs/anatomy/01_core_pure_domain_and_ddd.md`](../../../docs/anatomy/01_core_pure_domain_and_ddd.md)\n- **1차 참고 도서 · 기준 원전**:\n  - On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 차대변 군 구조·역분개 불변식\n  - 데이터 중심 애플리케이션 설계 (DDIA) — 멱등성·트랜잭션 아웃박스·파생 데이터\n  - Design Patterns for Cloud Native Applications — Ch.5 이벤트 주도 아키텍처(5.1.1 딱 한 번만 처리 · 5.5.7 Google Cloud Pub/Sub)\n\n## 6. 적용 경계 및 한계\n\n- 상용 배달사 비공개 계약 인증 대신 external-simulator 컨테이너로 3사 전문을 재현한다."
      },
      {
        "id": "B2",
        "slug": "b2-orders-and-partial-refund",
        "viewpoint": "business",
        "order": 2,
        "title": "B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소",
        "subtitle": "누적 비례 안분(Cumulative Proration) 1원 잔차 소거 및 독립 환불 원장",
        "summary": "정규화된 주문을 키셋·필터로 조회하고, 다회 부분 환불이나 전체 취소 시 상품 우선·배달비 후순위 규칙과 누적 부가가치세 비례 안분으로 전액 환불 시 1원 잔차 없이 역분개를 생성한다.",
        "why": "건별 개별 반올림을 반복하면 다회 부분 환불 합계와 원래 부가가치세 사이에 1원~N원 잔차 오차가 누적되고 동시 환불 경합 시 초과 환불이 발생할 수 있다.",
        "how_steps": [
          "OrderController가 FINANACE_VIEWER 이상에게 주문 목록·상세를 제공하고, TENANT_ADMIN 이상에게 POST /api/v1/orders/{orderId}/partial-refund를 허용한다.",
          "OrderPartialRefundService가 주문 행 잠금과 멱등 키를 획득한 뒤 누적 기환불액과 요청액을 검증한다.",
          "PartialRefundCalculator가 누적 비례 차감(Cumulative Proration)으로 상품·배달비·공급가액·부가가치세를 정수 계산해 전액 환불 시 원래 세액과 정확히 일치시킨다.",
          "order_refund_events 또는 order_cancellation_events와 대응 역분개 원장·아웃박스를 원자 기록한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*'"
        ],
        "limits": "월말 주문의 익월 취소 시 누진 로열티 소급 재산정은 별도 수동 조정 전표로 처리한다.",
        "actors": [
          "tenant_admin",
          "finance_viewer",
          "super_admin"
        ],
        "api_paths": [
          "/api/v1/orders",
          "/api/v1/orders/{orderId}",
          "/api/v1/orders/{orderId}/partial-refund"
        ],
        "tables": [
          "normalized_orders",
          "order_refund_events",
          "order_cancellation_events",
          "ledger_entries",
          "ledger_lines"
        ],
        "workflows": [],
        "frontend_routes": [
          "/orders"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java",
          "backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java",
          "formal/tla/OrderRefundReconciliationPeriodProtocol.tla"
        ],
        "canonical_docs": [
          "docs/specs/ZERO_ONE_KRW_PROOF.md",
          "docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md"
        ],
        "formal_checks": [
          "jqwik:CumulativePartialRefundZeroResidual",
          "jqwik:ActionChainPartialRefundConservation",
          "TLA+:OrderRefundReconciliationPeriodProtocol.NoOverRefund",
          "TLA+:OrderRefundReconciliationPeriodProtocol.CancelledOrderZeroNet",
          "Z3:rbac_finance_viewer_write_blocked"
        ],
        "book_references": [
          "부가가치세법 · 기업회계기준 전문 — 과세·면세 안분 및 매출 에누리·환입 기준",
          "재경관리사 재무 · 세무회계 — 반품·취소 역분개 계정과목"
        ],
        "mermaid_diagram": "flowchart LR\n  Admin[\"TENANT_ADMIN\"] -->|\"POST partial-refund + Idempotency-Key\"| Ctrl[\"OrderController\"]\n  Ctrl --> Svc[\"OrderPartialRefundService (행 잠금)\"]\n  Svc --> Calc[\"PartialRefundCalculator (누적 비례 안분)\"]\n  Calc -->|\"0원 잔차 역분개\"| Pg[\"order_refund_events + ledger_entries/lines\"]",
        "path": "docs/specs/slices/b2-orders-and-partial-refund.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/b2-orders-and-partial-refund.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java",
            "basename": "OrderController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java",
            "basename": "OrderPartialRefundService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java",
            "basename": "PartialRefundCalculator.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java",
            "basename": "OrderQueryRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java",
            "basename": "OrderRefundQueryRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java"
          },
          {
            "path": "backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java",
            "basename": "ZeroOneKrwSetTheoreticProofTest.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java"
          },
          {
            "path": "formal/tla/OrderRefundReconciliationPeriodProtocol.tla",
            "basename": "OrderRefundReconciliationPeriodProtocol.tla",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/formal/tla/OrderRefundReconciliationPeriodProtocol.tla"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/specs/ZERO_ONE_KRW_PROOF.md",
            "basename": "ZERO_ONE_KRW_PROOF.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/ZERO_ONE_KRW_PROOF.md"
          },
          {
            "path": "docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md",
            "basename": "0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md"
          }
        ],
        "markdown": "# B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소\n\n<\!-- [왜] 건별 개별 반올림을 반복하면 다회 부분 환불 합계와 원래 부가가치세 사이에 1원~N원 잔차 오차가 누적되고 동시 환불 경합 시 초과 환불이 발생할 수 있다. -->\n<\!-- [동작] 정규화된 주문을 키셋·필터로 조회하고, 다회 부분 환불이나 전체 취소 시 상품 우선·배달비 후순위 규칙과 누적 부가가치세 비례 안분으로 전액 환불 시 1원 잔차 없이 역분개를 생성한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 월말 주문의 익월 취소 시 누진 로열티 소급 재산정은 별도 수동 조정 전표로 처리한다. -->\n\n> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 정규화된 주문을 키셋·필터로 조회하고, 다회 부분 환불이나 전체 취소 시 상품 우선·배달비 후순위 규칙과 누적 부가가치세 비례 안분으로 전액 환불 시 1원 잔차 없이 역분개를 생성한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Admin[\"TENANT_ADMIN\"] -->|\"POST partial-refund + Idempotency-Key\"| Ctrl[\"OrderController\"]\n  Ctrl --> Svc[\"OrderPartialRefundService (행 잠금)\"]\n  Svc --> Calc[\"PartialRefundCalculator (누적 비례 안분)\"]\n  Calc -->|\"0원 잔차 역분개\"| Pg[\"order_refund_events + ledger_entries/lines\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 건별 개별 반올림을 반복하면 다회 부분 환불 합계와 원래 부가가치세 사이에 1원~N원 잔차 오차가 누적되고 동시 환불 경합 시 초과 환불이 발생할 수 있다.\n- **동작 순서**:\n  1. OrderController가 FINANACE_VIEWER 이상에게 주문 목록·상세를 제공하고, TENANT_ADMIN 이상에게 POST /api/v1/orders/{orderId}/partial-refund를 허용한다.\n  2. OrderPartialRefundService가 주문 행 잠금과 멱등 키를 획득한 뒤 누적 기환불액과 요청액을 검증한다.\n  3. PartialRefundCalculator가 누적 비례 차감(Cumulative Proration)으로 상품·배달비·공급가액·부가가치세를 정수 계산해 전액 환불 시 원래 세액과 정확히 일치시킨다.\n  4. order_refund_events 또는 order_cancellation_events와 대응 역분개 원장·아웃박스를 원자 기록한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`OrderController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/api/OrderController.java`)\n- [`OrderPartialRefundService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java`)\n- [`PartialRefundCalculator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java`)\n- [`OrderQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java`)\n- [`OrderRefundQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundQueryRepository.java`)\n- [`ZeroOneKrwSetTheoreticProofTest.java`](../../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java) (`backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java`)\n- [`OrderRefundReconciliationPeriodProtocol.tla`](../../../formal/tla/OrderRefundReconciliationPeriodProtocol.tla) (`formal/tla/OrderRefundReconciliationPeriodProtocol.tla`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/orders`, `/api/v1/orders/{orderId}`, `/api/v1/orders/{orderId}/partial-refund` |\n| **PostgreSQL 18 테이블** | `normalized_orders`, `order_refund_events`, `order_cancellation_events`, `ledger_entries`, `ledger_lines` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/orders` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `jqwik:CumulativePartialRefundZeroResidual`\n  - `jqwik:ActionChainPartialRefundConservation`\n  - `TLA+:OrderRefundReconciliationPeriodProtocol.NoOverRefund`\n  - `TLA+:OrderRefundReconciliationPeriodProtocol.CancelledOrderZeroNet`\n  - `Z3:rbac_finance_viewer_write_blocked`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/specs/ZERO_ONE_KRW_PROOF.md`](../../../docs/specs/ZERO_ONE_KRW_PROOF.md)\n  - [`docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md`](../../../docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md)\n- **1차 참고 도서 · 기준 원전**:\n  - 부가가치세법 · 기업회계기준 전문 — 과세·면세 안분 및 매출 에누리·환입 기준\n  - 재경관리사 재무 · 세무회계 — 반품·취소 역분개 계정과목\n\n## 6. 적용 경계 및 한계\n\n- 월말 주문의 익월 취소 시 누진 로열티 소급 재산정은 별도 수동 조정 전표로 처리한다."
      },
      {
        "id": "B3",
        "slug": "b3-outbox-and-erp-voucher-dispatch",
        "viewpoint": "business",
        "order": 3,
        "title": "B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성",
        "subtitle": "FOR UPDATE SKIP LOCKED + 단일 비행 수렴 + Read-Before-Retry + 회로 차단기",
        "summary": "원장과 함께 커밋된 outbox_events를 트랜잭션 밖에서 Pub/Sub 및 외부 회계 ERP로 발행하고, 504 모호한 타임아웃 시 재시도 전 외부 선조회(GET)와 회로 차단기 유예로 중복 전표와 재시도 예산 소진을 차단한다.",
        "why": "외부 회계 ERP 지연이 DB 커넥션 풀을 잠그거나, 504 타임아웃 후 맹목 재시도가 이중 전표를 발행하는 사고를 구조적으로 방지해야 한다.",
        "how_steps": [
          "OutboxRelayWorker가 짧은 RLS 트랜잭션에서 FOR UPDATE SKIP LOCKED로 PENDING 배치를 90초 임대 선점한 뒤 트랜잭션 밖에서 발행한다.",
          "VoucherDispatchService가 동일 전표 동시 호출을 단일 비행(CompletableFuture)으로 수렴해 외부 POST 폭주를 1회로 압축한다.",
          "ErpVoucherGateway가 재시도 전 GET 선조회(Read-Before-Retry)로 이미 반영된 전표를 탐지해 중복 POST를 차단한다.",
          "Resilience4j 회로 차단기 OPEN·벌크헤드 포화 시 recordTransientDeferral/deferWithoutBudgetBurn으로 재시도 횟수를 소모하지 않고 DeferredVoucherRecoveryWorker가 HALF_OPEN 헬스 프로브 후 자동 복구한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*VoucherDispatchSafeguardTest*'",
          "python3 scripts/verify_tla_protocol.py --check"
        ],
        "limits": "단일 비행 락은 단일 JVM 범위이며, 다중 인스턴스 중복 방지는 DB SKIP LOCKED와 외부 ERP idempotencyKey·Read-Before-Retry에 의존한다.",
        "actors": [
          "pubsub_push_broker",
          "external_erp_simulator",
          "tenant_admin",
          "finance_viewer"
        ],
        "api_paths": [
          "/api/v1/vouchers",
          "/api/v1/vouchers/circuit-breaker",
          "/api/v1/vouchers/generate-daily-batch",
          "/api/v1/vouchers/replay-failed",
          "/api/v1/vouchers/{voucherId}/replay"
        ],
        "tables": [
          "outbox_events",
          "accounting_vouchers",
          "voucher_ledger_links"
        ],
        "workflows": [],
        "frontend_routes": [
          "/vouchers",
          "/labs/simulator"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java"
        ],
        "canonical_docs": [
          "docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md",
          "docs/runbooks/incident-response.md"
        ],
        "formal_checks": [
          "TLA+:PubSubOutboxVoucherProtocol.NoDuplicateErpVoucher",
          "TLA+:PubSubOutboxVoucherProtocol.TerminalMonotonicity",
          "jqwik:ActionChainVoucherAndOutboxStateMachine"
        ],
        "book_references": [
          "Cloud Native (보리스 숄 외) — 6.2 회복력 확인(재시도·서킷 브레이커·벌크헤드)",
          "Design Patterns for Cloud Native Applications — Ch.3 탄력적 연결성 · Ch.5 스토어 앤 포워드 패턴"
        ],
        "mermaid_diagram": "sequenceDiagram\n  participant Outbox as OutboxRelayWorker\n  participant Dispatch as VoucherDispatchService\n  participant ERP as external-simulator ERP\n  Outbox->>Dispatch: claimPendingBatch (SKIP LOCKED, TX 밖 발행)\n  Dispatch->>ERP: Read-Before-Retry GET /erp/vouchers?key=...\n  alt 미발행\n    Dispatch->>ERP: POST /erp/vouchers (Idempotency-Key)\n  end\n  ERP-->>Dispatch: 200 SENT or 503/504\n  Dispatch->>Outbox: SENT 확정 또는 예산 비소모 유예(Defer)",
        "path": "docs/specs/slices/b3-outbox-and-erp-voucher-dispatch.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/b3-outbox-and-erp-voucher-dispatch.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java",
            "basename": "VoucherController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java",
            "basename": "OutboxRelayWorker.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java",
            "basename": "OutboxMessage.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java",
            "basename": "VoucherDispatchService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java",
            "basename": "AccountingVoucher.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java",
            "basename": "ErpVoucherGateway.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java",
            "basename": "OutboxMessageRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md",
            "basename": "CONCURRENCY_AND_RECONCILIATION_REPORT.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md"
          },
          {
            "path": "docs/runbooks/incident-response.md",
            "basename": "incident-response.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/runbooks/incident-response.md"
          }
        ],
        "markdown": "# B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성\n\n<\!-- [왜] 외부 회계 ERP 지연이 DB 커넥션 풀을 잠그거나, 504 타임아웃 후 맹목 재시도가 이중 전표를 발행하는 사고를 구조적으로 방지해야 한다. -->\n<\!-- [동작] 원장과 함께 커밋된 outbox_events를 트랜잭션 밖에서 Pub/Sub 및 외부 회계 ERP로 발행하고, 504 모호한 타임아웃 시 재시도 전 외부 선조회(GET)와 회로 차단기 유예로 중복 전표와 재시도 예산 소진을 차단한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*VoucherDispatchSafeguardTest*', python3 scripts/verify_tla_protocol.py --check 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 단일 비행 락은 단일 JVM 범위이며, 다중 인스턴스 중복 방지는 DB SKIP LOCKED와 외부 ERP idempotencyKey·Read-Before-Retry에 의존한다. -->\n\n> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 원장과 함께 커밋된 outbox_events를 트랜잭션 밖에서 Pub/Sub 및 외부 회계 ERP로 발행하고, 504 모호한 타임아웃 시 재시도 전 외부 선조회(GET)와 회로 차단기 유예로 중복 전표와 재시도 예산 소진을 차단한다.\n\n## 1. 흐름 도식\n\n```mermaid\nsequenceDiagram\n  participant Outbox as OutboxRelayWorker\n  participant Dispatch as VoucherDispatchService\n  participant ERP as external-simulator ERP\n  Outbox->>Dispatch: claimPendingBatch (SKIP LOCKED, TX 밖 발행)\n  Dispatch->>ERP: Read-Before-Retry GET /erp/vouchers?key=...\n  alt 미발행\n    Dispatch->>ERP: POST /erp/vouchers (Idempotency-Key)\n  end\n  ERP-->>Dispatch: 200 SENT or 503/504\n  Dispatch->>Outbox: SENT 확정 또는 예산 비소모 유예(Defer)\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 외부 회계 ERP 지연이 DB 커넥션 풀을 잠그거나, 504 타임아웃 후 맹목 재시도가 이중 전표를 발행하는 사고를 구조적으로 방지해야 한다.\n- **동작 순서**:\n  1. OutboxRelayWorker가 짧은 RLS 트랜잭션에서 FOR UPDATE SKIP LOCKED로 PENDING 배치를 90초 임대 선점한 뒤 트랜잭션 밖에서 발행한다.\n  2. VoucherDispatchService가 동일 전표 동시 호출을 단일 비행(CompletableFuture)으로 수렴해 외부 POST 폭주를 1회로 압축한다.\n  3. ErpVoucherGateway가 재시도 전 GET 선조회(Read-Before-Retry)로 이미 반영된 전표를 탐지해 중복 POST를 차단한다.\n  4. Resilience4j 회로 차단기 OPEN·벌크헤드 포화 시 recordTransientDeferral/deferWithoutBudgetBurn으로 재시도 횟수를 소모하지 않고 DeferredVoucherRecoveryWorker가 HALF_OPEN 헬스 프로브 후 자동 복구한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)\n- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`VoucherController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/api/VoucherController.java`)\n- [`OutboxRelayWorker.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java`)\n- [`OutboxMessage.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java`)\n- [`VoucherDispatchService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java`)\n- [`AccountingVoucher.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/domain/AccountingVoucher.java`)\n- [`ErpVoucherGateway.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java`)\n- [`OutboxMessageRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/vouchers`, `/api/v1/vouchers/circuit-breaker`, `/api/v1/vouchers/generate-daily-batch`, `/api/v1/vouchers/replay-failed`, `/api/v1/vouchers/{voucherId}/replay` |\n| **PostgreSQL 18 테이블** | `outbox_events`, `accounting_vouchers`, `voucher_ledger_links` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/vouchers`, `/labs/simulator` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `TLA+:PubSubOutboxVoucherProtocol.NoDuplicateErpVoucher`\n  - `TLA+:PubSubOutboxVoucherProtocol.TerminalMonotonicity`\n  - `jqwik:ActionChainVoucherAndOutboxStateMachine`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*VoucherDispatchSafeguardTest*'\n  python3 scripts/verify_tla_protocol.py --check\n  ```\n- **연계 정본 문서**:\n  - [`docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md`](../../../docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md)\n  - [`docs/runbooks/incident-response.md`](../../../docs/runbooks/incident-response.md)\n- **1차 참고 도서 · 기준 원전**:\n  - Cloud Native (보리스 숄 외) — 6.2 회복력 확인(재시도·서킷 브레이커·벌크헤드)\n  - Design Patterns for Cloud Native Applications — Ch.3 탄력적 연결성 · Ch.5 스토어 앤 포워드 패턴\n\n## 6. 적용 경계 및 한계\n\n- 단일 비행 락은 단일 JVM 범위이며, 다중 인스턴스 중복 방지는 DB SKIP LOCKED와 외부 ERP idempotencyKey·Read-Before-Retry에 의존한다."
      },
      {
        "id": "B4",
        "slug": "b4-reconciliation-and-period-close",
        "viewpoint": "business",
        "order": 4,
        "title": "B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정",
        "subtitle": "REPEATABLE READ 4축 내부 대사 + 외부 정본 키 차집합 대사(MATCHED ⇔ P = L)",
        "summary": "플랫폼 주문·복식부기 원장·외부 회계 전표·일별 투영 4축을 REPEATABLE READ 스냅샷으로 비교하고, D+1 외부 정본 키 차집합으로 합계 상쇄 착시까지 검출한 뒤 2인 교차 승인으로 회계 기간을 마감한다.",
        "why": "총액 합계만 비교하면 +5,000원 누락과 -5,000원 과다 계상이 상쇄되어 0원 일치로 오판하는 R3 착시가 발생하며, 마감된 기간의 소급 변조를 차단해야 한다.",
        "how_steps": [
          "ReconciliationService가 REPEATABLE READ 스냅샷 안에서 5분 유예 경계를 적용해 내부 4축(주문·원장·전표·투영) 대사를 수행한다.",
          "ExternalReconciliationEvaluator가 외부 정본 집합 P와 내부 원장 집합 L의 키 단위 대칭 차집합을 계산해 웹훅 무음 유실(R1)·ERP 고아/삭제(R2)·합계 상쇄 오류(R3)를 검출한다.",
          "AccountingPeriodService가 AccountingPeriodRules로 마감일 단조 전진·재개방 후퇴·2인 교차 승인(Maker-Checker) 자격을 검증해 accounting_periods를 잠근다.",
          "마감 기간 정정은 원장 수정 대신 ManualAdjustmentService의 10조 원 상한 검증을 거친 명시적 ADJUSTMENT 분개로만 허용한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*'"
        ],
        "limits": "외부 정본 대사는 배달사/ERP 정산 파일 도착 시점(D+1) 이후 확정되며 실시간 1계층 대사는 5분 진행 중 유예를 둔다.",
        "actors": [
          "tenant_admin",
          "super_admin",
          "finance_viewer",
          "external_erp_simulator"
        ],
        "api_paths": [
          "/api/v1/reconciliations",
          "/api/v1/reconciliations/external-history",
          "/api/v1/reconciliations/run",
          "/api/v1/reconciliations/verify-external",
          "/api/v1/accounting/adjustments",
          "/api/v1/accounting/periods",
          "/api/v1/accounting/periods/close",
          "/api/v1/accounting/periods/reopen"
        ],
        "tables": [
          "reconciliation_runs",
          "external_reconciliation_diffs",
          "accounting_periods",
          "daily_store_settlements"
        ],
        "workflows": [],
        "frontend_routes": [
          "/reconciliation"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java",
          "formal/tla/OrderRefundReconciliationPeriodProtocol.tla"
        ],
        "canonical_docs": [
          "docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
          "docs/specs/ZERO_ONE_KRW_PROOF.md"
        ],
        "formal_checks": [
          "Z3:accounting_period_close_reopen_monotonicity",
          "TLA+:PubSubOutboxVoucherProtocol.ClosedPeriodProtectsMutation",
          "TLA+:OrderRefundReconciliationPeriodProtocol.TwoPersonApprovalEnforced",
          "TLA+:OrderRefundReconciliationPeriodProtocol.MatchedIffExactExternalEquality",
          "TLA+:OrderRefundReconciliationPeriodProtocol.ClosedPeriodImmutability",
          "jqwik:SetTheoreticMatchedIffExactMapEquality"
        ],
        "book_references": [
          "데이터 분석을 위한 SQL 레시피 — 20강 여러 개의 데이터셋 비교하기(데이터 차이 추출)",
          "On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 원장 균형과 보정 전표",
          "데이터 중심 애플리케이션 설계 (DDIA) — Ch.7 스냅샷 격리(REPEATABLE READ)"
        ],
        "mermaid_diagram": "flowchart LR\n  Snap[\"REPEATABLE READ 스냅샷\"] --> T1[\"1계층 4축 대사 (주문·원장·전표·투영)\"]\n  Ext[\"외부 정본 (P)\"] --> T2[\"2계층 키 차집합 대사 (P = L)\"]\n  T1 --> Close[\"AccountingPeriodService (2인 교차 승인 마감)\"]\n  T2 --> Close\n  Close -->|\"마감 후 보정\"| Adj[\"ManualAdjustmentService (ADJUSTMENT 분개)\"]",
        "path": "docs/specs/slices/b4-reconciliation-and-period-close.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/b4-reconciliation-and-period-close.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java",
            "basename": "ReconciliationController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
            "basename": "ReconciliationService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java",
            "basename": "ExternalReconciliationEvaluator.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java",
            "basename": "ReconciliationAggregationRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java",
            "basename": "AccountingController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java",
            "basename": "AccountingPeriodService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java",
            "basename": "AccountingPeriodRules.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java",
            "basename": "ManualAdjustmentService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java"
          },
          {
            "path": "formal/tla/OrderRefundReconciliationPeriodProtocol.tla",
            "basename": "OrderRefundReconciliationPeriodProtocol.tla",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/formal/tla/OrderRefundReconciliationPeriodProtocol.tla"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
            "basename": "0004-two-tier-external-ground-truth-reconciliation.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0004-two-tier-external-ground-truth-reconciliation.md"
          },
          {
            "path": "docs/specs/ZERO_ONE_KRW_PROOF.md",
            "basename": "ZERO_ONE_KRW_PROOF.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/ZERO_ONE_KRW_PROOF.md"
          }
        ],
        "markdown": "# B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정\n\n<\!-- [왜] 총액 합계만 비교하면 +5,000원 누락과 -5,000원 과다 계상이 상쇄되어 0원 일치로 오판하는 R3 착시가 발생하며, 마감된 기간의 소급 변조를 차단해야 한다. -->\n<\!-- [동작] 플랫폼 주문·복식부기 원장·외부 회계 전표·일별 투영 4축을 REPEATABLE READ 스냅샷으로 비교하고, D+1 외부 정본 키 차집합으로 합계 상쇄 착시까지 검출한 뒤 2인 교차 승인으로 회계 기간을 마감한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 외부 정본 대사는 배달사/ERP 정산 파일 도착 시점(D+1) 이후 확정되며 실시간 1계층 대사는 5분 진행 중 유예를 둔다. -->\n\n> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 플랫폼 주문·복식부기 원장·외부 회계 전표·일별 투영 4축을 REPEATABLE READ 스냅샷으로 비교하고, D+1 외부 정본 키 차집합으로 합계 상쇄 착시까지 검출한 뒤 2인 교차 승인으로 회계 기간을 마감한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Snap[\"REPEATABLE READ 스냅샷\"] --> T1[\"1계층 4축 대사 (주문·원장·전표·투영)\"]\n  Ext[\"외부 정본 (P)\"] --> T2[\"2계층 키 차집합 대사 (P = L)\"]\n  T1 --> Close[\"AccountingPeriodService (2인 교차 승인 마감)\"]\n  T2 --> Close\n  Close -->|\"마감 후 보정\"| Adj[\"ManualAdjustmentService (ADJUSTMENT 분개)\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 총액 합계만 비교하면 +5,000원 누락과 -5,000원 과다 계상이 상쇄되어 0원 일치로 오판하는 R3 착시가 발생하며, 마감된 기간의 소급 변조를 차단해야 한다.\n- **동작 순서**:\n  1. ReconciliationService가 REPEATABLE READ 스냅샷 안에서 5분 유예 경계를 적용해 내부 4축(주문·원장·전표·투영) 대사를 수행한다.\n  2. ExternalReconciliationEvaluator가 외부 정본 집합 P와 내부 원장 집합 L의 키 단위 대칭 차집합을 계산해 웹훅 무음 유실(R1)·ERP 고아/삭제(R2)·합계 상쇄 오류(R3)를 검출한다.\n  3. AccountingPeriodService가 AccountingPeriodRules로 마감일 단조 전진·재개방 후퇴·2인 교차 승인(Maker-Checker) 자격을 검증해 accounting_periods를 잠근다.\n  4. 마감 기간 정정은 원장 수정 대신 ManualAdjustmentService의 10조 원 상한 검증을 거친 명시적 ADJUSTMENT 분개로만 허용한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`ReconciliationController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/ReconciliationController.java`)\n- [`ReconciliationService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java`)\n- [`ExternalReconciliationEvaluator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java`)\n- [`ReconciliationAggregationRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java`)\n- [`AccountingController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java`)\n- [`AccountingPeriodService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java`)\n- [`AccountingPeriodRules.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/AccountingPeriodRules.java`)\n- [`ManualAdjustmentService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/ManualAdjustmentService.java`)\n- [`OrderRefundReconciliationPeriodProtocol.tla`](../../../formal/tla/OrderRefundReconciliationPeriodProtocol.tla) (`formal/tla/OrderRefundReconciliationPeriodProtocol.tla`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/reconciliations`, `/api/v1/reconciliations/external-history`, `/api/v1/reconciliations/run`, `/api/v1/reconciliations/verify-external`, `/api/v1/accounting/adjustments`, `/api/v1/accounting/periods`, `/api/v1/accounting/periods/close`, `/api/v1/accounting/periods/reopen` |\n| **PostgreSQL 18 테이블** | `reconciliation_runs`, `external_reconciliation_diffs`, `accounting_periods`, `daily_store_settlements` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/reconciliation` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:accounting_period_close_reopen_monotonicity`\n  - `TLA+:PubSubOutboxVoucherProtocol.ClosedPeriodProtectsMutation`\n  - `TLA+:OrderRefundReconciliationPeriodProtocol.TwoPersonApprovalEnforced`\n  - `TLA+:OrderRefundReconciliationPeriodProtocol.MatchedIffExactExternalEquality`\n  - `TLA+:OrderRefundReconciliationPeriodProtocol.ClosedPeriodImmutability`\n  - `jqwik:SetTheoreticMatchedIffExactMapEquality`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/adr/0004-two-tier-external-ground-truth-reconciliation.md`](../../../docs/adr/0004-two-tier-external-ground-truth-reconciliation.md)\n  - [`docs/specs/ZERO_ONE_KRW_PROOF.md`](../../../docs/specs/ZERO_ONE_KRW_PROOF.md)\n- **1차 참고 도서 · 기준 원전**:\n  - 데이터 분석을 위한 SQL 레시피 — 20강 여러 개의 데이터셋 비교하기(데이터 차이 추출)\n  - On Double-Entry Bookkeeping: A Mathematical Treatment (2014) — 원장 균형과 보정 전표\n  - 데이터 중심 애플리케이션 설계 (DDIA) — Ch.7 스냅샷 격리(REPEATABLE READ)\n\n## 6. 적용 경계 및 한계\n\n- 외부 정본 대사는 배달사/ERP 정산 파일 도착 시점(D+1) 이후 확정되며 실시간 1계층 대사는 5분 진행 중 유예를 둔다."
      },
      {
        "id": "B5",
        "slug": "b5-tenant-rules-compliance-and-offboarding",
        "viewpoint": "business",
        "order": 5,
        "title": "B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩",
        "subtitle": "고객사 수명주기, 버전 관리 정산 규칙, 개인정보 보호 접속기록 점검, 즉시 파기·캐시 퇴출",
        "summary": "SUPER_ADMIN 온보딩으로 고객사·점포·관리자를 생성하고, 버전 관리 정산 규칙·AES-256-GCM 웹훅 비밀키·UI 프로필·개인정보 보호법 접속기록 월간 점검·테넌트 이식 내보내기·해지 오프보딩을 관리한다.",
        "why": "B2B SaaS 환경에서 고객사별 계약 규칙 변경 이력을 보존하고, 개인정보 보호법·클라우드컴퓨팅법의 접속기록 점검·데이터 이식·즉시 파기 의무를 코드로 충족해야 한다.",
        "how_steps": [
          "AdminController가 SUPER_ADMIN 전용 테넌트 온보딩과 TENANT_ADMIN 점포·사용자·웹훅 비밀키 회전·UI 프로필 설정을 제공한다.",
          "TenantRuleController가 버전별 정산 규칙(SettlementRuleSpec) 미리보기와 신규 불변 버전 발행을 처리한다.",
          "AdminComplianceController가 개인정보 접속기록 조회·이상행위 5종 탐지·월간 점검 서명·CSV 내보내기·사용량 계량·테넌트 이식·오프보딩 파기를 수행한다.",
          "오프보딩 시 TenantComplianceService가 개인정보 비식별 파기와 동시에 BEFORE_COMMIT 캐시 에포크 증가 및 AFTER_COMMIT 즉시 퇴출을 트리거한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ComplianceHardeningIntegrationTest*'",
          "python3 scripts/verify_formal_invariants_z3.py --check"
        ],
        "limits": "상용 고객사 전환 시 자동 주기 키 회전(KMS)과 별도 공용 도메인 연결이 추가로 필요하다.",
        "actors": [
          "super_admin",
          "tenant_admin",
          "finance_viewer",
          "public_and_ops_automation"
        ],
        "api_paths": [
          "/api/v1/admin/tenants/onboard",
          "/api/v1/admin/stores",
          "/api/v1/admin/stores/{storeId}",
          "/api/v1/admin/users",
          "/api/v1/admin/users/{userId}",
          "/api/v1/admin/users/{userId}/unlock",
          "/api/v1/admin/users/{userId}/reset-mfa",
          "/api/v1/admin/ui-profile",
          "/api/v1/admin/webhook-secrets",
          "/api/v1/admin/webhook-secrets/rotate",
          "/api/v1/admin/ops/status",
          "/api/v1/admin/audit-logs",
          "/api/v1/admin/audit-logs/summary",
          "/api/v1/admin/audit-logs/inspections",
          "/api/v1/admin/audit-logs/export.csv",
          "/api/v1/admin/compliance/usage-meter",
          "/api/v1/admin/compliance/tenant-export",
          "/api/v1/admin/compliance/offboard",
          "/api/v1/admin/maintenance/retention",
          "/api/v1/rules",
          "/api/v1/rules/effective",
          "/api/v1/rules/preview",
          "/api/v1/public/tenants/{tenantCode}"
        ],
        "tables": [
          "tenants",
          "users",
          "stores",
          "tenant_settlement_rules",
          "tenant_webhook_secrets",
          "tenant_ui_profiles",
          "security_audit_logs"
        ],
        "workflows": [],
        "frontend_routes": [
          "/admin",
          "/rules",
          "/tenants/[tenantCode]"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java"
        ],
        "canonical_docs": [
          "docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md",
          "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
          "docs/anatomy/03_security_compliance_ab_and_tenancy.md"
        ],
        "formal_checks": [
          "Z3:rbac_super_admin_exclusive_onboard",
          "Z3:rbac_admin_routes_deny_anonymous_and_viewer",
          "Z3:royalty_tier_monotonicity_and_disjointness"
        ],
        "book_references": [
          "Building Secure and Reliable Systems — 최소 권한·테넌트 격리·감사 로깅",
          "Cloud Native (보리스 숄 외) — 6.3 보안 강화(계정·테넌트 분리, RBAC, 비밀정보 저장)"
        ],
        "mermaid_diagram": "flowchart LR\n  SA[\"SUPER_ADMIN\"] -->|\"온보딩\"| Onb[\"TenantOnboardingService\"]\n  Onb --> TA[\"TENANT_ADMIN\"]\n  TA --> Rules[\"TenantRuleController (버전 불변 규칙)\"]\n  TA --> Audit[\"AdminComplianceController (접속기록·이식·오프보딩)\"]\n  Audit -->|\"해지 시\"| Evict[\"비식별 파기 + 캐시 에포크 즉시 퇴출\"]",
        "path": "docs/specs/slices/b5-tenant-rules-compliance-and-offboarding.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/b5-tenant-rules-compliance-and-offboarding.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java",
            "basename": "AdminController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java",
            "basename": "AdminComplianceController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java",
            "basename": "TenantOnboardingService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java",
            "basename": "TenantComplianceService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java",
            "basename": "TenantRuleController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java",
            "basename": "SettlementRuleSpec.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java",
            "basename": "MaintenanceController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java",
            "basename": "SecurityAuditAnomalyAnalyzer.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md",
            "basename": "SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md"
          },
          {
            "path": "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "basename": "0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md"
          },
          {
            "path": "docs/anatomy/03_security_compliance_ab_and_tenancy.md",
            "basename": "03_security_compliance_ab_and_tenancy.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/03_security_compliance_ab_and_tenancy.md"
          }
        ],
        "markdown": "# B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩\n\n<\!-- [왜] B2B SaaS 환경에서 고객사별 계약 규칙 변경 이력을 보존하고, 개인정보 보호법·클라우드컴퓨팅법의 접속기록 점검·데이터 이식·즉시 파기 의무를 코드로 충족해야 한다. -->\n<\!-- [동작] SUPER_ADMIN 온보딩으로 고객사·점포·관리자를 생성하고, 버전 관리 정산 규칙·AES-256-GCM 웹훅 비밀키·UI 프로필·개인정보 보호법 접속기록 월간 점검·테넌트 이식 내보내기·해지 오프보딩을 관리한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ComplianceHardeningIntegrationTest*', python3 scripts/verify_formal_invariants_z3.py --check 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 상용 고객사 전환 시 자동 주기 키 회전(KMS)과 별도 공용 도메인 연결이 추가로 필요하다. -->\n\n> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: SUPER_ADMIN 온보딩으로 고객사·점포·관리자를 생성하고, 버전 관리 정산 규칙·AES-256-GCM 웹훅 비밀키·UI 프로필·개인정보 보호법 접속기록 월간 점검·테넌트 이식 내보내기·해지 오프보딩을 관리한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  SA[\"SUPER_ADMIN\"] -->|\"온보딩\"| Onb[\"TenantOnboardingService\"]\n  Onb --> TA[\"TENANT_ADMIN\"]\n  TA --> Rules[\"TenantRuleController (버전 불변 규칙)\"]\n  TA --> Audit[\"AdminComplianceController (접속기록·이식·오프보딩)\"]\n  Audit -->|\"해지 시\"| Evict[\"비식별 파기 + 캐시 에포크 즉시 퇴출\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: B2B SaaS 환경에서 고객사별 계약 규칙 변경 이력을 보존하고, 개인정보 보호법·클라우드컴퓨팅법의 접속기록 점검·데이터 이식·즉시 파기 의무를 코드로 충족해야 한다.\n- **동작 순서**:\n  1. AdminController가 SUPER_ADMIN 전용 테넌트 온보딩과 TENANT_ADMIN 점포·사용자·웹훅 비밀키 회전·UI 프로필 설정을 제공한다.\n  2. TenantRuleController가 버전별 정산 규칙(SettlementRuleSpec) 미리보기와 신규 불변 버전 발행을 처리한다.\n  3. AdminComplianceController가 개인정보 접속기록 조회·이상행위 5종 탐지·월간 점검 서명·CSV 내보내기·사용량 계량·테넌트 이식·오프보딩 파기를 수행한다.\n  4. 오프보딩 시 TenantComplianceService가 개인정보 비식별 파기와 동시에 BEFORE_COMMIT 캐시 에포크 증가 및 AFTER_COMMIT 즉시 퇴출을 트리거한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`AdminController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java`)\n- [`AdminComplianceController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java`)\n- [`TenantOnboardingService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java`)\n- [`TenantComplianceService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java`)\n- [`TenantRuleController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java`)\n- [`SettlementRuleSpec.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java`)\n- [`MaintenanceController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java`)\n- [`SecurityAuditAnomalyAnalyzer.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/admin/tenants/onboard`, `/api/v1/admin/stores`, `/api/v1/admin/stores/{storeId}`, `/api/v1/admin/users`, `/api/v1/admin/users/{userId}`, `/api/v1/admin/users/{userId}/unlock`, `/api/v1/admin/users/{userId}/reset-mfa`, `/api/v1/admin/ui-profile`, `/api/v1/admin/webhook-secrets`, `/api/v1/admin/webhook-secrets/rotate`, `/api/v1/admin/ops/status`, `/api/v1/admin/audit-logs`, `/api/v1/admin/audit-logs/summary`, `/api/v1/admin/audit-logs/inspections`, `/api/v1/admin/audit-logs/export.csv`, `/api/v1/admin/compliance/usage-meter`, `/api/v1/admin/compliance/tenant-export`, `/api/v1/admin/compliance/offboard`, `/api/v1/admin/maintenance/retention`, `/api/v1/rules`, `/api/v1/rules/effective`, `/api/v1/rules/preview`, `/api/v1/public/tenants/{tenantCode}` |\n| **PostgreSQL 18 테이블** | `tenants`, `users`, `stores`, `tenant_settlement_rules`, `tenant_webhook_secrets`, `tenant_ui_profiles`, `security_audit_logs` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/admin`, `/rules`, `/tenants/[tenantCode]` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:rbac_super_admin_exclusive_onboard`\n  - `Z3:rbac_admin_routes_deny_anonymous_and_viewer`\n  - `Z3:royalty_tier_monotonicity_and_disjointness`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ComplianceHardeningIntegrationTest*'\n  python3 scripts/verify_formal_invariants_z3.py --check\n  ```\n- **연계 정본 문서**:\n  - [`docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`](../../../docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)\n  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)\n  - [`docs/anatomy/03_security_compliance_ab_and_tenancy.md`](../../../docs/anatomy/03_security_compliance_ab_and_tenancy.md)\n- **1차 참고 도서 · 기준 원전**:\n  - Building Secure and Reliable Systems — 최소 권한·테넌트 격리·감사 로깅\n  - Cloud Native (보리스 숄 외) — 6.3 보안 강화(계정·테넌트 분리, RBAC, 비밀정보 저장)\n\n## 6. 적용 경계 및 한계\n\n- 상용 고객사 전환 시 자동 주기 키 회전(KMS)과 별도 공용 도메인 연결이 추가로 필요하다."
      },
      {
        "id": "R1",
        "slug": "r1-spring-request-security-and-tx-lifecycle",
        "viewpoint": "runtime_data",
        "order": 6,
        "title": "R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기",
        "subtitle": "HTTP 진입 → @Order(0)~(3) SecurityFilterChain → TenantTransactionExecutor → GlobalExceptionHandler",
        "summary": "외부 HTTP 요청이 Spring Security 4개 필터 체인, 경로 정규화·속도 제한·실시간 JWT 검증 필터, 행 수준 보안 트랜잭션 실행기, 표준 Problem Details(RFC 9457) 예외 처리기를 통과하는 전 과정을 정리한다.",
        "why": "웹훅(HMAC), Pub/Sub 푸시(OIDC), OpenAPI 문서, 콘솔 API(RS256 JWT)가 단일 필터 체인에 섞이면 인증 우회나 보안 헤더 누락이 발생하므로 진입 수명주기를 1장으로 고정해야 한다.",
        "how_steps": [
          "Order(0) /internal/pubsub/** (PubSubPushAuthenticationFilter), Order(1) /webhooks/** (ApiRateLimitFilter + WebhookSignatureVerificationFilter), Order(2) /v3/api-docs/**, Order(3) /api/v1/** (RS256 JWT + JwtTenantContextFilter)가 경로별 무상태 인증을 강제한다.",
          "JwtTenantContextFilter와 AccessTokenPrincipalVerifier가 sid·pwd_ver·테넌트 활성 상태를 0ms 수준으로 재검증해 탈취·로그아웃 토큰을 즉시 차단한다.",
          "컨트롤러가 @PreAuthorize 역할 검사를 통과한 뒤 응용 서비스로 위임하고, TenantTransactionExecutor가 트랜잭션마다 set_config('app.current_tenant_id', ?, true)를 주입한다.",
          "GlobalExceptionHandler가 도메인 예외·DB 포화(503 Retry-After: 2)·속도 제한(429)을 RFC 9457 Problem Details와 no-store 기본 보안 헤더로 변환한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*M2SecurityAndRulesIntegrationTest*'",
          "python3 scripts/verify_formal_invariants_z3.py --check"
        ],
        "limits": "Spring MVC 서블릿 스택 + Java 25 가상 스레드 기준이며 WebFlux 반응형 파이프라인은 사용하지 않는다.",
        "actors": [
          "super_admin",
          "tenant_admin",
          "finance_viewer",
          "delivery_platform_webhook",
          "pubsub_push_broker"
        ],
        "api_paths": [
          "/api/v1/auth/login",
          "/api/v1/auth/refresh",
          "/api/v1/auth/logout",
          "/api/v1/auth/logout-all",
          "/api/v1/auth/me",
          "/api/v1/auth/change-password",
          "/api/v1/auth/mfa/totp/setup",
          "/api/v1/auth/mfa/totp/verify",
          "/api/v1/auth/mfa/totp/disable",
          "/api/v1/auth/sessions",
          "/api/v1/auth/sessions/{familyId}",
          "/api/v1/capabilities",
          "/api/v1/capabilities/preview-probe",
          "/.well-known/jwks.json",
          "/.well-known/security.txt"
        ],
        "tables": [
          "users",
          "refresh_tokens",
          "tenants",
          "security_audit_logs"
        ],
        "workflows": [],
        "frontend_routes": [
          "/login"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java"
        ],
        "canonical_docs": [
          "docs/adr/0003-http-rfc-and-rest-api-design.md",
          "docs/adr/0008-ddd-and-bulletproof-react-structure.md",
          "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md"
        ],
        "formal_checks": [
          "Z3:rbac_all_protected_endpoints_authenticated",
          "Z3:rbac_chain_isolation_webhook_and_pubsub",
          "ArchUnit:DddFourLayerDependencyRules"
        ],
        "book_references": [
          "토비의 스프링 1·2 — 서블릿 필터·의존성 주입·선언적 트랜잭션 추상화 경계",
          "Java Persistence with Spring Data and Hibernate — 영속성 컨텍스트와 트랜잭션 경계"
        ],
        "mermaid_diagram": "flowchart TD\n  Req[\"HTTP 요청\"] --> C0{\"Order(0) /internal/pubsub/**\"}\n  C0 -->|\"아니오\"| C1{\"Order(1) /webhooks/**\"}\n  C1 -->|\"아니오\"| C2{\"Order(2) /v3/api-docs/**\"}\n  C2 -->|\"아니오\"| C3[\"Order(3) /api/v1/** (RateLimit -> RS256 JWT -> JwtTenantContextFilter)\"]\n  C3 --> Pre[\"@PreAuthorize 역할 검사\"]\n  Pre --> Tx[\"TenantTransactionExecutor (set_config RLS + TX)\"]\n  Tx --> Resp[\"응답 + no-store/HSTS/COOP/CORP + RFC 9457 예외 매핑\"]",
        "path": "docs/specs/slices/r1-spring-request-security-and-tx-lifecycle.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/r1-spring-request-security-and-tx-lifecycle.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java",
            "basename": "SecurityConfig.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java",
            "basename": "GlobalExceptionHandler.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java",
            "basename": "ApiRateLimitFilter.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java",
            "basename": "JwtTenantContextFilter.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java",
            "basename": "WebhookSignatureVerificationFilter.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java",
            "basename": "PubSubPushAuthenticationFilter.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java",
            "basename": "AuthService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java",
            "basename": "AuthController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java",
            "basename": "TenantTransactionExecutor.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/adr/0003-http-rfc-and-rest-api-design.md",
            "basename": "0003-http-rfc-and-rest-api-design.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0003-http-rfc-and-rest-api-design.md"
          },
          {
            "path": "docs/adr/0008-ddd-and-bulletproof-react-structure.md",
            "basename": "0008-ddd-and-bulletproof-react-structure.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0008-ddd-and-bulletproof-react-structure.md"
          },
          {
            "path": "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "basename": "0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md"
          }
        ],
        "markdown": "# R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기\n\n<\!-- [왜] 웹훅(HMAC), Pub/Sub 푸시(OIDC), OpenAPI 문서, 콘솔 API(RS256 JWT)가 단일 필터 체인에 섞이면 인증 우회나 보안 헤더 누락이 발생하므로 진입 수명주기를 1장으로 고정해야 한다. -->\n<\!-- [동작] 외부 HTTP 요청이 Spring Security 4개 필터 체인, 경로 정규화·속도 제한·실시간 JWT 검증 필터, 행 수준 보안 트랜잭션 실행기, 표준 Problem Details(RFC 9457) 예외 처리기를 통과하는 전 과정을 정리한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*M2SecurityAndRulesIntegrationTest*', python3 scripts/verify_formal_invariants_z3.py --check 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] Spring MVC 서블릿 스택 + Java 25 가상 스레드 기준이며 WebFlux 반응형 파이프라인은 사용하지 않는다. -->\n\n> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 외부 HTTP 요청이 Spring Security 4개 필터 체인, 경로 정규화·속도 제한·실시간 JWT 검증 필터, 행 수준 보안 트랜잭션 실행기, 표준 Problem Details(RFC 9457) 예외 처리기를 통과하는 전 과정을 정리한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart TD\n  Req[\"HTTP 요청\"] --> C0{\"Order(0) /internal/pubsub/**\"}\n  C0 -->|\"아니오\"| C1{\"Order(1) /webhooks/**\"}\n  C1 -->|\"아니오\"| C2{\"Order(2) /v3/api-docs/**\"}\n  C2 -->|\"아니오\"| C3[\"Order(3) /api/v1/** (RateLimit -> RS256 JWT -> JwtTenantContextFilter)\"]\n  C3 --> Pre[\"@PreAuthorize 역할 검사\"]\n  Pre --> Tx[\"TenantTransactionExecutor (set_config RLS + TX)\"]\n  Tx --> Resp[\"응답 + no-store/HSTS/COOP/CORP + RFC 9457 예외 매핑\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 웹훅(HMAC), Pub/Sub 푸시(OIDC), OpenAPI 문서, 콘솔 API(RS256 JWT)가 단일 필터 체인에 섞이면 인증 우회나 보안 헤더 누락이 발생하므로 진입 수명주기를 1장으로 고정해야 한다.\n- **동작 순서**:\n  1. Order(0) /internal/pubsub/** (PubSubPushAuthenticationFilter), Order(1) /webhooks/** (ApiRateLimitFilter + WebhookSignatureVerificationFilter), Order(2) /v3/api-docs/**, Order(3) /api/v1/** (RS256 JWT + JwtTenantContextFilter)가 경로별 무상태 인증을 강제한다.\n  2. JwtTenantContextFilter와 AccessTokenPrincipalVerifier가 sid·pwd_ver·테넌트 활성 상태를 0ms 수준으로 재검증해 탈취·로그아웃 토큰을 즉시 차단한다.\n  3. 컨트롤러가 @PreAuthorize 역할 검사를 통과한 뒤 응용 서비스로 위임하고, TenantTransactionExecutor가 트랜잭션마다 set_config('app.current_tenant_id', ?, true)를 주입한다.\n  4. GlobalExceptionHandler가 도메인 예외·DB 포화(503 Retry-After: 2)·속도 제한(429)을 RFC 9457 Problem Details와 no-store 기본 보안 헤더로 변환한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한\n- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`SecurityConfig.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java`)\n- [`GlobalExceptionHandler.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java`)\n- [`ApiRateLimitFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java`)\n- [`JwtTenantContextFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java`)\n- [`WebhookSignatureVerificationFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java`)\n- [`PubSubPushAuthenticationFilter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java`)\n- [`AuthService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java`)\n- [`AuthController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java`)\n- [`TenantTransactionExecutor.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/auth/login`, `/api/v1/auth/refresh`, `/api/v1/auth/logout`, `/api/v1/auth/logout-all`, `/api/v1/auth/me`, `/api/v1/auth/change-password`, `/api/v1/auth/mfa/totp/setup`, `/api/v1/auth/mfa/totp/verify`, `/api/v1/auth/mfa/totp/disable`, `/api/v1/auth/sessions`, `/api/v1/auth/sessions/{familyId}`, `/api/v1/capabilities`, `/api/v1/capabilities/preview-probe`, `/.well-known/jwks.json`, `/.well-known/security.txt` |\n| **PostgreSQL 18 테이블** | `users`, `refresh_tokens`, `tenants`, `security_audit_logs` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/login` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:rbac_all_protected_endpoints_authenticated`\n  - `Z3:rbac_chain_isolation_webhook_and_pubsub`\n  - `ArchUnit:DddFourLayerDependencyRules`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*M2SecurityAndRulesIntegrationTest*'\n  python3 scripts/verify_formal_invariants_z3.py --check\n  ```\n- **연계 정본 문서**:\n  - [`docs/adr/0003-http-rfc-and-rest-api-design.md`](../../../docs/adr/0003-http-rfc-and-rest-api-design.md)\n  - [`docs/adr/0008-ddd-and-bulletproof-react-structure.md`](../../../docs/adr/0008-ddd-and-bulletproof-react-structure.md)\n  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)\n- **1차 참고 도서 · 기준 원전**:\n  - 토비의 스프링 1·2 — 서블릿 필터·의존성 주입·선언적 트랜잭션 추상화 경계\n  - Java Persistence with Spring Data and Hibernate — 영속성 컨텍스트와 트랜잭션 경계\n\n## 6. 적용 경계 및 한계\n\n- Spring MVC 서블릿 스택 + Java 25 가상 스레드 기준이며 WebFlux 반응형 파이프라인은 사용하지 않는다."
      },
      {
        "id": "R2",
        "slug": "r2-postgresql18-tables-partitions-and-rls",
        "viewpoint": "runtime_data",
        "order": 7,
        "title": "R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계",
        "subtitle": "Flyway V1~V22 스키마, FORCE RLS, 불변 트리거, JPA 쓰기 대 jOOQ 키셋 읽기 분리",
        "summary": "Flyway V1~V22가 정의하는 27개 논리 테이블(및 3개 _default 파티션)의 도메인 소속, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 불변 원장·차대변 지연 균형 트리거, JPA 쓰기/jOOQ 읽기 경계를 한곳에 정리한다.",
        "why": "27개 테이블과 22개 마이그레이션을 파일마다 쫓아가면 어느 테이블이 파티셔닝·불변·RLS 대상인지 놓치기 쉽고, JPA N+1이나 OFFSET 스캔이 재유입될 위험이 크다.",
        "how_steps": [
          "V1~V22 스키마를 5개 도메인 그룹(테넌트/인증 5, 정산/원장/환불 7, 아웃박스/전표/대사 6, UX/A·B 실험 5, 보안 감사/캐시 에포크 4)으로 관리한다.",
          "raw_delivery_events·ledger_entries·ledger_lines는 business_date 월별 RANGE 파티셔닝 + V9 자동 사전 생성 + V22 DEFAULT 파티션 오염 차단 트리거를 적용한다.",
          "settlebook_app 비슈퍼유저(NOBYPASSRLS)와 FORCE ROW LEVEL SECURITY + fail-closed current_app_tenant_id()로 WHERE 절 누락 시에도 타 테넌트 접근을 0건으로 막는다.",
          "ArchUnit 규칙으로 단건 상태 변경·@Version 쓰기는 JPA, 대용량 키셋 원장 조회(S0 26.534ms -> S4 0.115ms)·대사·배치 선점은 타입 안전 jOOQ로 분리한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*'"
        ],
        "limits": "24만 행 5단계 변인 소거 실측(ADR-0002)은 로컬 단일 PostgreSQL 18 핫 캐시 기준이며 수천만 행 콜드 디스크 환경은 별도 측정이 필요하다.",
        "actors": [
          "tenant_admin",
          "finance_viewer",
          "super_admin"
        ],
        "api_paths": [
          "/api/v1/reports/stores",
          "/api/v1/reports/daily-settlements",
          "/api/v1/reports/daily-settlements/export.csv",
          "/api/v1/reports/ledgers",
          "/api/v1/reports/ledgers/export.csv"
        ],
        "tables": [
          "tenants",
          "raw_delivery_events",
          "normalized_orders",
          "ledger_entries",
          "ledger_lines",
          "accounting_vouchers",
          "daily_store_settlements"
        ],
        "workflows": [],
        "frontend_routes": [
          "/ledgers"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
          "backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql",
          "backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql",
          "backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java"
        ],
        "canonical_docs": [
          "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
          "docs/anatomy/02_persistence_jpa_jooq_and_schema.md"
        ],
        "formal_checks": [
          "ArchUnit:JpaWriteAndJooqReadCqrsBoundary",
          "sql-guard:S05_NonDestructiveDdl_and_S06_FlywayFuture",
          "sync_use_cases:100PercentFlywayTableCoverage"
        ],
        "book_references": [
          "친절한 SQL 튜닝 · 오라클 성능 고도화 원리와 해법 — 복합 인덱스·월별 파티션 프루닝·키셋 탐색",
          "SQL 안티패턴 — 불변 원장·정수 화폐·다중 테넌트 스키마 설계",
          "Design Patterns for Cloud Native Applications — 4.6.2 명령과 조회 책임 분리(CQRS)"
        ],
        "mermaid_diagram": "erDiagram\n  TENANTS ||--o{ STORES : owns\n  TENANTS ||--o{ NORMALIZED_ORDERS : scopes\n  NORMALIZED_ORDERS ||--o{ LEDGER_ENTRIES : posts\n  LEDGER_ENTRIES ||--|{ LEDGER_LINES : balances\n  LEDGER_ENTRIES ||--o{ ACCOUNTING_VOUCHERS : dispatches\n  STORES ||--o{ DAILY_STORE_SETTLEMENTS : aggregates\n  TENANTS ||--o{ ACCOUNTING_PERIODS : closes",
        "path": "docs/specs/slices/r2-postgresql18-tables-partitions-and-rls.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/r2-postgresql18-tables-partitions-and-rls.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
            "basename": "V1__init_settlement_ledger.sql",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql"
          },
          {
            "path": "backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql",
            "basename": "V5__security_rls_child_partitions_and_immutability.sql",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql"
          },
          {
            "path": "backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql",
            "basename": "V9__partition_auto_ensure_security_definer.sql",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql"
          },
          {
            "path": "backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql",
            "basename": "V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java",
            "basename": "SettlementReportController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java",
            "basename": "LedgerQueryRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java",
            "basename": "SettlementReportRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
            "basename": "0002-postgresql-partitioning-and-keyset-benchmark.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md"
          },
          {
            "path": "docs/anatomy/02_persistence_jpa_jooq_and_schema.md",
            "basename": "02_persistence_jpa_jooq_and_schema.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/02_persistence_jpa_jooq_and_schema.md"
          }
        ],
        "markdown": "# R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계\n\n<\!-- [왜] 27개 테이블과 22개 마이그레이션을 파일마다 쫓아가면 어느 테이블이 파티셔닝·불변·RLS 대상인지 놓치기 쉽고, JPA N+1이나 OFFSET 스캔이 재유입될 위험이 크다. -->\n<\!-- [동작] Flyway V1~V22가 정의하는 27개 논리 테이블(및 3개 _default 파티션)의 도메인 소속, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 불변 원장·차대변 지연 균형 트리거, JPA 쓰기/jOOQ 읽기 경계를 한곳에 정리한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 24만 행 5단계 변인 소거 실측(ADR-0002)은 로컬 단일 PostgreSQL 18 핫 캐시 기준이며 수천만 행 콜드 디스크 환경은 별도 측정이 필요하다. -->\n\n> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: Flyway V1~V22가 정의하는 27개 논리 테이블(및 3개 _default 파티션)의 도메인 소속, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 불변 원장·차대변 지연 균형 트리거, JPA 쓰기/jOOQ 읽기 경계를 한곳에 정리한다.\n\n## 1. 흐름 도식\n\n```mermaid\nerDiagram\n  TENANTS ||--o{ STORES : owns\n  TENANTS ||--o{ NORMALIZED_ORDERS : scopes\n  NORMALIZED_ORDERS ||--o{ LEDGER_ENTRIES : posts\n  LEDGER_ENTRIES ||--|{ LEDGER_LINES : balances\n  LEDGER_ENTRIES ||--o{ ACCOUNTING_VOUCHERS : dispatches\n  STORES ||--o{ DAILY_STORE_SETTLEMENTS : aggregates\n  TENANTS ||--o{ ACCOUNTING_PERIODS : closes\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 27개 테이블과 22개 마이그레이션을 파일마다 쫓아가면 어느 테이블이 파티셔닝·불변·RLS 대상인지 놓치기 쉽고, JPA N+1이나 OFFSET 스캔이 재유입될 위험이 크다.\n- **동작 순서**:\n  1. V1~V22 스키마를 5개 도메인 그룹(테넌트/인증 5, 정산/원장/환불 7, 아웃박스/전표/대사 6, UX/A·B 실험 5, 보안 감사/캐시 에포크 4)으로 관리한다.\n  2. raw_delivery_events·ledger_entries·ledger_lines는 business_date 월별 RANGE 파티셔닝 + V9 자동 사전 생성 + V22 DEFAULT 파티션 오염 차단 트리거를 적용한다.\n  3. settlebook_app 비슈퍼유저(NOBYPASSRLS)와 FORCE ROW LEVEL SECURITY + fail-closed current_app_tenant_id()로 WHERE 절 누락 시에도 타 테넌트 접근을 0건으로 막는다.\n  4. ArchUnit 규칙으로 단건 상태 변경·@Version 쓰기는 JPA, 대용량 키셋 원장 조회(S0 26.534ms -> S4 0.115ms)·대사·배치 선점은 타입 안전 jOOQ로 분리한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`V1__init_settlement_ledger.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) (`backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql`)\n- [`V5__security_rls_child_partitions_and_immutability.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql) (`backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql`)\n- [`V9__partition_auto_ensure_security_definer.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql) (`backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql`)\n- [`V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql`](../../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) (`backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql`)\n- [`SettlementReportController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java`)\n- [`LedgerQueryRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java`)\n- [`SettlementReportRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/reports/stores`, `/api/v1/reports/daily-settlements`, `/api/v1/reports/daily-settlements/export.csv`, `/api/v1/reports/ledgers`, `/api/v1/reports/ledgers/export.csv` |\n| **PostgreSQL 18 테이블** | `tenants`, `raw_delivery_events`, `normalized_orders`, `ledger_entries`, `ledger_lines`, `accounting_vouchers`, `daily_store_settlements` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/ledgers` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `ArchUnit:JpaWriteAndJooqReadCqrsBoundary`\n  - `sql-guard:S05_NonDestructiveDdl_and_S06_FlywayFuture`\n  - `sync_use_cases:100PercentFlywayTableCoverage`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md`](../../../docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md)\n  - [`docs/anatomy/02_persistence_jpa_jooq_and_schema.md`](../../../docs/anatomy/02_persistence_jpa_jooq_and_schema.md)\n- **1차 참고 도서 · 기준 원전**:\n  - 친절한 SQL 튜닝 · 오라클 성능 고도화 원리와 해법 — 복합 인덱스·월별 파티션 프루닝·키셋 탐색\n  - SQL 안티패턴 — 불변 원장·정수 화폐·다중 테넌트 스키마 설계\n  - Design Patterns for Cloud Native Applications — 4.6.2 명령과 조회 책임 분리(CQRS)\n\n## 6. 적용 경계 및 한계\n\n- 24만 행 5단계 변인 소거 실측(ADR-0002)은 로컬 단일 PostgreSQL 18 핫 캐시 기준이며 수천만 행 콜드 디스크 환경은 별도 측정이 필요하다."
      },
      {
        "id": "R3",
        "slug": "r3-statistics-analytics-and-ab-queries",
        "viewpoint": "runtime_data",
        "order": 8,
        "title": "R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리",
        "subtitle": "PostgreSQL DB 측 GROUP BY·percentile_disc·오염 세션 배제 및 이표본 비율 Z-검정·SRM",
        "summary": "정산 시계열·점포 집계(jOOQ)와 퍼스트파티 0원 UX/유입 귀속·OpenFeature A/B 실험 통계를 원시 행 힙 적재 없이 PostgreSQL 18에서 집계하고 순수 Java 통계 엔진으로 p-value·신뢰구간·표본 비율 불일치(SRM)를 산출한다.",
        "why": "수만 건의 텔레메트리나 원장 행을 JVM 힙으로 끌어와 집계하면 메모리 고갈과 교차 변형 오염·심슨의 역설이 발생한다.",
        "how_steps": [
          "UxAnalyticsRepository가 단일 패스 커버링 인덱스 세미조인으로 단일 변형·노출 확인(EXPERIMENT_EXPOSURE) 세션만 필터링해 교차 변형 오염을 제거한다.",
          "PostgreSQL 18 SQL에서 GROUP BY, COUNT(*) FILTER (WHERE ...), percentile_disc(0.95)로 변형별 전환·Web Vitals p95·상위 15개 UI 태그·상위 20개 경로만 집계해 반환한다.",
          "AbExperimentStatistics가 이표본 비율 Z-검정(양측 p-value, 95% 신뢰구간)과 카이제곱 표본 비율 불일치(SRM)를 계산하고 수식 주입 중화 CSV로 내보낸다.",
          "SettlementReportRepository와 AcquisitionRepository가 04:00 KST 영업일 기준 시계열 매출·플랫폼별 비중·UTM 유입 귀속 퍼널을 산출한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*UxAnalyticsIntegrationTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*AbExperimentStatisticsTest*'"
        ],
        "limits": "단기 스냅샷 및 1~90일 창 기준 집계이며 주간 500만 행 초과 시 ux_telemetry_events 월별 파티셔닝과 읽기 풀 분리가 필요하다.",
        "actors": [
          "tenant_admin",
          "finance_viewer",
          "super_admin",
          "public_and_ops_automation"
        ],
        "api_paths": [
          "/api/v1/public/analytics/acquisition",
          "/api/v1/analytics/events",
          "/api/v1/analytics/experiments",
          "/api/v1/analytics/experiments/{experimentKey}",
          "/api/v1/analytics/experiments/{experimentKey}/archive",
          "/api/v1/analytics/experiments/{experimentKey}/restore",
          "/api/v1/analytics/experiments/{experimentKey}/control",
          "/api/v1/analytics/reports/ab-summary",
          "/api/v1/analytics/reports/ab-summary.csv",
          "/api/v1/analytics/reports/acquisition-summary",
          "/api/v1/analytics/reports/tenant-bundle",
          "/api/v1/analytics/tenants",
          "/api/v1/reports/daily-settlements",
          "/api/v1/reports/ledgers"
        ],
        "tables": [
          "ux_telemetry_events",
          "tenant_ab_experiments",
          "experiment_rollout_overrides",
          "acquisition_touches",
          "visitor_identity_links",
          "daily_store_settlements",
          "ledger_entries",
          "ledger_lines"
        ],
        "workflows": [],
        "frontend_routes": [
          "/",
          "/tenants/[tenantCode]",
          "/labs/ux-analytics"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java"
        ],
        "canonical_docs": [
          "docs/adr/0005-modular-monolith-and-experimentation-boundaries.md",
          "docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md"
        ],
        "formal_checks": [
          "ArchUnit:NoRawSqlInAnalyticsOrReports",
          "jqwik:IncrementalProjectionAndDeltaParity"
        ],
        "book_references": [
          "데이터 분석을 위한 SQL 레시피 — 4장(시계열·당월 누계 매출), 5~6장(유입원별 CVR·이탈률), 7장(17강 하루 집계 범위 04:00 KST · 18강 이상값)",
          "A/B 테스트 (Ron Kohavi · Diane Tang · Ya Xu) — 50:50 검정력·표본 비율 불일치(SRM)·이표본 Z-검정·가드레일 지표"
        ],
        "mermaid_diagram": "flowchart LR\n  Client[\"Next.js 16 퍼스트파티 태깅\"] --> Ingest[\"UxAnalyticsController (Zero-PII)\"]\n  Ingest --> Pg[\"PostgreSQL 18 (ux_telemetry_events)\"]\n  Pg -->|\"세미조인 오염 배제 + GROUP BY + percentile_disc\"| Jooq[\"UxAnalyticsRepository (jOOQ)\"]\n  Jooq --> Stats[\"AbExperimentStatistics (Z-Test · SRM · CSV)\"]",
        "path": "docs/specs/slices/r3-statistics-analytics-and-ab-queries.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/r3-statistics-analytics-and-ab-queries.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java",
            "basename": "UxAnalyticsController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java",
            "basename": "PublicAcquisitionController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java",
            "basename": "UxAnalyticsService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java",
            "basename": "AbExperimentStatistics.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java",
            "basename": "UxAnalyticsRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java",
            "basename": "AcquisitionRepository.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/adr/0005-modular-monolith-and-experimentation-boundaries.md",
            "basename": "0005-modular-monolith-and-experimentation-boundaries.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0005-modular-monolith-and-experimentation-boundaries.md"
          },
          {
            "path": "docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md",
            "basename": "05_frontend_labs_ux_ab_and_seo_geo.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md"
          }
        ],
        "markdown": "# R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리\n\n<\!-- [왜] 수만 건의 텔레메트리나 원장 행을 JVM 힙으로 끌어와 집계하면 메모리 고갈과 교차 변형 오염·심슨의 역설이 발생한다. -->\n<\!-- [동작] 정산 시계열·점포 집계(jOOQ)와 퍼스트파티 0원 UX/유입 귀속·OpenFeature A/B 실험 통계를 원시 행 힙 적재 없이 PostgreSQL 18에서 집계하고 순수 Java 통계 엔진으로 p-value·신뢰구간·표본 비율 불일치(SRM)를 산출한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*UxAnalyticsIntegrationTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*AbExperimentStatisticsTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 단기 스냅샷 및 1~90일 창 기준 집계이며 주간 500만 행 초과 시 ux_telemetry_events 월별 파티셔닝과 읽기 풀 분리가 필요하다. -->\n\n> 관점: **2. 런타임 · 데이터베이스 · 통계 쿼리 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 정산 시계열·점포 집계(jOOQ)와 퍼스트파티 0원 UX/유입 귀속·OpenFeature A/B 실험 통계를 원시 행 힙 적재 없이 PostgreSQL 18에서 집계하고 순수 Java 통계 엔진으로 p-value·신뢰구간·표본 비율 불일치(SRM)를 산출한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Client[\"Next.js 16 퍼스트파티 태깅\"] --> Ingest[\"UxAnalyticsController (Zero-PII)\"]\n  Ingest --> Pg[\"PostgreSQL 18 (ux_telemetry_events)\"]\n  Pg -->|\"세미조인 오염 배제 + GROUP BY + percentile_disc\"| Jooq[\"UxAnalyticsRepository (jOOQ)\"]\n  Jooq --> Stats[\"AbExperimentStatistics (Z-Test · SRM · CSV)\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 수만 건의 텔레메트리나 원장 행을 JVM 힙으로 끌어와 집계하면 메모리 고갈과 교차 변형 오염·심슨의 역설이 발생한다.\n- **동작 순서**:\n  1. UxAnalyticsRepository가 단일 패스 커버링 인덱스 세미조인으로 단일 변형·노출 확인(EXPERIMENT_EXPOSURE) 세션만 필터링해 교차 변형 오염을 제거한다.\n  2. PostgreSQL 18 SQL에서 GROUP BY, COUNT(*) FILTER (WHERE ...), percentile_disc(0.95)로 변형별 전환·Web Vitals p95·상위 15개 UI 태그·상위 20개 경로만 집계해 반환한다.\n  3. AbExperimentStatistics가 이표본 비율 Z-검정(양측 p-value, 95% 신뢰구간)과 카이제곱 표본 비율 불일치(SRM)를 계산하고 수식 주입 중화 CSV로 내보낸다.\n  4. SettlementReportRepository와 AcquisitionRepository가 04:00 KST 영업일 기준 시계열 매출·플랫폼별 비중·UTM 유입 귀속 퍼널을 산출한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`UxAnalyticsController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java`)\n- [`PublicAcquisitionController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java`)\n- [`UxAnalyticsService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java`)\n- [`AbExperimentStatistics.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java`)\n- [`UxAnalyticsRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java`)\n- [`AcquisitionRepository.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/public/analytics/acquisition`, `/api/v1/analytics/events`, `/api/v1/analytics/experiments`, `/api/v1/analytics/experiments/{experimentKey}`, `/api/v1/analytics/experiments/{experimentKey}/archive`, `/api/v1/analytics/experiments/{experimentKey}/restore`, `/api/v1/analytics/experiments/{experimentKey}/control`, `/api/v1/analytics/reports/ab-summary`, `/api/v1/analytics/reports/ab-summary.csv`, `/api/v1/analytics/reports/acquisition-summary`, `/api/v1/analytics/reports/tenant-bundle`, `/api/v1/analytics/tenants`, `/api/v1/reports/daily-settlements`, `/api/v1/reports/ledgers` |\n| **PostgreSQL 18 테이블** | `ux_telemetry_events`, `tenant_ab_experiments`, `experiment_rollout_overrides`, `acquisition_touches`, `visitor_identity_links`, `daily_store_settlements`, `ledger_entries`, `ledger_lines` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/`, `/tenants/[tenantCode]`, `/labs/ux-analytics` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `ArchUnit:NoRawSqlInAnalyticsOrReports`\n  - `jqwik:IncrementalProjectionAndDeltaParity`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*UxAnalyticsIntegrationTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*AbExperimentStatisticsTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/adr/0005-modular-monolith-and-experimentation-boundaries.md`](../../../docs/adr/0005-modular-monolith-and-experimentation-boundaries.md)\n  - [`docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md`](../../../docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md)\n- **1차 참고 도서 · 기준 원전**:\n  - 데이터 분석을 위한 SQL 레시피 — 4장(시계열·당월 누계 매출), 5~6장(유입원별 CVR·이탈률), 7장(17강 하루 집계 범위 04:00 KST · 18강 이상값)\n  - A/B 테스트 (Ron Kohavi · Diane Tang · Ya Xu) — 50:50 검정력·표본 비율 불일치(SRM)·이표본 Z-검정·가드레일 지표\n\n## 6. 적용 경계 및 한계\n\n- 단기 스냅샷 및 1~90일 창 기준 집계이며 주간 500만 행 초과 시 ux_telemetry_events 월별 파티셔닝과 읽기 풀 분리가 필요하다."
      },
      {
        "id": "O1",
        "slug": "o1-ci-build-and-test-stages",
        "viewpoint": "operations_cicd",
        "order": 9,
        "title": "O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)",
        "subtitle": "Cloud Native 5.4.2~5.4.3 기준 — 멀티스테이지 불변 빌드 + 9계층·보안·비용·정형 검증 무우회 게이트",
        "summary": "Cloud Native 도서 그림 5-6의 CI 2단계(빌드 단계 · 테스트 단계)에 따라 모든 Pull Request와 main 푸시에서 멀티스테이지 경량 아티팩트 빌드, 9계층 동적·변이 검증, 공급망·비용·문서일치·정형 검증(Z3·TLA+)을 무우회(bypass_actors=[])로 강제한다.",
        "why": "결함·취약점·문서 드리프트·비용 초과가 main에 섞이면 이후 배포·출시 파이프라인 전체가 오염되므로 통합 시점에 기계적으로 차단해야 한다.",
        "how_steps": [
          "[CI 1단계 · 빌드 (Cloud Native 5.4.2 · 6.7.7)] Gradle Java 25 컴파일·unpacked AOT 컨테이너·Next.js standalone 비루트 멀티스테이지 빌드 및 불변 커밋 SHA/@sha256 패키징을 수행한다.",
          "[CI 2단계 · 테스트 · 정적/계약/보안/비용 (Cloud Native 5.4.3)] source-header, docsync, sync_use_cases, build_site --strict, Checkstyle/ESLint, ArchUnit 54규칙, OpenAPI 3.1 계약, sql-guard S05/S06, Terraform 16테스트·tflint·$10 비용 가드, Helm, Gitleaks, Checkov, Trivy, SonarQube를 통과해야 한다.",
          "[CI 2단계 · 테스트 · 동적/변이/정형 (Cloud Native 5.2 · 5.4.3)] JUnit 5 + Testcontainers(PG 18·Valkey·Pub/Sub), jqwik 속성·상태머신·집합론 1원 증명, PITest 변이 사멸률, JaCoCo, Vitest + fast-check, Playwright E2E, Z3 SMT 검증, TLA+ 모델 검사를 실행한다.",
          "주간 검증 리포트(weekly-report.yml), 기술 스택 링크 검증(weekly-tech-stack-link-check.yml), 수동 Copilot 감사(weekly-copilot-review.yml)로 지속 정합성을 유지한다."
        ],
        "verify_commands": [
          "python3 scripts/sync_use_cases.py --check --strict",
          "python3 scripts/verify_formal_invariants_z3.py --check",
          "python3 scripts/verify_tla_protocol.py --check",
          "PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/build_site.py --check --strict --json"
        ],
        "limits": "공용 GitHub Actions 러너 큐 지연 시에도 우회 병합은 금지하며 실패 로그는 즉시 ci-log-archive로 격리 저장한다.",
        "actors": [
          "public_and_ops_automation",
          "super_admin"
        ],
        "api_paths": [],
        "tables": [],
        "workflows": [
          "ci.yml",
          "codeql.yml",
          "security.yml",
          "sonar.yml",
          "cost.yml",
          "weekly-report.yml",
          "weekly-tech-stack-link-check.yml",
          "weekly-copilot-review.yml"
        ],
        "frontend_routes": [],
        "code_files": [
          ".github/workflows/ci.yml",
          ".github/workflows/codeql.yml",
          ".github/workflows/security.yml",
          ".github/workflows/sonar.yml",
          ".github/workflows/cost.yml",
          "infra/terraform/check_cost_guardrails.py",
          "scripts/sync_use_cases.py",
          "scripts/verify_formal_invariants_z3.py",
          "scripts/verify_tla_protocol.py"
        ],
        "canonical_docs": [
          "docs/runbooks/cicd-and-code-review.md",
          "docs/runbooks/applied-tools-and-cli-inventory.md",
          "docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md"
        ],
        "formal_checks": [
          "Z3:all_formal_invariants_unsat",
          "TLA+:PubSubOutboxVoucherProtocol_0_violations",
          "sync_use_cases:100PercentReverseCoverage"
        ],
        "book_references": [
          "Cloud Native (보리스 숄 외) — 5.2 테스팅 · 5.4.2 빌드 단계(CI) · 5.4.3 테스트 단계(CI) · 6.7.7 컨테이너화된 빌드",
          "Fundamentals of Software Architecture (Mark Richards · Neal Ford) — Ch.6 아키텍처 피트니스 함수와 거버넌스"
        ],
        "mermaid_diagram": "flowchart LR\n  Src[\"소스 코드 (단기 브랜치 PR)\"] --> Build[\"CI 1단계 · 빌드 (5.4.2): 멀티스테이지 · AOT · @sha256\"]\n  Build --> TestStatic[\"CI 2단계 · 정적/계약/보안/비용: ArchUnit · Trivy · Sonar · $10\"]\n  Build --> TestDynamic[\"CI 2단계 · 동적/변이/정형: JUnit · PITest · Playwright · Z3 · TLA+\"]\n  TestStatic --> Gate{\"무우회 규칙셋 (bypass_actors=[])\"}\n  TestDynamic --> Gate\n  Gate -->|\"전량 통과\"| Main[\"main 스쿼시 병합 (서명 필수)\"]",
        "path": "docs/specs/slices/o1-ci-build-and-test-stages.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/o1-ci-build-and-test-stages.md",
        "code_file_links": [
          {
            "path": ".github/workflows/ci.yml",
            "basename": "ci.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
          },
          {
            "path": ".github/workflows/codeql.yml",
            "basename": "codeql.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/codeql.yml"
          },
          {
            "path": ".github/workflows/security.yml",
            "basename": "security.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml"
          },
          {
            "path": ".github/workflows/sonar.yml",
            "basename": "sonar.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/sonar.yml"
          },
          {
            "path": ".github/workflows/cost.yml",
            "basename": "cost.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/cost.yml"
          },
          {
            "path": "infra/terraform/check_cost_guardrails.py",
            "basename": "check_cost_guardrails.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/check_cost_guardrails.py"
          },
          {
            "path": "scripts/sync_use_cases.py",
            "basename": "sync_use_cases.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/sync_use_cases.py"
          },
          {
            "path": "scripts/verify_formal_invariants_z3.py",
            "basename": "verify_formal_invariants_z3.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/verify_formal_invariants_z3.py"
          },
          {
            "path": "scripts/verify_tla_protocol.py",
            "basename": "verify_tla_protocol.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/verify_tla_protocol.py"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/runbooks/cicd-and-code-review.md",
            "basename": "cicd-and-code-review.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/runbooks/cicd-and-code-review.md"
          },
          {
            "path": "docs/runbooks/applied-tools-and-cli-inventory.md",
            "basename": "applied-tools-and-cli-inventory.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/runbooks/applied-tools-and-cli-inventory.md"
          },
          {
            "path": "docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md",
            "basename": "0013-strict-github-pages-sync-and-living-reference-doc-separation.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md"
          }
        ],
        "markdown": "# O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)\n\n<\!-- [왜] 결함·취약점·문서 드리프트·비용 초과가 main에 섞이면 이후 배포·출시 파이프라인 전체가 오염되므로 통합 시점에 기계적으로 차단해야 한다. -->\n<\!-- [동작] Cloud Native 도서 그림 5-6의 CI 2단계(빌드 단계 · 테스트 단계)에 따라 모든 Pull Request와 main 푸시에서 멀티스테이지 경량 아티팩트 빌드, 9계층 동적·변이 검증, 공급망·비용·문서일치·정형 검증(Z3·TLA+)을 무우회(bypass_actors=[])로 강제한다. -->\n<\!-- [확인] python3 scripts/sync_use_cases.py --check --strict, python3 scripts/verify_formal_invariants_z3.py --check, python3 scripts/verify_tla_protocol.py --check, PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/build_site.py --check --strict --json 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 공용 GitHub Actions 러너 큐 지연 시에도 우회 병합은 금지하며 실패 로그는 즉시 ci-log-archive로 격리 저장한다. -->\n\n> 관점: **3. 운영 · CI/CD 관점 (Cloud Native 기준)** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: Cloud Native 도서 그림 5-6의 CI 2단계(빌드 단계 · 테스트 단계)에 따라 모든 Pull Request와 main 푸시에서 멀티스테이지 경량 아티팩트 빌드, 9계층 동적·변이 검증, 공급망·비용·문서일치·정형 검증(Z3·TLA+)을 무우회(bypass_actors=[])로 강제한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Src[\"소스 코드 (단기 브랜치 PR)\"] --> Build[\"CI 1단계 · 빌드 (5.4.2): 멀티스테이지 · AOT · @sha256\"]\n  Build --> TestStatic[\"CI 2단계 · 정적/계약/보안/비용: ArchUnit · Trivy · Sonar · $10\"]\n  Build --> TestDynamic[\"CI 2단계 · 동적/변이/정형: JUnit · PITest · Playwright · Z3 · TLA+\"]\n  TestStatic --> Gate{\"무우회 규칙셋 (bypass_actors=[])\"}\n  TestDynamic --> Gate\n  Gate -->|\"전량 통과\"| Main[\"main 스쿼시 병합 (서명 필수)\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 결함·취약점·문서 드리프트·비용 초과가 main에 섞이면 이후 배포·출시 파이프라인 전체가 오염되므로 통합 시점에 기계적으로 차단해야 한다.\n- **동작 순서**:\n  1. [CI 1단계 · 빌드 (Cloud Native 5.4.2 · 6.7.7)] Gradle Java 25 컴파일·unpacked AOT 컨테이너·Next.js standalone 비루트 멀티스테이지 빌드 및 불변 커밋 SHA/@sha256 패키징을 수행한다.\n  2. [CI 2단계 · 테스트 · 정적/계약/보안/비용 (Cloud Native 5.4.3)] source-header, docsync, sync_use_cases, build_site --strict, Checkstyle/ESLint, ArchUnit 54규칙, OpenAPI 3.1 계약, sql-guard S05/S06, Terraform 16테스트·tflint·$10 비용 가드, Helm, Gitleaks, Checkov, Trivy, SonarQube를 통과해야 한다.\n  3. [CI 2단계 · 테스트 · 동적/변이/정형 (Cloud Native 5.2 · 5.4.3)] JUnit 5 + Testcontainers(PG 18·Valkey·Pub/Sub), jqwik 속성·상태머신·집합론 1원 증명, PITest 변이 사멸률, JaCoCo, Vitest + fast-check, Playwright E2E, Z3 SMT 검증, TLA+ 모델 검사를 실행한다.\n  4. 주간 검증 리포트(weekly-report.yml), 기술 스택 링크 검증(weekly-tech-stack-link-check.yml), 수동 Copilot 감사(weekly-copilot-review.yml)로 지속 정합성을 유지한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`ci.yml`](../../../.github/workflows/ci.yml) (`.github/workflows/ci.yml`)\n- [`codeql.yml`](../../../.github/workflows/codeql.yml) (`.github/workflows/codeql.yml`)\n- [`security.yml`](../../../.github/workflows/security.yml) (`.github/workflows/security.yml`)\n- [`sonar.yml`](../../../.github/workflows/sonar.yml) (`.github/workflows/sonar.yml`)\n- [`cost.yml`](../../../.github/workflows/cost.yml) (`.github/workflows/cost.yml`)\n- [`check_cost_guardrails.py`](../../../infra/terraform/check_cost_guardrails.py) (`infra/terraform/check_cost_guardrails.py`)\n- [`sync_use_cases.py`](../../../scripts/sync_use_cases.py) (`scripts/sync_use_cases.py`)\n- [`verify_formal_invariants_z3.py`](../../../scripts/verify_formal_invariants_z3.py) (`scripts/verify_formal_invariants_z3.py`)\n- [`verify_tla_protocol.py`](../../../scripts/verify_tla_protocol.py) (`scripts/verify_tla_protocol.py`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | 없음 (운영·인프라 전용 슬라이스) |\n| **PostgreSQL 18 테이블** | 없음 |\n| **GitHub Actions 워크플로** | `ci.yml`, `codeql.yml`, `security.yml`, `sonar.yml`, `cost.yml`, `weekly-report.yml`, `weekly-tech-stack-link-check.yml`, `weekly-copilot-review.yml` |\n| **Next.js 화면 라우트** | 없음 |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:all_formal_invariants_unsat`\n  - `TLA+:PubSubOutboxVoucherProtocol_0_violations`\n  - `sync_use_cases:100PercentReverseCoverage`\n- **즉시 검증 명령**:\n  ```bash\n  python3 scripts/sync_use_cases.py --check --strict\n  python3 scripts/verify_formal_invariants_z3.py --check\n  python3 scripts/verify_tla_protocol.py --check\n  PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/build_site.py --check --strict --json\n  ```\n- **연계 정본 문서**:\n  - [`docs/runbooks/cicd-and-code-review.md`](../../../docs/runbooks/cicd-and-code-review.md)\n  - [`docs/runbooks/applied-tools-and-cli-inventory.md`](../../../docs/runbooks/applied-tools-and-cli-inventory.md)\n  - [`docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md`](../../../docs/adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md)\n- **1차 참고 도서 · 기준 원전**:\n  - Cloud Native (보리스 숄 외) — 5.2 테스팅 · 5.4.2 빌드 단계(CI) · 5.4.3 테스트 단계(CI) · 6.7.7 컨테이너화된 빌드\n  - Fundamentals of Software Architecture (Mark Richards · Neal Ford) — Ch.6 아키텍처 피트니스 함수와 거버넌스\n\n## 6. 적용 경계 및 한계\n\n- 공용 GitHub Actions 러너 큐 지연 시에도 우회 병합은 금지하며 실패 로그는 즉시 ci-log-archive로 격리 저장한다."
      },
      {
        "id": "O2",
        "slug": "o2-cd-deploy-release-and-post-release-ops",
        "viewpoint": "operations_cicd",
        "order": 10,
        "title": "O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영",
        "subtitle": "Cloud Native 5.4.4~5.4.6 · 6.7.1(배포 ≠ 출시) · 6.7.6(불변 인프라) · 6.8.8(실서비스 지속 테스트)",
        "summary": "Cloud Native 도서의 '배포와 출시는 별도의 행위(6.7.1)' 원칙을 그대로 구현해, 1단계 배포(트래픽 0% 스테이징·합성 프로브), 2단계 출시(1→5→25→50% 카나리·50:50 A/B·블루-그린 일괄 전환·10~20초 롤백), 출시 후 운영(4대 메트릭·드리프트·서명 태그 롤백·3대 장애 훈련)으로 분리한다.",
        "why": "코드 빌드와 실트래픽 노출을 한 단계로 묶으면 장애가 즉시 전체 사용자에게 번지고, 수동 콘솔 변경은 인프라 드리프트와 고아 과금을 유발한다.",
        "how_steps": [
          "[CD 1단계 · 배포 (Cloud Native 5.4.4 · 6.7.1)] deploy-cloudrun.yml이 ci.yml 재검증 후 @sha256 다이제스트·SLSA v1.0 출처 증명을 부여해 dev 0% 프리뷰 또는 prod green 0% 스테이징 + 15건 읽기 전용 합성 프로브를 수행한다.",
          "[CD 2단계 · 출시 (Cloud Native 5.4.5 · 6.7.5)] rollout-control.yml이 사람 승인(production 환경) 후 빌드 없이 10~20초 내 카나리 승격(1→5→25→50% A/B 창→100%)·블루-그린 일괄 전환(cutover-green)·비상 롤백(prev-stable=100%)을 실행한다.",
          "[출시 후 · 불변 인프라 · 관측 · 지속 테스트 (Cloud Native 5.4.6 · 5.5 · 6.7.6 · 6.8.8)] canary-watchdog.yml(30분), ab-guardrail-watchdog.yml, drift-check.yml(일간 Terraform 계획·고아 자원 0건), terraform-ref-rollback.yml(서명 태그 infra-prod-* 격리 worktree 계획), synthetic-traffic.yml(6시간 합성 업무·3자 대사), weekly-ops-report.yml이 상시 감시한다.",
          "Valkey·PostgreSQL 18·settlebook-api 강제 종료 3대 장애 훈련(run_outage_resilience_drills.py)으로 0건 유실·0원 대사를 실측 검증한다."
        ],
        "verify_commands": [
          "python3 scripts/test_terraform_tag_rollback.py",
          "python3 scripts/check_deploy_status.py",
          "python3 -m unittest scripts/test_run_outage_resilience_drills.py"
        ],
        "limits": "월 $10 비용 가드레일(Tier 0) 유지를 위해 Cloud Run min_instances=0과 단일 존 Cloud SQL db-f1-micro를 사용하며 상용 전환 시 Tier 1/2 프리셋과 check_prod_cutover_readiness.py 6항목 통과가 필요하다.",
        "actors": [
          "public_and_ops_automation",
          "pubsub_push_broker",
          "external_erp_simulator",
          "super_admin"
        ],
        "api_paths": [],
        "tables": [],
        "workflows": [
          "deploy-cloudrun.yml",
          "rollout-control.yml",
          "canary-watchdog.yml",
          "cd-image-release.yml",
          "drift-check.yml",
          "terraform-ref-rollback.yml",
          "synthetic-traffic.yml",
          "ab-guardrail-watchdog.yml",
          "weekly-ops-report.yml",
          "weekly-adversarial-llm-chaos.yml",
          "weekly-email-digest.yml"
        ],
        "frontend_routes": [],
        "code_files": [
          ".github/workflows/deploy-cloudrun.yml",
          ".github/workflows/rollout-control.yml",
          ".github/workflows/canary-watchdog.yml",
          ".github/workflows/drift-check.yml",
          ".github/workflows/terraform-ref-rollback.yml",
          ".github/workflows/synthetic-traffic.yml",
          "deploy/rollout.json",
          "scripts/terraform_tag_rollback.py",
          "scripts/run_outage_resilience_drills.py",
          "scripts/build_weekly_digest_report.py",
          "scripts/send_weekly_report_email.py"
        ],
        "canonical_docs": [
          "docs/specs/DEPLOYMENT_STRATEGY.md",
          "docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md",
          "docs/runbooks/incident-response.md",
          "docs/reference/SRE_OPERATIONS_STANDARD.md"
        ],
        "formal_checks": [
          "TLA+:PubSubOutboxVoucherProtocol.CrashRecoveryNoLoss",
          "check_terraform_plan_safety:3LayerDestructiveGuard",
          "outage_drills:ValkeyDbWas_ZeroLoss_ZeroKrw"
        ],
        "book_references": [
          "Cloud Native (보리스 숄 외) — 5.4.4 배포 단계(CD) · 5.4.5 출시 단계(CD) · 5.4.6 출시 후 · 5.5 모니터링 · 6.7 운용(6.7.1 배포≠출시 · 6.7.6 불변 인프라) · 6.8.8 실서비스 지속 테스트",
          "데브옵스 엔지니어를 위한 실전 관찰 가능성 엔지니어링 — 가설 기반 디버깅·핵심 분석 루프·구조화 원격 측정"
        ],
        "mermaid_diagram": "flowchart LR\n  Img[\"검증 아티팩트 (@sha256 · SLSA v1.0)\"] --> Dep[\"CD 1단계 · 배포 (5.4.4): 트래픽 0% 스테이징 + 15 프로브\"]\n  Dep -->|\"사람 승인 (production)\"| Rel[\"CD 2단계 · 출시 (5.4.5): 1->5->25->50% 카나리 / cutover-green\"]\n  Rel -->|\"이상 탐지\"| Rb[\"10~20초 즉시 롤백 (prev-stable=100%)\"]\n  Rel -->|\"100% 승격\"| Post[\"출시 후 운영 (5.4.6): 4대 메트릭 · 드리프트 · 합성 테스트 · 3대 장애 훈련\"]",
        "path": "docs/specs/slices/o2-cd-deploy-release-and-post-release-ops.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/o2-cd-deploy-release-and-post-release-ops.md",
        "code_file_links": [
          {
            "path": ".github/workflows/deploy-cloudrun.yml",
            "basename": "deploy-cloudrun.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
          },
          {
            "path": ".github/workflows/rollout-control.yml",
            "basename": "rollout-control.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/rollout-control.yml"
          },
          {
            "path": ".github/workflows/canary-watchdog.yml",
            "basename": "canary-watchdog.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/canary-watchdog.yml"
          },
          {
            "path": ".github/workflows/drift-check.yml",
            "basename": "drift-check.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/drift-check.yml"
          },
          {
            "path": ".github/workflows/terraform-ref-rollback.yml",
            "basename": "terraform-ref-rollback.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/terraform-ref-rollback.yml"
          },
          {
            "path": ".github/workflows/synthetic-traffic.yml",
            "basename": "synthetic-traffic.yml",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/synthetic-traffic.yml"
          },
          {
            "path": "deploy/rollout.json",
            "basename": "rollout.json",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/rollout.json"
          },
          {
            "path": "scripts/terraform_tag_rollback.py",
            "basename": "terraform_tag_rollback.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/terraform_tag_rollback.py"
          },
          {
            "path": "scripts/run_outage_resilience_drills.py",
            "basename": "run_outage_resilience_drills.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/run_outage_resilience_drills.py"
          },
          {
            "path": "scripts/build_weekly_digest_report.py",
            "basename": "build_weekly_digest_report.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/build_weekly_digest_report.py"
          },
          {
            "path": "scripts/send_weekly_report_email.py",
            "basename": "send_weekly_report_email.py",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/send_weekly_report_email.py"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/specs/DEPLOYMENT_STRATEGY.md",
            "basename": "DEPLOYMENT_STRATEGY.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/DEPLOYMENT_STRATEGY.md"
          },
          {
            "path": "docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md",
            "basename": "0012-terraform-signed-git-tag-rollback-and-safety-gate.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md"
          },
          {
            "path": "docs/runbooks/incident-response.md",
            "basename": "incident-response.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/runbooks/incident-response.md"
          },
          {
            "path": "docs/reference/SRE_OPERATIONS_STANDARD.md",
            "basename": "SRE_OPERATIONS_STANDARD.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reference/SRE_OPERATIONS_STANDARD.md"
          }
        ],
        "markdown": "# O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영\n\n<\!-- [왜] 코드 빌드와 실트래픽 노출을 한 단계로 묶으면 장애가 즉시 전체 사용자에게 번지고, 수동 콘솔 변경은 인프라 드리프트와 고아 과금을 유발한다. -->\n<\!-- [동작] Cloud Native 도서의 '배포와 출시는 별도의 행위(6.7.1)' 원칙을 그대로 구현해, 1단계 배포(트래픽 0% 스테이징·합성 프로브), 2단계 출시(1→5→25→50% 카나리·50:50 A/B·블루-그린 일괄 전환·10~20초 롤백), 출시 후 운영(4대 메트릭·드리프트·서명 태그 롤백·3대 장애 훈련)으로 분리한다. -->\n<\!-- [확인] python3 scripts/test_terraform_tag_rollback.py, python3 scripts/check_deploy_status.py, python3 -m unittest scripts/test_run_outage_resilience_drills.py 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] 월 $10 비용 가드레일(Tier 0) 유지를 위해 Cloud Run min_instances=0과 단일 존 Cloud SQL db-f1-micro를 사용하며 상용 전환 시 Tier 1/2 프리셋과 check_prod_cutover_readiness.py 6항목 통과가 필요하다. -->\n\n> 관점: **3. 운영 · CI/CD 관점 (Cloud Native 기준)** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: Cloud Native 도서의 '배포와 출시는 별도의 행위(6.7.1)' 원칙을 그대로 구현해, 1단계 배포(트래픽 0% 스테이징·합성 프로브), 2단계 출시(1→5→25→50% 카나리·50:50 A/B·블루-그린 일괄 전환·10~20초 롤백), 출시 후 운영(4대 메트릭·드리프트·서명 태그 롤백·3대 장애 훈련)으로 분리한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Img[\"검증 아티팩트 (@sha256 · SLSA v1.0)\"] --> Dep[\"CD 1단계 · 배포 (5.4.4): 트래픽 0% 스테이징 + 15 프로브\"]\n  Dep -->|\"사람 승인 (production)\"| Rel[\"CD 2단계 · 출시 (5.4.5): 1->5->25->50% 카나리 / cutover-green\"]\n  Rel -->|\"이상 탐지\"| Rb[\"10~20초 즉시 롤백 (prev-stable=100%)\"]\n  Rel -->|\"100% 승격\"| Post[\"출시 후 운영 (5.4.6): 4대 메트릭 · 드리프트 · 합성 테스트 · 3대 장애 훈련\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 코드 빌드와 실트래픽 노출을 한 단계로 묶으면 장애가 즉시 전체 사용자에게 번지고, 수동 콘솔 변경은 인프라 드리프트와 고아 과금을 유발한다.\n- **동작 순서**:\n  1. [CD 1단계 · 배포 (Cloud Native 5.4.4 · 6.7.1)] deploy-cloudrun.yml이 ci.yml 재검증 후 @sha256 다이제스트·SLSA v1.0 출처 증명을 부여해 dev 0% 프리뷰 또는 prod green 0% 스테이징 + 15건 읽기 전용 합성 프로브를 수행한다.\n  2. [CD 2단계 · 출시 (Cloud Native 5.4.5 · 6.7.5)] rollout-control.yml이 사람 승인(production 환경) 후 빌드 없이 10~20초 내 카나리 승격(1→5→25→50% A/B 창→100%)·블루-그린 일괄 전환(cutover-green)·비상 롤백(prev-stable=100%)을 실행한다.\n  3. [출시 후 · 불변 인프라 · 관측 · 지속 테스트 (Cloud Native 5.4.6 · 5.5 · 6.7.6 · 6.8.8)] canary-watchdog.yml(30분), ab-guardrail-watchdog.yml, drift-check.yml(일간 Terraform 계획·고아 자원 0건), terraform-ref-rollback.yml(서명 태그 infra-prod-* 격리 worktree 계획), synthetic-traffic.yml(6시간 합성 업무·3자 대사), weekly-ops-report.yml이 상시 감시한다.\n  4. Valkey·PostgreSQL 18·settlebook-api 강제 종료 3대 장애 훈련(run_outage_resilience_drills.py)으로 0건 유실·0원 대사를 실측 검증한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)\n- **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** (`ROLE_PUBSUB_PUSH`) — Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰)\n- **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** (`EXTERNAL_ERP_SIMULATOR`) — Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`deploy-cloudrun.yml`](../../../.github/workflows/deploy-cloudrun.yml) (`.github/workflows/deploy-cloudrun.yml`)\n- [`rollout-control.yml`](../../../.github/workflows/rollout-control.yml) (`.github/workflows/rollout-control.yml`)\n- [`canary-watchdog.yml`](../../../.github/workflows/canary-watchdog.yml) (`.github/workflows/canary-watchdog.yml`)\n- [`drift-check.yml`](../../../.github/workflows/drift-check.yml) (`.github/workflows/drift-check.yml`)\n- [`terraform-ref-rollback.yml`](../../../.github/workflows/terraform-ref-rollback.yml) (`.github/workflows/terraform-ref-rollback.yml`)\n- [`synthetic-traffic.yml`](../../../.github/workflows/synthetic-traffic.yml) (`.github/workflows/synthetic-traffic.yml`)\n- [`rollout.json`](../../../deploy/rollout.json) (`deploy/rollout.json`)\n- [`terraform_tag_rollback.py`](../../../scripts/terraform_tag_rollback.py) (`scripts/terraform_tag_rollback.py`)\n- [`run_outage_resilience_drills.py`](../../../scripts/run_outage_resilience_drills.py) (`scripts/run_outage_resilience_drills.py`)\n- [`build_weekly_digest_report.py`](../../../scripts/build_weekly_digest_report.py) (`scripts/build_weekly_digest_report.py`)\n- [`send_weekly_report_email.py`](../../../scripts/send_weekly_report_email.py) (`scripts/send_weekly_report_email.py`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | 없음 (운영·인프라 전용 슬라이스) |\n| **PostgreSQL 18 테이블** | 없음 |\n| **GitHub Actions 워크플로** | `deploy-cloudrun.yml`, `rollout-control.yml`, `canary-watchdog.yml`, `cd-image-release.yml`, `drift-check.yml`, `terraform-ref-rollback.yml`, `synthetic-traffic.yml`, `ab-guardrail-watchdog.yml`, `weekly-ops-report.yml`, `weekly-adversarial-llm-chaos.yml`, `weekly-email-digest.yml` |\n| **Next.js 화면 라우트** | 없음 |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `TLA+:PubSubOutboxVoucherProtocol.CrashRecoveryNoLoss`\n  - `check_terraform_plan_safety:3LayerDestructiveGuard`\n  - `outage_drills:ValkeyDbWas_ZeroLoss_ZeroKrw`\n- **즉시 검증 명령**:\n  ```bash\n  python3 scripts/test_terraform_tag_rollback.py\n  python3 scripts/check_deploy_status.py\n  python3 -m unittest scripts/test_run_outage_resilience_drills.py\n  ```\n- **연계 정본 문서**:\n  - [`docs/specs/DEPLOYMENT_STRATEGY.md`](../../../docs/specs/DEPLOYMENT_STRATEGY.md)\n  - [`docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md`](../../../docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md)\n  - [`docs/runbooks/incident-response.md`](../../../docs/runbooks/incident-response.md)\n  - [`docs/reference/SRE_OPERATIONS_STANDARD.md`](../../../docs/reference/SRE_OPERATIONS_STANDARD.md)\n- **1차 참고 도서 · 기준 원전**:\n  - Cloud Native (보리스 숄 외) — 5.4.4 배포 단계(CD) · 5.4.5 출시 단계(CD) · 5.4.6 출시 후 · 5.5 모니터링 · 6.7 운용(6.7.1 배포≠출시 · 6.7.6 불변 인프라) · 6.8.8 실서비스 지속 테스트\n  - 데브옵스 엔지니어를 위한 실전 관찰 가능성 엔지니어링 — 가설 기반 디버깅·핵심 분석 루프·구조화 원격 측정\n\n## 6. 적용 경계 및 한계\n\n- 월 $10 비용 가드레일(Tier 0) 유지를 위해 Cloud Run min_instances=0과 단일 존 Cloud SQL db-f1-micro를 사용하며 상용 전환 시 Tier 1/2 프리셋과 check_prod_cutover_readiness.py 6항목 통과가 필요하다."
      },
      {
        "id": "P1",
        "slug": "p1-end-to-end-caching-and-fail-fast",
        "viewpoint": "cross_cutting_policies",
        "order": 11,
        "title": "P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast",
        "subtitle": "열린 금융 금액 ArchUnit #44 전면 차단 vs 허용 4종 단일 권위(Caffeine OR Valkey 8 MGET)",
        "summary": "미마감 금융 API는 전 계층에서 Cache-Control: no-store, private와 ArchUnit #44로 캐시를 금지하고, 저변동 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독 권위(사설 CA TLS·조건부 Lua·1초 읽기 Fail-Fast)로 서빙한다.",
        "why": "금융 금액의 구버전 노출은 회계 사고로 직결되고, 반대로 저변동 설정·마감 월 조회까지 모두 DB로 보내면 HikariCP 풀이 포화된다.",
        "how_steps": [
          "L1~L3(브라우저·Cloud CDN·Next.js): 모든 금융 응답에 no-store, private 및 CDN-Cache-Control: no-store를 기본 강제한다.",
          "L4 단일 권위(A안): Tier 0은 로컬 Caffeine + V21 8B cache_versions 에포크($0), Tier 1/2는 중앙 Valkey 8(단일 RTT MGET·사설 CA TLS·재기동 0->1 오염 차단 조건부 Lua)만 권위 계층으로 둔다.",
          "허용 4개 네임스페이스(UI 프로필·A/B 오버라이드·정산 규칙 스냅샷·마감 월 요약)만 캐싱하고, 열린 금융 패키지가 캐시를 참조하면 ArchUnit #44가 빌드를 차단한다.",
          "L6 PostgreSQL 18 읽기 트랜잭션은 statement_timeout=1,000ms로 제한해 포화 시 503 Retry-After: 2로 즉시 차단한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'",
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'"
        ],
        "limits": "Tier 0 배포에서는 월 $10 비용 가드를 지키기 위해 Memorystore for Valkey·Cloud CDN을 프로비저닝하지 않고 로컬 실스택·Testcontainers에서 검증한다.",
        "actors": [
          "tenant_admin",
          "finance_viewer",
          "public_and_ops_automation"
        ],
        "api_paths": [
          "/api/v1/labs/caching/benchmark",
          "/api/v1/labs/caching/telemetry",
          "/api/v1/admin/ui-profile",
          "/api/v1/rules/effective",
          "/api/v1/reports/daily-settlements"
        ],
        "tables": [
          "cache_versions",
          "tenant_ui_profiles",
          "experiment_rollout_overrides",
          "tenant_settlement_rules",
          "accounting_periods"
        ],
        "workflows": [],
        "frontend_routes": [
          "/labs/caching"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java"
        ],
        "canonical_docs": [
          "docs/specs/CACHING_STRATEGY.md",
          "docs/adr/0007-end-to-end-caching-strategy.md",
          "docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md",
          "docs/anatomy/06_end_to_end_caching_and_fail_fast.md"
        ],
        "formal_checks": [
          "ArchUnit:Rule44_OpenFinancialCacheProhibition",
          "ArchUnit:Rule45_CachePolicyBoundary",
          "Z3:cost_tier0_budget_guardrail"
        ],
        "book_references": [
          "Cloud Native (보리스 숄 외) — 4.4.2 데이터 캐싱 · 6.5.3 캐시 사용하기",
          "Fundamentals of Software Architecture — Ch.15 복제 캐시 대 분산 캐시 대 니어 캐시",
          "Design Patterns for Cloud Native Applications — 4.7.3 캐싱 패턴"
        ],
        "mermaid_diagram": "flowchart LR\n  Req[\"API 요청\"] --> Split{\"열린 금융 금액인가?\"}\n  Split -->|\"예 (원장·주문·미마감 대사)\"| NoStore[\"no-store 강제 · ArchUnit #44 캐시 차단 -> L6 PG 직행\"]\n  Split -->|\"아니오 (허용 4종)\"| AuthCache[\"단일 권위 캐시: Tier 0 Caffeine OR Tier 1/2 Valkey MGET\"]\n  AuthCache -->|\"미스\"| PgFast[\"L6 PostgreSQL 18 (1,000ms Fail-Fast -> 503 Retry-After: 2)\"]",
        "path": "docs/specs/slices/p1-end-to-end-caching-and-fail-fast.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/p1-end-to-end-caching-and-fail-fast.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java",
            "basename": "CacheKeyPolicy.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java",
            "basename": "TwoTierCacheService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java",
            "basename": "CentralValkeyGenerationCoordinator.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java",
            "basename": "ValkeyClientFactory.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java",
            "basename": "ValkeySharedKeyValueCacheAdapter.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java",
            "basename": "CachingLabController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java",
            "basename": "CachingLabService.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/specs/CACHING_STRATEGY.md",
            "basename": "CACHING_STRATEGY.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/CACHING_STRATEGY.md"
          },
          {
            "path": "docs/adr/0007-end-to-end-caching-strategy.md",
            "basename": "0007-end-to-end-caching-strategy.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0007-end-to-end-caching-strategy.md"
          },
          {
            "path": "docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md",
            "basename": "0009-terraform-capacity-tiers-and-single-tier-cache-authority.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md"
          },
          {
            "path": "docs/anatomy/06_end_to_end_caching_and_fail_fast.md",
            "basename": "06_end_to_end_caching_and_fail_fast.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/06_end_to_end_caching_and_fail_fast.md"
          }
        ],
        "markdown": "# P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast\n\n<\!-- [왜] 금융 금액의 구버전 노출은 회계 사고로 직결되고, 반대로 저변동 설정·마감 월 조회까지 모두 DB로 보내면 HikariCP 풀이 포화된다. -->\n<\!-- [동작] 미마감 금융 API는 전 계층에서 Cache-Control: no-store, private와 ArchUnit #44로 캐시를 금지하고, 저변동 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독 권위(사설 CA TLS·조건부 Lua·1초 읽기 Fail-Fast)로 서빙한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*', ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*' 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] Tier 0 배포에서는 월 $10 비용 가드를 지키기 위해 Memorystore for Valkey·Cloud CDN을 프로비저닝하지 않고 로컬 실스택·Testcontainers에서 검증한다. -->\n\n> 관점: **4. 횡단 아키텍처 정책 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 미마감 금융 API는 전 계층에서 Cache-Control: no-store, private와 ArchUnit #44로 캐시를 금지하고, 저변동 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독 권위(사설 CA TLS·조건부 Lua·1초 읽기 Fail-Fast)로 서빙한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Req[\"API 요청\"] --> Split{\"열린 금융 금액인가?\"}\n  Split -->|\"예 (원장·주문·미마감 대사)\"| NoStore[\"no-store 강제 · ArchUnit #44 캐시 차단 -> L6 PG 직행\"]\n  Split -->|\"아니오 (허용 4종)\"| AuthCache[\"단일 권위 캐시: Tier 0 Caffeine OR Tier 1/2 Valkey MGET\"]\n  AuthCache -->|\"미스\"| PgFast[\"L6 PostgreSQL 18 (1,000ms Fail-Fast -> 503 Retry-After: 2)\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 금융 금액의 구버전 노출은 회계 사고로 직결되고, 반대로 저변동 설정·마감 월 조회까지 모두 DB로 보내면 HikariCP 풀이 포화된다.\n- **동작 순서**:\n  1. L1~L3(브라우저·Cloud CDN·Next.js): 모든 금융 응답에 no-store, private 및 CDN-Cache-Control: no-store를 기본 강제한다.\n  2. L4 단일 권위(A안): Tier 0은 로컬 Caffeine + V21 8B cache_versions 에포크($0), Tier 1/2는 중앙 Valkey 8(단일 RTT MGET·사설 CA TLS·재기동 0->1 오염 차단 조건부 Lua)만 권위 계층으로 둔다.\n  3. 허용 4개 네임스페이스(UI 프로필·A/B 오버라이드·정산 규칙 스냅샷·마감 월 요약)만 캐싱하고, 열린 금융 패키지가 캐시를 참조하면 ArchUnit #44가 빌드를 차단한다.\n  4. L6 PostgreSQL 18 읽기 트랜잭션은 statement_timeout=1,000ms로 제한해 포화 시 503 Retry-After: 2로 즉시 차단한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`CacheKeyPolicy.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java`)\n- [`TwoTierCacheService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java`)\n- [`CentralValkeyGenerationCoordinator.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java`)\n- [`ValkeyClientFactory.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java`)\n- [`ValkeySharedKeyValueCacheAdapter.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java`)\n- [`CachingLabController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java`)\n- [`CachingLabService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/labs/caching/benchmark`, `/api/v1/labs/caching/telemetry`, `/api/v1/admin/ui-profile`, `/api/v1/rules/effective`, `/api/v1/reports/daily-settlements` |\n| **PostgreSQL 18 테이블** | `cache_versions`, `tenant_ui_profiles`, `experiment_rollout_overrides`, `tenant_settlement_rules`, `accounting_periods` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/labs/caching` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `ArchUnit:Rule44_OpenFinancialCacheProhibition`\n  - `ArchUnit:Rule45_CachePolicyBoundary`\n  - `Z3:cost_tier0_budget_guardrail`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'\n  ```\n- **연계 정본 문서**:\n  - [`docs/specs/CACHING_STRATEGY.md`](../../../docs/specs/CACHING_STRATEGY.md)\n  - [`docs/adr/0007-end-to-end-caching-strategy.md`](../../../docs/adr/0007-end-to-end-caching-strategy.md)\n  - [`docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md`](../../../docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md)\n  - [`docs/anatomy/06_end_to_end_caching_and_fail_fast.md`](../../../docs/anatomy/06_end_to_end_caching_and_fail_fast.md)\n- **1차 참고 도서 · 기준 원전**:\n  - Cloud Native (보리스 숄 외) — 4.4.2 데이터 캐싱 · 6.5.3 캐시 사용하기\n  - Fundamentals of Software Architecture — Ch.15 복제 캐시 대 분산 캐시 대 니어 캐시\n  - Design Patterns for Cloud Native Applications — 4.7.3 캐싱 패턴\n\n## 6. 적용 경계 및 한계\n\n- Tier 0 배포에서는 월 $10 비용 가드를 지키기 위해 Memorystore for Valkey·Cloud CDN을 프로비저닝하지 않고 로컬 실스택·Testcontainers에서 검증한다."
      },
      {
        "id": "P2",
        "slug": "p2-concurrency-overload-and-zero-trust-security",
        "viewpoint": "cross_cutting_policies",
        "order": 12,
        "title": "P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책",
        "subtitle": "단방향 자문 락 계층, HikariCP 503 역압, 실시간 JWT 회수, Nonce CSP · Fail-Closed 프록시",
        "summary": "누진 로열티·부분 환불·세션 회전·오프보딩 동시 경합에서의 교착을 6단계 전역 자문 락 계층으로 제거하고, 과부하 시 503 Retry-After: 2 역압과 제로 트러스트(실시간 JWT 회수·PathContainer 정규화·Fail-Closed 프록시)를 전 계층에 강제한다.",
        "why": "다중 스레드 동시 쓰기 스큐, 커넥션 풀 자기 교착, 퍼센트 인코딩 경로 우회, 탈취 토큰 재사용은 개별 기능 단위가 아닌 횡단 방어선으로만 막을 수 있다.",
        "how_steps": [
          "전역 자문 락 단방향 순서(tenant -> accounting_period -> store -> order -> outbox)와 @Version 낙관적 잠금으로 40P01 교착과 쓰기 스큐를 차단한다.",
          "HikariCP 풀 포화·잠금 타임아웃을 DatabaseSaturationDetector가 감지해 500 대신 503 Retry-After: 2로 즉시 역압을 반환하고, ApiRateLimitFilter와 RemoteIpValve로 경로 인코딩 우회를 봉쇄한다.",
          "AccessTokenPrincipalVerifier가 세대 카운터로 로그아웃·비밀번호 변경·오프보딩 토큰을 실시간 무효화하며, Next.js runtime-proxy.ts가 Nonce CSP와 /sim/* 자격 증명 제거·경로 탈출 차단을 Fail-Closed로 강제한다.",
          "/labs/concurrency 실험실에서 4축(정합성·처리량·p95 지연·단순성) 잠금 전략을 실시간 비교 검증한다."
        ],
        "verify_commands": [
          "./backend/gradlew -p backend :settlebook-api:test --tests '*ConcurrencyStressIntegrationTest*'",
          "python3 scripts/verify_formal_invariants_z3.py --check",
          "npm --prefix frontend run verify"
        ],
        "limits": "ApiRateLimitFilter는 단일 인스턴스 인메모리 버킷이므로 Tier 1 다중 인스턴스 확장 시 Valkey 분산 속도 제한 또는 Cloud Armor 정책으로 승격한다.",
        "actors": [
          "super_admin",
          "tenant_admin",
          "delivery_platform_webhook",
          "finance_viewer"
        ],
        "api_paths": [
          "/api/v1/labs/concurrency-lab/run",
          "/api/v1/labs/concurrency-lab/runs",
          "/api/v1/labs/report",
          "/api/v1/labs/run"
        ],
        "tables": [
          "refresh_tokens",
          "security_audit_logs",
          "tenant_webhook_secrets",
          "stores",
          "accounting_periods"
        ],
        "workflows": [],
        "frontend_routes": [
          "/login",
          "/labs",
          "/labs/concurrency"
        ],
        "code_files": [
          "backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java",
          "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java",
          "frontend/src/proxy.ts",
          "frontend/src/lib/runtime-proxy.ts",
          "frontend/src/test/frontend-architecture.test.ts"
        ],
        "canonical_docs": [
          "docs/security/owasp-audit-report.md",
          "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
          "docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
          "docs/anatomy/08_adversarial_falsification_experiments.md"
        ],
        "formal_checks": [
          "Z3:rbac_all_protected_endpoints_authenticated",
          "Z3:rbac_finance_viewer_write_blocked",
          "Z3:rbac_super_admin_exclusive_onboard",
          "CodeQL:4LanguageOwaspSecurityExtended",
          "FrontendArch:19BulletproofAndFailClosedRules"
        ],
        "book_references": [
          "JAVA CONCURRENCY IN PRACTICE · 모던 자바 동시성 프로그래밍 — 동시성 불변식·가상 스레드 핀닝 회피",
          "Building Secure and Reliable Systems — 제로 트러스트·심층 방어·과부하 제어",
          "Cloud Native (보리스 숄 외) — 6.2.8 레이트 리미팅과 스로틀링 · 6.3 보안 강화"
        ],
        "mermaid_diagram": "flowchart LR\n  Edge[\"Next.js proxy.ts (Nonce CSP · 경로 탈출 · /sim 자격 제거)\"] --> Rate[\"ApiRateLimitFilter + PathContainer 정규화\"]\n  Rate --> Auth[\"AccessTokenPrincipalVerifier (0ms sid/pwd_ver 회수)\"]\n  Auth --> Lock[\"전역 자문 락 단방향 순서 + @Version\"]\n  Lock --> Shed[\"DatabaseSaturationDetector -> 503 Retry-After: 2\"]",
        "path": "docs/specs/slices/p2-concurrency-overload-and-zero-trust-security.md",
        "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/p2-concurrency-overload-and-zero-trust-security.md",
        "code_file_links": [
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java",
            "basename": "DatabaseSaturationDetector.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java",
            "basename": "AccessTokenPrincipalVerifier.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java",
            "basename": "SecurityRequestPathNormalizer.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java"
          },
          {
            "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java",
            "basename": "ExperimentController.java",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java"
          },
          {
            "path": "frontend/src/proxy.ts",
            "basename": "proxy.ts",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/proxy.ts"
          },
          {
            "path": "frontend/src/lib/runtime-proxy.ts",
            "basename": "runtime-proxy.ts",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/runtime-proxy.ts"
          },
          {
            "path": "frontend/src/test/frontend-architecture.test.ts",
            "basename": "frontend-architecture.test.ts",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/test/frontend-architecture.test.ts"
          }
        ],
        "canonical_doc_links": [
          {
            "path": "docs/security/owasp-audit-report.md",
            "basename": "owasp-audit-report.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/security/owasp-audit-report.md"
          },
          {
            "path": "docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "basename": "0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md"
          },
          {
            "path": "docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
            "basename": "SYSTEM_STRATEGIES_ROADMAP.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reference/SYSTEM_STRATEGIES_ROADMAP.md"
          },
          {
            "path": "docs/anatomy/08_adversarial_falsification_experiments.md",
            "basename": "08_adversarial_falsification_experiments.md",
            "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/08_adversarial_falsification_experiments.md"
          }
        ],
        "markdown": "# P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책\n\n<\!-- [왜] 다중 스레드 동시 쓰기 스큐, 커넥션 풀 자기 교착, 퍼센트 인코딩 경로 우회, 탈취 토큰 재사용은 개별 기능 단위가 아닌 횡단 방어선으로만 막을 수 있다. -->\n<\!-- [동작] 누진 로열티·부분 환불·세션 회전·오프보딩 동시 경합에서의 교착을 6단계 전역 자문 락 계층으로 제거하고, 과부하 시 503 Retry-After: 2 역압과 제로 트러스트(실시간 JWT 회수·PathContainer 정규화·Fail-Closed 프록시)를 전 계층에 강제한다. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ConcurrencyStressIntegrationTest*', python3 scripts/verify_formal_invariants_z3.py --check, npm --prefix frontend run verify 및 python3 scripts/sync_use_cases.py --check --strict로 검증한다. -->\n<\!-- [한계] ApiRateLimitFilter는 단일 인스턴스 인메모리 버킷이므로 Tier 1 다중 인스턴스 확장 시 Valkey 분산 속도 제한 또는 Cloud Armor 정책으로 승격한다. -->\n\n> 관점: **4. 횡단 아키텍처 정책 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)\n\n**요약**: 누진 로열티·부분 환불·세션 회전·오프보딩 동시 경합에서의 교착을 6단계 전역 자문 락 계층으로 제거하고, 과부하 시 503 Retry-After: 2 역압과 제로 트러스트(실시간 JWT 회수·PathContainer 정규화·Fail-Closed 프록시)를 전 계층에 강제한다.\n\n## 1. 흐름 도식\n\n```mermaid\nflowchart LR\n  Edge[\"Next.js proxy.ts (Nonce CSP · 경로 탈출 · /sim 자격 제거)\"] --> Rate[\"ApiRateLimitFilter + PathContainer 정규화\"]\n  Rate --> Auth[\"AccessTokenPrincipalVerifier (0ms sid/pwd_ver 회수)\"]\n  Auth --> Lock[\"전역 자문 락 단방향 순서 + @Version\"]\n  Lock --> Shed[\"DatabaseSaturationDetector -> 503 Retry-After: 2\"]\n```\n\n## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)\n\n- **왜 필요한가**: 다중 스레드 동시 쓰기 스큐, 커넥션 풀 자기 교착, 퍼센트 인코딩 경로 우회, 탈취 토큰 재사용은 개별 기능 단위가 아닌 횡단 방어선으로만 막을 수 있다.\n- **동작 순서**:\n  1. 전역 자문 락 단방향 순서(tenant -> accounting_period -> store -> order -> outbox)와 @Version 낙관적 잠금으로 40P01 교착과 쓰기 스큐를 차단한다.\n  2. HikariCP 풀 포화·잠금 타임아웃을 DatabaseSaturationDetector가 감지해 500 대신 503 Retry-After: 2로 즉시 역압을 반환하고, ApiRateLimitFilter와 RemoteIpValve로 경로 인코딩 우회를 봉쇄한다.\n  3. AccessTokenPrincipalVerifier가 세대 카운터로 로그아웃·비밀번호 변경·오프보딩 토큰을 실시간 무효화하며, Next.js runtime-proxy.ts가 Nonce CSP와 /sim/* 자격 증명 제거·경로 탈출 차단을 Fail-Closed로 강제한다.\n  4. /labs/concurrency 실험실에서 4축(정합성·처리량·p95 지연·단순성) 잠금 전략을 실시간 비교 검증한다.\n\n## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)\n\n### 관여 액터\n\n- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환\n- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS\n- **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** (`ROLE_WEBHOOK`) — HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한\n- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드\n\n### 핵심 코드 파일 (실행·의존 순서)\n\n- [`DatabaseSaturationDetector.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java`)\n- [`AccessTokenPrincipalVerifier.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java`)\n- [`SecurityRequestPathNormalizer.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java`)\n- [`ExperimentController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java`)\n- [`proxy.ts`](../../../frontend/src/proxy.ts) (`frontend/src/proxy.ts`)\n- [`runtime-proxy.ts`](../../../frontend/src/lib/runtime-proxy.ts) (`frontend/src/lib/runtime-proxy.ts`)\n- [`frontend-architecture.test.ts`](../../../frontend/src/test/frontend-architecture.test.ts) (`frontend/src/test/frontend-architecture.test.ts`)\n\n## 4. 연결된 계약 · 테이블 · 워크플로 · 화면\n\n| 자산 분류 | 연결 항목 |\n| :--- | :--- |\n| **API 경로** | `/api/v1/labs/concurrency-lab/run`, `/api/v1/labs/concurrency-lab/runs`, `/api/v1/labs/report`, `/api/v1/labs/run` |\n| **PostgreSQL 18 테이블** | `refresh_tokens`, `security_audit_logs`, `tenant_webhook_secrets`, `stores`, `accounting_periods` |\n| **GitHub Actions 워크플로** | 없음 |\n| **Next.js 화면 라우트** | `/login`, `/labs`, `/labs/concurrency` |\n\n## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서\n\n- **정형 · 아키텍처 불변식**:\n  - `Z3:rbac_all_protected_endpoints_authenticated`\n  - `Z3:rbac_finance_viewer_write_blocked`\n  - `Z3:rbac_super_admin_exclusive_onboard`\n  - `CodeQL:4LanguageOwaspSecurityExtended`\n  - `FrontendArch:19BulletproofAndFailClosedRules`\n- **즉시 검증 명령**:\n  ```bash\n  ./backend/gradlew -p backend :settlebook-api:test --tests '*ConcurrencyStressIntegrationTest*'\n  python3 scripts/verify_formal_invariants_z3.py --check\n  npm --prefix frontend run verify\n  ```\n- **연계 정본 문서**:\n  - [`docs/security/owasp-audit-report.md`](../../../docs/security/owasp-audit-report.md)\n  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)\n  - [`docs/reference/SYSTEM_STRATEGIES_ROADMAP.md`](../../../docs/reference/SYSTEM_STRATEGIES_ROADMAP.md)\n  - [`docs/anatomy/08_adversarial_falsification_experiments.md`](../../../docs/anatomy/08_adversarial_falsification_experiments.md)\n- **1차 참고 도서 · 기준 원전**:\n  - JAVA CONCURRENCY IN PRACTICE · 모던 자바 동시성 프로그래밍 — 동시성 불변식·가상 스레드 핀닝 회피\n  - Building Secure and Reliable Systems — 제로 트러스트·심층 방어·과부하 제어\n  - Cloud Native (보리스 숄 외) — 6.2.8 레이트 리미팅과 스로틀링 · 6.3 보안 강화\n\n## 6. 적용 경계 및 한계\n\n- ApiRateLimitFilter는 단일 인스턴스 인메모리 버킷이므로 Tier 1 다중 인스턴스 확장 시 Valkey 분산 속도 제한 또는 Cloud Armor 정책으로 승격한다."
      }
    ],
    "coverage": {
      "tables": 27,
      "workflows": 19,
      "frontend_routes": 14,
      "actors": 7,
      "personas": 5,
      "viewpoints": 4,
      "slices": 12
    },
    "formal_guarantees": [
      {
        "id": "reverse-coverage",
        "tool": "sync_use_cases.py",
        "badge": "100% 역방향 커버리지",
        "detail": "OpenAPI 76경로 · Flyway 27테이블 · 워크플로 19종 · 화면 14종 미매핑 0건",
        "command": "make use-cases-check"
      },
      {
        "id": "z3-smt",
        "tool": "Z3 5.5.0 SMT Solver",
        "badge": "10/10 UNSAT 증명",
        "detail": "SecurityConfig·18컨트롤러 85엔드포인트 RBAC 6정리 · 쿠폰 10,000 bps · 누진 로열티 · 회계 마감 · Tier 0 $10 가드",
        "command": "python3 scripts/verify_formal_invariants_z3.py --check"
      },
      {
        "id": "tla-tlc",
        "tool": "TLA+ TLC v1.8.0 (2 Specs)",
        "badge": "168,132상태 · 위반 0건",
        "detail": "Pub/Sub·아웃박스·Read-Before-Retry(84,961상태) + 주문·부분환불·취소·2계층 대사·2인 마감(83,171상태) 26,822 고유 상태 전수 탐색 + Java 추적 검증",
        "command": "python3 scripts/verify_tla_protocol.py --check"
      },
      {
        "id": "codeql-owasp",
        "tool": "CodeQL 4-Lang SAST + OWASP",
        "badge": "0 Alerts · Dual-Key",
        "detail": "Java 25·TypeScript·Python·Actions security-extended 오염 추적(0경보) + OWASP Top 10 적대적 스위트 + AES-GCM/HMAC 무중단 이중 키 회전",
        "command": "./backend/gradlew -p backend :settlebook-api:test --tests '*OwaspTop10AdversarialSecurityIntegrationTest*'"
      }
    ]
  },
  "experiments": [
    {
      "id": "01-c1-webhook-contention",
      "order": 1,
      "category": "concurrency",
      "category_label": "동시성 · 정합성",
      "title": "C1. 매장 정산 쓰기 락 — 정액제 vs 누진제 동시 웹훅 경합",
      "summary": "중복 웹훅 선차단과 정액제 무잠금·월매출 조회 생략으로 동일 워밍업(W=2, R=5) 대조에서 정액제(wall 57 ms · freshP50 47 ms)가 누진제(wall 110 ms · freshP50 82 ms) 대비 1.93배 단축되고 쓰기 스큐·오류 0건을 유지한다.",
      "tools": [
        "PostgreSQL 18",
        "Advisory Lock",
        "Idempotency"
      ],
      "metrics_badge": "정액 57 ms vs 누진 110 ms · 오류 0건",
      "command": "make experiment SCENARIO=C1",
      "followup_command": "make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json",
      "evidence_path": "docs/reports/experiments/after.json",
      "evidence_source": "experiment_c1",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/reports/experiments/after.json",
      "evidence_output": "{\n  \"after_W2_R5\": {\n    \"flatRate\": {\n      \"dupP50Ms\": 13,\n      \"dupP95Ms\": 25,\n      \"dupSamples\": 60,\n      \"errors\": 0,\n      \"freshP50Ms\": 47,\n      \"freshP95Ms\": 57,\n      \"freshSamples\": 20,\n      \"measuredRounds\": 5,\n      \"orderCount\": 5,\n      \"royaltyFeeKrw\": 3000,\n      \"wallMs\": 57,\n      \"warmupRounds\": 2\n    },\n    \"tieredProgressive\": {\n      \"dupP50Ms\": 21,\n      \"dupP95Ms\": 44,\n      \"dupSamples\": 60,\n      \"errors\": 0,\n      \"freshP50Ms\": 82,\n      \"freshP95Ms\": 202,\n      \"freshSamples\": 20,\n      \"measuredRounds\": 5,\n      \"orderCount\": 5,\n      \"royaltyFeeKrw\": 4400,\n      \"wallMs\": 110,\n      \"warmupRounds\": 2\n    }\n  },\n  \"baseline_cold_N1\": {\n    \"flatRate\": {\n      \"dupP50Ms\": 68,\n      \"dupP95Ms\": 78,\n      \"errors\": 0,\n      \"freshP50Ms\": 179,\n      \"freshP95Ms\": 239,\n      \"orderCount\": 5,\n      \"royaltyFeeKrw\": 3000,\n      \"wallMs\": 326\n    },\n    \"tieredProgressive\": {\n      \"dupP50Ms\": 21,\n      \"dupP95Ms\": 32,\n      \"errors\": 0,\n      \"freshP50Ms\": 112,\n      \"freshP95Ms\": 247,\n      \"orderCount\": 5,\n      \"royaltyFeeKrw\": 4400,\n      \"wallMs\": 249\n    }\n  }\n}"
    },
    {
      "id": "02-c2-r4-voucher-dispatch",
      "order": 2,
      "category": "concurrency",
      "category_label": "동시성 · 회복성",
      "title": "C2 · R4. 단일 전표 8스레드 폭주 억제 및 Read-Before-Retry",
      "summary": "동일 전표에 8스레드가 동시 전송을 시도할 때 외부 ERP POST 호출을 8 -> 1회로 수렴해 Resilience4j 회로 차단기 오작동(OPEN -> CLOSED)을 방지하고, 504 타임아웃 재시도 시 선조회 GET 1회로 중복 발행을 차단한다.",
      "tools": [
        "Resilience4j",
        "Single-Flight",
        "Read-Before-Retry"
      ],
      "metrics_badge": "ERP POST 8 -> 1회 · 차단기 CLOSED",
      "command": "make experiment SCENARIO=C2",
      "followup_command": "make experiment SCENARIO=R4",
      "evidence_path": "docs/reports/experiments/after.json",
      "evidence_source": "experiment_c2_r4",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/reports/experiments/after.json",
      "evidence_output": "{\n  \"C2_after\": {\n    \"circuitBreakerFailedCallsFromSingleVoucher\": 1,\n    \"circuitBreakerStateAfterSingleVoucher\": \"CLOSED\",\n    \"concurrentCallers\": 8,\n    \"erpPostCallsOn503\": 1,\n    \"erpPostCallsOnSuccess\": 1\n  },\n  \"C2_baseline\": {\n    \"circuitBreakerFailedCallsFromSingleVoucher\": 4,\n    \"circuitBreakerStateAfterSingleVoucher\": \"OPEN\",\n    \"concurrentCallers\": 8,\n    \"erpPostCallsOn503\": 8,\n    \"erpPostCallsOnSuccess\": 8\n  },\n  \"R4_after\": {\n    \"firstAttemptStatus\": \"FAILED\",\n    \"retryAttemptStatus\": \"SENT\",\n    \"totalErpGetProbes\": 1,\n    \"totalErpPostCalls\": 1\n  },\n  \"R4_baseline\": {\n    \"firstAttemptStatus\": \"FAILED\",\n    \"retryAttemptStatus\": \"SENT\",\n    \"totalErpGetProbes\": 0,\n    \"totalErpPostCalls\": 2\n  }\n}"
    },
    {
      "id": "03-c3-r1-r3-reconciliation",
      "order": 3,
      "category": "concurrency",
      "category_label": "3자 대사 · 격리",
      "title": "C3 · R1~R3. 스냅샷 격리 및 외부 정본 2계층 차집합 대사",
      "summary": "실시간 대사 시 스냅샷 고정 시점과 5분 유예로 찢어진 읽기 0건·진행 중 거짓 경보 3 -> 0건을 달성하고, 웹훅 무음 유실(R1)·ERP 수동 삭제/고아(R2)·합계 상쇄 키 불일치(R3)를 외부 2계층 대사로 3/3 탐지한다.",
      "tools": [
        "REPEATABLE READ",
        "Tier-2 Diff",
        "jOOQ"
      ],
      "metrics_badge": "거짓 경보 3 -> 0 · 외부 장애 3/3 탐지",
      "command": "make experiment SCENARIO=C3",
      "followup_command": "make experiment SCENARIO=R1",
      "evidence_path": "docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md",
      "evidence_source": "experiment_c3_r1_r3",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md",
      "evidence_output": "{\n  \"C3_after\": {\n    \"falsePositiveMismatchedOnFreshPending\": 0,\n    \"inFlightClassified\": 2,\n    \"lockConflicts409\": 0,\n    \"p50LatencyMs\": 17,\n    \"p95LatencyMs\": 214,\n    \"tornReads\": 0,\n    \"totalSnapshots\": 8\n  },\n  \"C3_baseline\": {\n    \"falsePositiveMismatchedOnFreshPending\": 3,\n    \"inFlightClassified\": 0,\n    \"lockConflicts409\": 0,\n    \"p50LatencyMs\": 22,\n    \"p95LatencyMs\": 239,\n    \"tornReads\": 0,\n    \"totalSnapshots\": 8\n  },\n  \"R1_R3_after\": {\n    \"R1_silentWebhookDrop_1of5Missing\": {\n      \"detectedByInternalTier1\": false,\n      \"detectedByTier2External\": true,\n      \"internalDiscrepancyKrw\": 0,\n      \"internalStatus\": \"MATCHED\",\n      \"missingOrdersCount\": 1,\n      \"tier2Status\": \"MISMATCHED\"\n    },\n    \"R2_erpManualDeleteAndOrphan\": {\n      \"detectedByInternalTier1\": false,\n      \"detectedByTier2External\": true,\n      \"internalDiscrepancyKrw\": 0,\n      \"internalStatus\": \"MATCHED\",\n      \"missingInErpCount\": 1,\n      \"orphanInErpCount\": 1,\n      \"tier2Status\": \"MISMATCHED\"\n    },\n    \"R3_offsettingSumZeroKeyDivergence\": {\n      \"detectedByInternalTier1\": false,\n      \"detectedByTier2External\": true,\n      \"extraOrdersCount\": 1,\n      \"internalDiscrepancyKrw\": 0,\n      \"internalStatus\": \"MATCHED\",\n      \"missingOrdersCount\": 1,\n      \"tier2Status\": \"MISMATCHED\"\n    }\n  }\n}"
    },
    {
      "id": "04-pg18-ablation-keyset",
      "order": 4,
      "category": "database",
      "category_label": "데이터베이스 · SQL",
      "title": "PostgreSQL 18 24만 행 5단계 변인 소거 실측 (ADR-0002)",
      "summary": "대칭 LOGGED 24만 행 원장(워밍업 3회 + 15회 반복)에서 복합 인덱스(4.8배), 키셋 탐색(87~142배 · 공유 버퍼 -99.85%), 월별 RANGE 파티션 11/12 프루닝 기여도를 개별 분리 실측했다(S0 26.534 ms -> S4 0.115 ms).",
      "tools": [
        "PostgreSQL 18",
        "RANGE Partition",
        "Keyset Seek"
      ],
      "metrics_badge": "26.534 -> 0.115 ms (230.7배) · 버퍼 -99.67%",
      "command": "./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*'",
      "followup_command": "make sql-guard",
      "evidence_path": "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
      "evidence_source": "pg18_ablation",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
      "evidence_output": "PostgreSQL 18.7 (240,000 LOGGED rows, 3 warmup + 15 measured runs):\nS0 (unpartitioned, no index, OFFSET 15000): p50=26.534ms  p95=56.225ms  buffers=20,674\nS1 (+composite index, OFFSET 15000):        p50=5.538ms   p95=8.251ms   buffers=30,260 (4.8x)\nS2 (+keyset seek, unpartitioned):           p50=0.039ms   p95=0.247ms   buffers=46     (142.0x, -99.85%)\nS3 (monthly partition + RLS, OFFSET 15000): p50=10.040ms  p95=18.364ms  buffers=45,426 (11/12 pruned)\nS4 (monthly partition + RLS + keyset):      p50=0.115ms   p95=0.717ms   buffers=69     (230.7x total)"
    },
    {
      "id": "05-caching-6layer-live",
      "order": 5,
      "category": "caching",
      "category_label": "6계층 캐싱 · Fail-Fast",
      "title": "전 계층(L1~L6) 단일 권위 캐싱(A안) · 단일 RTT MGET · 사설 CA TLS (ADR-0007)",
      "summary": "열린 금융 금액은 ArchUnit #44와 no-store로 전면 차단하고, 허용 4종만 Tier 0 로컬 Caffeine 또는 Tier 1/2 중앙 Valkey 8 단독(단일 RTT MGET · 사설 CA TLS · 재기동 0->1 오염 차단)으로 서빙해 1,000 req/s에서 p50 0.88 ms · p95 4.38 ms · 회로 차단기 오발 22,657 -> 0건을 달성했다.",
      "tools": [
        "Valkey 8 MGET",
        "Private-CA TLS",
        "ArchUnit #44"
      ],
      "metrics_badge": "1,000 RPS p50 0.88 ms · CB 오발 0건 · 실스택 8/8",
      "command": "./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'",
      "followup_command": "python3 scripts/verify_caching_strategy_live.py --api-url http://127.0.0.1:18080 --web-url http://127.0.0.1:13000 --require-valkey",
      "evidence_path": "docs/specs/CACHING_STRATEGY.md",
      "evidence_source": "caching_live",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/CACHING_STRATEGY.md",
      "evidence_output": "Cycle 1 Single-Tier Central Valkey (PostgreSQL 18 + Valkey 8, pool=4, 0B local heap):\nl4_valkey_only_read_ramp (1,000 req/s): p50=2.05->0.88ms (-57.1%), p95=10.26->4.38ms (-57.3%), CB-OPEN=22,657->0\nopen_financial_coalescing_storm (400 req/s): p50=2.96->1.98ms, p95=11.36->3.78ms (-66.7%), p99=74.38->11.44ms (-84.6%)\nstampede_invalidation_wave (200 req/s + 24 writes): 6,001/6,001 200, p50=1.32ms, p95=2.66ms\nHardening verified: Private-CA TLS (real valkey:8-alpine), Cluster slot MGET, restart 0->1 immunity, corrupted JSON self-heal\nLive 8-probe stack (verify_caching_strategy_live.py --require-valkey): 8/8 PASS, PG Shared Buffer hit=99.88%"
    },
    {
      "id": "06-k6-capacity-hikaricp",
      "order": 6,
      "category": "load-runtime",
      "category_label": "부하 · 스케일아웃",
      "title": "k6 실부하 수용량 · pool=4 과부하 503 차단 · Cycle 1 비정상 경로 견고화",
      "summary": "pool=4 쓰기 폭주(200 RPS)에서 미처리 HTTP 500 209건을 0건(503 Retry-After: 2)으로 제거하고 p95를 4,417 -> 1,945 ms(-56%), max를 13,691 -> 5,809 ms(-58%)로 단축했으며, mixed 120 RPS 실패 0.00% · 3자 대사 오차 0 KRW · A/A p=0.9774를 유지한다.",
      "tools": [
        "k6",
        "HikariCP 503 Shed",
        "RemoteIpValve"
      ],
      "metrics_badge": "HTTP 500 209 -> 0건 · p95 -56% · 대사 0 KRW",
      "command": "k6 run -e SCENARIO_MODE=mixed loadtest/k6/settlement-capacity-ramp.js",
      "followup_command": "k6 run -e SCENARIO_MODE=ux_analytics_mixed loadtest/k6/settlement-capacity-ramp.js",
      "evidence_path": "loadtest/k6/settlement-capacity-ramp.js",
      "evidence_source": "k6_capacity",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/loadtest/k6/settlement-capacity-ramp.js",
      "evidence_output": "k6 settlement-capacity-ramp.js (Docker PostgreSQL 18 + Valkey 8 + external-simulator + settlebook-api):\nflat_ramp (pool=4, ct=1000ms, inline-flush=true): HTTP 500 209->0 (-100%, clean 503 Retry-After: 2), p95 4,417->1,945ms (-56.0%), max 13,691->5,809ms (-57.6%), platformVsLedger=0 KRW\nmixed (pool=10):              5,250 reqs | error=0.00% | peak=120 RPS | webhook p95=54ms | 3-way diff=0 KRW\nux_analytics_mixed (pool=10): 1,899 reqs | error=0.00% | UX p95=9.56ms | AB p95=9.76ms | A/A p=0.9774"
    },
    {
      "id": "07-java25-aot-coldstart",
      "order": 7,
      "category": "load-runtime",
      "category_label": "런타임 · 카나리 배포",
      "title": "Java 25 Ahead-of-Time Cache + Unpacked 컨테이너 콜드 스타트 단축",
      "summary": "Java 25 AOT Cache(JEP 514/515)와 Spring Boot unpacked 레이아웃 적용으로 1 vCPU 콜드 스타트 중앙값을 settlebook-api 17.17s -> 11.01s(-35.9%), external-simulator 4.58s -> 2.30s(-49.8%)로 단축했다.",
      "tools": [
        "Java 25 AOT",
        "Cloud Run v2",
        "Canary 1->100%"
      ],
      "metrics_badge": "API -35.9% (11.01s) · Sim -49.8% (2.30s)",
      "command": "make rollout-status",
      "followup_command": "make pricing && make deploy-status",
      "evidence_path": "docs/specs/DEPLOYMENT_STRATEGY.md",
      "evidence_source": "java25_aot",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/DEPLOYMENT_STRATEGY.md",
      "evidence_output": "Java 25 Ahead-of-Time Cache (JEP 514/515) + Compact Object Headers (JEP 519) + Unpacked Image (1 vCPU):\nsettlebook-api cold start median:     17.17s -> 11.01s (-35.9%)\nexternal-simulator cold start median:  4.58s ->  2.30s (-49.8%)\nCloud Run v2 rollout policy:           1% -> 5% -> 25% -> 50% -> 100% (10s emergency rollback)"
    },
    {
      "id": "08-nine-layer-verification",
      "order": 8,
      "category": "load-runtime",
      "category_label": "9계층 검증 · docsync",
      "title": "백엔드 9계층 · 프론트엔드 · 인프라 · 보안 기계 실측 봉인",
      "summary": "원시 XML/JSON 산출물 SHA-256 봉인과 docsync v2 재파싱으로 JUnit·ArchUnit·JaCoCo·PITest·Vitest·Trivy·Gitleaks·Terraform·Helm 지표를 단일 사실 원장(facts.v1.json)에서 자동 동기화한다.",
      "tools": [
        "JUnit 5",
        "PITest",
        "docsync v2"
      ],
      "metrics_badge": "JUnit 523/523 · PIT 83.72% · Trivy 0/0",
      "command": "make report-check && make docsync-check",
      "followup_command": "make verify-cost && make tech-stack-check && make site-check",
      "evidence_path": "docs/docsync/facts.v1.json",
      "evidence_source": "facts_snapshot",
      "evidence_url": "https://github.com/coralstay/settlebook/blob/main/docs/docsync/facts.v1.json",
      "evidence_output": "{\n  \"overall_status\": \"PASS\",\n  \"junit_passed\": 523,\n  \"junit_total\": 523,\n  \"junit_suites\": 71,\n  \"archunit_passed\": 49,\n  \"archunit_total\": 49,\n  \"jacoco_line_percent\": 92.8,\n  \"jacoco_branch_percent\": 73.98,\n  \"pitest_score_percent\": 83.72,\n  \"pitest_killed\": 792,\n  \"pitest_total\": 946,\n  \"vitest_passed\": 307,\n  \"vitest_total\": 307,\n  \"vitest_suites\": 95,\n  \"trivy_critical\": 0,\n  \"trivy_high\": 0,\n  \"trivy_passed_checks\": 303,\n  \"gitleaks_findings\": 0,\n  \"helm_passed\": 3,\n  \"helm_total\": 3,\n  \"monthly_gross_usd\": 15.04,\n  \"monthly_net_usd\": 0.0\n}"
    }
  ],
  "architecture_layers": [
    {
      "id": "layer-pure-core",
      "layer": "Layer 1 · Pure Core",
      "name": "순수 함수형 정산·복식부기·통계 코어",
      "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java",
      "count_key": "core_java_files",
      "count_unit": "Java 코어 파일",
      "responsibilities": "원화 오버플로 차단, 반올림·로열티 전략, 복식부기 차대변 균형, 누적 비례 부분 환불, 2표본 Z·SRM 검정",
      "components": [
        "kernel/",
        "settlement/domain/",
        "order/domain/",
        "CsvCellSanitizer"
      ],
      "gates": [
        "PITest 94% (임계치 90%)",
        "jqwik PBT·ActionChain·메타모픽·차분",
        "Checkstyle CC<=7"
      ],
      "verify_cmd": "./backend/gradlew -p backend :settlebook-api:pitest",
      "limit": "외부 입출력·프레임워크 의존성 0개 유지(ArchUnit 강제); 통화 단위는 원화(KRW) 정수 한정",
      "file_count": 51,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java"
    },
    {
      "id": "layer-persistence",
      "layer": "Layer 2 · Persistence",
      "name": "PostgreSQL 18 · Flyway V1~V24 · JPA 쓰기 / jOOQ 읽기 · P6Spy",
      "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java",
      "count_key": "persistence_files",
      "count_unit": "영속성·SQL 파일",
      "responsibilities": "월별 RANGE 파티션·DEFAULT 오염 격리(V22)·비슈퍼유저 분리 역할 타임아웃(V24), 비슈퍼유저 FORCE RLS, @Version 낙관적 잠금, SKIP LOCKED 아웃박스, P6Spy 바인딩 비노출 SQL 관측·4대 이상 탐지, 커버링 인덱스·REPEATABLE READ",
      "components": [
        "db/migration/V1~V24",
        "domain/",
        "tenancy/",
        "jOOQ Repositories",
        "P6Spy"
      ],
      "gates": [
        "ArchUnit 54/54",
        "sql-guard S05/S06",
        "Testcontainers PG 18"
      ],
      "verify_cmd": "./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'",
      "limit": "키셋 탐색은 임의 페이지 점프 미지원; 신규 월 진입 전 파티션 자동 생성(V9) 유지 필수",
      "file_count": 139,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java"
    },
    {
      "id": "layer-security-caching",
      "layer": "Layer 3 · Security & Caching",
      "name": "보안 · 실시간 JWT 회수 · B2B 컴플라이언스 · 6계층 캐싱",
      "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java",
      "count_key": "security_caching_files",
      "count_unit": "보안·캐싱·실험 파일",
      "responsibilities": "RS256 다중 JWKS·sid/pwd_ver 실시간 회수·PathContainer 퍼센트 인코딩 정규화·원자 MFA 복구코드·전역 자문 락·RemoteIpValve, 오프보딩 BEFORE_COMMIT/AFTER_COMMIT L4·CDN 즉시 퇴출, 단일 권위 캐싱(Caffeine OR 중앙 Valkey 8 MGET·사설 CA TLS)",
      "components": [
        "security/",
        "admin/",
        "analytics/",
        "caching/",
        "feature/"
      ],
      "gates": [
        "ArchUnit #44/#54",
        "Cycle 2 보안·회수 통합",
        "Valkey 8 TLS·Fail-Open"
      ],
      "verify_cmd": "./backend/gradlew -p backend :settlebook-api:test --tests '*SecurityAndFinancialHardeningCycle2IntegrationTest*'",
      "limit": "Tier 0($0~$10/월)은 V21 8B 에포크로 운영하며 유료 Memorystore Valkey·Cloud CDN은 Tier 1 전환 시 활성화",
      "file_count": 158,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java"
    },
    {
      "id": "layer-simulator",
      "layer": "Layer 4 · External Simulator",
      "name": "배달 플랫폼 3사 · 외부 회계 ERP 카오스 시뮬레이터",
      "source_path": "backend/external-simulator/src/main/java/com/settlebook/simulator/ExternalSimulatorApplication.java",
      "count_key": "simulator_java_files",
      "count_unit": "시뮬레이터 Java 파일",
      "responsibilities": "배달의민족·쿠팡이츠·요기요 HMAC-SHA256 웹훅 생성, 외부 ERP 503/504 타임아웃·수동 삭제·고아 전표 카오스 주입",
      "components": [
        "delivery/",
        "erp/",
        "chaos/",
        "ExternalSimulatorArchitectureTest"
      ],
      "gates": [
        "Java 25 AOT 2.30s",
        "HMAC-SHA256",
        "C2/R1~R4 재현"
      ],
      "verify_cmd": "./backend/gradlew -p backend :external-simulator:check",
      "limit": "상용 배달사·ERP 비공개 가맹점 인증 대신 계약 스키마와 장애 패턴 검증 전용",
      "file_count": 20,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/external-simulator/src/main/java/com/settlebook/simulator/ExternalSimulatorApplication.java"
    },
    {
      "id": "layer-frontend",
      "layer": "Layer 5 · Bulletproof React",
      "name": "Next.js 16 + React 19 운영 7메뉴 · 실험실 5메뉴 콘솔",
      "source_path": "frontend/src/proxy.ts",
      "count_key": "frontend_files",
      "count_unit": "TS/TSX·E2E 파일",
      "responsibilities": "운영·실험실 워크스페이스 분리, Nonce CSP · /sim/* JWT/Cookie 제거 · Fail-Closed · ..; 경로 탈출 차단, authGeneration 세션 부활 차단 · 지터 Web Lock 갱신, SUPER_ADMIN 전 계층 tenantId 전파 · <main key> 격리, 무리렌더 토스트/텔레메트리 · 가변 폰트 CSS -65%",
      "components": [
        "features/* (15모듈)",
        "proxy.ts",
        "OpenAPI 1:1 계약",
        "Playwright E2E"
      ],
      "gates": [
        "Vitest 382/382 (fast-check 차분·증분)",
        "ESLint TS<=7/TSX<=8",
        "CSS 36.6 KB gzip"
      ],
      "verify_cmd": "npm --prefix frontend run verify",
      "limit": "브라우저 E2E는 모킹 API 기반 standalone 빌드 검증; 실클라우드 라이브 E2E는 별도 합성 트래픽 워크플로 수행",
      "file_count": 322,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/proxy.ts"
    },
    {
      "id": "layer-infra-automation",
      "layer": "Layer 6 · IaC & Verification",
      "name": "GCP Terraform · 카나리 배포 · k6 부하 · 자동 검증 CLI",
      "source_path": "infra/terraform/cloudrun.tf",
      "count_key": "infra_scripts_files",
      "count_unit": "IaC·배포·스크립트 파일",
      "responsibilities": "Tier 0/1/2 Cloud Run v2(WAF LB 인그레스·OIDC) + Cloud SQL 18(6432 풀링/5432 Flyway·database_flags) + Valkey 8 + 조건부 Cloud NAT, 상용 프로필 보존 배포·GKE RemoteIpValve·Argo CD HPA 격리",
      "components": [
        "infra/terraform/",
        "deploy/",
        "loadtest/k6/",
        "scripts/"
      ],
      "gates": [
        "Terraform 16/16",
        "Helm 3/3",
        "Trivy 0/0 · $10 가드"
      ],
      "verify_cmd": "make gcp-validate && make test-pricing && make site-check",
      "limit": "월 실부담 $10 상한 준수를 위해 단일 존 db-f1-micro·min=0 유지(상용 고가용성 전환 시 별도 승인)",
      "file_count": 133,
      "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudrun.tf"
    }
  ],
  "anatomy_chapters": [
    {
      "id": "01_core_pure_domain_and_ddd",
      "order": 1,
      "part": "core",
      "part_label": "Stage 1 · 백엔드 코어·영속성·보안",
      "title": "01. 백엔드 순수 코어와 도메인 주도 설계 (Domain-Driven Design)",
      "summary": "Spring Framework, Jakarta Persistence API (자바 영속성 API), 데이터베이스에 전혀 의존하지 않는 함수형 코어(Functional Core)를 값 객체·전략 패턴·복식부기 계산기·변이 테스트 순서로 역추적한다.",
      "headings": [
        "해부 목표와 검증 기준",
        "의존성 역추적 순서 (1단계 -> 4단계)",
        "통과 확인 명령 및 1줄 파괴 실험"
      ],
      "path": "docs/anatomy/01_core_pure_domain_and_ddd.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/01_core_pure_domain_and_ddd.md",
      "markdown": "# 01. 백엔드 순수 코어와 도메인 주도 설계 (Domain-Driven Design)\n\n> Spring Framework, Jakarta Persistence API (자바 영속성 API), 데이터베이스에 전혀 의존하지 않는 함수형 코어(Functional Core)를 값 객체·전략 패턴·복식부기 계산기·변이 테스트 순서로 역추적한다.\n\n---\n\n## 해부 목표와 검증 기준\n\n- 원화 금액(`long`)과 만분율(`BasisPoints`)을 원시 타입 대신 값 객체(Value Object)로 분리해 부동소수점 오차와 음수·오버플로 경로를 컴파일·실행 경계에서 차단한다.\n- 복식부기 차변 합계 = 대변 합계, 누적 비례 부분 환불 잔차(Penny Allocation) 0원 보존, 2표본 비율 Z-검정·피어슨 카이제곱(Pearson Chi-Square) 표본 비율 불일치(Sample Ratio Mismatch) 함수를 순수 함수로 확인한다.\n- 속성 기반 테스트(`jqwik`)와 변이 테스트(`PITest`)로 경계값 반증을 수행한다.\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 4단계)\n\n### 1단계: 공유 커널 값 객체와 불변식 가드 (`kernel/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 1-1 | [MoneyKrw.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) | 부동소수점 금지, `Math.addExact` · `Math.subtractExact` 기반 오버플로 차단 |\n| 1-2 | [BasisPoints.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/BasisPoints.java) | 수수료율 `0~10,000 bp` (`0.00%~100.00%`) 정수 경계 검증 |\n| 1-3 | [EntrySide.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/EntrySide.java) · [EntryType.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/EntryType.java) | `DEBIT`/`CREDIT` 및 `ORDER_SETTLEMENT`, `PARTIAL_REFUND`, `MANUAL_ADJUSTMENT` 상태 열거형 |\n| 1-4 | [OrderStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/OrderStatus.java) · [VoucherStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/VoucherStatus.java) · [ReconciliationStatus.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ReconciliationStatus.java) | 허용 상태 집합을 문자열이 아닌 열거형 타입으로 고정 |\n| 1-5 | [ContractGuards.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ContractGuards.java) | 계약 경계 검증(`requireAllowed`, `requireBusinessTimestampWindow`, 길이·범위 검사) |\n| 1-6 | [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) | 쉼표 구분 값(CSV) 수식 주입(`=`, `+`, `-`, `@`, `\\t`, `\\r`, 유니코드 선행 공백 포함) 중화 |\n| 1-7 | [PasswordPolicyValidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/PasswordPolicyValidator.java) | 한국인터넷진흥원(KISA) 비밀번호 규칙(길이·문자 조합) 검증 |\n\n### 2단계: 정산 규칙 전략 패턴 (`settlement/domain/rule/`)\n\n규칙 JSON 구조가 늘어나도 조건 분기가 비대해지지 않도록 전략(Strategy) 인터페이스와 불변 레지스트리(Registry)로 분리한다.\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [RoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoundingStrategy.java) | 원화 절사·절상·반올림 전략 인터페이스 |\n| 2-2 | [FloorKrwRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FloorKrwRoundingStrategy.java) · [CeilKrwRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/CeilKrwRoundingStrategy.java) · [HalfUpRoundingStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/HalfUpRoundingStrategy.java) | `RoundingMode` 기반 정수 나눗셈, 음수 입력 차단 |\n| 2-3 | [RoundingStrategyRegistry.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoundingStrategyRegistry.java) | 불변 `Map` 조회, 미등록 정책 즉시 예외 |\n| 2-4 | [RoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoyaltyStrategy.java) · [FlatRateRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FlatRateRoyaltyStrategy.java) · [FixedPerOrderRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/FixedPerOrderRoyaltyStrategy.java) · [TieredProgressiveRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) | 정률·건당 정액·누진 구간 로열티 계산 분리 |\n| 2-5 | [RoyaltyStrategyRegistry.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/RoyaltyStrategyRegistry.java) · [SettlementRuleSpec.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) | 계정과목 코드(`accounts`), 배달비·프로모션 부담 비율, 부가가치세(VAT) 구조 검증 |\n\n### 3단계: 복식부기 정산 엔진과 부분 환불·외부 대사·A/B 통계 계산기\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [SettlementOrderInput.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementOrderInput.java) · [SettlementCalculationResult.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationResult.java) | 불변 `record` 입출력 계약 |\n| 3-2 | [SettlementCalculationEngine.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) | 주문 1건 -> 차변/대변 분개 라인 생성, `sum(DEBIT) == sum(CREDIT)` 사후 불변식 검증, 배달비 미지급(`deliveryFeePayable`) 분리 |\n| 3-3 | [PartialRefundCalculator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) | 누적 다중 부분 환불 시 누적 비례 차감(Cumulative Proration) 적용으로 마지막 1원까지 잔차 0원 보존 |\n| 3-4 | [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) | 외부 정산 명세서와 내부 원장 2계층 대사(플랫폼 축·외부 ERP 축·원인 코드 분류 헬퍼 분해로 순환 복잡도 6 이하 유지) |\n| 3-5 | [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | 2표본 비율 Z-검정, Abramowitz-Stegun 정규 누적분포 근사, 95% 신뢰구간(`[-100, 100]` 클램프), 피어슨 카이제곱 표본 비율 불일치 검정 |\n\n### 4단계: 단위·속성 기반·변이 테스트로 순수 코어 반증하기\n\n| 순서 | 테스트 파일 | 검증 대상 |\n| :--- | :--- | :--- |\n| 4-1 | [SettlementCalculationEngineTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngineTest.java) · [SettlementCalculationEngineEdgeCaseTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngineEdgeCaseTest.java) | 정상 주문·취소·배달비 부담·할인 경계값 |\n| 4-2 | [SettlementPropertyBasedTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java) | 무작위 금액·수수료율 조합에서도 차대변 합계 불변 및 취소 상쇄(0원) 증명 |\n| 4-3 | [PartialRefundCalculatorTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/order/domain/PartialRefundCalculatorTest.java) | 3회 분할 환불(예: `10,000원 -> 3,333 + 3,333 + 3,334`) 잔차 0원 보존 |\n| 4-4 | [ExternalReconciliationEvaluatorUnitTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluatorUnitTest.java) | 외부 정산서 누락·과다·수수료 차이 분류 |\n| 4-5 | [AbExperimentStatisticsTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/analytics/application/AbExperimentStatisticsTest.java) | 표본 부족(`INSUFFICIENT_SAMPLE`), 통계적 유의(`SIGNIFICANT`), 비유한 경계값 차단 |\n| 4-6 | [SettlementEnginePropertyJqwikTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) | `jqwik` 2,000건 속성 기반 검증(100% 쿠폰·음수 미수금 `2590`·비균등 다회 환불 포함) 및 PITest 경계·산술 변이체 표적 사멸(`94.21%`) |\n| 4-7 | [FinancialStateMachineActionChainTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java) · [SettlementMetamorphicVerificationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | `jqwik ActionChain` 4종 상태 머신 참조 모델 대조 및 6대 메타모픽 관계(MR-1~6) 검증 |\n| 4-8 | [DifferentialSettlementOracleTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [DifferentialPostgreSqlReconciliationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) · [IncrementalProjectionAndDeltaParityIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) | 독립 BigDecimal·집합 오라클 3종 차분 대조(3,000+건), 월별 파티션 경계(`2026_11->2026_12`) PG 18 SQL 집계 차분 대조, 15단계 증분 델타·스크래치 10컬럼 동치 및 k-분할 vs 일괄 환불 쌍둥이 0원 동치 검증 |\n\n---\n\n## 통과 확인 명령 및 1줄 파괴 실험\n\n```bash\n./backend/gradlew -p backend :settlebook-api:test \\\n  --tests \"com.settlebook.api.settlement.domain.engine.*\" \\\n  --tests \"com.settlebook.api.order.domain.PartialRefundCalculatorTest\" \\\n  --tests \"com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluatorUnitTest\" \\\n  --tests \"com.settlebook.api.analytics.application.AbExperimentStatisticsTest\"\n./backend/gradlew -p backend :settlebook-api:pitest\n```\n\n- **1줄 파괴 반증**: `PartialRefundCalculator.java`에서 누적 비례 차감 대신 단건 비율 반올림으로 바꾸면 `PartialRefundCalculatorTest`의 3회 분할 환불(`10,000원`) 합계가 `9,999원`으로 어긋나 즉시 실패한다.\n- **확인 기준**: 단위·속성·상태 머신·메타모픽 테스트 실패 0건, PITest 변이 사멸률 `90%` 이상 강제 (`Cycle 5` 기준선 `94.21%`, `993/1,054` 사멸, 미커버 `2`건).\n- **다음 장**: [02. JPA 쓰기와 jOOQ 읽기 분리 · V1~V21 스키마 · 행 수준 보안](02_persistence_jpa_jooq_and_schema.md)"
    },
    {
      "id": "02_persistence_jpa_jooq_and_schema",
      "order": 2,
      "part": "core",
      "part_label": "Stage 1 · 백엔드 코어·영속성·보안",
      "title": "02. JPA 쓰기와 jOOQ 읽기 분리 · V1~V22 스키마 · 행 수준 보안",
      "summary": "Command-Query Responsibility Segregation (명령-조회 책임 분리: JPA 쓰기 + jOOQ 읽기), PostgreSQL 18 다중 테넌트 행 수준 보안(Row-Level Security), Flyway V1~V22 스키마 진화 및 ArchUnit 경계 규칙을 역추적한다.",
      "headings": [
        "영속성 아키텍처 불변식 4원칙",
        "의존성 역추적 순서 (1단계 -> 5단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/02_persistence_jpa_jooq_and_schema.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/02_persistence_jpa_jooq_and_schema.md",
      "markdown": "# 02. JPA 쓰기와 jOOQ 읽기 분리 · V1~V22 스키마 · 행 수준 보안\n\n> Command-Query Responsibility Segregation (명령-조회 책임 분리: JPA 쓰기 + jOOQ 읽기), PostgreSQL 18 다중 테넌트 행 수준 보안(Row-Level Security), Flyway V1~V22 스키마 진화 및 ArchUnit 경계 규칙을 역추적한다.\n\n---\n\n## 영속성 아키텍처 불변식 4원칙\n\n1. **쓰기 경로(Command)**: Jakarta Persistence API (JPA) 애그리거트 루트(`domain/**`)를 통해 도메인 상태 전이 메서드와 `@Version` 낙관적 잠금(Optimistic Locking)으로 변경한다.\n2. **읽기·집계 경로(Query)**: jOOQ 타입 안전 SQL(`DSLContext`)로 필요한 컬럼만 프로젝션하고, 월별 파티션 원장은 `OFFSET` 대신 키셋 페이지네이션(Keyset Pagination)으로 조회한다. `UxAnalyticsRepository`는 JVM 힙 `NOT IN` 목록 대신 단일 패스 커버링 인덱스(`V22`) + `REPEATABLE READ` 읽기 전용 트랜잭션으로 집계한다.\n3. **추가 전용(Append-Only) 원장 보호**: `ledger_entries`, `ledger_lines`, `order_refund_events`, `order_cancellation_events`, `security_audit_logs`, `ux_telemetry_events`는 데이터베이스 트리거와 `@Immutable`로 `UPDATE`/`DELETE`를 차단한다.\n4. **Cloud SQL `rolbypassrls = false` 및 Managed Connection Pooling(`6432`) 호환성**: 비슈퍼유저 운영 데이터베이스 계정에서도 마이그레이션 백필(`V12`·`V20`)과 `DEFAULT` 파티션 감시·격리(`V22`)가 통과하고, PgJDBC `StartupMessage options` 없이도 `database_flags`·역할 기본값·트랜잭션 로컬 `set_config`로 `statement_timeout`/`lock_timeout`을 강제한다.\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 5단계)\n\n### 1단계: Flyway 데이터베이스 스키마 진화 (`V1` -> `V22`)\n\n| 마이그레이션 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| V1 ~ V2 | [V1__init_settlement_ledger.sql](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) · [V2__enable_row_level_security.sql](../../backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql) | 월별 레인지 파티션 원장, 멱등 유니크 키, `ENABLE` + `FORCE ROW LEVEL SECURITY` |\n| V3 ~ V5 | [V3__auth_and_webhook_security.sql](../../backend/settlebook-api/src/main/resources/db/migration/V3__auth_and_webhook_security.sql) · [V4__production_resilience_indexes_and_default_partitions.sql](../../backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql) · [V5__security_rls_child_partitions_and_immutability.sql](../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql) | 자식 파티션 행 수준 보안 상속, 원장 `UPDATE/DELETE` 차단 트리거, 키셋 인덱스 |\n| V6 ~ V9 | [V6__accounting_period_close_and_external_recon_diffs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V6__accounting_period_close_and_external_recon_diffs.sql) · [V7__daily_store_batch_vouchers.sql](../../backend/settlebook-api/src/main/resources/db/migration/V7__daily_store_batch_vouchers.sql) · [V8__p0_p1_immutability_and_dual_approval_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V8__p0_p1_immutability_and_dual_approval_hardening.sql) · [V9__partition_auto_ensure_security_definer.sql](../../backend/settlebook-api/src/main/resources/db/migration/V9__partition_auto_ensure_security_definer.sql) | 회계기간 마감 이중 승인(Maker-Checker), 일별 매장 배치 전표, 자동 파티션 생성 |\n| V10 ~ V11 | [V10__security_audit_logs_and_account_lockout.sql](../../backend/settlebook-api/src/main/resources/db/migration/V10__security_audit_logs_and_account_lockout.sql) · [V11__totp_mfa_and_session_metadata.sql](../../backend/settlebook-api/src/main/resources/db/migration/V11__totp_mfa_and_session_metadata.sql) | 보안 감사 로그 불변 테이블, 계정 잠금, 시간 기반 일회용 비밀번호(TOTP) 다중 인증 및 세션 메타데이터 |\n| V12 | [V12__ddd_optimistic_locking_and_settlement_integrity.sql](../../backend/settlebook-api/src/main/resources/db/migration/V12__ddd_optimistic_locking_and_settlement_integrity.sql) | 가변 애그리거트 `version BIGINT` 낙관적 잠금, `order_refund_events` 멱등 환불 원장, `delivery_fee_payable_krw` 분리, 비슈퍼유저 행 수준 보안 백필 루프 |\n| V13 ~ V16 | [V13__ux_analytics_and_ab_experiments.sql](../../backend/settlebook-api/src/main/resources/db/migration/V13__ux_analytics_and_ab_experiments.sql) · [V14__experiment_rollout_overrides.sql](../../backend/settlebook-api/src/main/resources/db/migration/V14__experiment_rollout_overrides.sql) · [V15__ux_telemetry_retention_policy.sql](../../backend/settlebook-api/src/main/resources/db/migration/V15__ux_telemetry_retention_policy.sql) · [V16__tenant_ab_experiments_registry.sql](../../backend/settlebook-api/src/main/resources/db/migration/V16__tenant_ab_experiments_registry.sql) | 추가 전용 UX 텔레메트리, 런타임 A/B 롤아웃 제어, 90일 보존 주기 정리, 테넌트별 실험 레지스트리 |\n| V17 ~ V20 | [V17__acquisition_attribution_and_visitor_stitching.sql](../../backend/settlebook-api/src/main/resources/db/migration/V17__acquisition_attribution_and_visitor_stitching.sql) · [V18__experiment_exposure_and_payload_config.sql](../../backend/settlebook-api/src/main/resources/db/migration/V18__experiment_exposure_and_payload_config.sql) · [V19__tenant_ui_profiles_and_feature_entitlements.sql](../../backend/settlebook-api/src/main/resources/db/migration/V19__tenant_ui_profiles_and_feature_entitlements.sql) · [V20__order_cancellation_events.sql](../../backend/settlebook-api/src/main/resources/db/migration/V20__order_cancellation_events.sql) | 유입 터치·신원 연결, 2단계 노출 및 JSONB 슬롯 설정, 테넌트 UI 프로필, 불변 주문 취소 원천 테이블 |\n| V21 | [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql) | Tier 0 서버리스 `$0` 일관성을 위한 8바이트 캐시 버전 에포크 테이블 + `FORCE RLS` |\n| V22 | [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) | 스케일 복합·커버링 인덱스 4종, Cloud SQL `FORCE RLS` 호환 `DEFAULT` 파티션 오염 격리(`EXCEPTION WHEN check_violation`) 및 감시 함수(`count_default_partition_rows` · `is_app_role_overprivileged`), `settlebook_app` 최소 권한·역할 기본 타임아웃 |\n\n### 2단계: 테넌트 트랜잭션 실행기와 JPA 애그리거트 기반 (`tenancy/`, `domain/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [TenantContext.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantContext.java) · [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) | 트랜잭션 진입 시 `SELECT set_config('app.current_tenant_id', ?, true)` 주입, `pg_advisory_xact_lock` 래퍼, `1,000 ms` 읽기 Fail-Fast 타임아웃 및 컨텍스트 간 테넌트 조회 포트 |\n| 2-2 | [AssignedIdEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/AssignedIdEntity.java) | 애플리케이션 할당 UUID에서 `Persistable<ID>`로 불필요한 사전 `SELECT` 제거 (`isNew` 플래그 + `@PostLoad`/`@PostPersist`) |\n| 2-3 | [NormalizedOrderEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/NormalizedOrderEntity.java) · [OrderRefundEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/OrderRefundEventEntity.java) · [OrderCancellationEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/OrderCancellationEventEntity.java) | `@Version` 낙관적 잠금, 누적 환불 상한 도메인 메서드, 불변 부분 환불·전액 취소 이력 |\n| 2-4 | [LedgerEntryEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java) · [LedgerLineEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerLineEntity.java) | `@Immutable` 복합키(`LedgerEntryId`, `LedgerLineId`), 차대변 불변 원장 |\n| 2-5 | [AccountingPeriodEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/settlement/AccountingPeriodEntity.java) · [AccountingVoucherEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/voucher/AccountingVoucherEntity.java) · [OutboxEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/outbox/OutboxEventEntity.java) | 상태 전이 메서드(`requestClose`, `approveClose`, `reopen`, `markSent`, `markFailed`)로 무효 전이 차단 |\n| 2-6 | [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) | `OptimisticLockingFailureException` -> HTTP `409 Conflict` 및 읽기 타임아웃 -> HTTP `503 Retry-After: 2` RFC 9457 매핑 |\n\n### 3단계: 웹훅 수집 -> 복식부기 전기 -> 아웃박스 -> 전표 발송 파이프라인\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [BaeminSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/BaeminSimNormalizer.java) · [CoupangEatsSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/CoupangEatsSimNormalizer.java) · [YogiyoSimNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/YogiyoSimNormalizer.java) | 3사 배달 플랫폼 페이로드 -> 공통 `NormalizedDeliveryCommand` 정규화 |\n| 3-2 | [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [DeliveryEventIngestionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java) · [LedgerPostingRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/LedgerPostingRepository.java) | 멱등키 중복 차단, 마감 기간 주문 차단, 단일 트랜잭션 내 원장+일별집계+아웃박스 원자 기록 |\n| 3-3 | [OrderService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderService.java) · [OrderPartialRefundService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/application/OrderPartialRefundService.java) · [OrderQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderQueryRepository.java) · [OrderRefundCommandRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/infra/OrderRefundCommandRepository.java) | 부분 환불 멱등성(`order_refund_events`), 주문별 행 잠금 직렬화, 읽기/쓰기 리포지토리 분리 |\n| 3-4 | [OutboxMessageRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) | `FOR UPDATE SKIP LOCKED`로 다중 인스턴스 중복 발송 차단 |\n| 3-5 | [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DailyStoreBatchVoucherService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DailyStoreBatchVoucherService.java) · [VoucherCommandRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/VoucherCommandRepository.java) · [VoucherQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/VoucherQueryRepository.java) | 일별 매장 배치 전표 멱등 키 생성 및 외부 회계 ERP 발송(`Read-Before-Retry` 프로브 포함) |\n\n### 4단계: 3자 대사, 회계기간 이중 승인, jOOQ 조회 리포지토리\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 4-1 | [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) · [AccountingAdjustmentRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/infra/AccountingAdjustmentRepository.java) · [AccountingSettlementProjectionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/infra/AccountingSettlementProjectionRepository.java) | 마감 요청자 != 승인자(Maker-Checker), 재개방 감사 로그, 수기 조정 분개 + `daily_store_settlements` 투영 동기화 |\n| 4-2 | [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) · [ReconciliationAggregationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) · [ReconciliationAuditRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java) · [ExternalReconciliationSourceRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ExternalReconciliationSourceRepository.java) | 4축 3자 대사(플랫폼 vs 원장 vs 전표 vs 투영) 및 외부 정산서 2계층 차집합 대사 |\n| 4-3 | [LedgerQueryRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/LedgerQueryRepository.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) | 키셋 페이지네이션 원장·일별 정산 전용 jOOQ 조회 계층 |\n\n### 5단계: 49개 ArchUnit 경계 규칙(DDD-1 4계층 · 모듈러 모놀리스)과 정합성 회귀 테스트\n\n| 순서 | 테스트 / 결정 문서 | 검증 대상 |\n| :--- | :--- | :--- |\n| 5-1 | [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) | DDD-1 4계층(`api/application/domain/infra`), 모듈러 모놀리스 4개 바운디드 컨텍스트 격리, 열린 금융 L4 캐시 차단(규칙 #44), 캐싱 리프 경계(규칙 #45) 포함 `49/49` 규칙 |\n| 5-2 | [ModularMonolithDomainEventTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ModularMonolithDomainEventTest.java) | `UserAuthenticatedEvent` · `TenantOnboardedEvent` 순수 레코드 가드 및 커밋 후 발행 검증 |\n| 5-3 | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) | 낙관적 잠금 `409 Conflict`, 분할 환불, 수동 조정 투영 동기화, 역순·교차월 누진 로열티, 지연 취소 파티션 라우팅 |\n| 5-4 | [ADR-0001](../adr/0001-architecture-and-tech-stack.md) · [ADR-0005](../adr/0005-modular-monolith-and-experimentation-boundaries.md) · [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) | DDD + JPA 쓰기 + jOOQ 읽기, 모듈러 모놀리스 4컨텍스트, DDD-1 4계층 결정 기록 |\n\n---\n\n## 통과 확인 명령\n\n```bash\n./backend/gradlew -p backend :settlebook-api:test \\\n  --tests \"com.settlebook.api.ArchitectureBoundaryTest\" \\\n  --tests \"com.settlebook.api.ModularMonolithDomainEventTest\" \\\n  --tests \"com.settlebook.api.SettlementIntegrityRegressionTest\" \\\n  --tests \"com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest\" \\\n  --tests \"com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest\"\n```\n\n- **확인 기준**: ArchUnit `49/49` 통과, `SettlementIntegrityRegressionTest` 전체 통과, `sql-guard` 파괴적 SQL 0건.\n- **다음 장**: [03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드](03_security_compliance_ab_and_tenancy.md)"
    },
    {
      "id": "03_security_compliance_ab_and_tenancy",
      "order": 3,
      "part": "core",
      "part_label": "Stage 1 · 백엔드 코어·영속성·보안",
      "title": "03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드",
      "summary": "전역 자문 락 계층(Global Advisory Lock Hierarchy), RS256 다중 키 회전·sid/pwd_ver 실시간 회수·PathContainer 경로 정규화·TOTP 다중 인증·웹훅 HMAC 검증, 오프보딩 BEFORE_COMMIT/AFTER_COMMIT 캐시·CDN 무효화, Cloud Run OIDC 서비스 간 인증, 순수 커널 도메인 이벤트, 유입 귀속(V17)·2단계 A/B 노출 및 SRM(V18)·테넌트 UI 프로필(V19)을 역추적한다.",
      "headings": [
        "핵심 불변식: 전역 자문 락 계층 (Global Advisory Lock Hierarchy)",
        "의존성 역추적 순서 (1단계 -> 4단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/03_security_compliance_ab_and_tenancy.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/03_security_compliance_ab_and_tenancy.md",
      "markdown": "# 03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드\n\n> 전역 자문 락 계층(Global Advisory Lock Hierarchy), RS256 다중 키 회전·`sid`/`pwd_ver` 실시간 회수·`PathContainer` 경로 정규화·TOTP 다중 인증·웹훅 HMAC 검증, 오프보딩 `BEFORE_COMMIT`/`AFTER_COMMIT` 캐시·CDN 무효화, Cloud Run OIDC 서비스 간 인증, 순수 커널 도메인 이벤트, 유입 귀속(V17)·2단계 A/B 노출 및 SRM(V18)·테넌트 UI 프로필(V19)을 역추적한다.\n\n---\n\n## 핵심 불변식: 전역 자문 락 계층 (Global Advisory Lock Hierarchy)\n\n교착 상태(`SQLSTATE 40P01`)를 구조적으로 제거하기 위해 모든 인증·관리자·컴플라이언스 트랜잭션은 아래 단방향 순서로만 잠금을 획득한다.\n\n```text\n1. tenant-offboard:<tenantId>\n -> 2. admin-users:<tenantId>\n -> 3. user-sessions:<userId> (ID 오름차순; 로그인·리프레시는 SHARED, 변경·폐기는 EXCLUSIVE)\n -> 4. refresh-family:<familyId>\n -> 5. users 행 잠금 (ID 오름차순)\n -> 6. refresh_tokens 행 갱신\n```\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 4단계)\n\n### 1단계: 인증, 실시간 JWT 회수, TOTP 다중 인증, 웹훅 서명 및 속도 제한 (`security/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 1-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) | API·Swagger 체인 공통 `ApiRateLimitFilter` + `JwtTenantContextFilter` 배치, Spring `PathContainer` 디코딩 정규화로 퍼센트 인코딩(`/%61pi/...`) 속도 제한·회수 우회 차단, 비밀번호 변경·MFA 검증 `auth` 티어 편입 |\n| 1-2 | [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [JwtTenantContextFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) | 서명 통과 JWT의 `enabled`·`role`·`tenantActive`·`pwd_ver`·`sid` 활성 세션을 실시간 검증(쓰기·관리자·`/me`·`/sessions`·`/export.csv` 0ms DB 직접 검증, 일반 읽기 5초 세대 가드 캐시로 부활 레이스 차단) |\n| 1-3 | [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [SessionTokenService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SessionTokenService.java) · [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java) · [RefreshTokenRevocationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/RefreshTokenRevocationService.java) | 오프락 BCrypt 전후 `passwordHash`/`passwordChangedAt` 스냅샷 재검증(TOCTOU 차단), `FOR UPDATE` 하 1회용 복구코드 원자 소진(4스레드 재전송·교차 부활 차단), `user-sessions` 공유 락 직렬화 |\n| 1-4 | [AccountSecurityService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccountSecurityService.java) · [TotpAuthenticator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/TotpAuthenticator.java) | RFC 6238 TOTP 등록·검증(기활성 계정 `/mfa/totp/verify` 409 차단 + 오입력 5회 잠금), 단조 증가 `passwordChangedAt`, 비밀번호 변경·전체 로그아웃 시 `PrincipalAccessChangedEvent` 발행 |\n| 1-5 | [WebhookCredentialResolver.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/WebhookCredentialResolver.java) · [WebhookSecretCipher.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/WebhookSecretCipher.java) · [WebhookSignatureVerificationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) | HMAC-SHA256 상수 시간 비교, `prod`/비데모 `serverless` AES-256-GCM 키 미설정 시 Fail-Fast 기동 차단, 이중 키 무중단 로테이션 |\n\n### 2단계: B2B 테넌트 원자적 온보딩, 오프보딩, 사용량 계량, Cloud Run OIDC (`admin/`, `voucher/`, `audit/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [TenantOnboardingService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) | `SUPER_ADMIN` 전용 단일 트랜잭션 온보딩: 테넌트 + 최초 관리자 + 기본 매장 + KST 자정 기준 초기 규칙 + 웹훅 시크릿 원자 생성 |\n| 2-2 | [TenantComplianceService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) · [AdminService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminService.java) · [AdminRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/infra/AdminRepository.java) | 개인정보보호법 파기/오프보딩 상태 전이(`TenantEntity.transitionStatus`), 월별 주문·원장·전표·사용자 사용량 계량(`usage-meter`) |\n| 2-3 | [AdminController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java) · [AdminViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminViews.java) · [SecurityAuditService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditService.java) | `POST /api/v1/admin/tenants/onboard`, `GET /api/v1/admin/compliance/usage-meter`, 불변 보안 감사 기록 |\n| 2-4 | [ErpClientProperties.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientProperties.java) · [ErpClientConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | GCP Metadata Server Cloud Run OIDC ID 토큰 캐싱(`AtomicReference`), JWT `exp - 60s` 선제 갱신, 401/403 1회 재시도, `Redirect.NEVER` 서버 측 요청 위조(SSRF) 방어 |\n\n### 3단계: 순수 커널 이벤트, 유입 귀속(`V17`), A/B 수명 주기·SRM(`V18`), 테넌트 UI 프로필(`V19`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [UserAuthenticatedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/UserAuthenticatedEvent.java) · [TenantOnboardedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/TenantOnboardedEvent.java) · [PrincipalAccessChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/PrincipalAccessChangedEvent.java) · [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) | 외부 프레임워크 무의존 순수 Java `record` 도메인 이벤트; 테넌트 오프보딩 시 `BEFORE_COMMIT` RLS 내 `cache_versions` 에포크 증가 + `AFTER_COMMIT` 즉시 L4·Valkey 퇴출 및 Cloud CDN 태그 퍼지 |\n| 3-2 | [FeatureKey.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureKey.java) · [FeatureFlagDefinition.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureFlagDefinition.java) · [FeatureFlagService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) · [CapabilitiesController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/api/CapabilitiesController.java) · [ProgrammableOpenFeatureProvider.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java) | CNCF OpenFeature 기반 코호트 결정론적 버킷 배정 + `SUPER_ADMIN` 전용 `?tenantId=` 컨텍스트 전환 기능 평가 |\n| 3-3 | [UxTelemetryEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/UxTelemetryEventEntity.java) · [AcquisitionTouchEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/AcquisitionTouchEntity.java) · [VisitorIdentityLinkEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/VisitorIdentityLinkEntity.java) · [TenantAbExperimentEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/TenantAbExperimentEntity.java) | `analytics` 컨텍스트 전용 영속성 격리(`analytics/infra/persistence/`), 추가 전용 텔레메트리·유입 터치·신원 연결 + JSONB 변형 페이로드 |\n| 3-4 | [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [AcquisitionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionService.java) · [AcquisitionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java) · [AcquisitionIdentityStitchingListener.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionIdentityStitchingListener.java) | 비인증 `/api/v1/public/tenants/{tenantCode}` 유입 부트스트랩·터치 기록 + `UserAuthenticatedEvent` 구독을 통한 익명 방문자-로그인 사용자 신원 연결 |\n| 3-5 | [UxAnalyticsViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsViews.java) · [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) · [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | 순수 jOOQ SQL 집계(Intent-to-Treat 노출 분모 + 대상 CTA 필터링 + 교차 버킷 제외) 및 피어슨 카이제곱 SRM 검정 |\n| 3-6 | [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [TenantExperimentRegistryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/TenantExperimentRegistryService.java) · [ExperimentRolloutControlService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/ExperimentRolloutControlService.java) · [UxAnalyticsController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java) | 실험 레지스트리 CRUD와 런타임 롤아웃 제어 분리, 2단계 노출(`ASSIGNED`/`VIEWED`), [ExperimentRolloutOverrideLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/ExperimentRolloutOverrideLookup.java) · [TenantExperimentRegistryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantExperimentRegistryLookup.java) 포트 |\n| 3-7 | [TenantUiProfileEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantUiProfileEntity.java) · [TenantUiProfileLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantUiProfileLookup.java) · [TenantUiProfileService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantUiProfileService.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) · [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java) | 데이터베이스 기반 테넌트 UI 프로필, `TenantDirectoryLookup` 읽기 전용 포트를 통한 컨텍스트 협업, 허용 팔레트 5종·7개 기능 권한 관리 |\n\n### 4단계: 통합·계약 테스트, 가드레일 워치독 및 OpenAPI 3.1 스냅샷 동기화\n\n| 순서 | 테스트 / 계약 파일 | 검증 대상 |\n| :--- | :--- | :--- |\n| 4-1 | [ComplianceHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ComplianceHardeningIntegrationTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) · [TenantUiProfileIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/TenantUiProfileIntegrationTest.java) | 테넌트 온보딩·오프보딩, 실시간 RS256 회수·퍼센트 인코딩 차단·4스레드 MFA 복구코드 원자성·오프보딩 L4/CDN 퇴출, 사용량 계량, 테넌트 UI 프로필 |\n| 4-2 | [AcquisitionAttributionIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/AcquisitionAttributionIntegrationTest.java) · [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) | 공개 `/tenants/{tenantCode}` 유입·신원 연결·퍼널 집계, 2단계 노출, 실험 `PATCH`/`archive`/`restore`, SRM·교차 버킷 제외, 행 수준 보안 격리 |\n| 4-3 | [DtoContractGuardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/DtoContractGuardTest.java) · [OpenApiContractSnapshotTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java) · [settlebook-v1.openapi.json](../../contracts/openapi/settlebook-v1.openapi.json) | 요청/응답 DTO 널 안전성·경계값 및 OpenAPI 3.1.0 1:1 스냅샷 일치 |\n| 4-4 | [evaluate_ab_guardrail.py](../../scripts/evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) · [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | SRM 위반 즉시 롤백 게이트 + 다중 테넌트 일괄 순회 워치독 + 개인정보보호법·KISA 추적표 |\n\n---\n\n## 통과 확인 명령\n\n```bash\n./backend/gradlew -p backend :settlebook-api:test \\\n  --tests \"com.settlebook.api.ComplianceHardeningIntegrationTest\" \\\n  --tests \"com.settlebook.api.AcquisitionAttributionIntegrationTest\" \\\n  --tests \"com.settlebook.api.UxAnalyticsIntegrationTest\" \\\n  --tests \"com.settlebook.api.TenantUiProfileIntegrationTest\" \\\n  --tests \"com.settlebook.api.DtoContractGuardTest\" \\\n  --tests \"com.settlebook.api.OpenApiContractSnapshotTest\"\n```\n\n- **확인 기준**: 6개 통합·계약 스위트 전체 통과, 실패 0건.\n- **다음 장**: [04. Bulletproof React 프론트엔드 구조와 기계적 가드레일](04_frontend_bulletproof_and_guardrails.md)"
    },
    {
      "id": "04_frontend_bulletproof_and_guardrails",
      "order": 4,
      "part": "frontend-cache",
      "part_label": "Stage 2 · 프론트엔드·실험실·6계층 캐싱",
      "title": "04. Bulletproof React 프론트엔드 구조와 기계적 가드레일",
      "summary": "코드 리뷰 구두 합의 대신 린트·타입·정적 아키텍처 테스트로 기계적 가드레일을 세우고, Next.js 16 + React 19 코드베이스를 features/{components,hooks,model,index.ts} 단위로 분리한 구조를 역추적한다.",
      "headings": [
        "기계적 가드레일 6원칙 (ESLint + frontend-architecture.test.ts 강제)",
        "의존성 역추적 순서 (1단계 -> 5단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/04_frontend_bulletproof_and_guardrails.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/04_frontend_bulletproof_and_guardrails.md",
      "markdown": "# 04. Bulletproof React 프론트엔드 구조와 기계적 가드레일\n\n> 코드 리뷰 구두 합의 대신 린트·타입·정적 아키텍처 테스트로 기계적 가드레일을 세우고, Next.js 16 + React 19 코드베이스를 `features/{components,hooks,model,index.ts}` 단위로 분리한 구조를 역추적한다.\n\n---\n\n## 기계적 가드레일 6원칙 (ESLint + `frontend-architecture.test.ts` 강제)\n\n1. **Zero Warnings 기준선**: `eslint . --max-warnings 0`과 `tsc --noEmit` 0오류를 기본 게이트로 고정한다.\n2. **React 19 Compiler 안전성**: `react-hooks/set-state-in-effect`와 `AbortController` 기반 수명 주기 격리로 경쟁 상태(Race Condition)를 제거한다.\n3. **비결정성·보안 우회 금지**: 프로덕션 UI·훅에서 `Math.random`, `localStorage`, `@ts-ignore`, 원시 `fetch`/`window.fetch`, 외부 QR 이미지 호스트 호출을 정적 스캐너로 차단한다.\n4. **도메인별 타입·API 분리**: 단일 `types.ts` 대신 `api/types/{auth,settlement,admin,experiment,analytics}.ts`로 쪼개고 배럴(Barrel)로 재노출한다.\n5. **모듈 크기 300줄·순환 복잡도 상한(`ADR-0006`)**: `eslint.config.mjs`가 순수 TypeScript·훅 `complexity <= 7`, TSX 컴포넌트·페이지 `complexity <= 8`, `max-depth <= 2`, `max-params <= 5`를 오류로 차단하고 `frontend-architecture.test.ts`가 300줄 상한을 검증한다.\n6. **프록시 경로 탈출·자격 증명 격리 방어 (`Cycle 4`)**: `proxy.ts`와 `runtime-proxy.ts`에서 퍼센트 인코딩·매트릭스 세미콜론·널 바이트·제어 문자(`..`, `..;`, `;`, `%2e`, `%2f`, `%5c`, `%3b`, `%00`, `0x00~0x1F`) 경로 탈출을 HTTP `400`으로 선차단하고, `/sim/*` 전 요청에서 최종 사용자 `Authorization`·`Cookie` 헤더를 무조건 제거하며, `SIM_MUTATION_REQUIRE_AUTH`와 `chaos_simulator` 권한을 Fail-Closed로 강제하고 업스트림 `429`/`503` 및 `Retry-After`를 `401`로 오분류하지 않고 보존한다.\n7. **세션 동기화·리렌더 격리·CSS 최적화 (`Cycle 4`)**: `session-sync.ts`/`http-core.ts`의 단조 `authGeneration`으로 로그아웃/로그인 직후 지연 `refresh` 세션 부활을 차단하고, `useAuthSessionSync`는 React 19 Strict Mode 안전 `hydrationSettled`·`90~120s` 암호학적 지터 선제 갱신·일시 `503`/`429` 세션 보존·단일 `BroadcastChannel` 소유권을 강제한다. `AuthToastContext`와 `useSyncExternalStore` 텔레메트리 스토어 분리로 클릭·스크롤·토스트 발생 시 전역 리렌더를 제거하고, `layout.tsx` 가변 폰트 정적 weight 배열 제거로 CSS gzip을 `105 KB -> 36.6 KB(-65%)` 절감했다.\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 5단계)\n\n### 1단계: 기계적 가드레일 (린트 + 정적 아키텍처 테스트)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 1-1 | [eslint.config.mjs](../../frontend/eslint.config.mjs) | UI 원시 `fetch`·`Math.random`·하위 HTTP/gRPC 임포트 차단 + `ADR-0006` 복잡도 상한(`TS <= 7`, `TSX <= 8`, `max-depth <= 2`, `max-params <= 5`) |\n| 1-2 | [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) | UI·TS 로직 모듈 300줄 상한, `@ts-ignore`/`Math.random`/`localStorage`/외부 QR 금지, SEO/GEO 라우트 존재 강제 |\n\n### 2단계: React 19 비동기 공용 훅과 순수 유틸리티 (`hooks/`, `lib/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [use-async-resource.ts](../../frontend/src/hooks/use-async-resource.ts) · [use-async-resource.test.tsx](../../frontend/src/hooks/use-async-resource.test.tsx) | `queryKey` 변경 시 stale 데이터 격리, `AbortController` 취소, `enabled` 재활성화 epoch 관리, 동기 예외 포착 |\n| 2-2 | [use-async-action.ts](../../frontend/src/hooks/use-async-action.ts) | 중복 클릭 방지(`isRunning`), 언마운트 후 상태 갱신 차단 |\n| 2-3 | [qr-svg.ts](../../frontend/src/lib/qr-svg.ts) · [qr-matrix.ts](../../frontend/src/lib/qr/qr-matrix.ts) · [qr-reed-solomon.ts](../../frontend/src/lib/qr/qr-reed-solomon.ts) · [qr-svg.test.ts](../../frontend/src/lib/qr-svg.test.ts) | 외부 네트워크 호출 없이 브라우저 오프라인에서 TOTP QR 코드 SVG 직접 생성(파사드 + `lib/qr/*` 4모듈 분해) |\n| 2-4 | [csv-download.ts](../../frontend/src/lib/csv-download.ts) · [csv-download.test.ts](../../frontend/src/lib/csv-download.test.ts) | MIME 타입 명시(`text/csv`, `application/json`) 및 UTF-8 BOM 처리 |\n\n### 3단계: 도메인별 API 계약과 타입 분리 (`api/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [auth.ts](../../frontend/src/api/types/auth.ts) · [settlement.ts](../../frontend/src/api/types/settlement.ts) · [admin.ts](../../frontend/src/api/types/admin.ts) · [experiment.ts](../../frontend/src/api/types/experiment.ts) · [analytics.ts](../../frontend/src/api/types/analytics.ts) | 도메인별 DTO 타입 분리 + [types.ts](../../frontend/src/api/types.ts) 배럴 재노출 |\n| 3-2 | [http-core.ts](../../frontend/src/api/http-core.ts) · [http-error.ts](../../frontend/src/api/http-error.ts) · [session-sync.ts](../../frontend/src/api/session-sync.ts) · [client.ts](../../frontend/src/api/client.ts) · [admin-api.ts](../../frontend/src/api/admin-api.ts) · [settlement-api.ts](../../frontend/src/api/settlement-api.ts) | `authGeneration` 지연 갱신 폐기 · `401` 단일 비행 갱신(계정 보안 `/api/v1/auth/*` Bearer 챌린지 지원) · 일시 `503`/`429` 세션 보존 · 단일 `BroadcastChannel` · `SUPER_ADMIN` `tenantId` 자동 전파 · RFC 9457 평면 객체 엄격 파싱 |\n\n### 4단계: 기능 모듈 분해 패턴 (훅 + 프레젠테이션 컴포넌트)\n\n| 모듈 | 상태 훅 | 분해된 프레젠테이션 컴포넌트 |\n| :--- | :--- | :--- |\n| 계정 보안 / MFA | [use-account-security.ts](../../frontend/src/features/security/hooks/use-account-security.ts) | [account-security-modal.tsx](../../frontend/src/features/security/components/account-security-modal.tsx) · [totp-mfa-section.tsx](../../frontend/src/features/security/components/totp-mfa-section.tsx) · [active-sessions-section.tsx](../../frontend/src/features/security/components/active-sessions-section.tsx) |\n| 동시성 실험실 | [use-concurrency-lab.ts](../../frontend/src/features/concurrency-lab/hooks/use-concurrency-lab.ts) · [concurrency-lab-helpers.ts](../../frontend/src/features/concurrency-lab/model/concurrency-lab-helpers.ts) | [concurrency-lab-console.tsx](../../frontend/src/features/concurrency-lab/components/concurrency-lab-console.tsx) · [axis-gauge-header.tsx](../../frontend/src/features/concurrency-lab/components/axis-gauge-header.tsx) · [variant-comparison-card.tsx](../../frontend/src/features/concurrency-lab/components/variant-comparison-card.tsx) · [run-history-timeline.tsx](../../frontend/src/features/concurrency-lab/components/run-history-timeline.tsx) |\n| 회계기간 마감 | [use-accounting-period.ts](../../frontend/src/features/reconciliation/hooks/use-accounting-period.ts) · [period-validation.ts](../../frontend/src/features/reconciliation/model/period-validation.ts) | [accounting-period-panel.tsx](../../frontend/src/features/reconciliation/components/accounting-period-panel.tsx) · [period-audit-history-table.tsx](../../frontend/src/features/reconciliation/components/period-audit-history-table.tsx) · [manual-adjustment-form.tsx](../../frontend/src/features/reconciliation/components/manual-adjustment-form.tsx) |\n| 운영·주문·대사 콘솔 | [use-admin-console.ts](../../frontend/src/features/admin/hooks/use-admin-console.ts) · [use-orders-console.ts](../../frontend/src/features/orders/hooks/use-orders-console.ts) · [use-reconciliation-console.ts](../../frontend/src/features/reconciliation/hooks/use-reconciliation-console.ts) | [admin/page.tsx](../../frontend/src/app/admin/page.tsx) · [orders/page.tsx](../../frontend/src/app/orders/page.tsx) · [reconciliation/page.tsx](../../frontend/src/app/reconciliation/page.tsx) · [tier1-recon-tab.tsx](../../frontend/src/features/reconciliation/components/tier1-recon-tab.tsx) |\n| 규제·사용량·시뮬레이터 | [use-compliance-audit.ts](../../frontend/src/features/admin/hooks/use-compliance-audit.ts) · [use-simulator-deck.ts](../../frontend/src/features/simulator/hooks/use-simulator-deck.ts) | [compliance-audit-tab.tsx](../../frontend/src/features/admin/components/compliance-audit-tab.tsx) · [audit-summary-and-anomalies.tsx](../../frontend/src/features/admin/components/audit-summary-and-anomalies.tsx) · [immutable-audit-log-table.tsx](../../frontend/src/features/admin/components/immutable-audit-log-table.tsx) · [webhook-preset-grid.tsx](../../frontend/src/features/simulator/components/webhook-preset-grid.tsx) |\n\n### 5단계: Next.js 16 Proxy 보안 경계 (`proxy.ts`, `runtime-proxy.ts`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 5-1 | [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) · [runtime-proxy.test.ts](../../frontend/src/lib/runtime-proxy.test.ts) | `..`, `..;`, `;`, `%2e`, `%2f`, `%5c`, `%3b`, `%00`, ASCII 제어 문자 사전 거부(HTTP `400`) + `SIM_MUTATION_REQUIRE_AUTH` 기본 Fail-Closed + URL 조합 후 동일 오리진·접두사 재검증 |\n| 5-2 | [proxy.ts](../../frontend/src/proxy.ts) · [proxy.test.ts](../../frontend/src/proxy.test.ts) | OWASP 보안 헤더 + 요청별 Nonce CSP, `/sim/*` 전 요청 `Authorization`·`Cookie` 무조건 제거, `chaos_simulator !== true` Fail-Closed(`403 feature-disabled`), 업스트림 `429`/`503` + `Retry-After` 보존 |\n\n---\n\n## 통과 확인 명령\n\n```bash\nnpm --prefix frontend run lint\nnpm --prefix frontend run typecheck\nnpx --prefix frontend vitest run src/test/frontend-architecture.test.ts src/hooks/use-async-resource.test.tsx src/lib/qr-svg.test.ts src/proxy.test.ts\n```\n\n- **확인 기준**: ESLint 0 경고, TypeScript 0 오류, 아키텍처·훅·프록시 단위 테스트 전체 통과.\n- **다음 장**: [05. 운영·실험실 분리 · 유입 포털 · 다중 화면 A/B · SEO/GEO](05_frontend_labs_ux_ab_and_seo_geo.md)"
    },
    {
      "id": "05_frontend_labs_ux_ab_and_seo_geo",
      "order": 5,
      "part": "frontend-cache",
      "part_label": "Stage 2 · 프론트엔드·실험실·6계층 캐싱",
      "title": "05. 운영·실험실 분리 · 공개 유입 포털 · 다중 화면 A/B · SEO/GEO",
      "summary": "Settlebook 콘솔에서 정산 운영 메뉴(7개)와 엔지니어링 실험실(/labs/*)을 워크스페이스 단위로 분리하고, 테넌트 공개 유입 포털(/tenants/[tenantCode]), 0원 퍼스트파티 UX 태깅·2단계 노출(useTenantExperimentSlot), 표본 크기 계산기, UiProfileTab·TenantSwitcher, SEO/GEO(/llms.txt) 구현을 역추적한다.",
      "headings": [
        "워크스페이스 분리 및 데이터 흐름",
        "의존성 역추적 순서 (1단계 -> 4단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/05_frontend_labs_ux_ab_and_seo_geo.md",
      "markdown": "# 05. 운영·실험실 분리 · 공개 유입 포털 · 다중 화면 A/B · SEO/GEO\n\n> Settlebook 콘솔에서 정산 운영 메뉴(7개)와 엔지니어링 실험실(`/labs/*`)을 워크스페이스 단위로 분리하고, 테넌트 공개 유입 포털(`/tenants/[tenantCode]`), 0원 퍼스트파티 UX 태깅·2단계 노출(`useTenantExperimentSlot`), 표본 크기 계산기, `UiProfileTab`·`TenantSwitcher`, SEO/GEO(`/llms.txt`) 구현을 역추적한다.\n\n---\n\n## 워크스페이스 분리 및 데이터 흐름\n\n- **정산 운영 워크스페이스(7개 메뉴)**: `/` 개요 대시보드, `/ledgers`, `/orders`, `/rules`, `/reconciliation`, `/vouchers`, `/admin`.\n- **엔지니어링 실험실(`/labs/*` + 레거시 307 `Cache-Control: no-store` 리디렉션)**: `/labs` 허브, `/labs/concurrency` 동시성·락·3자 대사, `/labs/simulator` 웹훅·ERP 카오스, `/labs/ux-analytics` UX 태깅·A/B 리포트, `/labs/caching` 6계층 캐싱 검증.\n- **수집 파이프라인**: 운영 화면 클릭·스크롤·분노 클릭·Web Vitals -> `POST /api/v1/analytics/events` -> PostgreSQL `V13~V18` + OpenFeature 코호트 -> `GET /api/v1/analytics/reports/ab-summary` + CSV/JSON 내보내기.\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 4단계)\n\n### 1단계: 정산 서비스 기능 vs 엔지니어링 실험실 메뉴 분리\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 1-1 | [nav-config.ts](../../frontend/src/components/layout/nav-config.ts) | `CORE_PRODUCT_NAV_ITEMS`(7개 정산 기능)와 `ENGINEERING_LAB_NAV_ITEMS`(실험실 메뉴) 단일 정본 정의 |\n| 1-2 | [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx) · [authenticated-console-chrome.tsx](../../frontend/src/app/_components/authenticated-console-chrome.tsx) · [console-sidebar.tsx](../../frontend/src/components/layout/console-sidebar.tsx) · [tenant-switcher.tsx](../../frontend/src/features/auth/components/tenant-switcher.tsx) · [console-shell.test.tsx](../../frontend/src/app/_components/console-shell.test.tsx) | 상단 워크스페이스 전환기(`정산 운영` / `실험실`) 분리, `DynamicLoginScreen` 분할 + 보호 경로 크롬 병렬 프리로드, `<main key={tenantScopeKey}>` 교차 테넌트 격리(전환 시 `TenantSwitcher` 유지) |\n| 1-3 | [feature-lab-matrix.ts](../../frontend/src/features/labs/model/feature-lab-matrix.ts) · [labs/page.tsx](../../frontend/src/app/labs/page.tsx) · [labs/page.test.tsx](../../frontend/src/app/labs/page.test.tsx) | 정산 기능 -> 동시성·락·균형 현상 -> 실험실 재현 매트릭스 카드 + `hasFeature` 게이팅 |\n| 1-4 | [labs/concurrency/page.tsx](../../frontend/src/app/labs/concurrency/page.tsx) · [labs/simulator/page.tsx](../../frontend/src/app/labs/simulator/page.tsx) · [proxy.ts](../../frontend/src/proxy.ts) · [ExperimentController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java) | `/labs/*` · `/api/v1/labs/*` · `/api/labs/grpc/*` 네임스페이스 통합 및 레거시 `/concurrency-lab` · `/simulator` 비캐시 HTTP 307(`Cache-Control: no-store`, RFC 9110/9111/7538 근거) 리디렉션 |\n\n### 2단계: 공개 유입 포털(`/tenants/[tenantCode]`), 퍼스트파티 UX 태깅 및 다중 화면 A/B 슬롯\n\n외부 분석 SaaS(Google Analytics, Mixpanel 등) 없이 자체 수집하며 개인정보를 남기지 않는다.\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [acquisition.ts](../../frontend/src/lib/ux-telemetry/acquisition.ts) · [acquisition.test.ts](../../frontend/src/lib/ux-telemetry/acquisition.test.ts) · [use-public-tenant-portal.ts](../../frontend/src/features/tenants/hooks/use-public-tenant-portal.ts) | 테넌트별 공개 유입 포털: 익명 방문자 ID 생성(`X-Settlebook-Visitor`), UTM·referrer 호스트 수집, 테넌트 브랜드명·강조색·랜딩 카피 렌더링 |\n| 2-2 | [tracker.ts](../../frontend/src/lib/ux-telemetry/tracker.ts) · [tracker.test.ts](../../frontend/src/lib/ux-telemetry/tracker.test.ts) · [web-vitals.ts](../../frontend/src/features/analytics/model/web-vitals.ts) | `data-track-id` 우선 추출, 내부 상대 경로만 허용, 스크롤 깊이(`25/50/75/100%`), `RageClickDetector`, 네이티브 `PerformanceObserver` Web Vitals |\n| 2-3 | [ux-telemetry-provider.tsx](../../frontend/src/features/analytics/components/ux-telemetry-provider.tsx) · [use-telemetry-queue.ts](../../frontend/src/features/analytics/hooks/use-telemetry-queue.ts) · [use-telemetry-dom-listeners.ts](../../frontend/src/features/analytics/hooks/use-telemetry-dom-listeners.ts) · [use-tenant-experiment-slot.ts](../../frontend/src/features/analytics/hooks/use-tenant-experiment-slot.ts) · [use-tenant-experiment-slot.test.tsx](../../frontend/src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx) | `useUxTelemetryActions` + `useSyncExternalStore` 분리로 클릭·스크롤 전역 리렌더 0건, 테넌트 전환 시 대기 큐 초기화, `subscribeWebVitals` 선등록 + `keepalive` 우회로 탭 닫기 시 최종 LCP/INP/CLS 손실 차단, `SUPER_ADMIN` `activeTenantId` 지원 |\n| 2-4 | [page.tsx](../../frontend/src/app/page.tsx) · [orders/page.tsx](../../frontend/src/app/orders/page.tsx) · [reconciliation/page.tsx](../../frontend/src/app/reconciliation/page.tsx) · [ui-profile-tab.tsx](../../frontend/src/features/admin/components/ui-profile-tab.tsx) | `/`, `/orders`, `/reconciliation` 3개 화면 지정 슬롯에 `useTenantExperimentSlot` 연결 + `/admin` `UiProfileTab`에서 브랜드·팔레트·기능 권한 7종 편집 |\n\n### 3단계: UX 태깅 + 유입 퍼널 + 표본 계산기 + A/B 수명 주기 콘솔 (`/labs/ux-analytics`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [analytics-api.ts](../../frontend/src/api/analytics-api.ts) · [use-ux-ab-report.ts](../../frontend/src/features/analytics/hooks/use-ux-ab-report.ts) · [sample-size.ts](../../frontend/src/features/analytics/model/sample-size.ts) · [sample-size.test.ts](../../frontend/src/features/analytics/model/sample-size.test.ts) | A/B 리포트·유입 퍼널 조회, 실험 `PATCH`/`archive`/`restore`, 2표본 비율 검정력(80% Power, alpha 0.05) 최소 표본·소요일 계산기 |\n| 3-2 | [tenant-experiment-registry-card.tsx](../../frontend/src/features/analytics/components/tenant-experiment-registry-card.tsx) · [create-tenant-experiment-form.tsx](../../frontend/src/features/analytics/components/create-tenant-experiment-form.tsx) · [edit-tenant-experiment-form.tsx](../../frontend/src/features/analytics/components/edit-tenant-experiment-form.tsx) · [experiment-rollout-control-card.tsx](../../frontend/src/features/analytics/components/experiment-rollout-control-card.tsx) · [ab-comparison-panel.tsx](../../frontend/src/features/analytics/components/ab-comparison-panel.tsx) · [acquisition-funnel-card.tsx](../../frontend/src/features/analytics/components/acquisition-funnel-card.tsx) · [sample-size-calculator-card.tsx](../../frontend/src/features/analytics/components/sample-size-calculator-card.tsx) · [live-tag-stream-card.tsx](../../frontend/src/features/analytics/components/live-tag-stream-card.tsx) | 300줄·복잡도 8 가드레일 준수 폼/상세 분리, SRM 카이제곱 경고 배너, UTM 채널별 유입-로그인 전환 퍼널, 실시간 태그 스트림 |\n| 3-3 | [labs/ux-analytics/page.tsx](../../frontend/src/app/labs/ux-analytics/page.tsx) · [labs/ux-analytics/page.test.tsx](../../frontend/src/app/labs/ux-analytics/page.test.tsx) | 수집 On/Off 토글, CSV/JSON 리포트 내보내기, 테넌트별 실험 CRUD·퍼널·SRM 통합 대시보드 |\n\n### 4단계: 검색·생성형 엔진 최적화(SEO/GEO) 및 E2E 전수 경로 검증\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 4-1 | [site-config.ts](../../frontend/src/lib/seo/site-config.ts) · [site-config.test.ts](../../frontend/src/lib/seo/site-config.test.ts) | XSS 이스케이프 적용 Schema.org JSON-LD (`WebSite`, `SoftwareApplication`, `FAQPage`) |\n| 4-2 | [llms-content.ts](../../frontend/src/lib/seo/llms-content.ts) · [llms.txt/route.ts](../../frontend/src/app/llms.txt/route.ts) · [llms-full.txt/route.ts](../../frontend/src/app/llms-full.txt/route.ts) | `llmstxt.org` 표준 GEO 라우트 핸들러 (Next.js standalone 404 회피 + `Content-Security-Policy: default-src 'none'`) |\n| 4-3 | [layout.tsx](../../frontend/src/app/layout.tsx) · [robots.ts](../../frontend/src/app/robots.ts) · [sitemap.ts](../../frontend/src/app/sitemap.ts) · [manifest.ts](../../frontend/src/app/manifest.ts) | Nonce 부여 JSON-LD, 크롤러 제어, 공개 경로 사이트맵, 라우트별 메타데이터 |\n| 4-4 | [dp-state-graph.ts](../../frontend/src/test/dp-state-graph.ts) · [dp-exhaustive-paths.spec.ts](../../frontend/e2e/dp-exhaustive-paths.spec.ts) · [labs-ux-and-seo.spec.ts](../../frontend/e2e/labs-ux-and-seo.spec.ts) | 전체 라우트 방향 전이 오일러 순회 + `/labs`, `/labs/ux-analytics`, `/llms.txt`, `/robots.txt`, `/sitemap.xml` 종단간(E2E) 검증 |\n\n---\n\n## 통과 확인 명령\n\n```bash\nnpm --prefix frontend run verify\nnpm --prefix frontend run test:e2e\n```\n\n- **확인 기준**: Vitest `364/364` (`57` 스위트) 통과, Next.js 프로덕션 빌드 통과(가변 폰트 CSS gzip `36.6 KB`), Playwright 종단간 테스트 전체 통과.\n- **다음 장**: [06. 전 계층(L1~L6) 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast](06_end_to_end_caching_and_fail_fast.md)"
    },
    {
      "id": "06_end_to_end_caching_and_fail_fast",
      "order": 6,
      "part": "frontend-cache",
      "part_label": "Stage 2 · 프론트엔드·실험실·6계층 캐싱",
      "title": "06. 전 계층(L1~L6) 단일 권위 캐싱 · Key-Only 풀링 · 1초 읽기 Fail-Fast",
      "summary": "금융·정산 API의 보안 경계(Cache-Control: no-store, private + CDN-Cache-Control: no-store)를 유지하면서 저변동 설정 3종과 불변 마감 월 요약을 최선 ms 이하·최악 Warm <= 2,000 ms로 서빙하는 단일 캐시 권위 계층(A안) 6계층 구조를 역추적한다.",
      "headings": [
        "이 장을 이해하는 핵심 4원칙",
        "의존성 역추적 순서 (1단계 -> 5단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/06_end_to_end_caching_and_fail_fast.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/06_end_to_end_caching_and_fail_fast.md",
      "markdown": "# 06. 전 계층(L1~L6) 단일 권위 캐싱 · Key-Only 풀링 · 1초 읽기 Fail-Fast\n\n> 금융·정산 API의 보안 경계(`Cache-Control: no-store, private` + `CDN-Cache-Control: no-store`)를 유지하면서 저변동 설정 3종과 불변 마감 월 요약을 최선 `ms` 이하·최악 Warm `<= 2,000 ms`로 서빙하는 단일 캐시 권위 계층(A안) 6계층 구조를 역추적한다.\n\n---\n\n## 이 장을 이해하는 핵심 4원칙\n\n1. **금융 금액 전면 차단(ArchUnit 규칙 #44)**: `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService`의 L4 캐시 의존을 빌드 타임에 차단한다. 열린 금융 조회 스탬피드는 `0 ms` 무저장 `InFlightReadCoalescer`로만 병합한다.\n2. **단일 캐시 권위 계층(Option A)**: L4a(로컬)와 L4b(분산) 이중 캐시 간 스테일 창·Pub/Sub 유실 불일치를 없애기 위해 Tier 0은 `SINGLE_TIER_LOCAL_CAFFEINE`(`32 MiB` + `V21` 8바이트 에포크), Tier 1/2는 `SINGLE_TIER_CENTRAL_VALKEY`(로컬 힙 `0B` · 중앙 Valkey 8 단독)로 단일화한다.\n3. **단일 왕복(`MGET`) 조회와 재기동·장애 오염 봉쇄(Cycle 1 견고화)**: 같은 `{tenantId}` 클러스터 해시 슬롯에 묶인 세대 키와 데이터 키를 `MGET` 1회 왕복으로 동시 조회(`p50 0.88 ms` / `p95 4.38 ms` @ `1,000 req/s`, 회로 차단기 오발 `0건`)하고, `CentralValkeyGenerationCoordinator`가 Fail-Open 미전파 무효화 복구·Valkey 재기동 `0->1` 오염 차단(`putIfGenerationMatches` 조건부 Lua)·손상 JSON 자가 복구 퇴출을 담당한다.\n4. **L4 허용 4개 네임스페이스와 3대 제어 지표**: `tenant_ui_profile`(300s), `ab_rollout_override`(30s), `rule_version_snapshot`(300s), `closed_month_summary`(900s · 단일 트랜잭션 마감 재검증 + `5,000`건 상한 우회)만 허용하고, 운영 경보와 `/labs/caching` UI는 `cache_fallthrough_ratio`, `db_saturation`, `shed_rate` 3대 지표로 단순화한다.\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 5단계)\n\n### 1단계: 참고 명세와 1차 근거\n\n| 순서 | 문서 | 핵심 내용 |\n| :--- | :--- | :--- |\n| 1-1 | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) | L1~L6 계층도, Stripe·PayPal·Coinbase·Wise 헤더 실측, `V1~V10` 검증 매트릭스, Tier 0 -> Tier 1 임계치 |\n| 1-2 | [ADR-0007](../adr/0007-end-to-end-caching-strategy.md) | 금융 `no-store`, Key-Only 풀링, `1,000 ms` 읽기 Fail-Fast, ArchUnit 규칙 #44·#45 결정 기록 |\n| 1-3 | [references/docs/caching-strategy/README.md](../../references/docs/caching-strategy/README.md) | 금융 API·Valkey·CDN·HTTP 캐싱 1차 공식 문서 45건 색인 |\n\n### 2단계: 데이터베이스 스키마 및 1초 읽기 Fail-Fast\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [V21__cache_version_epochs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V21__cache_version_epochs.sql) | Tier 0 서버리스 `$0` 공유 일관성을 위한 8바이트 에포크 테이블 + `FORCE RLS` |\n| 2-2 | [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [JdbcTenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java) · [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) | `set_config` 단일 왕복 결합(`app.current_tenant_id` + `statement_timeout='1000ms'`), 실풀 고갈·잠금 타임아웃(`CannotCreateTransactionException`·SQLState `55P03`/`57014`) -> `HTTP 503 Retry-After: 2` 일관 분류 |\n\n### 3단계: 순수 캐시 키 정책 · 단일 권위 L4 · Valkey 8 사설 CA TLS/클러스터 인프라 (`caching/`)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [CacheNamespace.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheNamespace.java) · [CacheKeyPolicy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) | 허용 4종 네임스페이스 열거형, 다중 테넌트 Fail-Closed 키 정규화 및 `{tenantId}` Redis Cluster 해시 슬롯 태그 |\n| 3-2 | [CacheInvalidationSignal.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheInvalidationSignal.java) · [CacheLookupResult.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheLookupResult.java) | 페이로드 `0B` 키 무효화 신호 및 히트 계층(`L4A`/`L4B`/`L6`/`L4B_FALLBACK_L6`) 추적 결과 |\n| 3-3 | [SharedKeyValueCachePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/SharedKeyValueCachePort.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [CdnTagPurgePort.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CdnTagPurgePort.java) | Valkey 8 Lettuce RESP3(`150 ms` 커맨드 타임아웃, 사설 CA PEM 신뢰 저장소, Tier 2 `RedisClusterClient` 슬롯별 `MGET`, `ReentrantLock.tryLock` 락 호송 차단, 조건부 Lua `putIfGenerationMatches`) 및 CDN `Cache-Tag` 무효화 포트 |\n| 3-4 | [CacheVersionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CacheVersionRepository.java) · [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) · [CachingConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/CachingConfig.java) | `MGET` 단일 왕복 세대+값 조회, Fail-Open 미전파 바닥값 복구, 재기동 `0->1` 오염 차단, 손상 JSON 자가 복구, Single-Flight 스탬피드 가드, `afterCommit` 무효화, 빈 URI Fail-Open |\n\n### 4단계: 서비스·컨트롤러 경계 연결 (열린 금액 우회 · 마감 월 원자 검증 · HTTP/CDN 헤더)\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 4-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [AccountingPeriodChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/AccountingPeriodChangedEvent.java) | 기본 `Cache-Control: no-store, private` · `CDN-Cache-Control: no-store` 강제 및 회계기간 마감·재개방 도메인 이벤트 |\n| 4-2 | [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) · [SettlementReportController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/api/SettlementReportController.java) | 단일 트랜잭션 내 `closedThroughDate` 원자 재검증(동시 재개방 TOCTOU 차단), `5,000`건 상한 초과 시 캐시 우회(`500`건 절단 해소), `(business_date DESC, store_code ASC, platform_code ASC)` 결정적 정렬 |\n| 4-3 | [TenantRuleService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/application/TenantRuleService.java) · [TenantRuleController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java) · [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [JwksController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/JwksController.java) | 불변 규칙 스냅샷 L4 캐싱, 공개 포털 `CDN-Cache-Control` + `Cache-Tag`, JWKS 강한 `ETag 304` |\n\n### 5단계: 캐싱 실험실 API · 프론트엔드 `/labs/caching` · 실스택 프로브\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 5-1 | [CachingLabViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabViews.java) · [CachingLabService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) · [CachingLabController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/CachingLabController.java) | 스탬피드 20스레드 재현, Key-Only 무효화 실측, PostgreSQL Shared Buffer 적중률 조회 API |\n| 5-2 | [caching-strategy-catalog.ts](../../frontend/src/features/caching-lab/model/caching-strategy-catalog.ts) · [use-caching-lab.ts](../../frontend/src/features/caching-lab/hooks/use-caching-lab.ts) · [caching-lab-console.tsx](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx) · [labs/caching/page.tsx](../../frontend/src/app/labs/caching/page.tsx) | 6계층 정책 카탈로그, 스탬피드·Key-Only 실측 실행 콘솔 |\n| 5-3 | [verify_caching_strategy_live.py](../../scripts/verify_caching_strategy_live.py) | 실기동 스택(PostgreSQL 18 + Valkey 8 + API + Web) 8항목 실측 검증 스크립트 |\n\n---\n\n## 통과 확인 명령\n\n```bash\n./backend/gradlew -p backend :settlebook-api:test \\\n  --tests \"*CacheKeyPolicyTest*\" \\\n  --tests \"*CachingStrategyIntegrationTest*\" \\\n  --tests \"*RuntimeResilienceAndValkeyHardeningIntegrationTest*\" \\\n  --tests \"*ArchitectureBoundaryTest*\" \\\n  --tests \"*WebMvcSliceTest*\"\n\npython3 scripts/verify_caching_strategy_live.py \\\n  --api-url http://127.0.0.1:18080 \\\n  --web-url http://127.0.0.1:13000 \\\n  --require-valkey\n```\n\n- **확인 기준**: Valkey Testcontainers(단일 + 사설 CA TLS) 통합 테스트, ArchUnit 규칙 #44·#45·#54, 실스택 프로브 `8/8 PASS`.\n- **다음 장**: [07. k6 실부하 테스트 · 스케일아웃 지표 · 0원 Terraform 인프라](07_loadtest_scaleout_and_terraform.md)"
    },
    {
      "id": "07_loadtest_scaleout_and_terraform",
      "order": 7,
      "part": "ops-verify",
      "part_label": "Stage 3 · 부하·적대적 검증·역추적 복원",
      "title": "07. k6 실부하 테스트 · 스케일아웃 지표 · Tier 0/1/2 Terraform 인프라",
      "summary": "정산 API가 초당 몇 요청(Requests Per Second)까지 견디며 어떤 지점에서 스케일아웃·스케일업을 실행해야 하는지 실측한 k6 부하 스크립트, Cycle 1 비정상 경로 견고화 전후 대조, 6단계 임계치 매트릭스, 비용 기반 양방향 Tier 0/1/2 Terraform 인프라 및 프로덕션 전환 게이트를 역추적한다.",
      "headings": [
        "실측으로 확인된 1차 병목 및 Cycle 1 비정상 경로 개선 전후 대조",
        "6단계 스케일아웃·스케일업 트리거 요약",
        "의존성 역추적 순서 (1단계 -> 3단계)",
        "통과 확인 명령"
      ],
      "path": "docs/anatomy/07_loadtest_scaleout_and_terraform.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/07_loadtest_scaleout_and_terraform.md",
      "markdown": "# 07. k6 실부하 테스트 · 스케일아웃 지표 · Tier 0/1/2 Terraform 인프라\n\n> 정산 API가 초당 몇 요청(Requests Per Second)까지 견디며 어떤 지점에서 스케일아웃·스케일업을 실행해야 하는지 실측한 `k6` 부하 스크립트, Cycle 1 비정상 경로 견고화 전후 대조, 6단계 임계치 매트릭스, 비용 기반 양방향 `Tier 0/1/2` Terraform 인프라 및 프로덕션 전환 게이트를 역추적한다.\n\n---\n\n## 실측으로 확인된 1차 병목 및 Cycle 1 비정상 경로 개선 전후 대조\n\n로컬 Docker PostgreSQL 18 + Valkey 8 + `external-simulator` + `settlebook-api` 실부하 측정에서 쓰기 경로의 1차 병목은 HikariCP 데이터베이스 커넥션 풀 동시성 및 `stores` 행 잠금으로 확인되었다. Cycle 1에서 실풀 고갈 `HTTP 503 Retry-After: 2` 일관 변환, `ServerlessInlineOutboxListener` 단일 플러셔 유계 예산, 중앙 Valkey 단일 왕복(`MGET`)·`150 ms` 타임아웃을 적용한 전후 대조는 아래와 같다.\n\n| 실측 모드 | 설정 (`PostgreSQL 18 + Valkey 8`) | 개선 전 (`8ba6d19`) | 개선 후 (Cycle 1) | 핵심 변화 · 정합성 |\n| :--- | :--- | :--- | :--- | :--- |\n| `flat_ramp` (쓰기 폭주 `200 RPS`) | `pool=4`, `connection-timeout=1,000 ms`, `inline-flush=true` | `HTTP 500` **209건** (`503` 0건), `p95 4,417 ms`, `max 13,691 ms` | `HTTP 500` **0건** (`503` 770건), `2xx` 2,704건, `p95 1,945 ms`, `max 5,809 ms` | 미처리 `500` `-100%`, `p95 -56.0%`, `platformVsLedger = 0 KRW` |\n| `l4_valkey_only_read_ramp` (`1,000 req/s`) | `SINGLE_TIER_CENTRAL_VALKEY` (`pool=4`, 로컬 힙 `0B`) | `p50 2.05 ms`, `p95 10.26 ms`, **CB-OPEN 폴백 `22,657`건** | `p50 0.88 ms`, `p95 4.38 ms`, **CB-OPEN 폴백 `0`건** | `p50 -57.1%`, `p95 -57.3%`, 회로 차단기 오발 `0건` |\n| `open_financial_coalescing_storm` (`400 req/s`) | 열린 미마감 정산(`no-store`, `InFlightReadCoalescer`) | `p50 2.96 ms`, `p95 11.36 ms`, `p99 74.38 ms` | `p50 1.98 ms`, `p95 3.78 ms`, `p99 11.44 ms` | `p95 -66.7%`, `p99 -84.6%`, 실패 `0.00%` |\n| `stampede_invalidation_wave_valkey` (`200 req/s`) | 24회 실시간 무효화 파동 동시 읽기 | `p50 1.99 ms`, `p95 4.61 ms`, `p99 14.57 ms` | `p50 1.32 ms`, `p95 2.66 ms`, `p99 10.72 ms` | 읽기 `6,001/6,001` `200`, `p95 -42.3%` |\n| `mixed` / `ux_analytics_mixed` (기준선) | `pool=10`, 피크 `120 RPS` | `5,250`건 / `1,899`건 실패 `0.00%`, 웹훅 `p95 54 ms` | 유지 (3자 대사 오차 `0 KRW`, A/A `p = 0.9774`) | `pool=4` 대비 `pool=10`에서 커넥션 대기열 10배 감소 확인 |\n\n---\n\n## 6단계 스케일아웃·스케일업 트리거 요약\n\n상세 수식과 근거는 [SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md)에 기록되어 있다.\n\n| 단계 | 관측 지표 (트리거) | 조치 | 비고 |\n| :--- | :--- | :--- | :--- |\n| 1단계 | Cloud Run 동시 요청 수 `> 16` (상한 `20`의 80%) 또는 API p95 `> 250 ms` 5분 지속 | Cloud Run 인스턴스 `1 -> 2~3`대 확장 | `max_instance_request_concurrency = 20` |\n| 2단계 | HikariCP 활성 커넥션 `> 80%` 또는 획득 대기 `> 100 ms` | 인스턴스당 `maximum-pool-size` 조정 및 Cloud SQL `max_connections` 점검 | `인스턴스 수 x 풀 크기 <= max_connections x 0.8` |\n| 3단계 | `db-f1-micro` CPU `> 75%` 10분 지속 또는 디스크 IOPS 포화 | Cloud SQL 스케일업 (`db-f1-micro` -> `db-custom-2-7680`) | 유료 전환 별도 승인 필요 |\n| 4단계 | 아웃박스 미전송 지연 `> 30초` 또는 적체 `> 500건` | Cloud Pub/Sub 비동기 릴레이 워커 병렬화(`SKIP LOCKED`) | 정산 쓰기 경로와 발송 지연 분리 |\n| 5단계 | 월별 원장 파티션 조회 p95 `> 200 ms` | 키셋 페이지네이션 및 월별 파티션 자동 생성(`V9`) 점검 | `OFFSET` 쿼리 전면 금지 |\n| 6단계 | UX 텔레메트리 테이블 주간 증가 `> 500만 행` | `ux_telemetry_events` 월별 파티셔닝 및 90일 보존 배치 적용 | 정산 원장 커넥션 풀과 격리 |\n\n---\n\n## 의존성 역추적 순서 (1단계 -> 3단계)\n\n### 1단계: 로컬 재현 환경과 `k6` 계단형 실부하 스크립트\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 1-1 | [docker-compose.yml](../../docker-compose.yml) | PostgreSQL 18 + Valkey 8 + Pub/Sub 에뮬레이터 + 3계층 로컬 구성 |\n| 1-2 | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) | 4종 모드(`webhook_only`, `read_only`, `mixed`, `ux_analytics_mixed`), HMAC-SHA256 서명, 부하 직후 3자 대사 0원 및 A/A 균형 자동 판정 |\n| 1-3 | [SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md) | 가용성 SLO, 오류 예산(Error Budget), 실측 커브, 스케일아웃 매트릭스 |\n\n### 2단계: 비용 기반 양방향 `Tier 0/1/2` GCP Terraform 인프라와 알람\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 2-1 | [variables.tf](../../infra/terraform/variables.tf) · [checks.tf](../../infra/terraform/checks.tf) · [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [cloudsql.tf](../../infra/terraform/cloudsql.tf) · [secrets.tf](../../infra/terraform/secrets.tf) · [network.tf](../../infra/terraform/network.tf) · [valkey.tf](../../infra/terraform/valkey.tf) | `Tier 0($0~$10)/Tier 1(HA)/Tier 2(Enterprise Plus)` 선언적 프리셋, `Tier 2` 포트 `6432` 관리형 커넥션 풀링(`prepareThreshold=0`) + 포트 `5432` Flyway 분리 + 서버 `database_flags` 타임아웃, WAF 활성 시 `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` 봉쇄, `api<->simulator` OIDC 신원 토큰 상호 권한, 외부 ERP/OTLP 전용 조건부 Cloud NAT |\n| 2-2 | [monitoring.tf](../../infra/terraform/monitoring.tf) · [iam_wif.tf](../../infra/terraform/iam_wif.tf) · [evaluate_capacity_tier.py](../../scripts/evaluate_capacity_tier.py) · [check_deploy_status.py](../../scripts/check_deploy_status.py) | 3대 핵심 지표 알람(계층별 연결 상한 동적 반영), `ci_drift_readonly` Memorystore/PSC 읽기 권한, 비용 예산·히스테리시스 양방향 판정 및 `--capacity-tier`/`--public-url` 라이브 검증 |\n| 2-3 | [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) · [deploy-cloudrun.yml](../../.github/workflows/deploy-cloudrun.yml) · [ingress.yaml](../../deploy/helm/settlebook-web/templates/ingress.yaml) | 오프라인 Terraform **16종** 단위 테스트(`6432`/`5432` 분리·WAF 인그레스·NAT·OIDC 포함), 상용 전환 후 `demo` 프로필 덮어쓰기·공유 DB 프리뷰 차단, GKE GCE LB `RemoteIpValve` 신뢰 대역·`/sim` 우회 제거·`/api/labs/grpc` 라우팅·Argo CD HPA `ignoreDifferences` |\n\n### 3단계: 프로덕션 전환 사전 점검(Cutover Readiness) 및 A/B 워치독 게이트\n\n| 순서 | 파일 | 핵심 설계 포인트 |\n| :--- | :--- | :--- |\n| 3-1 | [check_prod_cutover_readiness.py](../../scripts/check_prod_cutover_readiness.py) | 깊이 인식 HCL 토크나이저(블록 주석·히어독·중첩 블록·중복 키 탐지), 이메일·HTTPS 웹훅 URL 검증, 전환 체크리스트 6항목 자동 게이트 |\n| 3-2 | [test_check_prod_cutover_readiness.py](../../scripts/test_check_prod_cutover_readiness.py) | HCL 우회·로컬호스트 웹훅·비정상 이메일 거부 회귀 테스트 |\n| 3-3 | [evaluate_ab_guardrail.py](../../scripts/evaluate_ab_guardrail.py) · [test_evaluate_ab_guardrail.py](../../scripts/test_evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) | OpenFeature A/B 가드레일 워치독(전환율·분노 클릭·LCP·SRM 회귀 탐지 및 자동 롤백) |\n| 3-4 | [generate_tenant_ux_ab_reports.py](../../scripts/generate_tenant_ux_ab_reports.py) · [test_generate_tenant_ux_ab_reports.py](../../scripts/test_generate_tenant_ux_ab_reports.py) · [reports/tenants/README.md](../../reports/tenants/README.md) | 테넌트 ID별 UX·A/B 통합 리포트(JSON·Markdown·CSV·가드레일 판정) 생성 CLI |\n\n---\n\n## 통과 확인 명령\n\n```bash\nmake gcp-validate\nmake test-pricing\npython3 scripts/check_prod_cutover_readiness.py\nmake sql-guard\n```\n\n- **확인 기준**: Terraform `fmt`/`validate`/`test`(`16/16`)/`tflint`/비용 가드레일 PASS, `scripts/` 전체 단위 테스트 PASS, 프로덕션 전환 게이트 `6/6` PASS, `sql-guard` 파괴적 SQL 0건.\n- **다음 장**: [08. 적대적 파괴 검증 30선 (비정상 경로 반증 및 Cycle 1~3 견고화 실험)](08_adversarial_falsification_experiments.md)"
    },
    {
      "id": "08_adversarial_falsification_experiments",
      "order": 8,
      "part": "ops-verify",
      "part_label": "Stage 3 · 부하·적대적 검증·역추적 복원",
      "title": "08. 적대적 파괴 검증 47선 (비정상 경로 반증 · Cycle 1~6 견고화 · 3대 장애 훈련 · 집합론적 1원 오차 증명)",
      "summary": "정상 경로(Happy Path) 통과에서 멈추지 않고, 선행 작업 기억이 전혀 없는 무문맥(Zero-Context) 블라인드 파괴자와 실부하·장애 주입을 통해 시스템이 정확히 어느 지점에서 무너지는지 재현한 뒤 근본 원인을 견고화하고 영구 회귀 테스트로 봉쇄한다.",
      "headings": [
        "1부. 핵심 불변식 1줄 파괴 시나리오 10선 (1·2라운드 감사)",
        "2부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 1 (6선)",
        "3부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 2 (8선)",
        "4부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 3 (6선)",
        "5부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 4 (6선)",
        "6부. 5대 고급 검증 기법 도입 및 무문맥 감사 적출 결함 봉쇄 — Cycle 5 (5선)",
        "7부. 차분 테스팅 · 증분 델타 테스팅 및 무문맥 감사 적출 결함 봉쇄 — Cycle 6 (4선)",
        "8부. 3대 컴포넌트 장애 강제 종료 훈련 및 집합론적 1원 오차 불허 증명 (2선)",
        "최종 무캐시 전체 검증 체크리스트"
      ],
      "path": "docs/anatomy/08_adversarial_falsification_experiments.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/08_adversarial_falsification_experiments.md",
      "markdown": "# 08. 적대적 파괴 검증 47선 (비정상 경로 반증 · Cycle 1~6 견고화 · 3대 장애 훈련 · 집합론적 1원 오차 증명)\n\n> 정상 경로(Happy Path) 통과에서 멈추지 않고, **선행 작업 기억이 전혀 없는 무문맥(Zero-Context) 블라인드 파괴자**와 실부하·장애 주입을 통해 시스템이 정확히 어느 지점에서 무너지는지 재현한 뒤 근본 원인을 견고화하고 영구 회귀 테스트로 봉쇄한다.\n\n---\n\n## 1부. 핵심 불변식 1줄 파괴 시나리오 10선 (1·2라운드 감사)\n\n각 항목의 방어 코드를 잠시 비활성화하거나 우회 입력을 주입해 검증 테스트가 실제로 실패(결함 포착)하는지 확인한 뒤 원복한다.\n\n| 번호 | 공격 / 장애 시나리오 | 방어 위치 | 검증 테스트 |\n| :--- | :--- | :--- | :--- |\n| 1 | 프록시 경로 탈출 (`/sim/%2e%2e/api/v1/admin`, `\\`, `%2f`) | [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) · [proxy.ts](../../frontend/src/proxy.ts) | [proxy.test.ts](../../frontend/src/proxy.test.ts) |\n| 2 | 비활성 피처 플래그(`chaos_simulator=false`) 상태에서 시뮬레이터 변경 API 직접 호출 | [proxy.ts](../../frontend/src/proxy.ts) | [proxy.test.ts](../../frontend/src/proxy.test.ts) |\n| 3 | Cloud SQL `rolbypassrls = false` 환경에서 RLS 테이블을 건드리는 Flyway 백필 실행 | [V12__ddd_optimistic_locking_and_settlement_integrity.sql](../../backend/settlebook-api/src/main/resources/db/migration/V12__ddd_optimistic_locking_and_settlement_integrity.sql) | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) |\n| 4 | 동시 관리자 사용자 변경 + 세션 해지 + 테넌트 오프보딩 간 AB-BA 교착(`SQLSTATE 40P01`) | [AdminService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminService.java) · [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [TenantComplianceService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) | [ComplianceHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ComplianceHardeningIntegrationTest.java) |\n| 5 | 두 트랜잭션이 같은 주문·회계기간을 동시에 수정할 때 갱신 유실(`@Version` -> HTTP `409 Conflict`) | [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) |\n| 6 | A/B 리포트에서 한 세션이 `control`과 `treatment`에 동시 노출된 교차 오염 + 대량 행 힙 OOM | [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) | [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) |\n| 7 | CSV 내보내기 셀 선행 유니코드 공백(`\\u00A0`, `\\uFEFF`) + `=HYPERLINK(...)` 수식 주입 | [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) | [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) |\n| 8 | UX 클릭 추적 시 `mailto:` / `tel:` / 외부 URL / 주문 UUID 유출 + 옵트아웃 직후 언마운트 플러시 전송 | [tracker.ts](../../frontend/src/lib/ux-telemetry/tracker.ts) · [ux-telemetry-provider.tsx](../../frontend/src/features/analytics/components/ux-telemetry-provider.tsx) | [tracker.test.ts](../../frontend/src/lib/ux-telemetry/tracker.test.ts) |\n| 9 | Cloud Run OIDC 인터셉터 토큰 만료 · 리다이렉트 SSRF · userinfo 포함 URL 주입 | [ErpClientConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |\n| 10 | Terraform `.tfvars` 블록 주석(`/* */`)·히어독(`<<EOF`)·중복 키·`localhost` 웹훅으로 전환 게이트 우회 | [check_prod_cutover_readiness.py](../../scripts/check_prod_cutover_readiness.py) | [test_check_prod_cutover_readiness.py](../../scripts/test_check_prod_cutover_readiness.py) |\n\n---\n\n## 2부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 1 (6선)\n\n각 시나리오는 `1) 어떻게 무너졌는가 -> 2) 무엇으로 고쳤는가 -> 3) 어떤 테스트로 봉쇄했는가` 3단 순서로 읽는다.\n\n| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 11 | **HikariCP `pool=4` 4스레드 동시 `/api/v1/auth/refresh` 자기 교착**: 외부 쓰기 트랜잭션 안에서 `TenantDirectoryService.findById`(`REQUIRES_NEW`)가 두 번째 커넥션을 요구해 `4/4` 동시 요청이 커넥션 풀을 영구 교착 | [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) · [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java) · [SessionTokenService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SessionTokenService.java) (`REQUIRED` 참여 조회 전환) | [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |\n| 12 | **실풀 고갈 시 `HTTP 500` 209건 유출 (API + 웹훅 필터)**: `JpaTransactionManager`의 `CannotCreateTransactionException`과 `WebhookSignatureVerificationFilter` 예외가 `GlobalExceptionHandler`를 통과해 `503 Retry-After: 2` 대신 `500` 반환 | [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) · [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) · [WebhookSignatureVerificationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) (`503 Retry-After: 2` + `db_saturation_503`) | [DatabaseSaturationDetectorTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/kernel/DatabaseSaturationDetectorTest.java) · [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |\n| 13 | **`X-Forwarded-For` 좌측 IP 회전으로 429 속도 제한 20/20 우회 및 감사 로그 IP 위조**: `forward-headers-strategy: framework`가 공격자 조작 좌측 IP를 신뢰해 로그인 무차별 대입 차단과 `security_audit_logs.client_ip` 무력화 | [application.yaml](../../backend/settlebook-api/src/main/resources/application.yaml) (`server.forward-headers-strategy: native` + Tomcat `RemoteIpValve` 우측 신뢰 프록시 박피) | [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |\n| 14 | **서버리스 `inline-flush=true` 동시 웹훅 50스레드 풀 스탬피드 및 `PT0S` 90초 임대 고착**: 50건 무제한 인라인 중계로 `max 13.69s` 지연 발생 및 예산 초과 시 0초 지연 예외로 미처리 행 90초 잠김 | [ServerlessInlineOutboxListener.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/ServerlessInlineOutboxListener.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) · [OutboxMessage.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java) (테넌트당 `Semaphore(1)` · 유계 배치 10 · 1,500ms 예산 · `releaseLeaseForImmediateRetry`) | [ServerlessInlineOutboxListenerTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ServerlessInlineOutboxListenerTest.java) |\n| 15 | **중앙 Valkey(A안) 6대 장애 붕괴**: `50ms` GC 멈춤 시 `22,657`회 회로 차단기 오발, Fail-Open 중 무효화 유실, `FLUSHALL`/재기동 `0->1` 구데이터 오염, 손상 JSON 무한 미스, 사설 CA TLS·Tier 2 클러스터 미지원 | [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [valkey.tf](../../infra/terraform/valkey.tf) (`MGET` 단일 RTT · `150ms` 타임아웃 · 조건부 Lua · 사설 CA PEM) | [RuntimeResilienceAndValkeyHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/RuntimeResilienceAndValkeyHardeningIntegrationTest.java) · [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) |\n| 16 | **마감 월 캐시 동시 재개방(TOCTOU) 오염 및 500건 초과 월 무음 절단**: 6개 매장 × 3플랫폼 × 31일(`558`행) 조회 시 `LIMIT 500`으로 58행이 무음 절단되고 3열 tie-breaker 미정렬 발생 | [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) (단일 TX `closedThroughDate` 원자 재검증 · 5,000건 상한 우회 · 3열 결정적 정렬) | [RuntimeResilienceAndValkeyHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/RuntimeResilienceAndValkeyHardeningIntegrationTest.java) |\n\n---\n\n## 3부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 2 (8선)\n\n보안·권한 회수·다중 인증 동시성·복식부기 오버플로·Pub/Sub 백프레셔·1/2계층 대사 결함 8종을 수정하고, 2차 블라인드 검증 에이전트 2기가 적출한 9건(퍼센트 인코딩 우회 P0·Spring `AFTER_COMMIT` RLS 충돌 P1·`HALF_OPEN` 헬스 프로브 소모 P1 등)까지 같은 사이클에서 일괄 봉쇄했다.\n\n| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 17 | **미만료 RS256 JWT 회수 공백 및 퍼센트 인코딩(`/%61pi/...`, `/api/v1/%61dmin/...`) 필터 우회**: 강등·비활성화·비밀번호 변경·로그아웃·오프보딩 후 최대 15분간 구 토큰 유효, 원시 `getRequestURI()` 검사로 비예약 퍼센트 인코딩 경로가 `ApiRateLimitFilter`와 0ms DB 회수 우회 | [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [JwtTenantContextFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) (`sid`/`pwd_ver` 0ms 검증 · `PathContainer` 정규화 · 세대 카운터 캐시 부활 차단) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) · [RateLimitFilterTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/infra/filter/RateLimitFilterTest.java) |\n| 18 | **4스레드 동시 MFA 1회용 복구코드 재전송·교차 부활, 오프락 BCrypt TOCTOU 및 기활성 `/mfa/totp/verify` 백업코드 탈취**: 락 밖 사전 계산으로 동일 코드 `4/4` 성공·교차 소진 부활, 비밀번호 변경 경합 중 구 비밀번호 로그인 성공, 기활성 계정 재검증 시 비밀번호 없이 8개 평문 복구코드 재발급 | [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java) · [AccountSecurityService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccountSecurityService.java) (`FOR UPDATE` 원자 복구코드 소진 · `passwordHash/passwordChangedAt` 재검증 · `isTotpEnabled` 409 차단 + 실패 잠금) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |\n| 19 | **테넌트 오프보딩 `AFTER_COMMIT` L4/Valkey 퇴출 무음 유실 및 `settlebook_app` `cache_versions` RLS 충돌(`42501`)**: `AbstractPlatformTransactionManager`의 `afterCompletion` 시점에는 PG RLS 컨텍스트가 해제되었으나 `isSynchronizationActive=true`가 남아 `cache_versions` 쓰기 실패 및 CDN 퍼지 중단 발생 | [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) (`BEFORE_COMMIT` RLS 내 에포크 증가 + `AFTER_COMMIT` `evictNamespaceImmediately` 개별 격리 실행) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |\n| 20 | **수동 보정 64비트 정수 오버플로(`5e18 KRW × 2`) 및 취소 웹훅 선행 잠금 누락**: 상한 부재로 `ReconciliationSnapshot` 합산 시 `ArithmeticException` 500 발생, `ORDER_CANCELLED`가 잠금 전에 `raw_events`를 삽입해 교착·지연 취소 영업일 경합 가능 | [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) · [AccountingController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java) · [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) (건당 10조 원 상한 400 차단 · `ORDER_CANCELLED` 선행 잠금 획득 · 부분 환불 금액 충돌 409 + 교차일 멱등성 유지) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |\n| 21 | **Pub/Sub 백프레셔 보류 NACK 폭풍 및 `HALF_OPEN` 자동 복구 워커의 정상 전표 `DEAD_LETTER` 희생**: ERP 장애 시 회로 차단기 개방 보류를 5회 NACK해 DLT 격리, 장기 장애 중 30초마다 `HALF_OPEN` 프로브로 정상 보류 전표 `attemptCount` 소진 | [PubSubVoucherSubscriber.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java) · [ErpVoucherGateway.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) · [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DeferredVoucherRecoveryWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DeferredVoucherRecoveryWorker.java) (백프레셔 보류 ACK + `HALF_OPEN` 읽기 전용 헬스 프로브 + 재시도 전 조회 차단기 적용) | [PubSubVoucherSubscriberTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/outbox/application/PubSubVoucherSubscriberTest.java) · [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |\n| 22 | **1계층 대사 진행 중 전표의 실금액 괴리 은폐 및 아웃박스 사서함(`DEAD_LETTER`) 사각지대**: 무관한 1건의 `PENDING` 전표가 `50,000 KRW` 미설명 괴리를 비경보(`alertable=false`)로 은폐하고, 사서함 아웃박스 건수가 미집계(또는 전표 `SENT` 복구 후 영구 오탐) | [ReconciliationSnapshot.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/domain/ReconciliationSnapshot.java) · [ReconciliationAggregationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) (유형별 `unexplainedLedgerVsErpDrift` 선판정 + 비전송 `deadLetterOutboxCount` 경보) | [DomainModelInvariantTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |\n| 23 | **2계층 외부 정본 대사: T1->T2 찢어진 스냅샷 거짓 고아 경보, 진행 중 금액 변조 미검증, `idempotencyKey` 누락 수동 ERP 전표 무음 탈락**: 외부 수동 전표가 필터링되어 `MATCHED` 거짓 음성 발생, 동시 생성 전표는 거짓 고아 경보 유발 | [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) · [ExternalReconciliationSourceRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ExternalReconciliationSourceRepository.java) · [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) · [ErpVoucherGateway.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) (T3 후검증 · 진행 중 금액 비교 · `MISSING_IDEMPOTENCY_KEY:` 합성 키 보존) | [ExternalReconciliationEvaluatorUnitTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluatorUnitTest.java) · [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |\n| 24 | **운영 평문 시크릿 Fail-Open, 동시 `ORDER_CANCELLED` 마감 경합, 하이픈 테넌트 포털 404, `ARCHIVED` 테넌트 보존 정리 누락**: 운영 암호화 키 누락 시 평문 저장, 취소 원시 이벤트-역분개 파티션 분리, `BURGER-LAB` 포털 404, 해지 테넌트 아웃박스·텔레메트리 영구 잔존 | [WebhookSecretCipher.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/WebhookSecretCipher.java) · [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [AcquisitionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionService.java) · [MaintenanceRetentionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/infra/MaintenanceRetentionRepository.java) | [WebhookSecretCipherTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/application/WebhookSecretCipherTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |\n\n---\n\n## 4부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 3 (6선)\n\n클라우드 인프라(Terraform/Helm/Argo CD)·배포 파이프라인(Cloud Run Canary/Blue-Green/Drift)·PostgreSQL 18 스케일 계층을 점검하고, 2차 무문맥 맹검 브레이커가 적출한 10건(Cloud SQL `FORCE RLS` DEFAULT 감시 맹점, Tier 2 포트 `6432` JDBC `options` 기동 붕괴, `dev` 프리뷰의 운영 DB `demo` 시딩, GKE GCE LB `RemoteIpValve` 403 CORS 차단 등)까지 일괄 봉쇄했다.\n\n| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 25 | **배포 파이프라인의 상용 `demo` 프로필 덮어쓰기·`/v3/api-docs` 401·Cloud Run GFE `/healthz` 404 프로브 붕괴 및 `dev` 프리뷰의 운영 DB 데모 시딩**: `enable_demo_profile=false` 전환 직후 다음 배포가 `SPRING_PROFILES_ACTIVE=serverless,demo`와 시뮬레이터 ERP URL을 복원하고, `/v3/api-docs` 401 또는 Cloud Run Google Frontend 예약 경로 `/healthz` 404로 롤아웃·드리프트 점검 실패 | [deploy-cloudrun.yml](../../.github/workflows/deploy-cloudrun.yml) · [rollout-control.yml](../../.github/workflows/rollout-control.yml) · [drift-check.yml](../../.github/workflows/drift-check.yml) · [rollout.json](../../deploy/rollout.json) · [check_deploy_status.py](../../scripts/check_deploy_status.py) · [health/route.ts](../../frontend/src/app/health/route.ts) (`stable` 리비전 기준 환경 보존 · 상용 전환 후 공유 DB `dev` 프리뷰 거부 · 비예약 `/health` + `/.well-known/jwks.json` 프로브 · `--public-url`/`--capacity-tier` 지원) | [test_check_deploy_status.py](../../scripts/test_check_deploy_status.py) · [test_pipeline_and_reports.py](../../scripts/test_pipeline_and_reports.py) |\n| 26 | **Tier 2 Cloud SQL Managed Connection Pooling(`6432`) PgJDBC `StartupMessage options` 기동 크래시 및 Flyway 세션 잠금 충돌**: `secrets.tf` 포트 `5432` 우회 및 `application.yaml`의 `options: -c statement_timeout=...`가 포트 `6432`에서 `FATAL: unsupported startup parameter: options (08P01)` 유발 | [secrets.tf](../../infra/terraform/secrets.tf) · [cloudsql.tf](../../infra/terraform/cloudsql.tf) · [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [application.yaml](../../backend/settlebook-api/src/main/resources/application.yaml) · [JdbcTenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java) (`6432?prepareThreshold=0` 앱 풀 + `5432` `SPRING_FLYWAY_URL` 분리 · 서버 `database_flags` + 트랜잭션 로컬 `set_config` · Read Pool `deletion_protection=false`) | [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [InfrastructureAndScaleCycle3IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/InfrastructureAndScaleCycle3IntegrationTest.java) |\n| 27 | **Tier 1/2 Cloud Armor WAF 원본 `.run.app` 직통 우회, 외부 ERP·OTLP Direct VPC 블랙홀, `simulator -> api` IAM 403 및 `ci_drift_readonly` Memorystore 403**: `INGRESS_TRAFFIC_ALL` 유지로 WAF 우회, `ALL_TRAFFIC` 이그레스에 Cloud NAT 누락, `external-simulator` OIDC 토큰 미부착 | [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [network.tf](../../infra/terraform/network.tf) · [iam_wif.tf](../../infra/terraform/iam_wif.tf) · [checks.tf](../../infra/terraform/checks.tf) · [CloudRunWebhookTokenClient.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/delivery/infra/CloudRunWebhookTokenClient.java) · [RestClientWebhookHttpDispatcher.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/delivery/infra/RestClientWebhookHttpDispatcher.java) (`INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` · 조건부 Cloud NAT · `X-Serverless-Authorization` OIDC · `memorystore.viewer`/`networkconnectivity.viewer`) | [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [RestClientWebhookHttpDispatcherTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/delivery/infra/RestClientWebhookHttpDispatcherTest.java) |\n| 28 | **GKE Ingress `/sim` 무인증 우회, GCE LB `35.191.0.0/16`·`130.211.0.0/22` 미신뢰로 인한 전 브라우저 `403 CORS` 마비, `/api/labs/grpc` 오라우팅 및 Argo CD HPA 충돌**: 직접 `/sim` 노출·`RemoteIpValve` RFC1918 한정으로 `scheme=http` 판정·`selfHeal`이 HPA 레플리카를 1로 강등 | [ingress.yaml](../../deploy/helm/settlebook-web/templates/ingress.yaml) · [values-prod.yaml](../../deploy/helm/settlebook-api/values-prod.yaml) · [deployment.yaml](../../deploy/helm/settlebook-api/templates/deployment.yaml) · [applications.yaml](../../deploy/argocd/applications.yaml) (`/sim` 프록시 통합 · `/api/labs/grpc` 선행 라우팅 · GCE LB 프록시 신뢰·HTTPS CORS · `demo` 제거 · HPA `ignoreDifferences`) | `make gcp-validate` · `make security` |\n| 29 | **Cloud SQL `FORCE RLS` 하 `DEFAULT` 파티션 감시 맹점(`0` 반환) 및 오염 월 1건으로 인한 후속 월 파티션 생성 연쇄 중단(`23514`)**: 비슈퍼유저 `settlebook_admin`에서 `EXISTS`가 `FALSE`로 맹목 통과 후 `23514` 롤백으로 전체 미래 파티션 생성 마비 | [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) · [MaintenanceRetentionWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/application/MaintenanceRetentionWorker.java) (`BEGIN..EXCEPTION WHEN check_violation` 월별 격리 서브트랜잭션 · `*_default` 감사 정책 + `count_default_partition_rows()` · `is_app_role_overprivileged()`) | [InfrastructureAndScaleCycle3IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/InfrastructureAndScaleCycle3IntegrationTest.java) · `make sql-guard` |\n| 30 | **`UxAnalyticsRepository` JVM `NOT IN` 32,767 파라미터 크래시 및 22회 중복 스캔 + `READ COMMITTED` 스냅샷 왜곡**: 오염 세션 목록을 JVM 힙에 적재·중복 실행해 `1,000 ms` 타임아웃 및 동시 수집 간 합계 불일치 발생 | [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) · [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) (단일 패스 `HAVING COUNT(DISTINCT variant)=1` 세미조인 · `INCLUDE (experiment_variant, event_type)` 커버링 인덱스 · `REPEATABLE READ` 읽기 전용 트랜잭션) | [InfrastructureAndScaleCycle3IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/InfrastructureAndScaleCycle3IntegrationTest.java) · [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) |\n\n---\n\n## 5부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 4 (6선)\n\n프론트엔드 런타임 프록시·인증/세션 동기화·다중 테넌트 격리·비동기 경합·렌더링/번들 성능을 2차 무문맥 블라인드 감사까지 포함해 전수 검증하고 총 25건(1차 14건 + 2차 11건)을 일괄 봉쇄했다.\n\n| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 31 | **`/sim/*` 사용자 JWT·쿠키 유출, Fail-Open 인증 기본값 및 `..;` 매트릭스 세미콜론 경로 탈출**: `external-simulator`로 최종 사용자 `Authorization`/`Cookie` 전달, `SIM_MUTATION_REQUIRE_AUTH`/`chaos_simulator` 누락 시 통과, `/sim/..;/actuator/prometheus`가 Tomcat에 도달 | [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) · [proxy.ts](../../frontend/src/proxy.ts) (`/sim/*` 전 요청 `authorization`·`cookie` 무조건 제거 · `SIM_MUTATION_REQUIRE_AUTH !== \"false\"` 및 `chaos_simulator !== true` Fail-Closed · `..;`·`;`·`%3b`·`%00`·제어 문자 HTTP 400 차단 · 업스트림 `429`/`503` + `Retry-After` 보존) | [runtime-proxy.test.ts](../../frontend/src/lib/runtime-proxy.test.ts) · [proxy.test.ts](../../frontend/src/proxy.test.ts) |\n| 32 | **React 19 Strict Mode `hydrating: true` 영구 교착, 로그아웃/로그인 직후 지연 `refresh` 세션 부활 및 일시 `503`/`429` 강제 로그아웃**: `hasAttemptedHydrationRef`가 2회 마운트에서 영구 스플래시 고착 유발, `logout()` 직후 지연 `refresh`가 전 탭 재로그인, `503`/`429`에서 세션 소거 및 다중 탭 무지터 쇄도 | [use-auth-session-sync.ts](../../frontend/src/features/auth/hooks/use-auth-session-sync.ts) · [http-core.ts](../../frontend/src/api/http-core.ts) · [http-error.ts](../../frontend/src/api/http-error.ts) · [session-sync.ts](../../frontend/src/api/session-sync.ts) · [auth-api.ts](../../frontend/src/api/auth-api.ts) (`hydrationSettled` 상태 전환 · 단조 `authGeneration` + `AbortController` · `90~120s` `crypto.getRandomValues` 지터 + 25ms Web Lock 전파 유예 · `401`/`403` 한정 퇴출 · `/tenants/*` 초기 `refresh` 생략 · `parseProblemErrorBody` 평면 객체 검증) | [auth-provider.test.tsx](../../frontend/src/features/auth/components/auth-provider.test.tsx) · [client.test.ts](../../frontend/src/api/client.test.ts) |\n| 33 | **`SUPER_ADMIN` 전 계층 API `400 tenantId is required`, `TenantSwitcher` 중복 재조회 및 교차 테넌트 상태·텔레메트리 오염**: `analytics`/`admin`/`settlement` API에 `activeTenantId` 미전파, `AuthenticatedConsoleChrome` 재마운트로 스위처 재호출, `BroadcastChannel` 중복 리스너 및 401 퇴출 시 `superAdminTenantId` 잔류 | [analytics-api.ts](../../frontend/src/api/analytics-api.ts) · [admin-api.ts](../../frontend/src/api/admin-api.ts) · [settlement-api.ts](../../frontend/src/api/settlement-api.ts) · [use-tenant-capabilities.ts](../../frontend/src/features/auth/hooks/use-tenant-capabilities.ts) · [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx) · [authenticated-console-chrome.tsx](../../frontend/src/app/_components/authenticated-console-chrome.tsx) · [tenant-switcher.tsx](../../frontend/src/features/auth/components/tenant-switcher.tsx) (`syncScopedSuperAdminTenantId` 전 계층 전파 · `<main key={tenantScopeKey}>` 격리 · 단일 `BroadcastChannel` 소유권 · `capabilities` 시퀀스 경합 차단) | [console-shell.test.tsx](../../frontend/src/app/_components/console-shell.test.tsx) · [labs/ux-analytics/page.test.tsx](../../frontend/src/app/labs/ux-analytics/page.test.tsx) · [client.test.ts](../../frontend/src/api/client.test.ts) |\n| 34 | **계정 보안 `/api/v1/auth/*` 401 자동 갱신 차단, 현재 세션 폐기 시 좀비 인증 유지 및 `/api/labs/grpc/*` 취소·비ASCII 크래시**: `!url.includes(\"/api/v1/auth/\")`가 `/me`·`/sessions` 갱신 차단, 현재 세션 폐기 후 UI 로그인 잔존, `ReadableStream.cancel()` 후 지연 gRPC 이벤트 `ERR_INVALID_STATE` 및 비ASCII `Authorization` 500 반사 | [http-error.ts](../../frontend/src/api/http-error.ts) · [auth-provider.tsx](../../frontend/src/features/auth/components/auth-provider.tsx) · [use-account-security.ts](../../frontend/src/features/security/hooks/use-account-security.ts) · [stream/route.ts](../../frontend/src/app/api/labs/grpc/stream/route.ts) · [runs/route.ts](../../frontend/src/app/api/labs/grpc/runs/route.ts) · [experiment-client.ts](../../frontend/src/lib/grpc/experiment-client.ts) (`WWW-Authenticate: Bearer` 챌린지 판별 · `clearLocalSession` 즉시 정리 · `teardown(cancelGrpc)` 단일화 · ASCII `/^[ -~]*$/` 헤더 검증) | [account-security-modal.test.tsx](../../frontend/src/features/security/components/account-security-modal.test.tsx) · [stream/route.test.ts](../../frontend/src/app/api/labs/grpc/stream/route.test.ts) · [client.test.ts](../../frontend/src/api/client.test.ts) |\n| 35 | **주문 상세 역순 덮어쓰기·소수점 환불(`\"0.5\" -> 0원`)·HMAC 비밀키 이중 회전 및 Safari JSON 다운로드 실패**: 주문 A->B 빠른 전환 시 느린 A 응답이 B를 덮어쓰고 잘못된 주문 환불 위험, 비ref 가드로 1회성 HMAC 평문 키 유실, 동기 `revokeObjectURL`로 Safari Blob 중단 | [use-orders-console.ts](../../frontend/src/features/orders/hooks/use-orders-console.ts) · [use-order-partial-refund.ts](../../frontend/src/features/orders/hooks/use-order-partial-refund.ts) · [order-refund-helpers.ts](../../frontend/src/features/orders/model/order-refund-helpers.ts) · [use-admin-ops-actions.ts](../../frontend/src/features/admin/hooks/use-admin-ops-actions.ts) · [use-external-recon.ts](../../frontend/src/features/reconciliation/hooks/use-external-recon.ts) · [use-compliance-audit.ts](../../frontend/src/features/admin/hooks/use-compliance-audit.ts) (`AbortController`+시퀀스 번호 · `Number.isInteger` 정수 원화 검증 · ref 뮤텍스 · 1,000ms 지연 `triggerCsvDownload` 통일) | [orders/page.test.tsx](../../frontend/src/app/orders/page.test.tsx) · [order-refund-helpers.test.ts](../../frontend/src/features/orders/model/order-refund-helpers.test.ts) |\n| 36 | **308 KB(105 KB gzip) 폰트 CSS 4중 중복, 클릭·토스트 전역 리렌더 폭주 및 탭 닫기 시 최종 Web Vitals 유실**: 가변 폰트 정적 weight 배열로 `@font-face` 496개 중복, `UxTelemetryProvider`·`AuthProvider` 상태 결합으로 매 클릭/토스트마다 전역 트리 리렌더, `visibilitychange` 플러시가 `subscribeWebVitals`보다 먼저 등록되어 최종 LCP/INP/CLS 누락 | [layout.tsx](../../frontend/src/app/layout.tsx) · [auth-provider.tsx](../../frontend/src/features/auth/components/auth-provider.tsx) · [ux-telemetry-provider.tsx](../../frontend/src/features/analytics/components/ux-telemetry-provider.tsx) · [use-telemetry-queue.ts](../../frontend/src/features/analytics/hooks/use-telemetry-queue.ts) · [use-telemetry-dom-listeners.ts](../../frontend/src/features/analytics/hooks/use-telemetry-dom-listeners.ts) (가변 폰트 정적 weight 제거로 CSS gzip `105 KB -> 36.6 KB(-65%)` · `AuthToastContext` 분리 · `useUxTelemetryActions`+`useSyncExternalStore` 분리 · `subscribeWebVitals` 선등록 + `keepalive` 우회) | [auth-provider.test.tsx](../../frontend/src/features/auth/components/auth-provider.test.tsx) · [use-tenant-experiment-slot.test.tsx](../../frontend/src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx) · `npm --prefix frontend run build` |\n\n---\n\n## 6부. 5대 고급 검증 기법 도입 및 무문맥 감사 적출 결함 봉쇄 — Cycle 5 (5선)\n\n속성 기반 테스팅(`jqwik` · `fast-check`), PITest 변이 테스팅(`80.42% -> 94.21%`), `ActionChain` 모델 기반 상태 머신 테스팅, 실 PostgreSQL 18 결정론적 장애·동시성 주입, 메타모픽 테스팅(MR-1~6)을 일괄 도입하고, 무문맥 블라인드 검증 감사를 통해 실제 운영 코드 결함 3건까지 함께 적출·수정했다.\n\n| 번호 | 1) 검증 기법 및 적출된 반례·결함 | 2) 근본 견고화 및 하니스 구현 위치 | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 37 | **속성 기반 테스팅(Property-Based Testing) 및 `validatePartialRefundDraft` 비정수 표기(`\"1e21\"`, `\"0x10\"`, `\"1000.0\"`, 안전 정수 초과) 우회 적출**: 백엔드 100% 쿠폰(`4090`)·음수 미수금(`2590`)·비균등 다회 환불과 프론트엔드 프록시·오류 파서·환불 입력을 수천 회 생성·축소해 `Number.isInteger(Number(...))` 우회 경로 확인 | [order-refund-helpers.ts](../../frontend/src/features/orders/model/order-refund-helpers.ts) (`/^\\d+$/` 엄격 10진 정수 + `Number.isSafeInteger` + 공백 영업일 거부) · [jqwik.properties](../../backend/settlebook-api/src/test/resources/jqwik.properties) (`build/jqwik-database` 격리) | [SettlementEnginePropertyJqwikTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [property-invariants.test.ts](../../frontend/src/lib/property-invariants.test.ts) · [order-refund-helpers.test.ts](../../frontend/src/features/orders/model/order-refund-helpers.test.ts) |\n| 38 | **변이 테스팅(Mutation Testing) 생존·미커버 경계 변이체 표적 사멸**: `PITest mutations.xml` 전수 분석(`80.42%`, 미커버 `46`건)으로 `AbStatisticalHypothesisTester`, `TotpAuthenticator`, `DatabaseSaturationDetector`, `ErpClientProperties`, `CacheHitRatioHealthEvaluator`, `PartialRefundCalculator`, `SettlementCalculationEngine`, `PasswordPolicyValidator`, `AccountingPeriodRules` 생존 변이를 사멸시켜 `94.21% (993/1,054, 미커버 2건)` 달성 | [build.gradle.kts](../../backend/settlebook-api/build.gradle.kts) (`AccountingPeriodRules` 타깃 편입 · `DatabaseSaturationDetectorTest`·`PitestBoundaryMutantKillTest` 등록 · `mutationThreshold` `80 -> 90` 상향) | [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) · [TotpAuthenticatorTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/infra/crypto/TotpAuthenticatorTest.java) · [AbExperimentStatisticsTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/analytics/application/AbExperimentStatisticsTest.java) |\n| 39 | **모델 기반 상태 머신 테스팅(`ActionChain`) 및 `OutboxMessage` 사서함(`DEAD_LETTER`) 부활·`markPublished` 비멱등 운영 결함 적출**: 사서함 전이 후 지연 워커의 `deferWithoutBudgetBurn`/`releaseLeaseForImmediateRetry`가 상태를 `PENDING`으로 되돌리고, 중복 `markPublished`가 `publishedAt`을 덮어쓰던 결함을 상태 머신 참조 모델 감사로 적출 | [OutboxMessage.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java) (`status != PENDING` 시 보류/임대 반납 예외 차단 · `markPublished` 멱등화) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) (`recordDeferral` `PENDING` 가드 통일) | [FinancialStateMachineActionChainTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java) · [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) |\n| 40 | **결정론적 시뮬레이션 및 장애·동시성 주입(실 PostgreSQL 18)**: 7개 금융 테이블 플러시 직후 강제 `TransientDataAccessResourceException` 원자 롤백(`0`건 잔존), `CyclicBarrier` 8스레드 중복 웹훅 + 6스레드 동시 부분 환불 직렬화 불변식(`15,000` 또는 `20,000 KRW`, `order_refund_events` 100% 일치), 외부 ERP `[503, 504-커밋후타임아웃, 200]` `Read-Before-Retry` 무중복 복구 + Valkey 단절 `L4B_FALLBACK_L6` + 1·2계층 대사 `0 KRW` 수렴 검증 | [DeterministicFaultAndConcurrencySimulationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DeterministicFaultAndConcurrencySimulationTest.java) (실 PostgreSQL 18 + 결정론적 장애 스케줄 임베디드 HTTP ERP + `AlwaysRefusedValkeyPort`) | [DeterministicFaultAndConcurrencySimulationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DeterministicFaultAndConcurrencySimulationTest.java) |\n| 41 | **메타모픽 테스팅(Metamorphic Testing MR-1~6) 및 `AbStatisticalHypothesisTester` 음수 비대칭 `Math.round` 결함 적출**: 대조군·실험군 교환 시 `Math.round`의 `+Infinity` 편향으로 `+11.88%` 대 `-11.87%` 부호 비대칭이 발생하고, `+1~+2 KRW` 증분에서 누진 `CEIL_KRW` 이중 반올림 경계(`-1 KRW`)가 존재함을 반례 축소로 실증 | [AbStatisticalHypothesisTester.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/domain/AbStatisticalHypothesisTester.java) (`BigDecimal RoundingMode.HALF_UP` 대칭 반올림 및 `-0.0` 정규화로 `round(-x) == -round(x)` 보장) | [SettlementMetamorphicVerificationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) · [PitestBoundaryMutantKillTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/PitestBoundaryMutantKillTest.java) |\n\n---\n\n## 7부. 차분 테스팅 · 증분 델타 테스팅 및 무문맥 감사 적출 결함 봉쇄 — Cycle 6 (4선)\n\n운영 헬퍼 코드를 0줄도 공유하지 않는 독립 BigDecimal·집합 기준 오라클 차분 테스팅, PostgreSQL 18 월별 파티션 경계 SQL 집계 차분 테스팅, 15단계 증분 델타 및 k-분할 vs 일괄 환불 쌍둥이 동치 검증, 프론트엔드 차분·증분 동형성 검증을 도입하고 무문맥 블라인드 감사로 실제 운영 결함 4건을 추가 적출·수정했다.\n\n| 번호 | 1) 검증 기법 및 적출된 반례·결함 | 2) 근본 견고화 및 하니스 구현 위치 | 3) 영구 봉쇄 회귀 테스트 |\n| :---: | :--- | :--- | :--- |\n| 42 | **순수 도메인 3종 독립 오라클 차분 테스팅(3,000+건) 및 `ExternalReconciliationEvaluator` `verifyPlatformStatement=false` 미단락·중복 덮어쓰기 결함 적출**: `verifyPlatformStatement=false`에서도 내부 중복 주문이 `EXTERNAL_PLATFORM_DRIFT`를 발생시키고 `Map.put`이 중복 키의 선행 금액 불일치를 덮어쓰던 결함을 적출 | [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) (`!verifyPlatformStatement` 즉시 단락 · `putIfAbsent` 선행 금액 보존) | [DifferentialSettlementOracleTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [ExternalReconciliationEvaluatorUnitTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluatorUnitTest.java) |\n| 43 | **PostgreSQL 18 월별 파티션 경계(`2026_11 -> 2026_12`) SQL 집계 차분 테스팅**: 서로 다른 커스텀 계정(Rule v1 vs v2), 음수 미수금(`2590`), 마감 후 지연 취소, `DAILY_STORE_BATCH` `SENT` 전표 + `DEAD_LETTER` 아웃박스 제외, `FAILED`/`DEAD_LETTER` 전표, 키셋 3+페이지 전수 순회를 원시 테이블 순수 자바 오라클과 0원·0건 오차로 대조 | [DifferentialPostgreSqlReconciliationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) · [VerificationFixtureSupport.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/VerificationFixtureSupport.java) | [DifferentialPostgreSqlReconciliationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) |\n| 44 | **PostgreSQL 18 15단계 증분 델타·k-분할 쌍둥이 동치 검증 및 `ManualAdjustmentProjectionDelta` `4090` 매출에누리 비대칭 드리프트 결함 적출**: 수동 보정 `DEBIT 4090` 후 대칭 역보정 `CREDIT 4090` 실행 시 원장은 0원이나 `daily_store_settlements.gross_sales_krw`에 `-amountKrw` 영구 드리프트가 남던 결함을 적출하고, 매 증분 델타 `f(S_t)-f(S_{t-1})`·부분환불 후 누진 로열티(`1,865 KRW`)·3종 반올림/마감 익일 k-분할 vs 일괄 환불 0원 동치를 증명 | [ManualAdjustmentProjectionDelta.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/domain/ManualAdjustmentProjectionDelta.java) (`CREDIT`/`DEBIT` 양방향 `isSalesOrAllowanceAccount` 대칭 부호 적용) | [IncrementalProjectionAndDeltaParityIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) · [UniformModuleDomainPoliciesTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UniformModuleDomainPoliciesTest.java) |\n| 45 | **프론트엔드 차분·증분 동형성 검증 및 `buildDailyChartData` 연도 경계 X축 충돌·`validatePartialRefundDraft` 실존 달력/길이 미검증 결함 적출**: 366일 조회 범위에서 `2026-12-01`과 `2027-12-01`이 동일한 `\"12-01\"` X축 키로 충돌하고, `validatePartialRefundDraft`가 `\"2026-02-30\"`·401자 사유·65자 멱등 키를 통과시키던 결함을 적출 | [overview-aggregates.ts](../../frontend/src/features/overview/model/overview-aggregates.ts) · [daily-sales-trend-chart.tsx](../../frontend/src/features/overview/components/daily-sales-trend-chart.tsx) (`businessDate` 고유 키 + 다년 `YYYY-MM-DD` 라벨 + 코드 유닛 정렬) · [order-refund-helpers.ts](../../frontend/src/features/orders/model/order-refund-helpers.ts) (실존 달력 `YYYY-MM-DD` · 400/64자 상한 검증) | [incremental-differential-aggregates.test.ts](../../frontend/src/features/overview/model/incremental-differential-aggregates.test.ts) · [incremental-differential-refund.test.ts](../../frontend/src/features/orders/model/incremental-differential-refund.test.ts) · [overview-aggregates.test.ts](../../frontend/src/features/overview/model/overview-aggregates.test.ts) · [order-refund-helpers.test.ts](../../frontend/src/features/orders/model/order-refund-helpers.test.ts) |\n\n---\n\n## 8부. 3대 컴포넌트 장애 강제 종료 훈련 및 집합론적 1원 오차 불허 증명 (2선)\n\n| 번호 | 1) 검증 시나리오 및 반례 | 2) 근본 구현 및 증명 위치 | 3) 영구 봉쇄 회귀 테스트 · 실측 |\n| :---: | :--- | :--- | :--- |\n| 46 | **Valkey · PostgreSQL 18 · Web Application Server(`settlebook-api`) 3대 장애 강제 종료 무유실 훈련**: DB·WAS 완전 중단 중 배달 플랫폼 웹훅 5건 투입 시 엣지(`HTTP 202 BUFFERED`)가 원문 바이트를 Pub/Sub에 내구 적재하고, 복구 후 자동 소비·중복 0건·3자 대사 `MATCHED`(`0원`) 수렴 및 React 19 `useAsyncAction` `useLayoutEffect` 경합 봉쇄 | [route.ts](../../frontend/src/app/webhooks/[platform]/events/route.ts) · [webhook-pubsub-edge.ts](../../frontend/src/lib/webhook-pubsub-edge.ts) · [BufferedWebhookConsumerService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java) · [PubSubPushAuthenticationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java) · [use-async-action.ts](../../frontend/src/hooks/use-async-action.ts) · [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | [OutageResilienceAndPubSubRawBufferIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OutageResilienceAndPubSubRawBufferIntegrationTest.java) · [run_outage_resilience_drills.py](../../scripts/run_outage_resilience_drills.py) · [latest.json](../reports/outage-drills/latest.json) (`verdict=PASS` 3/3) |\n| 47 | **집합론적 1원 오차 불허 증명 (`R3` 상쇄 착시 반례 · `MATCHED ⇔ P = L` · 7회 분할 환불 1원 잔차 반례)**: `+10,000원` 누락과 `+10,000원` 과기장이 합계 차액 `0원`을 만드는 상쇄 착시를 키 단위 집합 차집합이 100% 적발하고, 7회 분할 환불 독립 반올림(`911원`) 대비 누적 정수 안분(`910원`)의 0원 잔차를 `jqwik` 1,000회 고정 시드(`20261228`)로 증명 | [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) · [PartialRefundCalculator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) · [ZERO_ONE_KRW_PROOF.md](../specs/ZERO_ONE_KRW_PROOF.md) · [ADR-0011](../adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) | [ZeroOneKrwSetTheoreticProofTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java) |\n\n---\n\n## 최종 무캐시 전체 검증 체크리스트\n\n모든 해부 장과 1줄 파괴·원복 실험을 마친 뒤 아래 명령이 모두 종료 코드 `0`으로 통과하는지 확인한다.\n\n```bash\n# 1. 백엔드 전체 무캐시 빌드 + 71 스위트 523건 + ArchUnit 49규칙 + JaCoCo + PITest + 런타임 라이선스\n./backend/gradlew -p backend clean check pitest exportRuntimeLicenses --no-build-cache --rerun-tasks\n\n# 2. 프론트엔드 ESLint(0경고) + TypeScript(0오류) + Vitest 307건 + Next.js 빌드 + Playwright E2E\nnpm --prefix frontend run verify\nrm -rf frontend/.next && npm --prefix frontend run test:e2e\n\n# 3. 오픈소스 라이선스 정책(deny=0, unknown=0) + 보안 스캔 + 인프라·스크립트·정적 사이트 검증\npython3 scripts/check_license_policy.py \\\n  --policy license-policy.json \\\n  --root-license LICENSE \\\n  --npm-lockfile frontend/package-lock.json \\\n  --license-manifest backend/settlebook-api/build/reports/licenses/runtime-licenses.json \\\n  --license-manifest backend/external-simulator/build/reports/licenses/runtime-licenses.json\nmake lint\nmake security\nmake gcp-validate\nmake test-pricing\nmake sql-guard\npython3 scripts/check_prod_cutover_readiness.py\nmake site-check\n\n# 4. 기계 실측 리포트 및 docsync 정합성 재검증\nmake report-check\nmake tech-stack-check\nmake docsync-check\n```\n\n- **다음 장**: [09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검](09_full_codebase_reconstruction_guide.md)"
    },
    {
      "id": "09_full_codebase_reconstruction_guide",
      "order": 9,
      "part": "ops-verify",
      "part_label": "Stage 3 · 부하·적대적 검증·역추적 복원",
      "title": "09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검",
      "summary": "전체 파일 목록을 평면 나열하는 대신, 의존성 방향에 따라 1차 목표(백엔드 코어·영속성) -> 2차 목표(보안·프론트엔드·6계층 캐싱) -> 3차 목표(인프라·부하·자동 검증) 3단계로 좁혀가며 원리 검증과 복원을 완료한다.",
      "headings": [
        "3단계 역추적·복원 로드맵",
        "해부 작업 4원칙",
        "영역별 자가 점검 42문항"
      ],
      "path": "docs/anatomy/09_full_codebase_reconstruction_guide.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/09_full_codebase_reconstruction_guide.md",
      "markdown": "# 09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검\n\n> 전체 파일 목록을 평면 나열하는 대신, 의존성 방향에 따라 `1차 목표(백엔드 코어·영속성) -> 2차 목표(보안·프론트엔드·6계층 캐싱) -> 3차 목표(인프라·부하·자동 검증)` 3단계로 좁혀가며 원리 검증과 복원을 완료한다.\n\n---\n\n## 3단계 역추적·복원 로드맵\n\n전체 파일별 경로와 계층 분류는 [00. 전체 파일 의존성 역추적 해부도](00_full_dependency_blueprint.md)에서 확인할 수 있다.\n\n| 목표 단계 | 포함 영역 | 도달 판정 게이트 | 선행 해부 장 |\n| :--- | :--- | :--- | :--- |\n| **1차 목표 · 백엔드 코어·영속성** | `kernel/`, `settlement/`, `domain/`, `tenancy/`, `ingestion/`, `order/`, `outbox/`, `voucher/`, `accounting/`, `reconciliation/`, `db/migration/V1~V21`, `external-simulator` | `SettlementCalculationEngineTest`, `PartialRefundCalculatorTest`, `ArchitectureBoundaryTest`, `SettlementIntegrityRegressionTest`, `PITest >= 80%` | [01장](01_core_pure_domain_and_ddd.md) · [02장](02_persistence_jpa_jooq_and_schema.md) |\n| **2차 목표 · 보안·프론트엔드·6계층 캐싱** | `security/`, `admin/`, `audit/`, `feature/`, `analytics/`, `caching/`, `experiment/`, `frontend/src/`, `frontend/e2e/` | `ComplianceHardeningIntegrationTest`, `CachingStrategyIntegrationTest`, `OpenApiContractSnapshotTest`, `npm --prefix frontend run verify`, `Playwright E2E` | [03장](03_security_compliance_ab_and_tenancy.md) · [04장](04_frontend_bulletproof_and_guardrails.md) · [05장](05_frontend_labs_ux_ab_and_seo_geo.md) · [06장](06_end_to_end_caching_and_fail_fast.md) |\n| **3차 목표 · 인프라·부하·자동 검증** | `infra/terraform/`, `deploy/`, `loadtest/k6/`, `scripts/`, `.github/workflows/`, `docs/index.html` 정적 쇼케이스 | `make gcp-validate`, `make test-pricing`, `make sql-guard`, `make site-check`, `make docsync-check`, `make security` | [07장](07_loadtest_scaleout_and_terraform.md) · [08장](08_adversarial_falsification_experiments.md) |\n\n---\n\n## 해부 작업 4원칙\n\n1. **가설 선행 · 반증 검증**: 동작을 추측하지 않고 `왜(Why) · 동작(How) · 확인(Verify) · 한계(Limit)` 4절 헤더와 테스트 코드를 대조해 가설을 반증한다.\n2. **안쪽에서 바깥쪽으로(Inside-Out)**: 외부 의존성이 0인 `kernel/`과 `settlement/domain/`에서 시작해 영속성·보안·프론트엔드·인프라 순서로 확장해 전방 참조를 막는다.\n3. **1분 피드백 루프**: 모듈 1개를 해부하거나 복원할 때마다 해당 계층의 단위·아키텍처·계약 테스트를 즉시 실행해 불변식 훼손 여부를 확인한다.\n4. **적대적 파괴로 마무리**: [08장](08_adversarial_falsification_experiments.md)의 10대 파괴 시나리오를 직접 깨뜨려 방어 코드와 테스트가 실제 결함을 잡는지 확인한다.\n\n---\n\n## 영역별 자가 점검 42문항\n\n### A. 도메인 · 영속성 · 동시성 (1~6)\n\n1. `PartialRefundCalculator`가 건별 독립 반올림 대신 누적 비례 차감(Cumulative Proration)을 써야 하는 이유는 무엇이며, `10,000원`을 3회 분할 환불할 때 마지막 환불액이 왜 `3,334원`이 되는가?\n2. `AssignedIdEntity`가 `Persistable<ID>`를 구현하지 않으면 애플리케이션 할당 UUID `save()` 시 JPA가 어떤 불필요한 쿼리를 실행하는가?\n3. `V12`와 `V20` 마이그레이션 백필 루프가 `set_config('app.current_tenant_id', ...)`를 테넌트별로 호출하지 않으면 Cloud SQL(`rolbypassrls = false`)에서 어떤 오류가 발생하는가?\n4. `C1` 정액제(`57 ms`)가 누진제(`110 ms`)보다 빠른 이유를 락 범위와 월 누적 매출 조회 유무 관점에서 설명할 수 있는가?\n5. `C2` 단일 전표 8스레드 폭주에서 `erpPostCallsOn503`이 `8 -> 1`회로 줄고 회로 차단기가 `OPEN -> CLOSED`로 유지되는 구조적 원인은 무엇인가?\n6. `R1~R3` 장애(웹훅 무음 유실, ERP 수동 삭제/고아, 합계 상쇄 키 불일치)를 내부 1계층 대사가 잡지 못하고 외부 정본 2계층 대사만 `3/3` 탐지하는 이유는 무엇인가?\n\n### B. 보안 · 프론트엔드 · 6계층 캐싱 (7~12)\n\n7. 전역 자문 락 계층(`tenant-offboard -> admin-users -> user-sessions -> refresh-family -> users -> refresh_tokens`)의 순서를 어기면 어떤 두 요청 조합에서 `SQLSTATE 40P01` 교착이 발생하는가?\n8. `ErpClientConfig`가 `Redirect.NEVER`와 JWT `exp - 60s` 선제 갱신을 함께 적용하는 이유는 무엇인가?\n9. `runtime-proxy.ts`가 문자열 정규화 전 `%2e`, `%2f`, `%5c`를 거부하고 URL 결합 후 동일 오리진·접두사를 재검증하는 2중 방어 구조는 어떤 우회를 막는가?\n10. `ArchUnit` 규칙 #44가 열린 금융 서비스의 `TwoTierCacheService` 의존을 빌드 타임에 차단하는 이유와, `ClosedMonthSummaryService`만 예외적으로 L4 캐시를 사용할 수 있는 조건(`to <= closedThroughDate`)은 무엇인가?\n11. 다중 인스턴스 환경에서 전체 JSON 페이로드를 Push 복제하는 대신 Key-Only 무효화(`0B`, `NOLOOP`) + Lazy Pull을 택한 이유는 무엇인가?\n12. `TenantTransactionExecutor`가 읽기 전용 트랜잭션에 `SET LOCAL statement_timeout = '1000ms'`를 걸고 `GlobalExceptionHandler`가 이를 `HTTP 503 Retry-After: 2`로 변환하는 이유는 무엇인가?\n\n### C. 부하 · 인프라 · 정적 검증 (13~18)\n\n13. `k6` `mixed` 실부하(`pool=4` vs `pool=10`)에서 1차 병목이 CPU가 아니라 HikariCP 커넥션 풀로 판명된 근거 수치는 무엇인가?\n14. `check_prod_cutover_readiness.py`가 정규식 치환 대신 깊이 인식 HCL 토크나이저를 써야 하는 이유는 무엇인가?\n15. `ADR-0002` 24만 행 5단계 소거 실측(`S0 -> S4`)에서 지연·버퍼 절감의 지배적 요인(`S1 -> S2`, `S3 -> S4`)과 월별 파티셔닝(`S2 -> S4`)의 실제 역할을 구분해 설명할 수 있는가?\n16. Java 25 Ahead-of-Time Cache + unpacked 컨테이너 레이아웃이 `1 vCPU` 콜드 스타트 중앙값을 `settlebook-api` `-35.9%`, `external-simulator` `-49.8%` 단축한 원리는 무엇인가?\n17. `docs/index.html`과 `scripts/build_site.py --check --strict --json`이 `data.js` 스크립트 탈출(`<\/`, `<\!--`, `U+2028/2029`)과 `innerHTML`·외부 자원 0건을 검증하는 이유는 무엇인가?\n18. `Tier 0($0~$10/월)` 데모 경계에서 의도적으로 미프로비저닝한 항목(Memorystore for Valkey, Cloud CDN, Read Replica, `min_instances >= 2`)과 `Tier 1`/`Tier 2` 전환 임계치를 열거할 수 있는가?\n\n### D. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 1 (19~22)\n\n19. `HikariCP maximum-pool-size=4` 환경에서 4개 스레드가 동시에 `POST /api/v1/auth/refresh`를 호출할 때 `TenantDirectoryService.findById`가 `REQUIRES_NEW`를 쓰면 왜 4스레드 자기 교착(Pool Self-Deadlock)이 발생하며, `findByIdParticipating`(`REQUIRED`)이 이를 어떻게 원천 제거하는가?\n20. `JpaTransactionManager`가 커넥션 풀 고갈로 던지는 `CannotCreateTransactionException`과 `WebhookSignatureVerificationFilter`의 서블릿 필터 단계 예외가 왜 기존 `GlobalExceptionHandler`를 통과해 `HTTP 500`이 되었으며, `DatabaseSaturationDetector`가 API·웹훅 양쪽을 어떻게 일관되게 `HTTP 503 Retry-After: 2`로 변환하는가?\n21. `server.forward-headers-strategy: framework`에서 공격자가 `X-Forwarded-For: 198.51.100.X, <실IP>`의 좌측 IP를 매 요청 바꾸면 왜 속도 제한기(`429`)와 보안 감사 로그 IP가 우회·위조되며, `native` + Tomcat `RemoteIpValve`의 우측 신뢰 프록시 박피 방식이 이를 어떻게 차단하는가?\n22. 중앙 Valkey(A안)에서 ① 회로 차단기 OPEN 중 발생한 무효화 유실, ② Valkey `FLUSHALL`/재기동 직후 세대 `0 -> 1` 회귀 충돌, ③ 손상된 JSON 역직렬화 무한 미스, ④ `MGET` 단일 왕복 조회가 각각 `CentralValkeyGenerationCoordinator`와 `ValkeySharedKeyValueCacheAdapter`에서 어떤 순서로 봉쇄되는가?\n\n### E. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 2 (23~27)\n\n23. Tomcat `HttpServletRequest.getRequestURI()`가 원시 비디코딩 문자열(`/%61pi/v1/auth/login`, `/api/v1/%61dmin/users`)을 반환하는 반면 Spring MVC 7 `PathContainer`가 비예약 ASCII 퍼센트 인코딩을 디코딩할 때 왜 속도 제한과 0ms 실시간 회수 검사가 우회되며, `SecurityRequestPathNormalizer`가 이를 어떻게 동일 규칙으로 봉쇄하는가?\n24. Spring `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` 실행 시점에 PostgreSQL 트랜잭션은 이미 커밋되어 `app.current_tenant_id`가 초기화되었지만 `TransactionSynchronizationManager.isSynchronizationActive()`가 여전히 `true`인 이유는 무엇이며, `TenantOffboardingCacheInvalidator`가 이를 `BEFORE_COMMIT` 에포크 증가 + `AFTER_COMMIT` `evictNamespaceImmediately`로 분리한 까닭은 무엇인가?\n25. 오프락 BCrypt 검증(`100~250 ms`) 중 동시 `changePassword`·`logout-all`·4스레드 MFA 복구코드 재전송이 발생할 때 `AuthService`, `AccountSecurityService`, `AccessTokenPrincipalVerifier`가 각각 `passwordHash/passwordChangedAt` 스냅샷 재검증, `FOR UPDATE` 원자 복구코드 소진, `invalidationGeneration` 이중 검사로 어떻게 TOCTOU와 캐시 부활을 차단하는가?\n26. 내부 1계층 대사에서 무관한 1건의 `PENDING` 전표가 `50,000 KRW` 실제 금액 괴리를 은폐하던 원인과, 유형별 `unexplainedLedgerVsErpDrift` 및 비전송(`status != SENT`) `deadLetterOutboxCount`가 거짓 음성(은폐)과 복구 후 영구 거짓 양성(오탐)을 동시에 없애는 원리는 무엇인가?\n27. 외부 회계 ERP 장기 장애 시 `PubSubVoucherSubscriber`가 백프레셔 보류를 ACK하고 `ErpVoucherGateway.ensureCircuitHealthyForBackgroundReplay`가 `HALF_OPEN` 상태에서 읽기 전용 `GET` 프로브를 먼저 수행하지 않으면 왜 정상 보류 전표가 `DEAD_LETTER`로 희생되는가?\n\n### F. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 3 (28~32)\n\n28. Tier 2 Cloud SQL Managed Connection Pooling(포트 `6432`)에서 PgJDBC `StartupMessage options`(`-c statement_timeout=...`)가 왜 `FATAL: unsupported startup parameter: options`로 기동 장애를 일으키며, `database_flags` + `V22` 역할 기본값 + `JdbcTenantTransactionExecutor` `set_config(..., true)` + `SPRING_FLYWAY_URL` 포트 `5432` 분리가 이를 어떻게 해소하는가?\n29. 로컬 Docker PostgreSQL 18(슈퍼유저)에서는 통과하지만 Cloud SQL PostgreSQL 18(`cloudsqlsuperuser`, `rolsuper=false`, `rolbypassrls=false`)에서 `V5` `FORCE ROW LEVEL SECURITY`가 왜 `DEFAULT` 파티션 감시(`count_default_partition_rows`)와 `EXISTS` 사전 검사를 눈멀게 하며, `V22`의 `EXCEPTION WHEN check_violation` 서브트랜잭션과 `app.internal_partition_audit` 정책이 이를 어떻게 극복하는가?\n30. `enable_demo_profile=false`로 상용 전환한 직후 기존 `deploy-cloudrun.yml`의 `/v3/api-docs` 프로브와 `deploy_env=dev` 공유 DB 프리뷰가 어떤 이중 장애(롤아웃 401 실패 + 운영 DB에 `admin@settlebook.dev` 재시딩)를 일으켰으며, `stable` 리비전 환경 보존·`/.well-known/jwks.json` 프로브·상용 `dev` 차단이 이를 어떻게 막는가?\n31. GKE GCE External Application Load Balancer(NEG)가 `35.191.0.0/16`·`130.211.0.0/22` 대역으로 `settlebook-api`에 평문 HTTP를 전달할 때 `RemoteIpValve`가 RFC 1918만 신뢰하면 왜 모든 브라우저 변이 요청이 `HTTP 403 Invalid CORS`로 차단되는가?\n32. `UxAnalyticsRepository`가 오염 세션 목록을 JVM `List<String>`으로 적재해 `NOT IN (?, ...)`로 넘길 때 32,767개 파라미터 한도에서 발생하는 크래시와 `READ COMMITTED` 스냅샷 왜곡을 `V22` 커버링 인덱스(`INCLUDE (experiment_variant, event_type)`), 단일 패스 `HAVING COUNT(DISTINCT variant)=1`, `REPEATABLE READ` 읽기 전용 트랜잭션이 어떻게 제거하는가?\n\n### G. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 4 (33~37)\n\n33. React 19 `<StrictMode>` 이중 마운트에서 `useRef` 기반 `hasAttemptedHydrationRef` 플래그와 `if (active) setHydrating(false)` 조합이 왜 콘솔을 영구 `hydrating: true` 교착에 빠뜨리며, `hydrationSettled` 상태 전환과 `refreshSingleFlight()` 조합이 이를 어떻게 해결하는가?\n34. 진행 중인 `POST /api/v1/auth/refresh`가 응답을 받기 전에 사용자가 `logout()` 또는 다른 계정으로 `login()`을 실행할 때, 단조 `authGeneration` 카운터와 `AbortController`가 없으면 왜 이미 로그아웃된 세션이 전 탭에서 부활하는가?\n35. `proxy.ts`가 `/sim/*` 전 요청에서 `Authorization`과 `Cookie`를 무조건 제거하고 `runtime-proxy.ts`가 `..;`·`;`·`%3b`·`%00`·제어 문자를 차단하며 `SIM_MUTATION_REQUIRE_AUTH`/`chaos_simulator`를 Fail-Closed로 기본 강제하는 이유는 무엇인가?\n36. `AuthToastContext` 분리, `UxTelemetryProvider`의 `useUxTelemetryActions` + `useSyncExternalStore` 분리, 그리고 `layout.tsx` 가변 폰트 정적 `weight` 배열 제거가 각각 전역 리렌더 폭주와 초기 렌더 차단 CSS 용량(`105 KB -> 36.6 KB` gzip, `-65%`)을 어떻게 개선하는가?\n37. `useTelemetryDomListeners`에서 `subscribeWebVitals`를 `visibilitychange` 플러시 리스너보다 먼저 등록하고 `keepalive` 플러시가 일반 플러시 잠금(`flushingRef`)을 우회하지 않으면 탭을 닫을 때 최종 `LCP`/`INP`/`CLS` 지표가 왜 영구 유실되는가?\n\n### H. 5대 고급 검증 기법과 반례 적출 — Cycle 5 (38~42)\n\n38. `jqwik ActionChain` 상태 머신 참조 모델 감사에서 `OutboxMessage`의 `deferWithoutBudgetBurn`과 `releaseLeaseForImmediateRetry`가 왜 `DEAD_LETTER` 행을 `PENDING`으로 부활시킬 수 있었으며, `OutboxRelayWorker.recordDeferral`의 `status != PENDING` 가드가 이를 어떻게 차단하는가?\n39. `AbStatisticalHypothesisTester`가 `Math.round(x * 100.0) / 100.0`을 사용할 때 `32/1` 대 `20/3`의 대조군·실험군 교환에서 왜 `+11.88%`와 `-11.87%` 비대칭이 발생하며, `BigDecimal.setScale(..., RoundingMode.HALF_UP)` 대칭 반올림이 메타모픽 반대칭성(`MR-6`)을 어떻게 복원하는가?\n40. 메타모픽 `MR-3`(총매출 증가 단조성)에서 누진 `CEIL_KRW` 규칙에 `grossIncrementKrw = 2 KRW`를 더할 때 순정산액이 왜 최대 `-1 KRW` 감소할 수 있으며, `MR-2`에서 정률제(`FLAT_RATE`) 대신 순차 누진제(`TIERED_PROGRESSIVE`) 순열 불변성을 써야 동어반복을 피할 수 있는 이유는 무엇인가?\n41. 실 PostgreSQL 18 결정론적 장애 시뮬레이션에서 외부 회계 ERP가 `POST` 시도 2에서 전표를 커밋한 직후 `HTTP 504`를 반환할 때, `ErpVoucherGateway`의 `Read-Before-Retry`(`GET`)가 왜 3번째 `POST` 없이 `ERP-SIM-DET-1`을 복구해 1·2계층 대사를 `0 KRW`로 수렴시키는가?\n42. `PITest` 변이 사멸률이 `80.42%(838/1,042)`에서 `94.21%(993/1,054)`로 상승할 때, `TelemetrySampleAccumulators.percentile95`의 `Collections.sort` 제거 변이체와 `TotpAuthenticator.findMatchingHashIndex`의 `matchedIndex < 0 -> <= 0` 변이체를 사멸시키려면 어떤 입력 배열 구조가 필수인가?\n\n### I. 차분 테스팅 · 증분 델타 테스팅과 운영 결함 적출 — Cycle 6 (43~46)\n\n43. `ManualAdjustmentProjectionDelta.computeGrossSalesDelta`가 `DEBIT`에서만 매출에누리 `4090`을 차감하고 `CREDIT`에서 제외하면 왜 `DEBIT 4090` 후 대칭 역보정 `CREDIT 4090`을 기입했을 때 원장 잔액은 `0 KRW`인데 `daily_store_settlements.gross_sales_krw`에 영구 드리프트가 남는가?\n44. `ExternalReconciliationEvaluator.comparePlatformStatementAxis`가 `verifyPlatformStatement == false` 시 선행 단락하지 않으면 왜 내부 중복 주문이 `EXTERNAL_PLATFORM_DRIFT`를 유발하며, `Map.put` 대신 `putIfAbsent`를 써야 중복 키의 선행 금액 불일치를 은폐하지 않는 이유는 무엇인가?\n45. `IncrementalProjectionAndDeltaParityIntegrationTest`에서 `Order #1`을 100% 부분 환불한 뒤 다음 날 `Order #5`를 적재할 때, `recomputeProjectionsFromScratch`만 실행하면 왜 `findMonthToDateRoyaltySalesKrw`의 부분 환불 차감 SQL 오류를 놓칠 수 있으며, `1,865 KRW` 누진 로열티 명시 단언이 이를 어떻게 봉쇄하는가?\n46. 백엔드 허용 366일 조회 구간에서 `buildDailyChartData`가 `2026-12-01`과 `2027-12-01`을 `date: \"12-01\"`로 자르면 Recharts `<XAxis>`와 증분 병합 동형성(`f(S ++ Δ) == merge(f(S), f(Δ))`)이 왜 동시에 붕괴하는가?\n\n---\n\n- **전체 파일 해부도**: [00. 전체 파일 의존성 역추적 해부도](00_full_dependency_blueprint.md)\n- **횡단 전략 로드맵**: [15대 전 계층 시스템 아키텍처 전략 로드맵](../reference/SYSTEM_STRATEGIES_ROADMAP.md)\n- **첫 장으로 이동**: [01. 백엔드 순수 코어와 도메인 주도 설계](01_core_pure_domain_and_ddd.md)"
    }
  ],
  "reference_pillars": [
    {
      "id": "pillar-start-here",
      "badge": "START HERE · 업무별 절차",
      "title": "START HERE — 기능 추가 · 스키마 변경 · 버그 수정 · 배포 표준 체크리스트",
      "summary": "신규 API·Flyway 마이그레이션·규칙 변경·프론트엔드 화면·CI/Terraform 변경 시 사전 확인부터 커밋·PR·배포 완료까지 따르는 6대 업무별 실무 안내서.",
      "path": "START_HERE.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/START_HERE.md"
    },
    {
      "id": "pillar-fitness-functions",
      "badge": "피트니스 함수 · 5중 근거 계보",
      "title": "아키텍처 피트니스 함수 단일 정본 (91종 · 7대 영역 100% 역방향 커버리지)",
      "summary": "백엔드·정형 검증·k6·프론트엔드·인프라·보안·카오스·P6Spy SQL·SSOT 전 게이트의 코드 줄 범위·워크플로·1차 표준/ADR·실측 증거 5중 근거 매트릭스.",
      "path": "docs/specs/fitness-functions/README.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/fitness-functions/README.md"
    },
    {
      "id": "pillar-slices-hub",
      "badge": "액터 · 12개 수직 슬라이스",
      "title": "액터·관점·수직 슬라이스 온보딩 허브 (catalog.json 단일 정본)",
      "summary": "7대 액터, 5대 독자 5분 진입 경로, 4대 관점 12개 수직 슬라이스와 OpenAPI 76경로·Flyway 27테이블·워크플로 19종·화면 14종 100% 역방향 커버리지 정본.",
      "path": "docs/specs/slices/README.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/slices/README.md",
      "markdown": "# 액터 · 관점 · 수직 슬라이스 온보딩 허브 (`docs/specs/slices/`)\n\n<\!-- [왜] 코드베이스 전체를 순차 탐독하지 않고 액터·관점·수직 슬라이스 단위로 5분 이내에 핵심 코드·테이블·API·워크플로·검증 명령에 진입하며, 코드 변경과 문서 불일치를 역방향 커버리지 게이트로 차단한다. -->\n<\!-- [동작] 단일 정본 docs/specs/use-cases/catalog.json에서 7대 액터, 5대 독자 경로, 4대 관점 12개 수직 슬라이스 색인과 개별 슬라이스 문서를 결정론적으로 생성한다. -->\n<\!-- [확인] python3 scripts/sync_use_cases.py --check --strict --json 및 source-header lint --strict . 실행으로 100% 역방향 커버리지와 문서 일치를 검증한다. -->\n<\!-- [한계] 이 디렉터리의 마크다운은 자동 생성 산출물이므로 직접 편집하지 말고 docs/specs/use-cases/catalog.json을 수정한 뒤 python3 scripts/sync_use_cases.py --write를 실행한다. -->\n\n> 단일 정본 카탈로그: [`docs/specs/use-cases/catalog.json`](../use-cases/catalog.json) · 상위 명세 허브: [`docs/specs/README.md`](../README.md) · 전체 색인: [`docs/README.md`](../../README.md)\n\n## 1. 역방향 코드 커버리지 실측 요약\n\n| 검증 대상 코드 자산 | 실측 총량 | 카탈로그 매핑률 | 검증 명령 |\n| :--- | ---: | :---: | :--- |\n| `OpenAPI 3.1` 공개 API 경로 | `76`개 | `100%` | `python3 scripts/sync_use_cases.py --check --strict` |\n| `Flyway V1~V22` 논리 테이블 | `27`개 | `100%` | `python3 scripts/sync_use_cases.py --check --strict` |\n| `GitHub Actions` 워크플로 | `19`개 | `100%` | `python3 scripts/sync_use_cases.py --check --strict` |\n| `Next.js 16` App Router 화면 | `14`개 | `100%` | `python3 scripts/sync_use_cases.py --check --strict` |\n\n## 2. 독자 역할별 5분 진입 경로 (*Docs for Developers* 독자 루프 기준)\n\n| 독자 역할 | 목표 | 권장 수직 슬라이스 순서 |\n| :--- | :--- | :--- |\n| **신규 백엔드 개발자 (5분 코드 진입)** | Spring 요청 체인부터 순수 복식부기 코어, PostgreSQL 18 행 수준 보안, 3자 대사까지 핵심 코드 경로를 파악한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B1`](b1-webhook-ingestion-and-ledger.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`B2`](b2-orders-and-partial-refund.md) → [`B4`](b4-reconciliation-and-period-close.md) → [`P2`](p2-concurrency-overload-and-zero-trust-security.md) |\n| **프론트엔드 개발자 (계약·화면·실험)** | OpenAPI 3.1 계약, 역할별 화면 접근, 공개 포털·UX/A·B 통계 및 6계층 캐싱 경계를 파악한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B5`](b5-tenant-rules-compliance-and-offboarding.md) → [`R3`](r3-statistics-analytics-and-ab-queries.md) → [`P1`](p1-end-to-end-caching-and-fail-fast.md) |\n| **운영 · SRE · 배포 담당자** | Cloud Native CI 2단계(빌드·테스트), CD 2단계(배포·출시), 출시 후 4대 메트릭·드리프트·3대 장애 복구 절차를 파악한다. | [`O1`](o1-ci-build-and-test-stages.md) → [`O2`](o2-cd-deploy-release-and-post-release-ops.md) → [`B3`](b3-outbox-and-erp-voucher-dispatch.md) → [`P1`](p1-end-to-end-caching-and-fail-fast.md) → [`P2`](p2-concurrency-overload-and-zero-trust-security.md) |\n| **보안 · 회계 감사 리뷰어** | 역할 기반 접근 제어(Z3 증명), 행 수준 보안, 1원 오차 불허 3자 대사, 개인정보 보호 감사 및 공급망 게이트를 점검한다. | [`P2`](p2-concurrency-overload-and-zero-trust-security.md) → [`B4`](b4-reconciliation-and-period-close.md) → [`B5`](b5-tenant-rules-compliance-and-offboarding.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`O1`](o1-ci-build-and-test-stages.md) |\n| **AI 코딩 에이전트 컨텍스트 라우터** | 전체 문서 60여 개를 읽지 않고 수정 대상 파일·테이블·API가 속한 1~2개 수직 슬라이스 정본과 검증 명령으로 직행한다. | [`R1`](r1-spring-request-security-and-tx-lifecycle.md) → [`B1`](b1-webhook-ingestion-and-ledger.md) → [`R2`](r2-postgresql18-tables-partitions-and-rls.md) → [`O1`](o1-ci-build-and-test-stages.md) → [`O2`](o2-cd-deploy-release-and-post-release-ops.md) |\n\n## 3. 7대 액터(Actor) 권한 · 경계 지도\n\n| 액터 | 권한 토큰 | 인증 경계 | 주요 관여 슬라이스 | 역할 요약 |\n| :--- | :--- | :--- | :--- | :--- |\n| **플랫폼 총괄 관리자 (SUPER_ADMIN)** | `ROLE_SUPER_ADMIN` | RS256 JWT + TOTP MFA + X-Tenant-Id 전환 | [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`B4`](b4-reconciliation-and-period-close.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`R3`](r3-statistics-analytics-and-ab-queries.md), [`P2`](p2-concurrency-overload-and-zero-trust-security.md) | 신규 프랜차이즈 고객사 온보딩, 전체 테넌트 전환, 보안·규제 감사, 전표·대사·실험 운영을 총괄한다. |\n| **고객사 정산·보안 관리자 (TENANT_ADMIN)** | `ROLE_TENANT_ADMIN` | RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B2`](b2-orders-and-partial-refund.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`B4`](b4-reconciliation-and-period-close.md), [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`P1`](p1-end-to-end-caching-and-fail-fast.md) | 소속 프랜차이즈의 점포·사용자·정산 규칙 버전·부분 환불·전표 재전송·3자 대사·회계 마감·보안 감사를 수행한다. |\n| **재무 읽기 전용 검토자 (FINANCE_VIEWER)** | `ROLE_FINANCE_VIEWER` | RS256 JWT + 읽기 전용 @PreAuthorize 가드 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B2`](b2-orders-and-partial-refund.md), [`B4`](b4-reconciliation-and-period-close.md), [`R2`](r2-postgresql18-tables-partitions-and-rls.md), [`R3`](r3-statistics-analytics-and-ab-queries.md) | 정산 대시보드, 복식부기 원장, 주문·환불 이력, 대사 결과, A/B 통계를 조회하고 CSV로 내보낸다(모든 쓰기 차단). |\n| **배달 플랫폼 3사 웹훅 발신자 (ROLE_WEBHOOK)** | `ROLE_WEBHOOK` | HMAC-SHA256 상수 시간 서명 + 5분 재전송 창 + 속도 제한 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`P2`](p2-concurrency-overload-and-zero-trust-security.md) | 배달의민족·쿠팡이츠·요기요 주문 완료 및 취소 이벤트를 /webhooks/{platform}/events로 전송한다. |\n| **Google Cloud Pub/Sub 원시 버퍼 구독자 (ROLE_PUBSUB_PUSH)** | `ROLE_PUBSUB_PUSH` | Order(0) PubSubPushAuthenticationFilter (Google OIDC / 검증 토큰) | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`R1`](r1-spring-request-security-and-tx-lifecycle.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md) | 데이터베이스·WAS 장애 중 엣지 버퍼에 적재된 원시 웹훅 바이트를 /internal/pubsub/webhooks/raw로 무손실 드레인한다. |\n| **외부 회계 ERP · 배달 시뮬레이터 (external-simulator)** | `EXTERNAL_ERP_SIMULATOR` | Cloud Run ingress=internal + OIDC + Resilience4j 회로 차단기 | [`B1`](b1-webhook-ingestion-and-ledger.md), [`B3`](b3-outbox-and-erp-voucher-dispatch.md), [`B4`](b4-reconciliation-and-period-close.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md) | 배달 플랫폼 HMAC 웹훅을 생성하고, 외부 회계 전표 수락·조회(Read-Before-Retry)·503/504·삭제·고아 장애를 시뮬레이션한다. |\n| **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** | `PUBLIC_AND_CICD` | 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro) | [`B5`](b5-tenant-rules-compliance-and-offboarding.md), [`R3`](r3-statistics-analytics-and-ab-queries.md), [`O1`](o1-ci-build-and-test-stages.md), [`O2`](o2-cd-deploy-release-and-post-release-ops.md), [`P1`](p1-end-to-end-caching-and-fail-fast.md) | 공개 테넌트 진입 포털·유입 귀속을 사용하고, 18개 GitHub Actions 워크플로로 빌드·테스트·배포·출시·드리프트·주간 통합 리포트를 수행한다. |\n\n## 4. 4대 관점 · 12개 수직 슬라이스 색인\n\n### 1. 비즈니스 유즈케이스 관점\n\n프랜차이즈 배달 정산 도메인에서 액터가 수행하는 핵심 업무 흐름 5개 수직 슬라이스.\n\n| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |\n| :--- | :--- | :--- |\n| [B1. 배달 웹훅 수집 · 순수 정산 엔진 · 불변 복식부기 원장](b1-webhook-ingestion-and-ledger.md) | HMAC-SHA256 멱등 수집 → Pub/Sub 내구 버퍼 → 정수 원화 차대변 균형 분개 | API `2` · 테이블 `5` · 워크플로 `0` · 화면 `3` |\n| [B2. 주문 조회 · 부가가치세 비례 부분 환불 · 취소](b2-orders-and-partial-refund.md) | 누적 비례 안분(Cumulative Proration) 1원 잔차 소거 및 독립 환불 원장 | API `3` · 테이블 `5` · 워크플로 `0` · 화면 `1` |\n| [B3. 트랜잭션 아웃박스 · 외부 회계 전표 발행 · 회복 탄력성](b3-outbox-and-erp-voucher-dispatch.md) | FOR UPDATE SKIP LOCKED + 단일 비행 수렴 + Read-Before-Retry + 회로 차단기 | API `5` · 테이블 `3` · 워크플로 `0` · 화면 `2` |\n| [B4. 2계층 3자 대사 · 회계 기간 이중 승인 마감 · 수동 조정](b4-reconciliation-and-period-close.md) | REPEATABLE READ 4축 내부 대사 + 외부 정본 키 차집합 대사(MATCHED ⇔ P = L) | API `8` · 테이블 `4` · 워크플로 `0` · 화면 `1` |\n| [B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩](b5-tenant-rules-compliance-and-offboarding.md) | 고객사 수명주기, 버전 관리 정산 규칙, 개인정보 보호 접속기록 점검, 즉시 파기·캐시 퇴출 | API `23` · 테이블 `7` · 워크플로 `0` · 화면 `3` |\n\n### 2. 런타임 · 데이터베이스 · 통계 쿼리 관점\n\n요청이 서버를 통과해 데이터베이스 스키마와 집계·실험 통계 쿼리로 실행되는 내부 원리 3개 슬라이스.\n\n| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |\n| :--- | :--- | :--- |\n| [R1. 기본 Spring Boot 요청 · 4단 보안 필터 체인 · 트랜잭션 수명주기](r1-spring-request-security-and-tx-lifecycle.md) | HTTP 진입 → @Order(0)~(3) SecurityFilterChain → TenantTransactionExecutor → GlobalExceptionHandler | API `15` · 테이블 `4` · 워크플로 `0` · 화면 `1` |\n| [R2. PostgreSQL 18 27개 테이블 · 월별 파티셔닝 · 행 수준 보안 · JPA/jOOQ 경계](r2-postgresql18-tables-partitions-and-rls.md) | Flyway V1~V22 스키마, FORCE RLS, 불변 트리거, JPA 쓰기 대 jOOQ 키셋 읽기 분리 | API `5` · 테이블 `7` · 워크플로 `0` · 화면 `1` |\n| [R3. 통계 · 매출 집계 · UX 텔레메트리 · A/B 실험 검정 쿼리](r3-statistics-analytics-and-ab-queries.md) | PostgreSQL DB 측 GROUP BY·percentile_disc·오염 세션 배제 및 이표본 비율 Z-검정·SRM | API `14` · 테이블 `8` · 워크플로 `0` · 화면 `3` |\n\n### 3. 운영 · CI/CD 관점 (Cloud Native 기준)\n\nCloud Native 도서 그림 5-6과 6장 모범 사례에 맞춰 코드 검증부터 무중단 출시·장애 복구까지 정리한 2개 슬라이스.\n\n| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |\n| :--- | :--- | :--- |\n| [O1. Continuous Integration (지속적 통합) 2단계: 빌드(Build) · 테스트(Test)](o1-ci-build-and-test-stages.md) | Cloud Native 5.4.2~5.4.3 기준 — 멀티스테이지 불변 빌드 + 9계층·보안·비용·정형 검증 무우회 게이트 | API `0` · 테이블 `0` · 워크플로 `8` · 화면 `0` |\n| [O2. Continuous Delivery (지속적 전달) 2단계: 배포(Deploy) · 출시(Release) + 출시 후 운영](o2-cd-deploy-release-and-post-release-ops.md) | Cloud Native 5.4.4~5.4.6 · 6.7.1(배포 ≠ 출시) · 6.7.6(불변 인프라) · 6.8.8(실서비스 지속 테스트) | API `0` · 테이블 `0` · 워크플로 `11` · 화면 `0` |\n\n### 4. 횡단 아키텍처 정책 관점\n\n캐싱 전략과 동등한 층위(L1~L6)에서 전 유즈케이스를 관통하는 성능·정합성·보안 정책 2개 슬라이스.\n\n| 슬라이스 | 핵심 요약 | API · 테이블 · 워크플로 · 화면 |\n| :--- | :--- | :--- |\n| [P1. 전 계층 6계층 캐싱 · 금융 no-store · 단일 권위 캐시 · 1초 Fail-Fast](p1-end-to-end-caching-and-fail-fast.md) | 열린 금융 금액 ArchUnit #44 전면 차단 vs 허용 4종 단일 권위(Caffeine OR Valkey 8 MGET) | API `5` · 테이블 `5` · 워크플로 `0` · 화면 `1` |\n| [P2. 동시성 전역 락 · 과부하 역압 · 제로 트러스트 보안 정책](p2-concurrency-overload-and-zero-trust-security.md) | 단방향 자문 락 계층, HikariCP 503 역압, 실시간 JWT 회수, Nonce CSP · Fail-Closed 프록시 | API `4` · 테이블 `5` · 워크플로 `0` · 화면 `3` |"
    },
    {
      "id": "pillar-blueprint",
      "badge": "해부도 · 3단계 목표",
      "title": "00. 전체 파일 의존성 역추적 해부도 (1차 -> 2차 -> 3차 목표)",
      "summary": "백엔드 순수 코어·Flyway V1~V22·보안/캐싱·Bulletproof React·Terraform/k6/스크립트를 의존성 순서로 연결한 전체 지도.",
      "path": "docs/anatomy/00_full_dependency_blueprint.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/anatomy/00_full_dependency_blueprint.md",
      "markdown": "# 00. 전체 파일 의존성 역추적 해부도 (1차 목표 -> 2차 목표 -> 3차 목표)\n\n> 백엔드(`settlebook-api` · `external-simulator`), Flyway `V1~V22`, 프론트엔드(`frontend/src` · `e2e`), Terraform, 배포 매니페스트, `k6` 부하 스크립트 및 자동 검증 스크립트를 의존성 순서 3단계 목표로 묶은 전체 해부 지도다.\n> 액터·관점별 5분 진입과 12개 수직 슬라이스(비즈니스·Spring·PostgreSQL 27테이블·통계 쿼리·Cloud Native CI/CD·횡단 정책) 단일 정본은 [액터·관점·수직 슬라이스 온보딩 허브](../specs/slices/README.md)를 참조한다.\n\n---\n\n## 왜 이 순서로 읽어야 하는가 (사람을 위한 코드 읽기 경로)\n\n코드를 무작정 위에서 아래로 훑으면 컨트롤러·필터·캐시·인프라가 서로 얽혀 원인을 파악하기 어렵다. Settlebook 코드베이스는 **바깥의 기술 세부사항이 안쪽의 금융 불변식에 의존하는 단방향 구조**이므로 아래 4단계 순서로 읽을 때 인지 부하가 가장 낮다.\n\n1. **먼저 불변식부터 읽는다 (1차 목표 · 01~02장)**: 외부 라이브러리 의존성이 0개인 `kernel/`과 `settlement/domain/`에서 원화 정수 계산·차대변 균형·포화 탐지 규칙을 확인한 뒤, `V1~V22` PostgreSQL 스키마와 JPA 쓰기 / jOOQ 읽기 경계로 내려간다.\n2. **다음으로 경계와 방어선을 읽는다 (2차 목표 · 03~06장)**: 다중 테넌트 인증·전역 자문 락·`RemoteIpValve` 프록시 IP 신뢰 경계, Bulletproof React 프론트엔드, 그리고 금융 `no-store` 불변식을 지키는 단일 권위 계층(A안) 캐싱·읽기 Fail-Fast를 확인한다.\n3. **마지막으로 깨지는 지점과 확장 사다리를 읽는다 (3차 목표 · 07~09장)**: `k6` 부하 포화점, `Tier 0 -> Tier 1 -> Tier 2` Terraform 비용·용량 사다리, 그리고 실제 비정상 경로(Unhappy Path) 파괴·견고화 반증 실험(08장)과 자가 점검 문항(09장)으로 이해를 고정한다.\n4. **횡단 전략 청사진과 연결한다**: 캐싱 전략과 동등한 층위(L1~L6)의 15대 시스템 전략은 [전 계층 시스템 아키텍처 전략 로드맵](../reference/SYSTEM_STRATEGIES_ROADMAP.md)에서 전체 백로그와 우선순위를 한눈에 볼 수 있다.\n\n---\n\n## 3단계 목표 총괄표\n\n| 목표 단계 | 담당 영역 | 진입 장 | 핵심 판정 게이트 |\n| :--- | :--- | :--- | :--- |\n| **1차 목표 · 백엔드 코어·영속성** | 순수 커널 · 정산 규칙/엔진 · Flyway `V1~V22` · JPA 애그리거트 · 웹훅 수집 · 주문/환불 · 아웃박스 · 전표 · 회계 마감 · 3자 대사 · 외부 시뮬레이터 | [01장](01_core_pure_domain_and_ddd.md) · [02장](02_persistence_jpa_jooq_and_schema.md) | `JUnit 5` `605/605`(API `578` + Sim `27`), `ArchUnit 54규칙`(+ 시뮬레이터 8규칙), `PITest 94%(임계치 >= 90%)`, `jqwik` 속성·상태머신·메타모픽·차분 + PG 18 SQL 차분·15단계 증분, `Checkstyle CC<=7` |\n| **2차 목표 · 보안·프론트엔드·6계층 캐싱** | 인증/TOTP/속도제한/`RemoteIpValve` · B2B 온보딩/계량 · OpenFeature · UX 텔레메트리/A/B · L1~L6 단일 권위 캐싱(A안) · Next.js 16 운영 7메뉴/실험실 5메뉴 · Playwright E2E | [03장](03_security_compliance_ab_and_tenancy.md) · [04장](04_frontend_bulletproof_and_guardrails.md) · [05장](05_frontend_labs_ux_ab_and_seo_geo.md) · [06장](06_end_to_end_caching_and_fail_fast.md) | `Vitest 382/382`(`fast-check` 속성·차분·증분 포함), `ESLint 0`, `OpenAPI 76경로`, `Valkey 8 TLS·Fail-Open·실스택 8/8` |\n| **3차 목표 · 인프라·부하·적대적 반증** | GCP Terraform(`Tier 0/1/2`, `$0~$10/월` 가드) · Cloud Run 카나리/Helm/Argo CD · `k6` 120~1,000 RPS 부하 · 비정상 경로 파괴 반증 루프 · 정적 쇼케이스 검증 CLI | [07장](07_loadtest_scaleout_and_terraform.md) · [08장](08_adversarial_falsification_experiments.md) · [09장](09_full_codebase_reconstruction_guide.md) | `Terraform 16/16`, `Helm 3/3`, `Trivy 0/0`, `Gitleaks 0`, `site-check PASS` |\n\n---\n\n## 1차 목표: 백엔드 순수 코어 · 영속성 · 정산·전표·대사 파이프라인\n\n### 1-1. 순수 함수형 코어 (외부 의존성 0개)\n\n| 패키지 | 대표 진입 파일 | 역할 |\n| :--- | :--- | :--- |\n| `kernel/` | [MoneyKrw.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) · [BasisPoints.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/BasisPoints.java) · [ContractGuards.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ContractGuards.java) · [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) · [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) · [PrincipalAccessChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/PrincipalAccessChangedEvent.java) | 원화 오버플로 차단, 만분율 경계, CSV 수식 주입 중화, DB 풀 고갈·잠금 타임아웃 순수 분류기, 순수 커널 이벤트(`UserAuthenticatedEvent`·`PrincipalAccessChangedEvent`·`AccountingPeriodChangedEvent`) |\n| `settlement/domain/` | [SettlementCalculationEngine.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) · [SettlementRuleSpec.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) · [TieredProgressiveRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) | 복식부기 차대변 균형 계산, 반올림·로열티 전략 패턴 |\n| `order/domain/` | [PartialRefundCalculator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) | 누적 비례 차감(Cumulative Proration) 0원 잔차 보존 |\n\n### 1-2. 데이터베이스 스키마 · 테넌시 · JPA 쓰기 / jOOQ 읽기 경계\n\n| 영역 | 대표 진입 파일 | 역할 |\n| :--- | :--- | :--- |\n| `db/migration/` | [V1__init_settlement_ledger.sql](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) ~ [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) | 월별 `RANGE` 파티션, `FORCE RLS`, 추가 전용 트리거, 낙관적 잠금, A/B·유입·UI 프로필·캐시 에포크·스케일 커버링 인덱스·`DEFAULT` 오염 격리 (`22`개 SQL) |\n| `tenancy/` | [TenantContext.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantContext.java) · [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) | 트랜잭션별 `set_config('app.current_tenant_id')`, 전역 자문 락, `1,000 ms` 읽기 Fail-Fast |\n| `domain/` | [AssignedIdEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/AssignedIdEntity.java) · [NormalizedOrderEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/NormalizedOrderEntity.java) · [LedgerEntryEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java) | JPA `@Version` 쓰기 애그리거트 및 `@Immutable` 복식부기 원장 |\n| 정산 파이프라인 | [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) · [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DeferredVoucherRecoveryWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DeferredVoucherRecoveryWorker.java) · [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) | 3사 웹훅 수집 -> 원장·아웃박스 원자 기록 -> `SKIP LOCKED` 전표 발송·`HALF_OPEN` 읽기 전용 헬스 프로브 자동 복구 -> 4축·외부 2계층 3자 대사 |\n| `external-simulator` | [DeliveryWebhookDispatchService.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/delivery/application/DeliveryWebhookDispatchService.java) · [AccountingErpApplicationService.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/erp/application/AccountingErpApplicationService.java) · [ChaosControlState.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/chaos/domain/ChaosControlState.java) | 배달 플랫폼 HMAC-SHA256 웹훅 발신 및 외부 회계 ERP 장애(503/504/삭제/고아) 시뮬레이터 |\n\n---\n\n## 2차 목표: 보안 · B2B 운영 · 6계층 캐싱 · 프론트엔드 콘솔\n\n### 2-1. 보안 · 규제 준수 · 실험 · 6계층 캐싱 백엔드\n\n| 패키지 | 대표 진입 파일 | 역할 |\n| :--- | :--- | :--- |\n| `security/` · `audit/` | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [TotpAuthenticator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/TotpAuthenticator.java) · [SecurityAuditService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditService.java) | RS256 다중 JWKS·`sid`/`pwd_ver` 실시간 회수·`PathContainer` 퍼센트 인코딩 정규화, TOTP MFA 원자 복구코드 소진, 웹훅 HMAC 검증, 속도 제한, 불변 보안 감사 로그 |\n| `admin/` · `feature/` · `analytics/` | [TenantOnboardingService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) · [FeatureFlagService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) · [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | B2B 온보딩·오프보딩·사용량 계량, OpenFeature 코호트, 유입 귀속·SRM 검정 |\n| `caching/` · `experiment/` | [CacheKeyPolicy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) · [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) · [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [CachingLabService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) | 허용 4종 단일 권위 계층(A안: 로컬 Caffeine OR 중앙 Valkey 8 단일 RTT MGET·사설 CA TLS·클러스터·조건부 Lua 적재·오프보딩 `BEFORE_COMMIT`/`AFTER_COMMIT` 즉시 퇴출) + 동시성·캐싱 실험실 API |\n\n### 2-2. Bulletproof React F1 프론트엔드 (`frontend/`)\n\n| 영역 | 대표 진입 파일 | 역할 |\n| :--- | :--- | :--- |\n| 가드레일 · Proxy | [eslint.config.mjs](../../frontend/eslint.config.mjs) · [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) · [proxy.ts](../../frontend/src/proxy.ts) · [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) | 복잡도 상한(`TS<=7`/`TSX<=8`), 300줄 상한, Nonce CSP, 경로 탈출·비활성 플래그 차단 |\n| 공용 훅 · API 계약 | [use-async-resource.ts](../../frontend/src/hooks/use-async-resource.ts) · [http-core.ts](../../frontend/src/api/http-core.ts) · [types.ts](../../frontend/src/api/types.ts) · [settlebook-v1.openapi.json](../../contracts/openapi/settlebook-v1.openapi.json) | AbortController 수명 주기 격리, 단일 비행 토큰 재발급, OpenAPI 3.1 계약 동기화 |\n| 운영 · 실험실 기능 | [nav-config.ts](../../frontend/src/components/layout/nav-config.ts) · [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx) · [caching-lab-console.tsx](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx) · [dp-exhaustive-paths.spec.ts](../../frontend/e2e/dp-exhaustive-paths.spec.ts) | 운영 7메뉴·실험실 5메뉴, 공개 유입 포털, UX/A/B 콘솔, SEO/GEO, Playwright 오일러 순회 |\n\n---\n\n## 3차 목표: 인프라 · 부하 테스트 · 자동 검증 · 정적 쇼케이스\n\n| 영역 | 대표 진입 파일 | 역할 |\n| :--- | :--- | :--- |\n| `infra/terraform/` | [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [cloudsql.tf](../../infra/terraform/cloudsql.tf) · [valkey.tf](../../infra/terraform/valkey.tf) · [monitoring.tf](../../infra/terraform/monitoring.tf) · [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) | `Tier 0/1/2` 탄력적 용량 프리셋, Cloud Run v2 + Direct VPC Egress + Cloud SQL 18 + Memorystore Valkey(사설 CA·Cluster), 오프라인 16종 테스트 및 `$10` 비용 상한 |\n| `deploy/` | [rollout.json](../../deploy/rollout.json) · [pipeline.yaml](../../deploy/clouddeploy/pipeline.yaml) · [applications.yaml](../../deploy/argocd/applications.yaml) · [Chart.yaml](../../deploy/helm/settlebook-api/Chart.yaml) | 3계층 카나리(`1->5->25->50->100%`)·블루-그린·Helm 프로덕션 차트 3종 |\n| `loadtest/k6/` | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) · [ledger-keyset-query-load.js](../../loadtest/k6/ledger-keyset-query-load.js) · [zero-downtime-smoke.js](../../loadtest/k6/zero-downtime-smoke.js) | 4종 부하 모드(`120 RPS`), HikariCP 병목 실측, 부하 직후 3자 대사 `0 KRW` 판정 |\n| `scripts/` | [check_prod_cutover_readiness.py](../../scripts/check_prod_cutover_readiness.py) · [terraform_tag_rollback.py](../../scripts/terraform_tag_rollback.py) · [run_outage_resilience_drills.py](../../scripts/run_outage_resilience_drills.py) · [verify_caching_strategy_live.py](../../scripts/verify_caching_strategy_live.py) · [generate_verification_reports.py](../../scripts/generate_verification_reports.py) · [build_site.py](../../scripts/build_site.py) | 프로덕션 전환 게이트, Terraform 서명 태그 롤백 CLI, 3대 장애 강제 종료 실스택 훈련, 캐싱 실스택 8항목 프로브, SHA-256 기계 리포트, GitHub Pages 쇼케이스 생성·OWASP ASVS·문서 경계 엄격 검증 |\n\n---\n\n- **다음 장**: [01. 백엔드 순수 코어와 도메인 주도 설계](01_core_pure_domain_and_ddd.md)"
    },
    {
      "id": "pillar-caching",
      "badge": "6계층 캐싱 정본",
      "title": "전 계층(L1~L6) 단일 권위 캐싱 전략 및 실측 검증 명세서",
      "summary": "금융 API no-store 실측 근거, 단일 권위 계층(A안), 중앙 Valkey 단일 RTT MGET·사설 CA TLS·Cycle 1 전후 k6 실측 대조.",
      "path": "docs/specs/CACHING_STRATEGY.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/CACHING_STRATEGY.md",
      "markdown": "# Settlebook 전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서\n\n<\!-- [왜] 배달 정산·복식부기 원장 시스템에서 금액·개인정보의 브라우저·공유 캐시 유출 위험을 차단하면서, 저변동 설정과 불변 마감 월 요약의 응답 지연을 최선 ms 단위·최악 Warm 2,000 ms 이내로 유지하고 스탬피드 시 콜드 파드 증폭 없이 안전하게 스케일아웃할 단일 정본이 필요하다. -->\n<\!-- [동작] L1~L6 6계층 흐름도, 고객 수동 새로고침 Pull-Depth 및 Valkey Lua O(1) 세대 무효화 흐름도, CD 정적 번들 선행 업로드·1회 워밍 흐름도, 5분 슬라이딩 윈도 적중률 거버넌스, 2026-12-25 k6 실부하 수용량, 그리고 5단계 스탬피드 스케일아웃 전략을 기록한다. -->\n<\!-- [확인] Backend CachingStrategyIntegrationTest(PostgreSQL 18 + Valkey 8), ArchUnit 54규칙(+ 시뮬레이터 8규칙), Playwright E2E 47건, verify_caching_strategy_live.py 8/8, warmup_public_cdn_endpoints.py 3/3 및 loadtest/k6/caching-and-coalescing-capacity.js 4종 실측으로 검증한다. -->\n<\!-- [한계] 로컬 k6 실측은 단일 머신 Docker PostgreSQL 18·Valkey 8·HikariCP pool=4 기준이며, 원격 Cloud SQL db-f1-micro 및 Tier 1 상용 HA·Cloud CDN 앞단 실부하는 별도 상용 부하 검증 대상이다. -->\n\n- **관련 아키텍처 결정 기록**: [ADR-0007: 전 계층 6계층 캐싱 전략 및 Key-Only 풀링 경계](../adr/0007-end-to-end-caching-strategy.md)\n- **용량 한계 · 서비스 수준 계약 정본**: [Settlebook SLA·SLO 및 용량 한계 명세서](../reference/SLA_SLO_CONTRACT.md)\n- **엔지니어링 실험실 화면**: `/labs/caching` ([CachingLabConsole](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx))\n- **k6 캐싱·병합·스탬피드 부하 스크립트**: [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js)\n- **1차 공식 참고 문헌**: [`references/docs/caching-strategy/`](../../references/docs/caching-strategy/README.md) (45건 스냅샷), [`references/docs/http-rest-useful-patterns/`](../../references/docs/http-rest-useful-patterns/README.md) (27건 스냅샷)\n\n---\n\n## 1. 왜 필요한가 (Why · 문제와 배경)\n\n1. **금융·정산 데이터의 보안 경계**: 주문 금액, 복식부기 원장, 미마감 일별 정산, 대사 결과는 공용 단말기·프랜차이즈 점포 브라우저 디스크 캐시나 Content Delivery Network (콘텐츠 전송 네트워크)·프록시 공유 캐시에 1바이트라도 남으면 교차 사용자 노출과 구버전 잔액 오판을 유발한다.\n2. **동시성·지연의 상충**: 반대로 모든 설정 조회(테넌트 사용자 인터페이스 프로필, OpenFeature A/B 롤아웃 비율, 불변 정산 규칙 스냅샷, 이미 회계 마감된 과거 월 요약)까지 매 요청마다 데이터베이스로 보내면 HikariCP 커넥션 풀(Tier 0 `pool=4`)이 낭비되고, 캐시 만료 시점의 동시 요청 폭주(Cache Stampede)나 느린 읽기 쿼리가 전체 응답 시간을 끌어올린다.\n3. **페이로드 Push 복제와 와일드카드 잔류 키의 한계**: 다중 인스턴스 환경에서 쓰기 시 전체 JSON 본문을 브로드캐스트(Push)하면 네트워크 순서 역전으로 구버전이 신버전을 덮어쓰고, 와일드카드 무효화 시 `KEYS`/`SCAN`을 쓰면 Valkey 단일 스레드가 멈춘다. 또한 스탬피드 상황에서 무작정 API 인스턴스만 늘리면 빈 L4a 힙을 가진 신규 파드가 데이터베이스 커넥션 폭주를 오히려 증폭시킨다.\n\n---\n\n## 2. 어떻게 동작하는가 (How · 6계층 캐싱 아키텍처 및 4대 핵심 흐름도)\n\n### 2-1. 흐름도 A — End-to-End 6계층 및 단일 캐시 권위 계층(A안) 계층도\n\n```mermaid\nflowchart TD\n    Client[\"L1: Browser HTTP Cache / Memory — Static hashed immutable 0~5ms · Financial/Auth no-store, private\"]\n    CDN[\"L2: Cloud CDN Edge (RFC 9213) — Public only (/tenants/*, /llms*.txt, /.well-known/jwks.json) · Auth/Financial CDN no-store\"]\n    Next[\"L3: Next.js 16 Standalone Proxy (proxy.ts / runtime-proxy.ts) — Per-request CSP nonce · /api & /.well-known/jwks.json passthrough · legacy 307 no-store\"]\n    Coalescer[\"Kernel InFlightReadCoalescer (0ms zero-storage, 1,200ms follower cap) — All 4 Open Financial Read Services\"]\n    L4Mode{\"Single-Tier Cache Authority (Option A)\"}\n    L4a[\"Tier 0 (provider=none): SINGLE_TIER_LOCAL_CAFFEINE — 32 MiB byte-weight cap · 512 KiB single-entry bypass · V21 8B Epoch\"]\n    L4b[\"Tier 1/2 (provider=valkey): SINGLE_TIER_CENTRAL_VALKEY — Central Valkey ONLY (0B local heap · Single-RTT MGET · 0ms stale · Lua Cond Put · Private-CA TLS · Cluster · 150ms Fail-Open CB)\"]\n    L6[\"L6: PostgreSQL 18 Authoritative Store (SSOT) — Shared Buffers >=99% · Monthly RANGE Partitions · RLS · 1,000ms read timeout -> 503 Retry-After: 2\"]\n\n    Client -->|\"Static / Public\"| CDN\n    Client -->|\"Auth / Financial (no-store)\"| Next\n    CDN -->|\"Origin Pull on Miss\"| Next\n    Next -->|\"Allowed 4 Namespaces (1,200ms Single-Flight)\"| L4Mode\n    Next -->|\"Open Financial (ArchUnit #44 Bypass)\"| Coalescer\n    Coalescer -->|\"1 In-Flight Read / 0ms Retention\"| L6\n    L4Mode -->|\"Tier 0\"| L4a\n    L4Mode -->|\"Tier 1\"| L4b\n    L4a -->|\"Miss\"| L6\n    L4b -->|\"Miss or 50ms Fail-Open\"| L6\n    L6 -.->|\"afterCommit Direct DEL / Lua O(1) Gen (0B)\"| L4b\n    L6 -.->|\"afterCommit Local Evict + V21 Epoch\"| L4a\n    L6 -.->|\"afterCommit Cache-Tag Purge (0B, 10-tag batch)\"| CDN\n```\n\n### 2-2. 계층별 허용 범위 · 지연 예산 (`ms` 최선 / `<= 2,000 ms` Warm 최악)\n\n| 계층 | 담당 기술 · 구현체 | 금융 · 정산 데이터 정책 | 최선 목표 (Best-Case) | 최악 Warm 상한 (Worst-Case) | 무효화 · 일관성 메커니즘 |\n| :--- | :--- | :--- | :--- | :--- | :--- |\n| **L1 브라우저** | HTTP Cache · Next.js 해시 번들 | 인증·금액 **전면 금지 (`no-store, private`)** | `0 ~ 5 ms` (정적 번들) | 디스크 저장 `0 bytes` | 정적 자산 `immutable` 해시, 레거시 경로 `307 no-store`, 새로고침 3초 쿨다운 |\n| **L2 CDN · 엣지** | `RFC 9213 CDN-Cache-Control` · `Cache-Tag` · `CloudCdnTagPurgeAdapter` | 공개 비민감 자원만 허용 · 인증·금액 **`CDN-Cache-Control: no-store`** | `10 ~ 30 ms` (공개 엣지) | 인증·금액 엣지 저장 `0 bytes` | `Cache-Tag` 키만 무효화(`0B`, 10개 배치) -> 다음 요청 Origin Pull 1회 |\n| **L3 Next.js 16** | `proxy.ts`, `runtime-proxy.ts`, Route Handler | 동적 페이지·`/api`·`/sim` **프록시 캐시 금지** | `1 ~ 5 ms` (패스스루) | 요청별 CSP nonce 발급 | `/.well-known/jwks.json` 프록시, `/llms*.txt` `CDN-Cache-Control` + `Cache-Tag` |\n| **L4 단일 권위 계층 (Tier 0 로컬)** | `Caffeine 3.3.1` (`SINGLE_TIER_LOCAL_CAFFEINE`) | **허용 4종만 적재** · 열린 금액 **ArchUnit #44 차단** | `0.1 ~ 2 ms` (E2E `0.5 ~ 7 ms`) | `32 MiB` 바이트 상한 · `512 KiB` 단건 우회 · `1,200 ms` 팔로워 상한 | `±15%` TTL 지터, `2초` Negative Cache, V21 8B 에포크, `afterCommit` 삭제 |\n| **L4 단일 권위 계층 (Tier 1/2 중앙)** | `Lettuce 7.8.0` (`Valkey 8`, `SINGLE_TIER_CENTRAL_VALKEY`) | 허용 4종만 적재 (`{tenantId}` 해시 슬롯 태그, 커스텀 A/B 레지스트리 포함) · **로컬 L4a 0B 우회** | `0.88 ms` (`p50`, `1,000 req/s` 실측) | `150 ms` 타임아웃 + `ReentrantLock.tryLock` 락 호송 차단 + Fail-Open -> L6 · `1,200 ms` 팔로워 상한 | 동일 슬롯 `MGET` 단일 왕복 세대+값 조회, 조건부 Lua `putIfGenerationMatches`로 재기동 `0->1` 오염 차단, Fail-Open 바닥값 복구, 손상 JSON 자가 복구, 사설 CA PEM TLS 및 Tier 2 Cluster 지원 |\n| **L6 데이터베이스** | `PostgreSQL 18` Shared Buffers · 월별 파티션 · RLS | **열린 금액·원장 단일 진실 원천 (SSOT)** | `2 ~ 20 ms` (E2E `2 ~ 40 ms`) | HikariCP `connection-timeout 1,000 ms` + 읽기 `1,000 ms` `statement_timeout` -> `503 Retry-After: 2` (`<= 2,000 ms`) | MVCC, 키셋 인덱스, 4개 열린 금융 서비스 통합 `InFlightReadCoalescer`(0ms 저장·1,200ms 팔로워 상한), CSV 전용 스트리밍 읽기(`15,000 ms`) |\n\n> **Tier 0 콜드 스타트 경계**: Cloud Run `min_instances=0` 환경의 스케일-투-제로 콜드 스타트(`11 ~ 18초`)는 `$0~$10/월` 비용 가드레일 경계로 분리한다. Warm `<= 2,000 ms` 계약을 모든 요청에 강제하려면 Tier 1 전환(`min_instances >= 2`)을 적용한다.\n\n### 2-3. L4 캐시 허용 4종 vs 전면 금지 대상\n\n| 분류 | 대상 네임스페이스 / 서비스 | TTL · 바이트 상한 · 5분 적중률 목표(SLO) | 키 형식 / 차단 근거 |\n| :--- | :--- | :--- | :--- |\n| **허용 (저변동 설정)** | `tenant_ui_profile` (`TenantUiProfileService`) | `300s ±15%`, `4 MiB`, 목표 `>= 85%` (경고 `< 70%`) | `sb:v1:tenant_ui_profile:{tenantId}:profile` + CDN 태그 `tenant-portal-{code}` |\n| **허용 (저변동 설정)** | `ab_rollout_override` (`ExperimentRolloutControlService`, `TenantExperimentRegistryService`) | `30s ±15%`, `4 MiB`, 목표 `>= 75%` (경고 `< 55%`) | `sb:v1:ab_rollout_override:{tenantId}:{experimentKey\\|active-experiments}` (독립 JVM 캐시 제거·통합) |\n| **허용 (불변 스냅샷)** | `rule_version_snapshot` (`TenantRuleService`) | `300s ±15%`, `8 MiB`, 목표 `>= 90%` (경고 `< 75%`) | `sb:v1:rule_version_snapshot:{tenantId}:versions-top100` (신규 버전 커밋 시 무효화) |\n| **허용 (불변 마감 월)** | `closed_month_summary` (`ClosedMonthSummaryService`) | `900s ±15%`, `16 MiB`, 목표 `>= 85%` (경고 `< 65%`) | **고정 달력 월 키 `month:{YYYY-MM}` (연간 최대 12키/테넌트)** · 요청 월 말일이 `closedThroughDate` 이하로 완전 마감된 경우만 적재 후 메모리 필터링(부분 마감 월은 우회) · 재개방 시 Lua O(1) 세대 즉시 무효화 |\n| **전면 금지 (열린 금융)** | `OrderService`, `DeliveryEventIngestionService`, `ReconciliationService`, `AccountingPeriodService`, `VoucherDispatchService`, `SettlementReportService` | **캐시 금지 (0s, 적중률 측정 제외)** | **ArchUnit 규칙 #44** + 전역 `InFlightReadCoalescer`(`0 ms` 무저장·`1,200 ms` 팔로워 타임아웃) + `open-financial-no-cache` |\n\n### 2-4. 실제 글로벌 재무 API 실측 및 표준 근거\n\n2026-12-24 직접 HTTP 헤더 프로브 결과와 공식 금융 표준 문서는 모두 금융·결제·계좌 응답에 `no-store`를 적용하고 있음을 확인한다.\n\n| 제공자 · 표준 | 측정 엔드포인트 / 규격 조항 | 실측 헤더 · 규범 | 로컬 1차 근거 |\n| :--- | :--- | :--- | :--- |\n| **Stripe** (직접 실측) | `GET https://api.stripe.com/v1/balance` | `Cache-Control: no-cache, no-store`, `Vary: Origin` | [stripe-blog-ledger.md](../../references/docs/caching-strategy/stripe-blog-ledger.md), [stripe-idempotent-requests.md](../../references/docs/caching-strategy/stripe-idempotent-requests.md) |\n| **PayPal** (직접 실측) | `POST https://api-m.paypal.com/v1/oauth2/token` | `Cache-Control: max-age=0, no-cache, no-store, must-revalidate` | [rfc6749-oauth2-no-store.md](../../references/docs/caching-strategy/rfc6749-oauth2-no-store.md) |\n| **Coinbase** (직접 실측) | `GET https://api.coinbase.com/v2/accounts` | `Cache-Control: no-store` | [owasp-wstg-browser-cache.md](../../references/docs/caching-strategy/owasp-wstg-browser-cache.md) |\n| **Wise** (직접 실측) | `GET https://api.transferwise.com/v1/profiles` | `Cache-Control: private, no-cache, no-store, max-age=0`, `Pragma: no-cache` | [rfc9111-http-caching.md](../../references/docs/http-rest-rfc/rfc9111-http-caching.md) |\n| **OpenID FAPI 2.0 · UK Open Banking** | FAPI 2.0 Security Profile / UK OB v3.1.10 | Bearer 금융 API `no-store` 의무 · 100건 조회 평균 TTLB `<= 750 ms` 권고 | [fapi-2-0-security-profile.md](../../references/docs/caching-strategy/fapi-2-0-security-profile.md), [openbanking-uk-rw-profile.md](../../references/docs/caching-strategy/openbanking-uk-rw-profile.md) |\n| **Square Books · Valkey · 3-CDN** | Immutable Double-Entry / Client-Side Tracking / Cache-Tag | 마감 기간 스냅샷 분리 · Key-Only 무효화(0B) 후 Lazy Pull | [square-books-ledger.md](../../references/docs/caching-strategy/square-books-ledger.md), [valkey-client-side-caching.md](../../references/docs/caching-strategy/valkey-client-side-caching.md), [gcp-cloud-cdn-invalidation.md](../../references/docs/caching-strategy/gcp-cloud-cdn-invalidation.md) |\n\n### 2-5. 흐름도 B — 로그인 경로 분리 · 정적 번들 선행 업로드 · 1회 Cloud CDN 무효화 및 워밍 (2안 + 3안)\n\n- **전용 `/login` 라우트 분리 및 Nonce CSP 정합**: `frontend/src/app/login/page.tsx`를 독립 진입점으로 분리하고 `ConsoleShell` 인증 크롬과 대시보드(`Recharts`)를 `next/dynamic`으로 동적 코드 분할한다. `frontend/next.config.ts`와 `frontend/src/proxy.ts`·`csp.ts`가 `NEXT_PUBLIC_CDN_ASSET_PREFIX`를 `script-src`/`style-src`/`img-src`/`font-src`에 정합시킨다(`dev` 프리뷰 빌드에는 CDN 접두사를 주입하지 않아 프로덕션 버킷 미업로드로 인한 404를 방지).\n- **배포 순서 (분할 청크 404 원천 차단 & 비치명 워밍)**:\n\n```mermaid\nflowchart LR\n    Build[\"1. Docker Build (prod only: --build-arg NEXT_PUBLIC_CDN_ASSET_PREFIX)\"]\n    Gate[\"2. Trivy CVE Gate + CycloneDX SBOM + License + SLSA Provenance\"]\n    Sync[\"3. Pre-Rollout Static Sync (sync_frontend_cdn_assets.py -> gs://bucket/_next/static immutable)\"]\n    Rollout[\"4. Cloud Run Rollout (deploy-cloudrun.yml Canary/Blue-Green or rollout-control.yml Promote/Cutover)\"]\n    Purge[\"5. Non-Fatal 1-Shot Tag Purge (public-seo, public-geo, public-jwks --async)\"]\n    Warmup[\"6. Non-Fatal 1-Shot Warmup (warmup_public_cdn_endpoints.py: /api/v1/public/tenants/*, /.well-known/jwks.json, /llms.txt)\"]\n\n    Build --> Gate --> Sync --> Rollout --> Purge --> Warmup\n```\n\n- **인프라 선언 (`infra/terraform/cdn.tf`)**: `enable_frontend_cdn = false` 기본값으로 Tier 0 `$0`을 유지하며, Tier 1 활성화 시 `cache_mode = \"USE_ORIGIN_HEADERS\"`, `cache_key_policy.include_query_string = false`(`utm_*` 쿼리 파편화 차단), GCS `.woff2` Cross-Origin Resource Sharing, 선택적 HTTPS Load Balancer + 현대 TLS 정책, 최소 권한 `roles/storage.objectUser` 및 `compute.urlMaps.invalidateCache`를 구성한다.\n\n### 2-6. 흐름도 C — 고객별 수동 새로고침 Pull-Depth 및 Valkey Lua O(1) 세대 무효화 흐름\n\n1. **고객별 수동 새로고침 Pull-Depth (주기적 백그라운드 퍼올림 0건)**:\n   - **열린 금융 데이터(`/orders`, `/ledgers`, `/reconciliation`, `/vouchers`, `/` 미마감 정산)**: 수동 새로고침 시 항상 `L6` PostgreSQL 18까지 직행한다. 프론트 `SnapshotRefreshControl`(동기 Ref 클릭 뮤텍스 + 로딩 완료 후 3초 쿨다운)과 `SettlementReportService`의 순수 커널 `InFlightReadCoalescer`(완료 전 맵 선제거로 응답 후 저장 `0 ms`) 및 `1,000 ms` `statement_timeout`으로 연타·동시 스탬피드를 흡수한다.\n   - **불변 마감 월 · 정산 규칙 · 테넌트 설정**: `L4a -> L4b -> L6` 순차 조회를 유지하며 고객 새로고침으로 L6를 강제 관통하지 않는다.\n   - **L1/L2 CDN 공개 자원**: 고객 새로고침 관통 금지(Cache-Busting DoS 차단), 오직 관리자 변경 `afterCommit` 태그 무효화 + 배포 1회 업로드·1회 워밍으로만 갱신한다.\n\n```mermaid\nflowchart TD\n    Click[\"Operator Clicks Manual Refresh\"]\n    Guard[\"SnapshotRefreshControl: Sync Ref Mutex + 3s Post-Load Cooldown\"]\n    Branch{\"Requested Data Classification\"}\n    OpenPath[\"Open Financial (no-store, ArchUnit #44)\"]\n    Coalesce[\"InFlightReadCoalescer (tenantId + normalized query, removed BEFORE complete -> 0ms storage)\"]\n    ClosedPath[\"Closed Month / Rule / Config (Allowed 4 Namespaces)\"]\n    L4aCheck{\"L4a Caffeine Hit + Epoch Match?\"}\n    L4bCheck{\"L4b Valkey Hit (@g{epoch})?\"}\n    DBRead[\"L6 PostgreSQL 18 Read-Only Txn (SET LOCAL statement_timeout=1000ms)\"]\n    WritePath[\"Domain Mutation Commit (Rule Publish / Period Close or Reopen)\"]\n    AfterCommit[\"TransactionSynchronization.afterCommit (Rollback-Safe)\"]\n    LuaGen[\"Valkey Atomic Lua EVAL: next = max(current + 1, floor) on sb:v1:gen:{ns}:{tenantId}\"]\n    PubSub[\"Key-Only Pub/Sub (0B payload, NOLOOP) -> Peer L4a Evict & Monotonic Epoch Update\"]\n\n    Click --> Guard --> Branch\n    Branch -->|\"Unclosed / Ledger / Orders / Recon\"| OpenPath --> Coalesce --> DBRead\n    Branch -->|\"Closed Month / Rule / Profile / AB\"| ClosedPath --> L4aCheck\n    L4aCheck -->|\"Miss (Single-Flight)\"| L4bCheck\n    L4bCheck -->|\"Miss or Fail-Open\"| DBRead\n    WritePath --> AfterCommit --> LuaGen --> PubSub\n```\n\n### 2-7. 흐름도 D — 단일 제어점 3대 핵심 지표 (`cache_fallthrough_ratio` · `db_saturation` · `shed_rate`) 경보 · UI 단순화\n\n복잡한 다계층·인스턴스별 분산 지표와 네임스페이스별 개별 경보를 제거하고, **경보 제어(Cloud Monitoring)와 `/labs/caching` 기본 화면 모두 3대 핵심 지표로 단순화**했다. 네임스페이스 4종 상세 통계와 제거 원인(`EXPIRED`/`SIZE`/`EXPLICIT`)은 기본 화면을 가리지 않도록 접힘 진단 드릴다운(`<details>`)으로만 제공한다.\n\n| 제어 지표 | 측정식 · Micrometer 원본 메트릭 | 정상 목표 | 경고 / 비상 임계치 | 대응 조치 |\n| :--- | :--- | :---: | :---: | :--- |\n| **1. `cache_fallthrough_ratio`** | `settlebook.cache.fallthrough.total / settlebook.cache.requests.total` (플릿 합산 가능, 5분 창) | `<= 15.0%` | 경고 `> 25%` / 비상 `> 50%` (Valkey 장애 시 `100%`) | Valkey 상태·`maxmemory-policy`·`EXPIRED/SIZE/EXPLICIT` 원인 드릴다운 |\n| **2. `db_saturation`** | `activeBackends / max_connections` (`pg_stat_database` + Cloud SQL `num_backends`) | `<= 60.0%` | 경고 `> 70%` / 치명 `> 80%` (`> 20/25`) | `max_instances × pool` 예산 검증, `PgBouncer`·`Read Replica` 승격 |\n| **3. `shed_rate`** | `settlebook.api.shed.total (503 Retry-After + 429)` / 전체 HTTP 요청 | `0.0%` | 경고 `> 0.5%` / 비상 `> 2.0%` | `1,000 ms` 쿼리 플랜·`1,200 ms` 팔로워 타임아웃·429 버킷 점검 |\n\n```mermaid\nflowchart LR\n    SingleTier[\"Single-Tier Cache (Central Valkey OR Local Caffeine 32MiB)\"]\n    M1[\"1. cache_fallthrough_ratio (L6 DB Loads / Cacheable Reads)\"]\n    M2[\"2. db_saturation (activeBackends / maxConnections)\"]\n    M3[\"3. shed_rate ((HTTP 503 Retry-After + HTTP 429) / Total Requests)\"]\n    Alert[\"Cloud Monitoring ($0): settlebook_cache_hit_ratio_degraded + cloudsql_disk_and_connections + api_severe_errors\"]\n    Drill[\"/labs/caching Diagnostic Drill-Down (5-min Sliding Window + EXPIRED/SIZE/EXPLICIT)\"]\n\n    SingleTier --> M1 --> Alert\n    SingleTier --> M2 --> Alert\n    SingleTier --> M3 --> Alert\n    Alert -.->|\"Root-Cause Inspection\"| Drill\n```\n\n---\n\n## 3. 무엇으로 확인하는가 (Verify · 10항목 검증 · 2026-12-25 실스택 및 k6 용량 실측)\n\n### 3-1. 설계 ↔ 구현 10항목 검증 매트릭스 (`V1 ~ V10`)\n\n| ID | 설계 불변식 | 자동 · 실스택 검증 수단 | 판정 기준 및 결과 (2026-12-25) |\n| :---: | :--- | :--- | :--- |\n| **V1** | 인증·금액 API `Cache-Control: no-store, private` + `CDN-Cache-Control: no-store` | `WebMvcSliceTest`, `CachingStrategyIntegrationTest`, `verify_caching_strategy_live.py` (`L1`) | **PASS** — 로그인·원장(`118.22 ms`)·일별 정산(`36.68 ms`) 모두 `no-store, private` + `CDN-Cache-Control: no-store` + `open-financial-no-cache` |\n| **V2** | 공개 자원 `CDN-Cache-Control` + `Cache-Tag` + JWKS 강한 `ETag 304` + 웹 프록시 워밍 | `CachingStrategyIntegrationTest`, `labs-ux-and-seo.spec.ts`, `verify_caching_strategy_live.py` (`L3`, `L8`), `warmup_public_cdn_endpoints.py` | **PASS** — JWKS `5.44 ms` + `304`, 공개 포털 `18.63 ms` + `tenant-portal-chicken-king, public-seo`, `/llms.txt` `12.78 ms`, `settlebook-web` 경유 3종 워밍 **`3/3 PASS`** |\n| **V3** | 열린 금액 L4 차단 vs 마감 월 불변 스냅샷 L4a 히트 + 재개방 즉시 무효화 | `ArchitectureBoundaryTest` (규칙 #44·#45·#54), `CachingStrategyIntegrationTest` | **PASS** — 미마감 `BYPASS_OPEN_FINANCIAL`, 마감 후 공백 패딩 `platformCode` 정규화 + `settlebook-l4a; hit`, 재개방 즉시 `BYPASS_OPEN_FINANCIAL` 복귀 |\n| **V4** | Valkey 8 2인스턴스+콜드노드 Key-Only(`0B`) + Lua `EVAL` O(1) 세대 와일드카드 무효화 + `MGET` | `CachingStrategyIntegrationTest` (`valkey/valkey:8-alpine` Testcontainers) | **PASS** — Node A 무효화(`payloadBytes=0`) -> Node B Pub/Sub 수신·L4a 삭제 -> 콜드 Node C까지 `@g1` 세대 키로 스테일 L4b 우회·`MGET` 통과 |\n| **V5** | 20스레드 동시 캐시 미스 폭주(Stampede) 단일 비행(Single-Flight) | `CacheKeyPolicyTest`, `CachingStrategyIntegrationTest`, 실스택 `L5` | **PASS** — 동시 20요청 중 `databaseLoaderCalls=1`, `l4aHitCount=19`, `best 12.81 ms`, `p95 13.22 ms`, `worst 13.23 ms <= 2,000 ms` |\n| **V6** | Valkey 장애 시 `50 ms` 차단 + Resilience4j Fail-Open -> L6 자동 폴백 | `CachingStrategyIntegrationTest` (Valkey 컨테이너 강제 중지 후 조회) | **PASS** — 예외 미전파, `hitLayer=L4B_FALLBACK_L6`, 정상 데이터 반환 |\n| **V7** | 읽기 전용 트랜잭션 `1,000 ms` `statement_timeout` Fail-Fast (`503 Retry-After: 2`) | `CachingStrategyIntegrationTest` (PostgreSQL 18 `SELECT pg_sleep(2)`) | **PASS** — `800 ~ 1,850 ms` 내 `QueryTimeoutException` -> `HTTP 503` + `Retry-After: 2` (단일 비행 예외 언래핑 보존) |\n| **V8** | `TransactionSynchronization.afterCommit` 롤백 보호 + V21 8B 에포크 | `CachingStrategyIntegrationTest` (강제 롤백 vs 정상 커밋 비교) | **PASS** — 롤백 시 V21 에포크 `0` 증가, 커밋 시 `+1` 원자 증가 및 무효화 |\n| **V9** | 테넌트 공개 포털 수정 시 Cloud CDN `Cache-Tag` Key-Only(`0B`) 무효화 + 비-`SUPER_ADMIN` 마스킹 | `CachingStrategyIntegrationTest`, `CloudCdnTagPurgeAdapterTest` | **PASS** — 10태그 배치 분할·Fail-Open 검증, 비-`SUPER_ADMIN` 텔레메트리에서 타 테넌트 UUID·`tenant-portal-*` 노출 `0건` |\n| **V10** | 다중 테넌트 Fail-Closed 키 격리 + 16스레드 열린 정산 병합 + 실스택 프로브 | `InFlightReadCoalescerTest`, `CacheHitRatioHealthEvaluatorTest`, `verify_caching_strategy_live.py` | **PASS** — 실스택 **`8/8 PASS`**, 16스레드 동시 열린 정산 새로고침 **`15/16` 병합**(`allNoStore=True`), `PG 18 buffer hit 99.82%`, `Valkey 8 HEALTHY`, `307 no-store` |\n\n### 3-2. 2026-12-25 무캐시 전체 검증 요약 (PR `#89`, `6acff57`)\n\n- **백엔드 무캐시 전체 검증** (`./backend/gradlew -p backend check pitest exportRuntimeLicenses :settlebook-api:bootJar :external-simulator:bootJar --rerun-tasks --no-build-cache`): 종료 코드 `0` (`32/32` 태스크, ArchUnit `54`규칙 + 시뮬레이터 `8`규칙, `DtoContractGuardTest` 1:1 계약, `OpenApiContractSnapshotTest`, PITest `82%` [`833/1017`], 라인 커버리지 `94%`, 라이선스 `deny=0`).\n- **프론트엔드 및 End-to-End (종단간) 검증** (`npm --prefix frontend run verify && npx playwright test`): 종료 코드 `0` (`ESLint --max-warnings 0`, `tsc --noEmit`, Vitest `56/56` 파일 `347/347` 테스트, 라인 커버리지 `85.45%`, Playwright `47/47` 통과 — 6개 정산 화면 3초 쿨다운 및 `/labs/caching` `KEY_ONLY_PULL_CYCLE` OpenAPI 검증 포함).\n- **인프라·보안·다회 적대적 감사**: Terraform `fmt/validate/test` (`11/11`), `tflint`, `checkov` (`0` 실패), `trivy config` (`enable_frontend_cdn=true/false` CRITICAL/HIGH `0건`), `actionlint`, Python `138/138`, 4회 서브에이전트 적대적 감사 P0/P1 잔여 `0건`, GitHub Continuous Integration `9/9` 통과.\n\n### 3-3. PR `#89` 반영 후 k6 실부하 수용량 실측 결과 (2026-12-25, `HikariCP pool=4` + Valkey 8 + PostgreSQL 18)\n\nTier 0 Cloud Run 단일 복제본과 동일한 데이터베이스 커넥션 풀(`HIKARI_MAX_POOL_SIZE=4`) + Valkey 8 + PostgreSQL 18 실스택에서 [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js)를 실행한 실측 결과다(단일 IP 속도 제한기의 인위적 컷오프를 제거해 엔진 자체 한계를 측정하기 위해 로컬 실행 시 `SETTLEBOOK_RATE_LIMIT_ENABLED=false` 적용).\n\n| k6 시나리오 | 대상 경로 및 조건 (`pool=4`, Valkey 8) | 완료 요청 / 실패율 | 실측 피크 / 평균 처리율 | 응답 지연 (`p50 / p95 / p99 / max`) | 캐시 · 병합 · DB 백엔드 관찰 |\n| :--- | :--- | :---: | :---: | :---: | :--- |\n| **S1: `l4_cached_read_ramp`** | `GET /api/v1/rules` 50% + 마감 월 `daily-settlements` 50% (`100 -> 1,000 req/s`, 40s) | `20,498`건 / **`0.00%`** (드롭 `0`) | **`1,000 req/s`** / `506.3 req/s` | **`0.52 / 2.02 / 3.70 / 36.73 ms`** | L4a Hit `20,498/20,498` (`100%`), `pgActiveBackends=2`, `HEALTHY (99.99%)` |\n| **S2: `open_financial_coalescing_storm`** | 열린 미마감 `daily-settlements` (`no-store`, `50 -> 400 req/s`, 40s) | `8,249`건 / **`0.00%`** (드롭 `0`) | **`400 req/s`** / `205.3 req/s` | **`2.25 / 4.04 / 7.18 / 28.02 ms`** | `100% open-financial-no-cache`, `InFlightReadCoalescer` `146`건 병합, `pgActiveBackends=2` (`PG buffer hit 99.87%`) |\n| **S3: `stampede_invalidation_wave`** | `200 req/s` 연속 읽기 + 3초 주기 규칙 발행·회계기간 마감/재개방 파동 (30s) | 읽기 `6,000/6,000` `200` (드롭 `0`) | **`200 req/s`** 지속 + 무효화 쓰기 `24`회 | **`0.83 / 2.59 / 6.26 / 30.86 ms`** | 24회 실시간 무효화(규칙+Valkey Lua 세대) 중 L4 미스 단 `16`건, Single-Flight `29`건(`rule 7` + `closed 22`)·열린 병합 `16`건, `pgActiveBackends=4` |\n| **S4: `public_cdn_origin_ramp`** | `settlebook-web` standalone 경유 공개 3종(`tenants`, `jwks.json`, `llms.txt`, `40 -> 250 req/s`, 30s) | `3,749`건 / **`0.00%`** (드롭 `0`) | **`250 req/s`** / `124.9 req/s` | **`2.18 / 13.79 / 64.72 / 215.77 ms`** | Cloud CDN 없이 오리진 단독 250 req/s 무오류 처리 (`100% CDN-Cache-Control: public`) |\n\n- **운영 Tier 0 실수용량 해석 ([SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md) 정합)**:\n  - **로컬 단일 JVM + `pool=4` 엔진 한계**: 캐시 읽기 `>= 1,000 req/s`, 동일 조건 열린 정산 병합 `>= 400 req/s`, 무효화 스탬피드 파동 `>= 200 req/s`, 공개 오리진 `>= 250 req/s`, 순수 정액제 웹훅 쓰기 `~84 req/s` (`p95 1,896 ms`, `pool=4` 이전 실측).\n  - **Tier 0 운영 배포(`$10/월` 가드레일) 실질 상한**: 운영 시 `ApiRateLimitFilter`가 단일 발신 IP를 웹훅 `10 req/s` (`600/min`, 버스트 `120`)·조회 `20 req/s` (`1,200/min`, 버스트 `200`)로 제한하고, `db-f1-micro` 공유 vCPU/`614 MiB RAM`이 순수 쓰기 및 고유 키 열린 조회의 1차 상한(`10~25 req/s`, 일간 약 `5만~10만` 주문)을 결정한다.\n  - **미실측 경계**: 원격 Google Cloud Platform `db-f1-micro` 라이브 실부하 및 Tier 1(`db-custom-2-8192` + Memorystore for Valkey + Cloud CDN 앞단) 장기 실부하는 아직 **미실측**이며 상용 전환 전 1시간 Soak Test로 확정한다.\n\n### 3-4. Cycle 1 비정상 경로 파괴·견고화 전후 k6 실측 대조 (2026-12-26, `SINGLE_TIER_CENTRAL_VALKEY` · `pool=4` · `connection-timeout=1,000 ms`)\n\n무문맥 블라인드 파괴 감사와 실부하에서 드러난 `50 ms` GC 멈춤 회로 차단기 오발(`22,657`건), `CannotCreateTransactionException` 미포착 `HTTP 500`(`209`건), `inline-flush=true` `13.69s` 꼬리 지연, `ClosedMonthSummaryService` 500행 절단·동시 재개방 경합을 Cycle 1에서 해소하고 동일 스택(`PostgreSQL 18` + `Valkey 8` + `pool=4`)으로 재측정했다.\n\n| k6 시나리오 | 핵심 지표 | 개선 전 (`8ba6d19`) | 개선 후 (Cycle 1) | 변화량 |\n| :--- | :--- | :---: | :---: | :---: |\n| **`l4_valkey_only_read_ramp`** (`1,000 req/s`, 중앙 Valkey 단독) | `p50 / p95 / max` | `2.05 / 10.26 / 231.48 ms` | **`0.88 / 4.38 / 171.62 ms`** | **`-57.1%` / `-57.3%` / `-25.9%`** |\n| **`l4_valkey_only_read_ramp`** | `valkeyCache` CB-OPEN L6 폴백 | **`22,657`건** | **`0`건** | **`-100.0%` (오발 0건)** |\n| **`open_financial_coalescing_storm`** (`400 req/s`, `no-store`) | `p50 / p95 / p99` | `2.96 / 11.36 / 74.38 ms` | **`1.98 / 3.78 / 11.44 ms`** | **`-33.1%` / `-66.7%` / `-84.6%`** |\n| **`stampede_invalidation_wave_valkey`** (`200 req/s` + 24회 무효화) | `p50 / p95 / p99` | `1.99 / 4.61 / 14.57 ms` | **`1.32 / 2.66 / 10.72 ms`** | **`-33.7%` / `-42.3%` / `-26.4%`** |\n| **`flat_ramp`** (`pool=4`, `200 RPS`, `inline-flush=true`) | 미처리 `HTTP 500` / 정상 차단 `503` | **`209`건 `500` / `0`건 `503`** | **`0`건 `500` / `770`건 `503`** | **`HTTP 500` `-100%` (0건)** |\n| **`flat_ramp`** | `2xx` 커밋 / `p95 / p99 / max` | `2,543`건 / `4,417 / 6,422 / 13,691 ms` | **`2,704`건 / `1,945 / 2,062 / 5,809 ms`** | **`p95 -56.0%`, `p99 -67.9%`, `max -57.6%`** |\n\n---\n\n## 4. 스탬피드(Cache Stampede) 시 스케일아웃 전략 및 적용 한계 (Limit & Scale-Out)\n\n### 4-1. 왜 스탬피드 중 단순 API 수평 오토스케일이 장애를 악화시키는가 (Why · Cold-Pod Amplification)\n\n스탬피드(핫 키 동시 만료, 광역 무효화, 또는 수백 명 운영자의 동시 새로고침)가 발생했을 때 `Cloud Run` API 인스턴스 수만 `2 -> 20`대로 늘리면 다음 역효과(**Cold-Pod Stampede Amplification · 콜드 파드 스탬피드 증폭**)가 발생한다.\n\n1. **빈 L4a Caffeine 힙 증폭**: 새로 뜬 18개 인스턴스는 모두 로컬 L4a가 비어 있어, `L4b` 공유 캐시(Valkey)가 없으면 인스턴스마다 독립적으로 L6 PostgreSQL에 Single-Flight 로더를 1회씩 날린다(DB 부하 `2회 -> 20회`로 10배 폭증).\n2. **DB 커넥션 풀 초과 붕괴**: `20개 인스턴스 × HikariCP pool=4 = 80 커넥션`이 `db-f1-micro`(`max_connections=25`)를 초과해 정상 트래픽까지 연쇄 `connection-timeout` 및 `HTTP 503`에 빠진다.\n3. **콜드 스타트 대기열 누적**: `min_instances=0` 환경에서는 신규 파드 기동(`11~18초`) 동안 요청이 앞단에 쌓였다가 한꺼번에 쏟아져 2차 스탬피드를 만든다.\n\n### 4-2. 어떻게 대응·확장하는가 (How · 5단계 정량 스탬피드 방어 및 스케일아웃 사다리)\n\n```mermaid\nflowchart TD\n    Spike[\"Traffic / Invalidation Stampede Detected\"]\n    S0[\"Stage 0 (In-Process Absorption): Single-Flight + InFlightReadCoalescer + +/-15% Jitter + 2s Negative Cache + 3s Client Cooldown + 1000ms Timeout\"]\n    CheckL4b{\"API Instances >= 3 OR L4a Miss > 25% OR Cold-Pod Amplification?\"}\n    S1[\"Stage 1 (Shared L4b FIRST): Enable Memorystore for Valkey (SETTLEBOOK_CACHE_L2_PROVIDER=valkey) -> New Pods Warm in 1~3ms Without Touching L6\"]\n    CheckPublic{\"Public /tenants/* or /llms*.txt > 100 req/s?\"}\n    S3[\"Stage 3 (Edge Offload): Enable Cloud CDN (enable_frontend_cdn=true, USE_ORIGIN_HEADERS, include_query_string=false, serve_while_stale=300s)\"]\n    CheckApi{\"API CPU p95 > 70% OR Pinned at max_instances for 5m?\"}\n    S2[\"Stage 2 (Bounded API Scale-Out): Set min_instances>=2, keep api_max_concurrency=16, scale max_instances within (max_inst * pool + 2 <= DB max_conn); add PgBouncer if > 70%\"]\n    CheckDb{\"Uncacheable Open-Financial Fan-Out: DB CPU > 70% OR num_backends > 72% OR 503 rate > 0.5%?\"}\n    S4[\"Stage 4 (L6 Scale-Up + Read Replica): Upgrade db-custom-2-8192 REGIONAL HA + Route executeAsTenantReadOnly to Read Replica\"]\n    S5[\"Stage 5 (Survival Floor — Load Shedding): ApiRateLimitFilter 429 + 1000ms 503 Retry-After: 2 + Shed Non-Essential Telemetry/Labs First (Preserve 0 KRW Ledger)\"]\n\n    Spike --> S0\n    S0 --> CheckL4b\n    CheckL4b -->|\"Yes\"| S1 --> CheckApi\n    CheckL4b -->|\"No\"| CheckPublic\n    CheckPublic -->|\"Yes\"| S3 --> CheckApi\n    CheckPublic -->|\"No\"| CheckApi\n    CheckApi -->|\"Yes\"| S2 --> CheckDb\n    CheckApi -->|\"No\"| CheckDb\n    CheckDb -->|\"Yes\"| S4 --> S5\n    CheckDb -->|\"No\"| S5\n```\n\n| 단계 | 선행 조건 · 발동 임계치 (5분 지속) | 실행 조치 (`Terraform` · 환경변수 · 아키텍처) | 방어하는 스탬피드 유형 | 감수하는 대가 · 경계 (`Limit & Trade-off`) |\n| :--- | :--- | :--- | :--- | :--- |\n| **0단계: 인프로세스 선흡수** | 상시 적용 (Tier 0 `$0` 기본) | `TwoTierCacheService` Single-Flight, `InFlightReadCoalescer`(0ms 저장), `±15%` 지터, `2s` Negative Cache, 프론트 3초 쿨다운, `1,000 ms` `statement_timeout` | 단일 인스턴스 내 핫 키 만료 · 동일 테넌트 동시 새로고침 (`1,000 req/s` 캐시 / `400 req/s` 병합 실측) | 다중 인스턴스 간 중복 미스 및 서로 다른 키 팬아웃은 1·4단계 필요 |\n| **1단계: 공유 L4b Valkey 선행 투입 (API 증설 전 필수)** | 상시 API 인스턴스 `>= 3`대 계획 **또는** L4a 미스율 `> 25%` 지속 **또는** `settlebook_cache_hit_ratio_degraded` 발화 | `SETTLEBOOK_CACHE_L2_PROVIDER=valkey` + Memorystore for Valkey VPC 연결 (**API 수평 증설보다 반드시 선행**) | **콜드 파드 스탬피드 증폭 차단** (신규 파드가 L6 대신 L4b에서 `1~3 ms` 풀링) · 다중 노드 O(1) Lua 세대 일관성 | Memorystore 고정 월 비용 발생 (장애 시 `50 ms` 타임아웃 + Fail-Open L6) |\n| **2단계: 커넥션 예산 연동 API 수평 스케일아웃** | `cloudrun_scaleout_pressure` 경보 (API CPU `p95 > 70%` 또는 `max_instances` 5분 고정) 또는 `hikaricp_connections_pending > 0` (2분) | `min_instances >= 2` (콜드 스타트 11~18s 대기열 차단), `api_max_concurrency = 16` 유지, `max_instances × HIKARI_MAX_POOL_SIZE + 2 <= DB max_connections` 범위 내 증설; `> 70%` 도달 시 트랜잭션 모드 `PgBouncer` 투입 | CPU 포화 및 동시 요청 대기열 스탬피드 | `min>=2` 상시 과금; `PgBouncer` 도입 시 운영 컴포넌트 1종 추가(`SET LOCAL` RLS·권고 잠금은 트랜잭션 풀링 완전 호환) |\n| **3단계: Cloud CDN 엣지 오프로드** | 공개 유입(`/tenants/*`, `/llms*.txt`, `/.well-known/jwks.json`) `> 100 req/s` 또는 글로벌 엣지 `< 30 ms` 요구 | `enable_frontend_cdn = true`, `frontend_cdn_host` 지정 (`USE_ORIGIN_HEADERS`, `include_query_string = false`, `serve_while_stale = 300s`, `CloudCdnTagPurgeAdapter` 활성화) | 공개 포털·SEO 바이럴 스파이크 및 `utm_*` 쿼리 파편화 스탬피드 (POP당 오리진 필 1회 압축) | 외부 Application Load Balancer 고정 비용 + Cloud CDN 송신비; 인증·금융 응답은 `CDN-Cache-Control: no-store`로 영구 비대상 |\n| **4단계: L6 DB 수직 승격 + Read Replica 라우팅** | 서로 다른 테넌트·날짜의 열린 금융 조회 팬아웃으로 Cloud SQL CPU `> 70%` **또는** `num_backends > 72%` **또는** `HTTP 503 Retry-After: 2` 비율 `> 0.5%` | `db-f1-micro` -> `db-custom-2-8192` REGIONAL HA 승격 + `TenantTransactionExecutor.executeAsTenantReadOnly`를 **Cloud SQL Read Replica**로 라우팅 | 캐싱·병합이 원천 불가능한 고카디널리티 열린 금융 조회 스탬피드 | 상용 HA·복제본 월 비용 + 수십 ms~초 단위 복제 지연(쓰기 직후 즉시 일관성이 필요한 경로는 주 DB 유지) |\n| **5단계: 부하 차단 생존선 (Load Shedding)** | 0~4단계 상한 초과 비상 과부하 | `ApiRateLimitFilter` (`HTTP 429 Retry-After`), `1,000 ms` 읽기 Fail-Fast (`HTTP 503 Retry-After: 2`), 비핵심 경로(`/api/v1/analytics/events`, `/api/v1/labs/*`) 우선 차단 | 극단적 DDoS·장애 연쇄 붕괴 시 핵심 정산 원장 쓰기 및 `0 KRW` 무결성 방어 | 초과 요청은 빠른 실패(Fail-Fast)로 거절되며 클라이언트는 `Retry-After` 기반 지수 백오프로 재시도 |\n\n### 4-3. 스탬피드 스케일아웃 검증 지표 (`Verify`) 및 의도적 비적용 경계 (`Limit`)\n\n1. **판정 지표 (`Verify`)**:\n   - **스탬피드 증폭률**: `databaseLoaderCalls / totalMisses` (단일 인스턴스 목표 `<= 1 / 동시 미스 스레드 수`, `S3` 24회 무효화 파동 실측 미스 `16건 / 6,000 읽기 = 0.27%`).\n   - **병합·건강 계측**: `settlebook.cache.stampede.coalesced.total`, `openFinancialCoalescedReads`, 5분 슬라이딩 윈도 `healthStatus`, `settlebook_cache_hit_ratio_degraded` 로그 경보, `cloudrun_scaleout_pressure` 경보, `HTTP 503 Retry-After: 2` 비율.\n2. **의도적 비적용 경계 (`Limit`)**:\n   - 열린 정산·원장·주문·실시간 대사 금액은 스탬피드 상황에서도 L1~L4에 임시 캐싱하지 않으며(`0 KRW` 회계 무결성 최우선), Tier 2 읽기 전용 풀(`READ_POOL_INSTANCE`) 도입 시에도 쓰기 후 읽기 일관성이 필요한 열린 금융 경로는 주 DB 리더에 고정한다.\n   - Tier 0(`$0~$10/월`)에서는 0단계(인프로세스 흡수)와 5단계(429/503 생존선)로 안전 차단만 수행하며, 1~4단계(Memorystore for Valkey·`min>=2`·Cloud CDN + Cloud Armor·Cloud SQL HA/Enterprise Plus Read Pool)는 `infra/terraform/environments/tier1-standard-ha.tfvars.example` · `tier2-enterprise-plus.tfvars.example` 및 `scripts/evaluate_capacity_tier.py`의 비용 기반 양방향 판정(상향 5분 지속 / 하향 24시간~7일 히스테리시스 + `db_disk_size_gb_override` 디스크 보존)을 거쳐 GitOps PR 승인으로 전환한다.\n   - Cloud SQL Enterprise Plus 자동 읽기 풀 오토스케일링 블록(`read_pool_auto_scale_config`)은 현재 고정된 `hashicorp/google ~> 6.12` (`v6.50.0`)에 미포함이므로, 현 시점에서는 `db_read_pool_node_count_override` (`2..20`노드)와 `evaluate_capacity_tier.py` 24시간 히스테리시스로 수평 확장·축소를 제어한다.\n\n---\n\n## 5. 단일 캐시 권위 계층(A안) 운영 시 어려움과 단점 (Operational Difficulties & Trade-offs)\n\nL4a(로컬 힙) + L4b(Valkey) + Pub/Sub + 2초 유예 창의 교차 불일치를 제거하고 **Tier 1에서는 중앙 Valkey 단독(`SINGLE_TIER_CENTRAL_VALKEY`), Tier 0에서는 로컬 Caffeine 단독(`SINGLE_TIER_LOCAL_CAFFEINE`)**으로 단일화(A안)하면 운영 모델은 단순해지지만, 실제 상용 운영에서는 아래 5가지 어려움과 대가를 반드시 감수하고 관리해야 한다.\n\n| 항목 | 운영 시 어려움 · 단점 | 발생 메커니즘 | Settlebook 방어선 및 남은 한계 |\n| :--- | :--- | :--- | :--- |\n| **1. Valkey 장애 시 DB 직격 충격 (완충층 부재)** | 중앙 Valkey가 다운되거나 Standard HA 장애 조치(`10~30초`)가 벌어지면 로컬 L4a 힙 완충 없이 **캐시 가능 트래픽 100%가 즉시 L6 PostgreSQL로 관통**한다(`cache_fallthrough_ratio -> 100%`). | 단일 캐시 장애점(Single Point of Cache Failure) 구조이므로 Valkey 단절 시 곧바로 Fail-Open 경로가 열린다. | JVM별 Single-Flight(`1,200 ms` 팔로워 상한), Valkey `50 ms` 회로 차단기, PostgreSQL `1,000 ms` `statement_timeout` (`503 Retry-After: 2`)으로 DB 붕괴를 막지만, **장애 조치 수십 초 동안 503 부하 차단율이 상승**한다. |\n| **2. 매 캐시 히트마다 네트워크 왕복 + 직렬화 비용** | JVM 메모리 참조(`0.1 ms`) 대신 매 히트마다 VPC 네트워크 왕복 + RESP3 파싱 + JSON 역직렬화(`1~3 ms`)가 발생한다. | L4a 로컬 힙을 의도적으로 비우기 때문에 핫 키 1개에 극단적 트래픽(`> 30,000~50,000 req/s`)이 몰리면 단일 Valkey 샤드·네트워크 대역폭이 병목이 된다. | Settlebook 허용 4종은 페이지당 1~2회 읽히는 저변동 설정·마감 월이므로 `1~3 ms`는 `2,000 ms` Warm 예산 대비 미미하나, 초고빈도 루프 내 반복 호출 시 애플리케이션 측 배치·요청 스코프 공유가 필요하다. |\n| **3. Valkey 운영 결합도와 고정 비용 하한 상승** | Valkey가 \"있으면 좋은 L4b 가속기\"에서 **Tier 1 핵심 핫패스 의존성**으로 격상되므로 단일 노드 Basic 대신 **Memorystore Standard HA(복제·자동 페일오버)**가 사실상 필수다. | `maxmemory-policy`를 잘못 설정(`allkeys-lru`)하면 `sb:v1:gen:*` 세대 카운터가 축출되어 구버전 키로 회귀할 위험이 생긴다. | 반드시 `volatile-lru`(TTL이 있는 데이터 키만 축출하고 영구 세대 키는 보존) 정책과 메모리 사용률(`<= 70%`) 감시가 필요하며, Memorystore HA 월 고정 비용이 발생한다. |\n| **4. Tier 0 vs Tier 1 동작 비대칭(Parity Gap)** | Tier 0(`provider=none`)은 로컬 Caffeine(`32 MiB` 상한·V21 2초 유예 창)으로, Tier 1(`provider=valkey`)은 중앙 Valkey 단독(`0 ms` 스테일·로컬 힙 `0B`)으로 동작한다. | 개발·스테이징이 Tier 0만 검증하면 Tier 1 전용 직렬화 오류·Valkey 네트워크 타임아웃·`512 KiB` 우회 동작을 놓칠 수 있다. | `CachingStrategyIntegrationTest`와 `verify_caching_strategy_live.py`가 **두 모드(`none` 및 `--require-valkey`)를 모두 필수 검증**하도록 고정했다. |\n| **5. 3대 지표 집약의 진단 해상도 대가** | 알림을 `cache_fallthrough_ratio`, `db_saturation`, `shed_rate` 3개로 줄여 오경보와 인스턴스별 `LOW_VOLUME` 사각지대는 없앴지만, **원인 분해는 1차 경보만으로 보이지 않는다**. | `cache_fallthrough_ratio` 급등 원인이 TTL 만료인지, 용량 축출인지, 잦은 무효화인지, Valkey 연결 실패인지는 후속 드릴다운이 필요하다. | 1차 경보는 3대 지표로 단순하게 울리고, 원인 판별은 `/labs/caching` 네임스페이스별 `EXPIRED/SIZE/EXPLICIT` 카드와 Valkey Fail-Open 로그로 2단계 드릴다운한다. |"
    },
    {
      "id": "pillar-zero-one-krw",
      "badge": "집합론적 1원 오차 증명",
      "title": "1원 오차 불허의 집합론적·정수 보존 증명 명세서",
      "summary": "합계 비교 상쇄 착시(R3) 반례, 키 단위 차집합 대사 필요충분조건(MATCHED ⇔ P = L), 누적 정수 안분 1원 잔차 소거 및 3대 장애 무유실 증명.",
      "path": "docs/specs/ZERO_ONE_KRW_PROOF.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/ZERO_ONE_KRW_PROOF.md",
      "markdown": "# Settlebook \"1원의 오차도 허용하지 않는다\"의 집합론적·정수 보존 증명\n\n<\!-- [왜] 정산·복식부기 시스템에서 \"1원의 오차도 허용하지 않는다\"는 문장은 일별 금액 합계(SUM)가 일치한다는 사실만으로 증명되지 않는다. 누락과 과기장이 서로 상쇄되면 합계 차액은 0원이지만 장부는 두 건이 틀린다(상쇄 착시 R3). 또한 부분 환불을 회차별로 독립 반올림하면 원화 1원 잔차가 누적된다. 따라서 1원 오차 불허를 집합론적 함수 동일성, 정수 원화 보존, 불변 복식부기 제약, 3대 장애 무유실 경계의 4개 축으로 형식화하고 실행 가능한 반례·속성 테스트로 고정한다. -->\n<\!-- [동작] ① 집합론적 대사(ExternalReconciliationEvaluator): 주문 키->금액 부분함수 두 개(P, L)에 대해 누락=P\\L, 초과=L\\P, 금액차이={k∈P∩L: P(k)≠L(k)}, MATCHED ⇔ P=L을 jqwik 1,000회 고정 시드(20261228)로 검증. ② 누적 정수 안분(PartialRefundCalculator): 7회 분할 환불 반례에서 독립 반올림(911원) 대 누적 정수 안분(910원, 원 부가가치세 0원 오차) 비교. ③ PostgreSQL 18 불변 복식부기·차분/증분 동치. ④ Google Cloud Pub/Sub 원시 버퍼와 3대 장애 실측 훈련(0건 유실·0원 오차) 연결. -->\n<\!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*' (고정 시드 20261228, 속성당 1,000회) 및 Cycle 5·6·3대 장애 훈련 실측으로 검증한다. -->\n<\!-- [한계] 통화 단위는 원화(KRW) 64비트 정수(long)로 한정하며 다중 통화 환차손은 범위 밖이다. 엣지 수신기 자체 전면 장애 시 최종 안전망은 D+1 외부 원천 2계층 대사(verify-external)다. -->\n\n- **관련 아키텍처 결정 기록**: [ADR-0004 (2계층 외부 정본 3자 대사)](../adr/0004-two-tier-external-ground-truth-reconciliation.md) · [ADR-0011 (9계층 반증 및 집합론적 1원 오차 불허 모델)](../adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) · [ADR-0014 (Google Cloud Pub/Sub 원시 웹훅 버퍼 및 3대 장애 훈련)](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)\n- **실행 검증 코드**: [`ZeroOneKrwSetTheoreticProofTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java)\n\n---\n\n## 1. 왜 합계 일치(`SUM(P) == SUM(L)`)는 증명이 아닌가 (`Why`)\n\n정산 정확성을 \"오늘 들어온 합계에서 나간 합계를 뺐더니 0원이다\"로 정의하면 두 가지 치명적 반례를 막지 못한다.\n\n1. **상쇄 착시 (`R3`, Offsetting Error Illusion)**\n   - 외부 플랫폼 정산서 $P$: `ORD-A = 10,000원`, `ORD-B = 20,000원`, `ORD-C = 15,000원` → 합계 `45,000원`.\n   - 내부 정산 원장 $L$: `ORD-A` 웹훅 유실(누락), `ORD-B = 30,000원`(+10,000원 과기장), `ORD-C = 15,000원` → 합계 `45,000원`.\n   - $\\sum P - \\sum L = 0\\text{원}$ 이지만 실제 장부는 주문 2건이 틀렸다. 합계 일치는 **필요조건**일 뿐 **충분조건**이 아니다.\n2. **회차별 독립 반올림의 1원 잔차 누수 (Penny Leak)**\n   - 과세 매출 `10,000원`(원 부가가치세 `910원`, 절사 기준)을 `1,428원 × 6회 + 1,432원 × 1회 = 10,000원`으로 7회 분할 환불할 때, 회차마다 독립적으로 부가가치세를 계산해 합산하면 `130 × 6 + 131 = 911원`이 되어 원 부가가치세 `910원`보다 **`+1원`** 초과 환급된다.\n\n따라서 Settlebook에서 **\"1원의 오차도 허용하지 않는다\"**는 다음 4개 불변식의 논리곱(AND)으로 정의한다.\n\n```text\nZero-1-KRW Invariant\n  := (1) 집합론적 함수 동일성 (P = L, L_voucher = E_erp)\n   ∧ (2) 정수 원화 보존 (부동소수점 0건 · 누적 정수 안분 · 마지막 회차 잔여 해소)\n   ∧ (3) 불변 복식부기 차대변 균형 (Σ Debit = Σ Credit, UPDATE/DELETE 물리 금지)\n   ∧ (4) 동시성·장애 경계 보존 (Pub/Sub 원시 버퍼 + 멱등 재생 -> 유실 0건 · 중복 0건 · 차액 0원)\n```\n\n---\n\n## 2. 4축 형식 모델과 구현 매핑 (`How`)\n\n### 축 1. 집합론적 1:1 대응(Function Equality) 기반 대사\n\n각 장부를 **유한 부분함수(Finite Partial Function, 키 → 정수 원화)** 로 모델링한다.\n\n- 플랫폼 정산서 $P: K_{\\text{order}} \\rightharpoonup \\mathbb{Z}$, 내부 주문 원장 $L: K_{\\text{order}} \\rightharpoonup \\mathbb{Z}$ (키 $k = (\\text{platformCode}, \\text{externalOrderId})$)\n- 내부 전송 전표 $V: K_{\\text{voucher}} \\rightharpoonup \\mathbb{Z}$, 외부 회계 전표 $E: K_{\\text{voucher}} \\rightharpoonup \\mathbb{Z}$ (키 $k = \\text{idempotencyKey}$)\n\n[`ExternalReconciliationEvaluator.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java)는 합계가 아니라 세 집합을 직접 계산한다.\n\n| 집합 정의 | 의미 | 보고서 필드 |\n| :--- | :--- | :--- |\n| $M(P, L) = \\operatorname{dom}(P) \\setminus \\operatorname{dom}(L)$ | 외부 정본에는 있으나 내부에 누락된 키 | `missingInSettlebookOrders` / `missingInExternalErpVouchers` |\n| $X(P, L) = \\operatorname{dom}(L) \\setminus \\operatorname{dom}(P)$ | 내부(또는 외부 회계)에만 존재하는 초과·고아 키 | `extraInSettlebookOrders` / `orphanInExternalErpVouchers` |\n| $D(P, L) = \\{ k \\in \\operatorname{dom}(P) \\cap \\operatorname{dom}(L) \\mid P(k) \\neq L(k) \\}$ | 동일 키이나 원화 금액이 1원 이상 다른 키 | `platformAmountDriftOrders` / `erpAmountDriftVouchers` |\n\n이때 다음 필요충분조건이 성립한다.\n\n$$\n\\text{status} = \\texttt{MATCHED} \\iff M(P,L) = \\emptyset \\;\\land\\; X(P,L) = \\emptyset \\;\\land\\; D(P,L) = \\emptyset \\iff P = L\n$$\n\n- **상쇄 이동 변이(Offsetting Transfer)**: 임의의 서로 다른 두 키 $k_1, k_2$에 대해 $L'(k_1) = P(k_1) + \\delta,\\; L'(k_2) = P(k_2) - \\delta\\; (\\delta \\neq 0)$ 를 적용하면 $\\sum L' = \\sum P$ 이지만 $\\{k_1, k_2\\} \\subseteq D(P, L')$ 이므로 **항상 `MISMATCHED`**로 판정된다.\n\n### 축 2. 부동소수점 배제와 누적 정수 안분 (Penny Conservation)\n\n- **원화 값 객체**: [`MoneyKrw.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java)가 모든 금액 연산에 `double`/`float`를 금지하고 `long` + `Math.addExact`/`Math.subtractExact`로 64비트 오버플로를 즉시 차단한다.\n- **누적 정수 안분**: [`PartialRefundCalculator.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java)는 $i$회차 단독 금액이 아니라 **누적 환불액 기준 목표 부가가치세에서 직전 누적 환불 부가가치세를 차감**하고, 마지막 전액 환불 회차에서 원 부가가치세 잔여 전액을 정확히 해소한다.\n  - 따라서 임의의 분할 횟수 $k$와 임의의 양의 정수 분할 $r_1 + r_2 + \\dots + r_k = G$ 에 대해 $\\sum_{i=1}^{k} \\operatorname{vat}_i = \\operatorname{vat}(G)$ 가 정확히 보존된다(0원 잔차).\n\n### 축 3. 불변 복식부기와 데이터베이스 물리 제약\n\n- **지연 제약 트리거**: [`V1__init_settlement_ledger.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) 및 [`V5__security_rls_child_partitions_and_immutability.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql)가 모든 월별 자식 파티션에 `verify_ledger_entry_balance`(커밋 시점 $\\sum \\text{Debit} = \\sum \\text{Credit}$ 강제), `verify_ledger_entry_has_lines`(빈 전표 금지), `prevent_immutable_audit_mutation`(`UPDATE`/`DELETE` 물리 차단)을 설치한다.\n- **오류 수정 원칙**: 원장을 덮어쓰지 않고 대칭 역분개(Reversal) 또는 보정 전표를 추가하므로 증분 합계와 전체 재계산 합계가 항상 동치다.\n\n### 축 4. 동시성·3대 장애 경계에서의 집합 보존\n\n- **쓰기 경합 직렬화**: `TIERED_PROGRESSIVE` 로열티 매장 행 `FOR NO KEY UPDATE` 잠금, `ORDER_CANCELLED` 선행 잠금, `@Version` 낙관적 잠금, `REPEATABLE READ` 대사 스냅샷으로 찢어진 읽기와 갱신 유실을 차단한다.\n- **Valkey · Database · Web Application Server 3대 장애 무유실**: [`Pub/Sub` 원시 웹훅 내구 버퍼](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)가 엣지에서 원문 바이트를 먼저 내구 적재한 뒤 복구 후 멱등 재생하므로, 장애 전후로 집합 $P$와 집합 $L$의 원소 유실 0건·중복 0건·차액 0원이 유지된다.\n\n---\n\n## 3. 실행 가능한 검증 근거표 (`Verify`)\n\n| 축 | 검증 대상 | 실행 명령 및 테스트 파일 | 확인 결과 기준 |\n| :---: | :--- | :--- | :--- |\n| **1축** | 상쇄 착시 반례(`R3`) + 플랫폼·ERP 축 `MATCHED ⇔ P = L` + 상쇄 이동 탐지 (`jqwik` 속성당 1,000회, 고정 시드 `20261228`) | `./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'` ([`ZeroOneKrwSetTheoreticProofTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java)) | 5/5 테스트 통과 (구체 반례 2건 + 속성 3건 × 1,000회 = 3,000+회 반례 0건) |\n| **2축** | 7회 분할 환불 반례(`911원` vs `910원`) + 독립 BigDecimal 오라클 차분(3,000+건) + 메타모픽(MR-1~6) + 변이 점수 `94%+` | [`SettlementEnginePropertyJqwikTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [`DifferentialSettlementOracleTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [`SettlementMetamorphicVerificationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | 오라클 오차 `0 KRW`, PITest 임계치 `>= 90%` |\n| **3축** | PostgreSQL 18 월별 파티션 경계(`2026_11 -> 2026_12`) SQL 차분 + 15단계 증분 델타 `f(S_t)-f(S_{t-1})` + k-분할 쌍둥이 동치 | [`DifferentialPostgreSqlReconciliationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) · [`IncrementalProjectionAndDeltaParityIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) | 원시 테이블 순수 자바 오라클 대비 `0 KRW` · `0건` 오차 |\n| **4축** | 실 PostgreSQL 18 롤백·동시성 배리어·ERP `[503, 504, 200]` + 실 Docker 3대 장애(Valkey·DB·WAS) 강제 종료 훈련 | [`DeterministicFaultAndConcurrencySimulationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DeterministicFaultAndConcurrencySimulationTest.java) · [`OutageResilienceAndPubSubRawBufferIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/OutageResilienceAndPubSubRawBufferIntegrationTest.java) · `make outage-drills` ([`latest.json`](../reports/outage-drills/latest.json)) | `verdict=PASS` (Valkey `5xx 0건`, DB `5/5`·`MATCHED`·`0원`, WAS `5/5`·`MATCHED`·`0원`) |\n\n---\n\n## 4. 적용 경계와 한계 (`Limit & Trade-off`)\n\n- **통화 경계**: 대한민국 원화(`KRW`, 최소 단위 1원 정수) 단일 통화 기준이다. 소수점 화폐(`USD` 센트 등)나 다중 통화 환율 정산은 통화별 최소 화폐 단위(Minor Unit) 정수 확장과 환차손 계정 분리가 추가로 필요하다.\n- **수신 엣지 자체 전면 장애**: `settlebook-web` 엣지 수신기와 `Google Cloud Pub/Sub`가 동시에 불능 상태가 되면 웹훅은 `HTTP 503 Retry-After: 2`로 거절된다. 이 경우 외부 플랫폼 재시도 창을 넘긴 누락 건은 D+1 외부 정본 2계층 대사(`POST /api/v1/reconciliations/verify-external`)가 집합 차집합 $P \\setminus L$로 검출해 사후 보완한다.\n- **정형 검증(Formal Verification)과의 경계**: 본 증명은 Coq/Lean/TLA+ 기반 기계 정리 증명이 아니라, 수학적 불변식($P = L$, 누적 정수 보존)을 실제 운영 자바 구현체(`ExternalReconciliationEvaluator`, `PartialRefundCalculator`, PostgreSQL 18 트리거)에 직접 대입해 고정 시드 속성·차분·증분·장애 주입으로 반증 탐색하는 실행형 검증이다."
    },
    {
      "id": "pillar-strategies-roadmap",
      "badge": "15대 횡단 전략 로드맵",
      "title": "전 계층(L1~L6) 시스템 아키텍처 전략 로드맵 (01~15)",
      "summary": "캐싱 전략과 동등한 층위의 15대 시스템 전략(동시성·멱등성·과부하·일관성·보안·카오스·FinOps·프론트엔드·반증) 현황과 Cycle 1~6·PR #106~#108 해소 이력.",
      "path": "docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
      "markdown": "# Settlebook 전 계층 시스템 아키텍처 전략 로드맵\n\n<\!-- [왜] 캐싱 전략(docs/specs/CACHING_STRATEGY.md)과 동일한 횡단 층위(L1 브라우저~L6 데이터베이스·인프라)에서 시스템의 정합성·가용성·성능·보안·비용을 좌우하는 나머지 아키텍처 전략들을 체계적으로 나열하고, 추후 설계·구현·실측할 단일 로드맵이 필요하다. -->\n<\!-- [동작] 15대 동등 층위 시스템 전략에 대해 기준선 대비 현재 구현 상태, L1~L6 적용 계층, 확인된 공백, 우선순위(P0~P3), 추후 설계·검증 백로그, 1차 표준·도서 근거를 한 문서에 정리한다. -->\n<\!-- [확인] ~/githubs/bin/docsync check --strict . 및 ~/githubs/bin/source-header lint --strict . 실행으로 문서 색인 링크와 메타데이터 정합성을 확인한다. -->\n<\!-- [한계] 본 문서는 추후 순차 수행할 전략 목록과 설계 청사진이며, 각 전략별 상세 명세서·아키텍처 결정 기록(ADR)·실측 증거는 개별 전략 착수 시 별도 문서와 테스트로 승격한다. -->\n\n- **기준선 전략 정본**: [전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](../specs/CACHING_STRATEGY.md)\n- **연계 운영 · 용량 · 규제 정본**: [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) · [사이트 신뢰성 공학(SRE) 운영 기준 명세서](SRE_OPERATIONS_STANDARD.md) · [서버리스 배포 전략](../specs/DEPLOYMENT_STRATEGY.md) · [SaaS B2B 납품·보안·규제 준수 명세서](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)\n\n---\n\n## 1. 전략 층위의 정의 (캐싱 전략과 동등한 횡단 아키텍처 기준)\n\n본 로드맵이 다루는 \"동등한 층위의 시스템 전략\"은 개별 기능이나 단일 프레임워크 설정이 아니라 다음 4가지 조건을 모두 만족하는 **횡단(Cross-Cutting) 엔지니어링 전략**을 의미한다.\n\n1. **다계층 관통 (`L1 ~ L6`)**: 브라우저(`L1`), 콘텐츠 전송 네트워크·엣지(`L2`), 프록시·서버 렌더링(`L3`), 애플리케이션 런타임(`L4`), 공유 상태·캐시·큐·외부 연동(`L5`), 데이터베이스·클라우드 인프라(`L6`) 중 최소 3개 계층 이상이 협동해야 성립한다.\n2. **명시적 트레이드오프 경계**: 지연 시간, 일관성, 처리량, 가용성, 보안, 비용 사이의 상충 관계를 문서와 코드로 고정한다.\n3. **계량 판정 기준과 자동 검증 게이트**: 추상 원칙이 아니라 `ArchUnit`, 통합 테스트, 부하 테스트(`k6`), 장애 주입, 인프라 정적 검사 등으로 위반 시 자동 차단한다.\n4. **용량 계층 진화 규칙 (`Tier 0 -> Tier 1 -> Tier 2`)**: 저비용 단일 서버리스 환경에서 상용 고가용성·다중 인스턴스 환경으로 넘어갈 때 깨지는 지점과 전환 조건을 미리 정의한다.\n\n---\n\n## 2. 15대 시스템 전략 총괄 매트릭스\n\n| 번호 | 전략 영역 | 관통 계층 | 현재 상태 | 착수 우선순위 | 기존 관련 정본 | 핵심 공백 요약 |\n| :---: | :--- | :---: | :---: | :---: | :--- | :--- |\n| **01** | **전 계층 캐싱 및 데이터 신선도 전략** *(기준선)* | `L1~L6` | 적용 완료 *(Cycle 1 견고화)* | 유지·보강 | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) | `Cycle 1`으로 사설 CA TLS·클러스터·재기동 `0->1` 오염·Fail-Open 유실·손상 JSON 자가 복구·마감 월 TOCTOU/`>500` 절단 해소 완료; 향후 Tier 1/2 장기 Soak 실측 |\n| **02** | **동시성 제어 · 잠금 순서 · 트랜잭션 격리 전략** | `L4~L6` | 적용 완료 *(PR #119)* | **P0** | [CONCURRENCY_AND_LOCKING_STRATEGY.md](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) · [CONCURRENCY_AND_RECONCILIATION_REPORT.md](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) | 전역 단방향 잠금 순서(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`), `CyclicBarrier` 실동시 경합 `40P01` 0건 증명, `V23` 온라인 사전 인덱싱(`scripts/apply_v23_indexes_online.py`) 완료 |\n| **03** | **멱등성 · 중복 제거 · 역순 이벤트 수렴 전략** | `L1, L4~L6` | 적용 완료 *(PR #119)* | **P0** | [IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) · [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) · [ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md) | 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴(유예 창 0 키 회전 교차 검증 포함), `OrderCoreFingerprint` 원문 지문 중복 일치(`vatExempt` 위조 `409`·소급 쿠폰 규칙 변경 허용), 부분 환불 `±1d` 교차일 멱등성 및 `>1d` 충돌 `409` 완료 |\n| **04** | **과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략** | `L1~L6` | 적용 완료 *(PR #119 · #120)* | **P0** | [OVERLOAD_AND_RESILIENCE_STRATEGY.md](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `LogSanitizer`(CWE-117), gRPC 실시간 세션 회수·`UNAVAILABLE` 매핑, `google_oidc` 빈 Audience 기본 차단, 상용 벤치마크 기본 차단(`403`)·대상 테넌트 `CHAOS_SIMULATOR` 강제, 엣지 스트리밍 `256 KiB` 본문 상한 완료; 향후 Tier 1/2 분산 속도 제한 전환 |\n| **05** | **데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략** | `L4~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `Cycle 3`에서 `Tier 2` Managed Connection Pooling(`6432?prepareThreshold=0`) + `SPRING_FLYWAY_URL`(`5432`) 분리, PgJDBC `StartupMessage options` 제거(`database_flags` + `set_config` 이관), `UxAnalyticsRepository` `REPEATABLE READ` 스냅샷 고정 완료; 잔여: `READ_POOL_INSTANCE` 읽기 라우팅 |\n| **06** | **저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략** | `L5~L6` | 부분 적용 *(Cycle 2·3 보강)* | **P1** | [ADR-0002](../adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `Cycle 2` 해지 테넌트 보존 정리 + `Cycle 3` `V22` 스케일 복합·커버링 인덱스 4종, Cloud SQL `FORCE RLS` 호환 `DEFAULT` 파티션 오염 격리(`EXCEPTION WHEN check_violation`)·감시(`count_default_partition_rows`), `settlebook_app` 권한 감사(`is_app_role_overprivileged`) 완료; 잔여: 상법 10년 콜드 아카이브 |\n| **07** | **다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략** | `L2~L6` | 부분 적용 *(Cycle 2 보강)* | **P1** | [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | `Cycle 2`에서 테넌트 오프보딩 시 `BEFORE_COMMIT` `cache_versions` 에포크 증가 + `AFTER_COMMIT` 즉시 L4/Valkey 4종 퇴출·Cloud CDN 포털 태그 퍼지 및 하이픈 `tenantCode` 포털 해석 완료; 잔여: 테넌트 공정 쿼터(Noisy Neighbor) |\n| **08** | **제로 트러스트 보안 · 인증/인가 · 키 회전 · 개인정보 보호 전략** | `L1~L6` | 적용 완료 *(Cycle 2~4 · CodeQL · 이중 키 회전)* | **P0** | [owasp-audit-report.md](../security/owasp-audit-report.md) | `Cycle 2~4` + `CodeQL` 4개 언어(`java-kotlin`·`javascript-typescript`·`python`·`actions`, `security-extended`) + `npm audit --audit-level=moderate` + `Checkstyle` 보안 위생(`java.util.Random`·빈 `catch` 차단) + `AES-256-GCM` `k1->k2` 재암호화(`SecretEnvelopeReencryptionService`)·`HMAC` 유예 창 이중 키 회전 + `OwaspTop10AdversarialSecurityIntegrationTest` 완료 |\n| **09** | **트래픽 라우팅 · 점진적 배포 · 카나리 · 기능 플래그 수명주기 전략** | `L2~L6` | 적용 완료 *(Cycle 3 · Issue #94 · PR #106)* | **P2** | [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md) · [ADR-0012](../adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | `Cycle 3` 상용 프로필 보존·공유 DB `dev` 차단 + `Issue #94` `/health` 프로브 전환 + `PR #106` Terraform 서명 Git 태그(`infra-prod-*`) 격리 worktree 롤백·3단계 파괴적 변경 안전성 게이트(`terraform-ref-rollback.yml`) 완료 |\n| **10** | **관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략** | `L1~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md) | `Cycle 3`에서 `otlp_endpoint_url` 명시 배선·외부 OTLP/ERP용 조건부 Cloud NAT·`monitoring.tf` 계층별 DB 연결 상한 동적 반영 완료; 잔여: 다중 창 소진율 경보 자동화 및 테일 샘플링 |\n| **11** | **재해 복구 · 백업 복원 검증 · 카오스 엔지니어링 전략** | `L4~L6` | 적용 완료 *(PR #108 · 4대 영역 20종 카오스 스위트)* | **P1** | [DR_AND_CHAOS_ENGINEERING_STRATEGY.md](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | `PR #108` Pub/Sub 내구 버퍼 + 3대 장애 실스택 훈련 + 1차 공식 카오스 표준 8종(`references/docs/chaos-engineering/`) 기반 `Chaos Toolkit` 오픈 API 4대 영역 20종 실험([`experiments.json`](../specs/chaos/experiments.json))·`scripts/run_chaos_suite.py`·`ChaosFailurePacketAndRulesetIntegrationTest` 구축 완료 |\n| **12** | **비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략** | `L2, L4~L6` | 부분 적용 | **P2** | [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | 주문 1건·테넌트 1곳당 단위 원가 계측, 로그·추적·네트워크 이그레스 비용 상한선, `evaluate_capacity_tier.py` 실 메트릭 연동 |\n| **13** | **API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략** | `L1, L3~L6` | 부분 적용 *(PR #121 호환성 게이트)* | **P2** | [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) | `scripts/check_openapi_compat.py` + `contracts/openapi/breaking-allowlist.json` CI OpenAPI 3.1 Breaking-Change Diff 게이트 적용 완료; 잔여: 대량 CSV 비동기 작업(`202 Accepted`) 및 아웃바운드 웹훅 |\n| **14** | **프론트엔드 렌더링 · 번들 분할 · 상태 동기화 · 웹 바이탈 전략** | `L1~L3` | 적용 완료 *(Cycle 4 · PR #120)* | **P2** | [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) | `Cycle 4` + `PR #120` Recharts 동적 분할(`/` 초기 JS `156.7 KiB`, `recharts_in_initial=False`), `sideEffects` 트리 셰이킹, 5종 훅 비동기 경합 차단, `scripts/check_frontend_bundle_budget.py` CI 번들 예산 게이트 및 `frontend/e2e/web-vitals-budget.spec.ts` `CLS`/`LCP` 게이트 완료 |\n| **15** | **반증 · 반례 탐색 · 변이 검증 · 성능 회귀 자동화 전략** | `L1~L6` | 적용 완료 *(Cycle 5·6 · PR #119)* | **P1** | [00_full_dependency_blueprint.md](../anatomy/00_full_dependency_blueprint.md) · [ZERO_ONE_KRW_PROOF.md](../specs/ZERO_ONE_KRW_PROOF.md) | `Cycle 5·6` + `ZeroOneKrwSetTheoreticProofTest` + `PR #107` GitHub Pages 엄격 동기화 + `PR #119` `V23` 인덱스 및 기본 플래너 `ExplainAnalyzeQueryPlanRegressionIntegrationTest`(`EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 무순차 스캔·파티션 프루닝) 완료; 잔여: `k6` 기준선 자동 비교 |\n\n---\n\n## 3. 전략 간 의존성 및 권장 실행 순서\n\n```mermaid\nflowchart LR\n    S01[\"01. 캐싱 전략 (완료 기준선)\"]\n    S02[\"02. 동시성 · 잠금 · 격리 (P0)\"]\n    S03[\"03. 멱등성 · 역순 이벤트 (P0)\"]\n    S04[\"04. 과부하 · 역압 · 회복탄력성 (P0)\"]\n    S08[\"08. 제로 트러스트 · 키 회전 (P0)\"]\n    S05[\"05. 일관성 · 읽기/쓰기 분리 (P1)\"]\n    S06[\"06. 저장소 수명주기 · 무중단 진화 (P1)\"]\n    S07[\"07. 다중 테넌트 · 공정 쿼터 (P1)\"]\n    S10[\"10. 관찰 가능성 · 저소음 경보 (P1)\"]\n    S11[\"11. 재해 복구 · 카오스 훈련 (P1)\"]\n    S15[\"15. 반증 · 반례 · 성능 회귀 (P1)\"]\n    S09[\"09. 점진적 배포 · 플래그 수명주기 (P2)\"]\n    S12[\"12. 비용 거버넌스 · FinOps (P2)\"]\n    S13[\"13. API 진화 · 비동기 대량 작업 (P2)\"]\n    S14[\"14. 프론트엔드 렌더링 · 웹 바이탈 (P2)\"]\n\n    S01 --> S04\n    S01 --> S05\n    S02 --> S03\n    S02 --> S04\n    S03 --> S05\n    S04 --> S07\n    S04 --> S10\n    S08 --> S07\n    S05 --> S06\n    S10 --> S11\n    S10 --> S12\n    S02 --> S15\n    S04 --> S15\n    S11 --> S15\n    S06 --> S09\n    S05 --> S13\n    S01 --> S14\n```\n\n- **1차 구간 (`P0` — 정합성·생존성·보안 경계)**: `02 동시성·잠금` -> `03 멱등성·역순 이벤트` -> `04 과부하·역압` -> `08 제로 트러스트·인그레스·키 회전`\n- **2차 구간 (`P1` — 상용 확장·운영 자동화·반증 체계)**: `05 일관성·읽기 풀` -> `06 파티션·아카이브·무중단 진화` -> `07 테넌트 공정 쿼터` -> `10 관찰 가능성` -> `11 카오스·DR` -> `15 반증·성능 회귀 게이트`\n- **3차 구간 (`P2` — 제품 진화·원가 최적화·프론트엔드 성능)**: `09 N-1 호환 배포·플래그 정리` -> `12 단위 원가 FinOps` -> `13 비동기 대량 추출·API 진화` -> `14 웹 바이탈·번들 게이트`\n\n---\n\n## 4. 전략별 상세 명세 및 추후 작업 백로그\n\n### 01. 전 계층 캐싱 및 데이터 신선도 전략 (기준선 · 완료)\n\n- **왜 필요한가**: 금융 데이터의 브라우저·공유 캐시 유출을 차단하면서 저변동 설정·불변 마감 월 조회를 `ms` 단위로 처리하고 스탬피드 시 데이터베이스 커넥션 고갈을 막아야 한다.\n- **관통 계층**: `L1 브라우저` -> `L2 Cloud CDN` -> `L3 Next.js` -> `L4a Caffeine / L4b Valkey Lua O(1)` -> `L6 PostgreSQL 18`.\n- **현재 상태**: 단일 정본([CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md))·`ADR-0007`·`ArchUnit #44/#45`·`k6` 4종 실측·라이브 검증 `8/8` 완료. **Cycle 1 비정상 경로 견고화**로 아래 4종 공백을 코드·Terraform·실컨테이너 테스트로 닫았다.\n  - `ValkeyClientFactory` + `ValkeySharedKeyValueCacheAdapter` + `valkey.tf`: Memorystore 관리형 사설 CA PEM 신뢰 저장소(`SslVerifyMode.CA`, 실 `valkey:8-alpine` TLS 테스트 검증), Tier 2 `RedisClusterClient` + `{tenantId}` 해시 태그 슬롯별 `MGET` + `CONNECTION_TYPE_DISCOVERY`/`PRIMARY` 필터, `ReentrantLock.tryLock` 락 호송 차단, `MGET` 단일 왕복 조회.\n  - `CentralValkeyGenerationCoordinator`: Fail-Open 기간 미전파 바닥값 복구(`pendingGenerationFloors`), Valkey 재기동 `0->1` 오염 차단(`putIfGenerationMatches` 조건부 Lua + `knownMinimumGenerations` + 영속 PG `cache_versions`), 손상된 JSON 자가 복구 퇴출.\n  - `ClosedMonthSummaryService`: 단일 읽기 트랜잭션 내 `closedThroughDate` 원자 재검증(동시 재개방 TOCTOU 차단) + `5,000`건 상한 초과 시 캐시 우회(`558`건 월 무음 절단 해소) + 결정적 3열 정렬.\n- **잔여 백로그**:\n  - 실제 Google Cloud Platform `Tier 1` / `Tier 2` 관리형 Memorystore for Valkey + Cloud CDN 앞단 장기 Soak 실부하 측정.\n\n---\n\n### 02. 동시성 제어 · 잠금 순서 · 트랜잭션 격리 전략 (`P0`)\n\n- **왜 필요한가**: 복식부기 정산 원장에서 누진 로열티 구간 계산, 부분 환불, 회계 기간 마감, 외부 회계 전표 발행이 동시에 일어나면 쓰기 스큐(Write Skew), 교착 상태(Deadlock), 커넥션 풀 자기 교착(Pool Self-Deadlock)이 발생할 수 있다.\n- **관통 계층**: `L4 JVM 가상 스레드(Virtual Thread) · Spring @Transactional · HikariCP` -> `L5 분산 캐시/외부 연동` -> `L6 PostgreSQL MVCC · 행/권고 잠금`.\n- **현재 상태와 공백**:\n  - `TIERED_PROGRESSIVE` `stores` 행 `FOR NO KEY UPDATE`, `REPEATABLE READ` 대사 스냅샷, 아웃박스 `FOR UPDATE SKIP LOCKED`, 낙관적 잠금 `@Version`은 구현되어 있다.\n  - **공백**: ① `HikariCP pool=4` 환경에서 `REQUIRES_NEW` 중첩 트랜잭션이 외부 트랜잭션 커넥션을 잡은 채 두 번째 커넥션을 대기하는 풀 자기 교착 전수 감사 미완료, ② Java 25 가상 스레드에서 `synchronized` 내부 입출력으로 인한 캐리어 스레드 고정(Pinning) 실측 미완료, ③ 다중 테이블 잠금 획득 전역 순서 불변식(Lock Ordering Contract) 문서화 및 교착 재시도 정책 분리 미완료.\n- **완료된 정본 및 검증**:\n  - [CONCURRENCY_AND_LOCKING_STRATEGY.md](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md): 전역 단방향 잠금 계층(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`), `REQUIRES_NEW` 비중첩, `V23` 온라인 사전 인덱싱([`scripts/apply_v23_indexes_online.py`](../../scripts/apply_v23_indexes_online.py)) 및 `SET LOCAL lock_timeout = '3s'` 안전망 고정.\n  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`(`CyclicBarrier` 3라운드 동시 재암호화 대 오프보딩 교착 `40P01` 0건), `PoolSaturationAndForwardedIpIntegrationTest`, `ConcurrencyStressIntegrationTest`.\n- **1차 참고 문헌**: Martin Kleppmann *Designing Data-Intensive Applications (DDIA)* Ch. 7 (Transactions), PostgreSQL 18 공식 문서 *Concurrency Control (Ch. 13)*, *Java Concurrency in Practice*.\n\n---\n\n### 03. 멱등성 · 중복 제거 · 역순 이벤트 수렴 전략 (`P0`)\n\n- **왜 필요한가**: 배달 플랫폼 웹훅과 결제 게이트웨이 이벤트는 네트워크 재전송으로 중복 도착하거나, 취소·부분 환불 웹훅이 원본 승인 웹훅보다 먼저 도착(Out-of-Order)할 수 있다. 외부 회계 시스템 전송 역시 타임아웃 시 반영 여부를 알 수 없는 모호한 실패(Ambiguous Failure)를 만든다.\n- **관통 계층**: `L1 클라이언트 멱등 키` -> `L4 웹훅 수집·상태 전이 머신·Outbox 릴레이` -> `L5 외부 ERP` -> `L6 유일 제약(UNIQUE)·멱등 저장소`.\n- **현재 상태와 공백**:\n  - `Idempotency-Key`, `ON CONFLICT DO NOTHING`, 외부 정본 3자 대사, `Read-Before-Retry` 패턴은 적용되어 있다.\n  - **공백**: ① 승인 이벤트보다 취소·환불 이벤트가 선도착했을 때 보류 큐(Holding Buffer) 또는 단조 상태 머신(Monotonic State Machine) 수렴 규약 미정비, ② 멱등 키 저장소의 보관 기간(TTL)·페이로드 해시 불일치(`422/409`) 거절 규칙과 주기적 정리 작업 부재, ③ 영구 실패 아웃박스 독성 메시지(Poison Pill) 격리(Dead-Letter Queue)와 운영자 수동 재처리(Replay) 감사 로그 표준 미완성.\n- **완료된 정본 및 검증**:\n  - [IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md): 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴(수신 시점 회전 키 검증 포함), 원문 지문(`OrderCoreFingerprint`) 중복 검증, 부분 환불 영업일 충돌(`409`) 계약 고정.\n  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`, `OutageResilienceAndPubSubRawBufferIntegrationTest`, `P0AndP1HardeningIntegrationTest`.\n- **1차 참고 문헌**: *Stripe Idempotent Requests* (`references/docs/caching-strategy/`), *Adyen Idempotency*, *RFC 9110 §9.2.2*, *Enterprise Integration Patterns* (Idempotent Receiver · Dead Letter Channel).\n\n---\n\n### 04. 과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략 (`P0`)\n\n- **왜 필요한가**: 트래픽 폭주나 하위 데이터베이스·외부 회계 지연 시 모든 요청을 끝까지 붙잡고 있으면 큐가 쌓여 전체 인스턴스가 연쇄 붕괴(Cascading Failure)한다. 특히 `HikariCP connection-timeout=1,000 ms`·`pool=4` 설정이 쓰기 폭주와 동시 실행될 때 정상 트래픽까지 동반 탈락하는지 실측 제어선이 필요하다.\n- **관통 계층**: `L1 클라이언트 백오프` -> `L2 Cloud Armor` -> `L3 프록시 타임아웃` -> `L4 속도 제한·병합·회로 차단기·벌크헤드` -> `L5 Valkey` -> `L6 DB 타임아웃·커넥션 풀`.\n- **현재 상태와 공백**:\n  - `ApiRateLimitFilter`, `Cloud Armor`, `InFlightReadCoalescer`, `Resilience4j` 회로 차단기/벌크헤드, `connection-timeout=1,000 ms` + 읽기 `statement_timeout=1,000 ms` -> `503 Retry-After: 2`가 구현되어 있다.\n  - **공백**: ① `ApiRateLimitFilter`가 단일 인스턴스 인메모리 버킷이라 `Cloud Run` 다중 인스턴스(`N`대)에서 허용량이 `N`배로 팽창하며, 신뢰 프록시 헤더(`X-Forwarded-For`) 경계 검증이 취약할 수 있음, ② 중요도별 부하 차단(예: 웹훅 원장 쓰기 최우선 보존 vs 대시보드·실험실 조회 우선 차단) 부재, ③ `connection-timeout=1,000 ms` 변경 이후 `k6` 쓰기 폭주(`pool=4`, `20 -> 200 RPS`) 재실측 미수행, ④ 클라이언트의 지터(Jitter) 없는 동시 재시도 폭풍 차단 규약 미정리.\n- **완료된 정본 및 검증**:\n  - [OVERLOAD_AND_RESILIENCE_STRATEGY.md](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md): 전 계층 타임아웃 예산표, 3등급 우선순위 차단(상용 벤치마크 기본 `403`·대상 테넌트 `CHAOS_SIMULATOR` 강제), 스트리밍 `256 KiB` 엣지 본문 상한, `Tier 1/2` 분산 속도 제한 승격 조건 고정.\n  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`, `PoolSaturationAndForwardedIpIntegrationTest`, `RateLimitFilterTest`, `scripts/run_chaos_suite.py`.\n- **1차 참고 문헌**: *Google SRE Book Ch. 21 (Handling Overload)*, *Google SRE Book Ch. 22 (Addressing Cascading Failures)*, *AWS Builders' Library — Timeouts, Retries, and Backoff with Jitter*, *Release It! 2nd Ed.* (Stability Patterns).\n\n---\n\n### 05. 데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략 (`P1`)\n\n- **왜 필요한가**: `Tier 2` 확장 시 읽기 부하를 `Cloud SQL Read Pool`로 분산하면 비동기 복제 지연(Replication Lag) 때문에 방금 주문이나 회계 마감을 실행한 운영자가 직후 화면에서 구버전 데이터를 보는 Read-Your-Writes 위반이 발생한다.\n- **관통 계층**: `L1 UI 새로고침 모델` -> `L4 라우팅 데이터소스·트랜잭션 경계` -> `L5 중앙 Valkey` -> `L6 Cloud SQL Primary + Read Pool`.\n- **현재 상태와 공백**:\n  - Terraform `cloudsql.tf`에 `Tier 2` `postgres_read_pool` 리소스가 선언되어 있으나, 애플리케이션 `DataSource` 라우팅(`AbstractRoutingDataSource` 또는 전용 읽기 풀)이 연결되지 않아 실제 트래픽이 읽기 풀로 흐르지 않는다.\n  - `DDIA Ch. 12`의 적시성(Timeliness: 조회·리포트)과 무결성(Integrity: 원장·대사·마감) 경계에 따른 엔드포인트별 Primary 강제 vs Read Pool 허용 매트릭스가 코드로 강제되지 않았다.\n- **추후 작업 백로그**:\n  - `docs/specs/DATA_CONSISTENCY_AND_READ_WRITE_SPLIT_STRATEGY.md` (추후 작성 예정): 엔드포인트별 일관성 등급(`Strong/Primary`, `Session Read-Your-Writes`, `Bounded Stale Read Pool`), 복제 지연 임계치 초과 시 Primary 자동 폴백 규칙.\n  - 쓰기 트랜잭션 직후 테넌트/세션 단위로 일정 창(예: `3~5초`) 또는 LSN(Log Sequence Number) 추적으로 Primary 고정 라우팅 구현 및 통합 테스트 검증.\n- **1차 참고 문헌**: *DDIA* Ch. 5 (Replication — Reading Your Own Writes, Monotonic Reads) · Ch. 12 (Timeliness vs Integrity), Google Cloud SQL *Enterprise Plus Read Pools* 공식 문서.\n\n---\n\n### 06. 저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략 (`P1`)\n\n- **왜 필요한가**: 정산 원장·웹훅 원문·감사 로그는 상법·국세기본법상 5~10년 보존 의무가 있어 무한 증가한다. 파티션 사전 생성 누락은 월초 첫 주문 실패로 직결되고, 잠금을 유발하는 스키마 변경(`ALTER TABLE` 배타 잠금)은 무중단 배포 중 장애를 일으킨다.\n- **관통 계층**: `L4 Flyway 마이그레이션·보존 배치` -> `L5 Cloud Storage Archive(콜드 저장소)` -> `L6 PostgreSQL 18 월별 RANGE 파티션·Autovacuum`.\n- **현재 상태와 공백**:\n  - `V9` 월별 `RANGE` 파티셔닝과 `canary-rollout-lab` 고정 엔진 `sql_migration_guard.py`(`make sql-guard`) 기본 정적 가드가 존재한다.\n  - **공백**: ① 미래 3~6개월 파티션을 자동 사전 생성하고 누락 시 경보를 울리는 자동화 스케줄러 부재, ② 보존 기한 경과 파티션을 `DETACH PARTITION CONCURRENTLY`로 분리해 무결성 해시(`SHA-256`)와 함께 `GCS Archive`로 이관하는 아카이브 파이프라인 미구현, ③ 대형 테이블 `Autovacuum` 튜닝·데드 튜플 비율·트랜잭션 ID 소진(Wraparound) 모니터링 지표 부재, ④ 확장-수축(Expand-Contract) 3단계 무중단 마이그레이션 규약과 `N-1` 구버전 앱 호환 검증 미자동화.\n- **추후 작업 백로그**:\n  - `docs/specs/STORAGE_LIFECYCLE_AND_SCHEMA_EVOLUTION_STRATEGY.md` (추후 작성 예정): 데이터 분류별 핫(Hot 13개월)/웜(Warm 3년)/콜드(Cold 10년) 보존 정책, 월별 파티션 자동 관리 설계, 확장-수축 체크리스트.\n  - `sql_migration_guard.py` 강화: `NOT VALID` 없는 외래키·체크 제약 추가, `CONCURRENTLY` 없는 인덱스 생성, 기본값 없는 비널(`NOT NULL`) 열 추가 등 잠금 유발 DDL 정적 차단.\n- **1차 참고 문헌**: PostgreSQL 18 공식 문서 *Table Partitioning (§5.12)* · *Routine Vacuuming (§24.1)*, Pramod Sadalage & Scott Ambler *Refactoring Databases*, *Cloud Native Patterns*.\n\n---\n\n### 07. 다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략 (`P1`)\n\n- **왜 필요한가**: B2B SaaS 환경에서 한 프랜차이즈 본사의 대량 웹훅이나 무거운 리포트 조회가 공유 데이터베이스 커넥션 풀·Valkey 메모리·API 스레드를 독점(Noisy Neighbor)하면 다른 정상 테넌트의 정산과 대시보드가 함께 멈춘다. 또한 행 수준 보안(`RLS`)이 단 한 경로라도 빠지면 타사 매출·정산 금액 유출 사고로 이어진다.\n- **관통 계층**: `L2 테넌트별 CDN 태그` -> `L4 테넌트 컨텍스트·공정 쿼터·캐시 키 네임스페이스` -> `L5 Valkey` -> `L6 PostgreSQL FORCE RLS`.\n- **현재 상태와 공백**:\n  - `PostgreSQL FORCE RLS`, `TenantTransactionExecutor`, 테넌트 네임스페이스 캐시 키, 테넌트 격리 통합 테스트가 구현되어 있다.\n  - **공백**: ① 모든 JDBC/JPA/jOOQ 진입점이 반드시 `TenantTransactionExecutor`를 경유하도록 강제하는 `ArchUnit` 및 DB 롤 권한(`NOBYPASSRLS`) 이중 검증 점검 필요, ② 테넌트별 동시 실행 수·속도 제한·캐시 바이트 공정 할당(Per-Tenant Fair Queuing / Quota) 미구현, ③ 테넌트 온보딩/일시 정지/해지 오프보딩(전체 데이터 아카이브 내보내기 + 개인정보 파기 증명) 워크플로 미정비.\n- **추후 작업 백로그**:\n  - `docs/specs/MULTI_TENANT_ISOLATION_STRATEGY.md` (추후 작성 예정): 풀(Pool) 모델에서 대형 엔터프라이즈 테넌트용 브리지/사일로(Silo) 승격 기준, 테넌트 공정 쿼터 설계, 오프보딩 파기 절차.\n  - 테넌트 A에 `200 RPS` 폭주를 주입하는 동안 테넌트 B의 `p95` 지연과 성공률이 SLO 이내로 유지되는지 확인하는 시끄러운 이웃(Noisy Neighbor) `k6` 시나리오 추가.\n- **1차 참고 문헌**: *SaaS Architecture Patterns* (AWS SaaS Factory — Silo/Pool/Bridge & Tenant Isolation), PostgreSQL 18 *Row Security Policies (§5.9)*.\n\n---\n\n### 08. 제로 트러스트 보안 · 인증/인가 · 키 회전 · 개인정보 보호 전략 (`P0`)\n\n- **왜 필요한가**: 정산 시스템은 재무 원장, 가맹점 정보, 웹훅 비밀키, 암호화 키를 다룬다. 암호 키·서명 키가 정적으로 고정되거나, 공개 `*.run.app` 엔드포인트가 `Cloud Armor`를 우회해 직접 호출될 수 있으면 방어 심층(Defense-in-Depth)이 무너진다.\n- **관통 계층**: `L1 HttpOnly 쿠키 · CSP Nonce` -> `L2 Cloud Armor WAF · TLS` -> `L3 Next.js 프록시` -> `L4 RS256 JWKS · TOTP · RBAC · AES-256-GCM · HMAC` -> `L5 Secret Manager / KMS` -> `L6 RLS · 감사 로그`.\n- **현재 상태와 공백**:\n  - `RS256` 다중 `JWKS`, `TOTP` 2단계 인증, `AES-256-GCM` 웹훅 비밀 암호화, `CSP Nonce`, `OWASP` 감사 조치 6건이 반영되어 있다.\n  - **공백**: ① `Tier 1/2` HTTPS 로드 밸런서 활성 시 `settlebook-web` `ingress`가 `INGRESS_TRAFFIC_ALL`로 열려 있으면 `*.run.app` 직접 호출로 `Cloud Armor` 우회 가능, ② `AES-256-GCM` 데이터 암호화 키·웹훅 `HMAC` 시크릿·`JWT` 서명 키의 무중단 이중 키 회전(Dual-Key Rotation) 및 재암호화(Re-encryption) 검증 절차 미완성, ③ 비밀번호 변경·권한 강등·계정 탈취 시 기존 액세스/리프레시 토큰 즉시 무효화(Revocation) 경계 점검 필요, ④ 비인증·관리자 엔드포인트 전체의 인가 경계 적대적 검증 루프 필요.\n- **추후 작업 백로그**:\n  - `docs/specs/ZERO_TRUST_SECURITY_AND_KEY_ROTATION_STRATEGY.md` (추후 작성 예정): 네트워크 인그레스 경계, 모든 비밀·키별 회전 주기·이중 유효 창·폐기 절차, 세션 철회 모델, 개인정보 수집·마스킹·파기 표.\n  - `Tier 1/2` 조건부 `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` 적용 및 Terraform 테스트 추가, `HMAC`/`AES-GCM`/`JWKS` 이중 키 회전 자동 통합 테스트 구현.\n- **1차 참고 문헌**: *NIST SP 800-207 (Zero Trust Architecture)*, *NIST SP 800-57 (Key Management)*, *OWASP ASVS v4.0.3*, *OWASP API Security Top 10:2023*, *KISA 제로트러스트 가이드라인 2.0* (`references/docs/`).\n\n---\n\n### 09. 트래픽 라우팅 · 점진적 배포 · 카나리 · 기능 플래그 수명주기 전략 (`P2`)\n\n- **왜 필요한가**: 코드·인프라·데이터베이스 스키마 변경을 한 번에 100% 반영하면 결함이 전 고객에 즉시 전파된다. 반대로 기능 플래그와 배포 리비전을 정리하지 않고 방치하면 기술 부채와 상태 조합 폭발이 발생한다.\n- **관통 계층**: `L1 클라이언트 버전` -> `L2 Cloud CDN 정적 자산` -> `L3 Next.js` -> `L4 Cloud Run 리비전·OpenFeature` -> `L6 Flyway 스키마`.\n- **현재 상태와 공백**:\n  - [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md)에 3계층 카나리(`1% -> 5% -> 25% -> 50%`), 자동 워치독, 블루-그린 전환, 10~20초 `prev-stable` 롤백이 정립되어 있다.\n  - **공백**: ① 배포 후 직전 리비전(`N-1`)으로 즉시 롤백해도 최신 Flyway 스키마(`N`)에서 깨지지 않음을 검증하는 CI 호환성 테스트 부재, ② `OpenFeature` 실험/기능 플래그의 소유자·만료일·자동 부채 경보(Stale Flag Cleanup) 규칙 부재, ③ 프론트엔드 신규 배포 직후 구버전 브라우저 탭이 구 청크(Chunk)를 요청할 때의 복구 UX(`ChunkLoadError` 대응) 검증 필요.\n- **추후 작업 백로그**:\n  - `docs/specs/DEPLOYMENT_STRATEGY.md` 보강 또는 `docs/specs/PROGRESSIVE_DELIVERY_AND_FLAG_LIFECYCLE.md` (추후 작성 예정): `N-1` 롤백 호환성 검증 단계, 플래그 수명주기(생성 -> 실험 -> 승격 -> 코드 정리 30일 상한) 정책 추가.\n- **1차 참고 문헌**: Martin Fowler *Feature Toggles*, *Continuous Delivery* (Jez Humble & David Farley), *Accelerate* (DORA).\n\n---\n\n### 10. 관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략 (`P1`)\n\n- **왜 필요한가**: 지표가 너무 많으면 경보 피로로 실제 장애를 놓치고, 추적 컨텍스트가 끊기면 \"왜 이 매장의 이 주문이 1.8초 걸렸는가\"를 원인 계층까지 역추적할 수 없다.\n- **관통 계층**: `L1 브라우저 오류·지연` -> `L2 CDN 적중 헤더` -> `L3 Next.js` -> `L4 Spring Boot Micrometer/OTel` -> `L5 Valkey·ERP` -> `L6 PostgreSQL pg_stat_statements`.\n- **현재 상태와 공백**:\n  - 3대 캐시/용량 제어 지표(`cache_fallthrough_ratio`, `db_saturation`, `shed_rate`), [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md), `Cloud Monitoring` 경보가 구축되어 있다.\n  - **공백**: ① 브라우저(`L1`) -> Next.js(`L3`) -> API(`L4`) -> Outbox 비동기 재시도 -> 외부 시뮬레이터(`L5`)까지 단일 `W3C traceparent`로 이어지는 종단간 추적 회귀 테스트 미완료, ② `Google SRE Workbook Ch. 5` 기반 2창 다중 소진율 경보(Fast Burn 1h/5m Page + Slow Burn 6h/30m Ticket)의 Terraform 완전 구현 여부 점검 필요, ③ 구조화 로그에서 개인정보·토큰·웹훅 서명이 절대 출력되지 않음을 검증하는 자동 테스트 보강, ④ 고카디널리티(High-Cardinality) 라벨(예: `orderId`를 메트릭 태그에 넣는 실수) 정적 차단 필요.\n- **추후 작업 백로그**:\n  - `docs/specs/OBSERVABILITY_AND_ALERTING_STRATEGY.md` (추후 작성 예정): 메트릭 카디널리티 예산, `W3C Trace Context` 전파 계약, 경보 심각도별 호출(Page) vs 티켓(Ticket) 기준, 로그 보존·샘플링 비용 모델.\n  - 로그 민감정보 마스킹 자동 검증 및 `traceId` 종단간 전파 통합 테스트 추가.\n- **1차 참고 문헌**: *Google SRE Workbook Ch. 5 (Alerting on SLOs)*, Charity Majors et al. *Observability Engineering*, *W3C Trace Context Specification*, *OpenTelemetry Semantic Conventions*.\n\n---\n\n### 11. 재해 복구 · 백업 복원 검증 · 카오스 엔지니어링 전략 (`P1`)\n\n- **왜 필요한가**: 검증하지 않은 백업은 백업이 아니며, 정상 상태에서 통과한 아키텍처는 부분 장애(Partial Failure — Valkey 응답 지연, DB 일시 단절, ERP 503 폭주) 시 예상치 못한 재시도·교착·오염을 일으킨다.\n- **관통 계층**: `L4 회복 탄력성·Fail-Open` -> `L5 Valkey·외부 ERP` -> `L6 Cloud SQL PITR·다중 존 HA`.\n- **현재 상태와 공백**:\n  - `scripts/run_cloudsql_restore_drill.py` 1회 라이브 `PITR` 실측(`485.8초`), `PR #108` Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안, [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)), 실 Docker 3대 장애(Valkey·PostgreSQL 18·`settlebook-api`) 강제 종료 훈련 CLI(`scripts/run_outage_resilience_drills.py`, [`latest.json`](../reports/outage-drills/latest.json) `verdict=PASS` 3/3) 및 장애 대응 런북 2.5절 유즈케이스·시퀀스 다이어그램([incident-response.md](../runbooks/incident-response.md))을 구축했다.\n  - **잔여 공백**: ① `PITR` 복원 직후 데이터 무결성(복식부기 합계 `0 KRW`, 마지막 커밋 시점 대조) 자동 검증 단계 보강, ② 단일 리전 완전 장애 시 다중 리전 전환 의사결정선과 비용 경계 명세, ③ Valkey OOM·네트워크 지연(`tc`/`toxiproxy`)까지 확장한 정기 카오스 루프.\n- **추후 작업 백로그**:\n  - `docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md` 작성: 분기별 `PITR` 복원 정합성 자동 검증 및 다중 리전 전환 기준 고정.\n- **1차 참고 문헌**: *Chaos Engineering* (Casey Rosenthal & Nora Jones), *Google SRE Book Ch. 17 (Testing for Reliability)*, *AWS Well-Architected Reliability Pillar*.\n\n---\n\n### 12. 비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략 (`P2`)\n\n- **왜 필요한가**: 클라우드 인프라가 트래픽 증가 시 자동으로 확장(Scale-Out/Up)만 되고 트래픽 감소 시 안전하게 축소(Scale-In/Down)되지 않으면 고정비가 누적된다. 반대로 비용만 줄이면 피크 시간대 SLO를 위반한다.\n- **관통 계층**: `L2 CDN 이그레스` -> `L4 Cloud Run 오토스케일` -> `L5 Valkey 계층` -> `L6 Cloud SQL 티어 · 모니터링 수집량`.\n- **현재 상태와 공백**:\n  - `capacity_tier` (`tier0/1/2`), `scripts/evaluate_capacity_tier.py`(히스테리시스 기반 양방향 승격/강등 판정기), `infra/terraform/check_cost_guardrails.py`, `Infracost` 연동이 구현되어 있다.\n  - **공백**: ① 주문 1,000건당·활성 테넌트 1곳당 단위 인프라 원가(Unit Economics) 산출 모델 부재, ② `Cloud Logging`·`Cloud Trace`·`NAT/Egress` 숨은 비용 상한선 및 알림 정책 미정비, ③ `evaluate_capacity_tier.py`를 실제 `Cloud Monitoring` 시계열 조회와 연결해 주간 용량-비용 리포트를 자동 생성하는 파이프라인 미연결.\n- **추후 작업 백로그**:\n  - `docs/specs/FINOPS_AND_ELASTIC_CAPACITY_STRATEGY.md` (추후 작성 예정): 단위 원가 공식, Fast Loop(초~분) vs Slow Loop(시간~일) 거버넌스, 숨은 클라우드 비용 차단 체크리스트.\n  - `ops-reports` 주간 리포트에 `evaluate_capacity_tier.py` 판정 결과와 단위 원가 추세 포함.\n- **1차 참고 문헌**: *Cloud FinOps 2nd Ed.* (J.R. Storment & Mike Fuller), *FinOps Foundation Framework*, *Google Cloud Architecture Framework — Cost Optimization*.\n\n---\n\n### 13. API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략 (`P2`)\n\n- **왜 필요한가**: 정산 시스템이 성장해 수십만 건의 월간 원장을 CSV/엑셀로 추출할 때 동기 HTTP 스트리밍으로 처리하면 프록시 타임아웃(`Cloud Run` 요청 상한)과 DB 읽기 커넥션을 장시간 점유해 다른 요청을 압박한다. 또한 외부 연동 클라이언트가 붙은 뒤에는 무통보 스키마 변경이 장애를 유발한다.\n- **관통 계층**: `L1 다운로드 UX` -> `L3 Next.js 프록시` -> `L4 API 버전·비동기 작업 큐` -> `L5 객체 스토리지(서명 URL)` -> `L6 DB 키셋 커서`.\n- **현재 상태와 공백**:\n  - `OpenAPI 3.1` 계약 스냅샷(`DtoContractGuardTest`), `RFC 9457 Problem Details`, 키셋 페이지네이션, CSV 전용 스트리밍 읽기(`15,000 ms`) 및 수식 주입 방어가 구현되어 있다.\n  - **공백**: ① PR 단계에서 기존 `OpenAPI` 대비 하위 호환성 파괴(필드 삭제·타입 변경·필수 조건 강화)를 자동 탐지하는 Breaking Change Diff 게이트 부재, ② 대량 정산서/CSV 추출을 비동기 작업(`202 Accepted` -> 작업 상태 폴링 -> 만료 서명 URL 다운로드)으로 전환하는 패턴 미구현, ③ 향후 가맹점·외부 ERP로 나가는 아웃바운드 웹훅의 서명·재시도·구독 해지 표준 미정비.\n- **추후 작업 백로그**:\n  - `docs/specs/API_EVOLUTION_AND_ASYNC_JOBS_STRATEGY.md` (추후 작성 예정): 버전 정책(Additive-Only 우선 vs `/v2` 분기 기준), 장시간 작업 비동기 계약(`202` + `Location` + `Retry-After`), 대량 내보내기 아키텍처.\n  - `scripts/check_openapi_compat.py` OpenAPI 3.1 하위 호환성 Diff 게이트 적용 완료; 대량 내보내기 비동기 프로토타입 설계 예정.\n- **1차 참고 문헌**: *Google AIP (API Improvement Proposals — AIP-151 Long-Running Operations, AIP-158 Pagination, AIP-180 Backwards Compatibility)*, *RFC 9457*, *Stripe API Versioning*.\n\n---\n\n### 14. 프론트엔드 렌더링 · 번들 분할 · 상태 동기화 · 웹 바이탈 전략 (`P2`)\n\n- **왜 필요한가**: 정산·대사 대시보드가 커질수록 초기 JavaScript 번들 크기와 하이드레이션 비용이 커져 첫 화면 표시(`LCP`)와 입력 반응성(`INP`)이 악화된다. 또한 서버 상태와 클라이언트 상태가 뒤섞이면 새로고침·테넌트 전환·세션 만료 시 잘못된 테넌트의 구버전 수치가 화면에 잠시 노출될 수 있다.\n- **관통 계층**: `L1 브라우저 렌더링·메모리·웹 바이탈` -> `L2 Cloud CDN 정적 번들` -> `L3 Next.js 16 SSR/Proxy` -> `L4 API 응답 헤더`.\n- **현재 상태와 공백**:\n  - `/login` 분리, `Bulletproof React` 피처 구조(`ADR-0008`), `SnapshotRefreshControl` 3초 쿨다운, 정적 자산 `CDN` 업로드 워크플로가 구축되어 있다.\n  - **공백**: ① CI에서 페이지별 초기 JS 번들 크기(예: First Load JS 상한)와 `Lighthouse` / Core Web Vitals(`LCP <= 2.5s`, `INP <= 200ms`, `CLS <= 0.1`)를 자동 계측·차단하는 게이트 부재, ② 테넌트 스위처 전환 및 로그아웃 시 메모리 내 조회 상태 즉시 비우기(Zero Cross-Tenant Flash) 검증 보강, ③ 네트워크 단절·`503 Retry-After`·`401` 세션 만료 시 사용자 입력 보존 및 일관 복구 전략 문서화 미완료.\n- **완료 항목 및 잔여 백로그**:\n  - `PR #120` 완료: Recharts 동적 분할(`next/dynamic`), `sideEffects` 트리 셰이킹, 5종 훅 비동기 경합 차단, `scripts/check_frontend_bundle_budget.py` CI 번들 상한 게이트, `frontend/e2e/web-vitals-budget.spec.ts` `CLS`/`LCP` 자동 검증.\n  - 잔여: `docs/specs/FRONTEND_PERFORMANCE_AND_STATE_STRATEGY.md` (추후 작성 예정) 별도 독립 명세 승격.\n- **1차 참고 문헌**: *web.dev Core Web Vitals (`LCP`, `INP`, `CLS`)*, *Next.js Production Checklist & Caching*, *Bulletproof React*.\n\n---\n\n### 15. 반증 · 반례 탐색 · 변이 검증 · 성능 회귀 자동화 전략 (`P1`)\n\n- **왜 필요한가**: \"정상 시나리오가 통과한다\"는 사실은 \"치명적 반례가 없다\"는 증거가 되지 못한다. 경계 조건 조합, 동시성 인터리빙, 인덱스 미사용 쿼리 실행 계획 퇴행, 커넥션 풀 시간 초과 변화는 반증 중심의 자동화 루프가 없으면 배포 이후에야 드러난다.\n- **관통 계층**: `L1~L6` 전체(도메인 코어 -> API -> 데이터베이스 실행 계획 -> 캐시 -> 인프라 Terraform -> 클라우드 런타임).\n- **현재 상태와 공백**:\n  - `ArchUnit 54규칙`(+ 시뮬레이터 8규칙), `Cycle 5` 5대 고급 검증 기법(`jqwik` 속성·`ActionChain` 상태 머신·메타모픽 MR-1~6 + `fast-check` v5 프론트엔드 속성 검증 + `PITest 94%(임계치 90%)` + 실 PostgreSQL 18 7테이블 롤백/배리어 동시성/ERP `[503, 504-커밋후타임아웃, 200]`·Valkey 장애 주입), `Cycle 6` **차분·증분 테스팅**(독립 BigDecimal·집합 오라클 3,000+건, `2026_11->2026_12` 파티션 경계 PostgreSQL 18 SQL 차분 대조, 15단계 증분 델타 `f(S_t)-f(S_{t-1})` + 스크래치 10컬럼 동치 + k-분할 vs 일괄 환불 쌍둥이 동치, 프론트엔드 연도 경계·실존 달력 차분/증분 검증 및 운영 결함 4건 봉쇄), `k6` 부하 스크립트 3종, `anatomy/` 반증 해부도가 구축되어 있다.\n  - **공백**: ① 핵심 조회 쿼리(`Ledger`, `DailySettlement`, `Reconciliation`, `ClosedMonth`)의 `EXPLAIN (ANALYZE, BUFFERS)` 실행 계획 회귀 차단, ② `k6` 기준선 자동 비교 게이트.\n- **완료 항목 및 잔여 백로그**:\n  - `PR #119` 완료: `V23__query_plan_and_fk_indexes.sql` 및 `ExplainAnalyzeQueryPlanRegressionIntegrationTest`(기본 플래너 `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 무순차 스캔·월별 파티션 프루닝 검증).\n  - 잔여: `k6` 기준선 자동 비교 게이트 및 `docs/specs/FALSIFICATION_AND_PERFORMANCE_GATE_STRATEGY.md` (추후 작성 예정) 별도 문서화.\n- **1차 참고 문헌**: John Hughes *QuickCheck / Stateful Property-Based Testing*, Brendan Gregg *Systems Performance 2nd Ed.* (USE Method · Flame Graphs), *Code Complete 2nd Ed.* (Defensive Programming & Testing).\n\n---\n\n## 5. 전략별 신규 문서 작성 규칙 (승격 기준)\n\n향후 위 2~15번 전략 중 하나를 착수할 때는 [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md)와 동일한 품질 기준을 적용해 아래 5종 산출물을 세트로 완성한다.\n\n1. **전략 정본 문서 (`docs/specs/<STRATEGY_NAME>.md`)**: `Why · How(L1~L6 흐름도) · Verify(정량 기준표) · Limit(적용 경계와 대가)` 4단 구조 + 1차 표준·도서·공식 문서 근거 연결(`docs/` 루트 평탄 배치 금지, `UNCLASSIFIED_ROOT_DOC` 게이트 강제).\n2. **아키텍처 결정 기록 (`docs/adr/NNNN-*.md`)**: 복수 대안 비교와 채택·기각 사유 기록.\n3. **정적·동적 불변식 게이트**: `ArchUnit` 또는 정적 가드 + 반례 재현 자동 테스트.\n4. **기계 실측 수치**: `k6`, `EXPLAIN (ANALYZE, BUFFERS)`, 카오스 주입, 또는 실 클라우드/컨테이너 검증 로그.\n5. **색인 및 정합성 통과**: [`docs/README.md`](../README.md) 색인 등록 및 `docsync check --strict .` · `source-header lint --strict .` 통과."
    },
    {
      "id": "pillar-adr-0001",
      "badge": "ADR-0001 · 아키텍처",
      "title": "핵심 아키텍처 및 기술 스택 결정 (DDD + JPA + jOOQ)",
      "summary": "Java 25, Spring Boot 4.2, 제3정규형 테이블 상한, 쓰기/읽기 분리, 9계층 테스트 피라미드 설계 결정 기록.",
      "path": "docs/adr/0001-architecture-and-tech-stack.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0001-architecture-and-tech-stack.md",
      "markdown": "# ADR-0001: Settlebook 핵심 아키텍처 및 기술 스택 결정 기록\n\n- **상태**: 확정 (`Accepted`, 2026-12-22 `V12` 정산 무결성·`ArchUnit 37규칙`·프론트엔드 기계적 가드레일 반영)\n- **일자**: 2026-12-13 (개정 2026-12-22)\n\n## 1. 왜 필요한가 (Why · 문제와 배경)\n외식 프랜차이즈·다점포 환경에서는 복수 배달 플랫폼(상이한 `JSON` 구조, 중복·지연 콜백)에서 유입되는 매출 데이터를 고객사별 정산 규칙(영업일 마감 시각, 수수료, 쿠폰 분담, 구간 누진 로열티, 부가가치세 처리)으로 계산하고, 금전 오차 없이 복식부기 원장 생성 및 회계 전사적 자원 관리 시스템 전표 전송·차액 대사까지 자동화해야 합니다.\n\n## 2. 결정 사항 (How · 핵심 설계)\n1. **백엔드 런타임**: `Java 25 (장기 지원 버전)` + `Spring Boot 4.2.0` + `Gradle 9.9.4` (`Kotlin` 빌드 스크립트) + `Java` 가상 스레드 활성화\n2. **도메인 주도 설계(DDD) + Jakarta Persistence API(JPA) + jOOQ 3계층 책임 분리 및 `ArchUnit` 37규칙 강제**:\n   - **도메인 주도 설계(도메인 규칙 보호)**: 무의존 공유 커널(`kernel`), 순수 정산 코어(`settlement.engine`·`settlement.rule` 1급 전략 빈 6종), 데이터와 행위를 함께 캡슐화한 풍부한 도메인 모델(`LedgerDraft`, `AccountingVoucher`, `OutboxMessage`, `NormalizedOrder`, `DailySettlementDelta`, `ReconciliationSnapshot`, `PartialRefundCalculator`)은 영속·웹·프레임워크 의존성 `0`을 강제합니다.\n   - **Spring Data JPA / Hibernate 7(단건 상태·잠금·낙관적 버전·트랜잭션 쓰기)**: 모든 19개 `@Entity`는 공통 상위 클래스 `AssignedIdEntity<ID>`(`Persistable<ID>` 0-SELECT 직접 삽입 + Hibernate 프록시 안전 `equals`/`hashCode`)를 상속합니다. 가변 엔티티 8종은 모두 `@Version` 낙관적 잠금을 선언하고, 추가 전용 엔티티 10종은 모두 `@org.hibernate.annotations.Immutable`로 불필요한 더티 체킹을 건너뜁니다. `ddl-auto=validate`, `open-in-view=false`, `FetchType.LAZY`, `reWriteBatchedInserts=true`, `default_batch_fetch_size=50`, `fail_on_pagination_over_collection_fetch=true`, `@Transactional(readOnly = true)` 읽기 경계를 일관 적용하며 `domain` 패키지의 `jOOQ`/`Web` 의존과 `JpaRepository`의 `nativeQuery=true`를 전면 차단합니다.\n   - **jOOQ(대량 3자 대사 및 집합 쿼리 · PostgreSQL 전용 연산)**: 다중 테이블 3자 차액 대사 집계(`ReconciliationRepository`, `FILTER (WHERE ...)`로 17개→4개 쿼리 축소), 점포·플랫폼 일별 리포트(`SettlementReportRepository`), 월별 파티션 키셋 페이지네이션(`reconciliation.LedgerQueryRepository`), 전표 다건 조인 목록(`VoucherRepository.listViews`), 비차단 배치 선점(`FOR UPDATE SKIP LOCKED`, `OutboxMessageRepository.claimPendingBatch`), 웹훅 중복 흡수(`ON CONFLICT DO NOTHING`) 및 읽기 투영 원자 증감(`ON CONFLICT DO UPDATE`), 월간 사용량 미터링(`AdminRepository.fetchTenantUsageMeter`), 파티션 점검(`Routines.*`)만 컴파일 타임 타입 안전 `jOOQ`(원시 `DSL.sql`/`DSL.field(String)` 0건)로 수행합니다.\n   - **원시 SQL + 린터 단독 대체안을 기각한 이유**: 원시 SQL 문자열과 SQL 린터 조합은 문법·스타일은 점검하지만, `Flyway` 스키마 변경 시 Java 컴파일 타임 컬럼·타입 불일치 탐지, 단건 애그리거트 더티 체킹·낙관적/비관적 잠금 일관성, 도메인 불변식 강제를 보장하지 못합니다. `DDD + JPA + jOOQ`를 정본으로 고정하되 `Flyway` 마이그레이션 파일에는 정적 파괴적 SQL 차단기(`sql_migration_guard.py`)를 병행 적용합니다.\n   - **아키텍처 피트니스**: `ArchitectureBoundaryTest`(`ArchUnit 1.5.1`) **37개 규칙**으로 응용 서비스·워커·리스너·시더·필터의 `DSLContext`·`JdbcTemplate`·`EntityManager` 우회 차단, 서블릿 필터의 리포지토리 직접 주입 차단(`WebhookCredentialResolver` 단일 읽기 전용 트랜잭션 위임), 컨트롤러의 JPA 엔티티 누출 차단, `Persistable`/`@Version`/`@Immutable`/`equals·hashCode` 강제, `@Modifying(clearAutomatically=true, flushAutomatically=true)` 강제, `nativeQuery=true` 및 원시 jOOQ SQL 문자열 차단, 순환 의존성 `0`을 빌드 시점에 강제합니다.\n3. **데이터베이스 및 격리**: `PostgreSQL 18` + `Flyway`(스키마 단일 정본) + 비슈퍼유저 역할(`settlebook_app`, `NOBYPASSRLS`) 기반 강제 행 수준 보안(`Row-Level Security`). 저수준 `SET LOCAL ROLE`·`set_config`·`pg_advisory_xact_lock`은 `TenantTransactionExecutor` 단일 경계에만 격리합니다.\n4. **불변 복식부기 원장**: 수정 덮어쓰기 대신 역분개(`REVERSAL`)를 추가하고, `PostgreSQL` 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`)로 `COMMIT` 시점 차변 합계 = 대변 합계를 엔진 수준에서 강제합니다.\n5. **비동기 연동 및 회복 탄력성**: `PostgreSQL` 트랜잭션 아웃박스(단건 적재·상태 전이 `JPA`, 배치 `FOR UPDATE SKIP LOCKED` 선점 `jOOQ`) → `Google Cloud Pub/Sub` → 선언형 `@HttpExchange` + `Resilience4j` 회로 차단기로 데이터베이스 트랜잭션과 외부 `HTTP` 통신을 엄격히 분리합니다.\n6. **클라우드 네이티브 컴퓨팅 재단(`CNCF`) `OpenFeature` 객체지향 피처 플래그 표준 고정**: `dev.openfeature:sdk:1.23.0` 공식 표준 위에서 `$0/월` 인프로세스 `ProgrammableOpenFeatureProvider`, Java 25 `sealed interface ActivationRule`(논리곱·논리합·부정 및 `SHA-256` 단조 비율 버킷팅), `AuditTelemetryHook`(`SLF4J` + `Micrometer`), `FeatureStrategyRouter<T>`(Toggle Router + GoF Strategy 패턴), `FlagLifecycleAuditor`(임시 플래그 만료일 강제)를 운영합니다.\n7. **프론트엔드 아키텍처(Lauren Tan 스타일 기계적 가드레일) 및 배포·관측성·보안**:\n   - **프론트엔드**: `Next.js 16 + React 19 + TypeScript` `standalone` 배포 위에 기계적 ESLint 가드레일(`eslint.config.mjs`: UI 계층의 원시 `fetch`·`eval`·`http-core`/`grpc` 직접 참조·`Math.random` 금지)과 `frontend-architecture.test.ts`(7개 정적 불변식, UI 컴포넌트 450줄 상한), React 19 Compiler 순수 훅(`useAsyncResource`, `useAsyncAction`), 도메인 분할 타입(`api/types/{auth,settlement,admin,experiment}.ts`), 외부 요청 없는 순수 TypeScript 오프라인 ISO/IEC 18004 QR SVG 인코더(`src/lib/qr-svg.ts`)를 적용합니다.\n   - **인프라·관측성**: `OpenTelemetry` + `Micrometer` + `Cloud Monitoring`, **기본 서버리스 `Google Cloud Run v2` (스케일-투-제로, `min=0`, `api_max_concurrency=16`) + 비공개 `Cloud SQL PostgreSQL 18` + `$0 Direct VPC Egress` + `Secret Manager` + `GitHub Actions` 수동 승인 게이트(`production` Environment) 및 `canary-rollout-lab` 3계층 순차 카나리**(선택 레거시 `GKE Autopilot` + `Helm` + `Argo CD`는 `deploy_mode = \"gke\"`로 보존).\n\n## 3. 데이터베이스 정규화 상한 결정 (제3정규형, Third Normal Form)\n\n### 3.1 왜 필요한가 (Why)\n외식 프랜차이즈 매출 정산 및 복식부기 원장 데이터베이스는 **데이터 중복으로 인한 갱신 이상(Update Anomaly)을 차단**하되, 보이스-코드 정규형(Boyce-Codd Normal Form)이나 제4정규형(Fourth Normal Form)·제5정규형(Fifth Normal Form)까지 과도하게 테이블을 쪼개면 정산 조회·감사 원장 재구성 시 불필요한 다중 조인(Multi-Way Join) 비용과 스키마 복잡도가 급증합니다. 따라서 `Settlebook`의 관계형 데이터베이스 설계 상한을 **제3정규형(Third Normal Form, 3NF)**으로 명시 고정합니다.\n\n### 3.2 어떻게 적용했는가 (How · 전 테이블 19종 정규화 판정)\n`Flyway` 마이그레이션(`V1`~`V12`: `V11` TOTP 2차 인증·세션 메타데이터, `V12` 가변 테이블 8종 낙관적 잠금 `version`·`accounting_periods.sequence_no` 단조 시퀀스·독립 부분 환불 원천 불변 테이블 `order_refund_events`·`accounting_vouchers` 배치 컬럼 정합 `CHECK`·파티션 점검 SQL 함수) 전수 점검 결과, 19개 테이블 모두 제1~3정규형 상한 내에서 운영되며 보이스-코드·제4·제5정규형 분해를 도입하지 않았습니다.\n\n| 테이블 | 정규화 수준 | 제3정규형 상한 유지 및 의도적 운영 경계 |\n| :--- | :--- | :--- |\n| `tenants` | **3NF** | 단일 기본키(`id`)에 모든 비키 속성이 완전 함수 종속. |\n| `users` | **3NF** | `role`을 단일 열거 `CHECK`로 유지하고 불필요한 `roles`/`user_roles` 4NF 분해 배제. |\n| `stores` | **3NF** | `UNIQUE(tenant_id, store_code)`로 가맹점 정본 속성만 보유. |\n| `tenant_settlement_rules` | **3NF 상한** | 플랫폼별 수수료·구간 로열티·쿠폰 분담을 10여 개 개체-속성-값(EAV) 또는 4NF 테이블로 분해하지 않고 버전 불변 스냅샷 `rule_spec (JSONB)`으로 고정. |\n| `raw_delivery_events` | **3NF 상한** | 상이한 배달 플랫폼 원문을 불변 감사 증거(`payload JSONB`)로 보존하며, 월별 범위 파티셔닝 제약을 위해 `PRIMARY KEY(id, business_date)` 사용. |\n| `normalized_orders` | **3NF + 보안 경계** | `tenant_id`는 `store_id` 경유 유도 가능하나 `PostgreSQL` 행 수준 보안(`Row-Level Security`) 정책을 타 테이블 조인 없이 단일 행으로 평가하기 위해 의도 유지. |\n| `ledger_entries` | **3NF + 무결성 경계** | `total_debit_krw`·`total_credit_krw`는 커밋 시점 지연 제약 트리거(`verify_ledger_entry_balance`)가 라인 합계와 교차 검증하는 회계 불변식 수단. |\n| `ledger_lines` | **3NF + 감사 스냅샷** | `account_name`을 별도 `chart_of_accounts` 마스터로 분리하지 않고 분개 시점 명칭을 불변 스냅샷으로 보존(후속 계정명 개편 시 과거 원장 오염 방지). |\n| `outbox_events` | **3NF** | 발행 단위 메시지 1건이 단일 기본키 `id`에 완전 종속. |\n| `accounting_vouchers` | **3NF** | 전표 전송 상태·외부 전표 번호·멱등키를 추적하며 `DAILY_STORE_BATCH` 합산 전표 시 합산 금액·라인 JSONB를 불변 스냅샷으로 보존. |\n| `voucher_ledger_links` | **3NF** | 일별 매장 합산 전표 1건과 복수 원장 분개 간 N:1 불변 매핑(`UNIQUE(ledger_entry_id, business_date)` + `prevent_immutable_audit_mutation`). |\n| `daily_store_settlements` | **읽기 전용 집계 투영** | 정규화된 원장 정본과 분리된 명령-조회 책임 분리(`CQRS`) 읽기 전용 일별 집계 테이블(대시보드 조회 성능용 의도적 파생 테이블). |\n| `reconciliation_runs` | **3NF** | 3자 대사 실행 시점의 불변 감사 스냅샷 기록. |\n| `refresh_tokens` | **3NF** | `family_id` 회전·재사용 이력을 단일 테이블로 유지(`token_families` 별도 분해 배제). |\n| `tenant_webhook_secrets` | **3NF** | 고객사·플랫폼별 서명 키 이력을 단일 테이블 + 활성 키 부분 고유 인덱스(`WHERE active = TRUE`)로 관리. |\n| `accounting_periods` | **3NF** | 회계 기간 마감·재개방 변경 이력을 단일 불변 감사 원장으로 기록. |\n| `external_reconciliation_diffs` | **3NF** | 2계층 외부 정본 대사 실행 시점의 누락·초과·차액 집계와 상세 JSONB를 불변 감사 스냅샷으로 보존. |\n| `security_audit_logs` | **3NF** | 개인정보 안전성 확보조치 제5·8조 준수용 불변 접속·권한변경·다운로드 감사 기록(`FORCE RLS` + `prevent_immutable_audit_mutation`). |\n| `order_refund_events` | **3NF** | 부분 환불 발생 시점의 상품/배달비 환불액을 원장 테이블과 독립된 불변 원천으로 기록(`V12`, `FORCE RLS`, 3자 대사 자기참조 제거). |\n\n### 3.3 무엇으로 확인하는가 (Verify)\n- `Flyway` `V1~V9` 마이그레이션 → `Spring Data JPA` `ddl-auto=validate` → 실제 `PostgreSQL 18` 기반 `jOOQ` 코드 생성 일치 확인.\n- `M1FoundationIntegrationTest`~`M4ReconciliationAndQueryOptimizationTest` 및 `ArchitectureBoundaryTest`(`ArchUnit` 23개 규칙)로 행 수준 보안 격리·지연 대차 균형 제약·파티션 프루닝(`EXPLAIN ANALYZE`)·`DDD + JPA + jOOQ` 경계를 자동 검증.\n\n### 3.4 경계 및 대가 (Limit & Trade-off)\n- **의도적 반정규화 4곳의 동기화 책임**: `tenant_id` 중복(`Row-Level Security` 단일 행 평가), `ledger_entries.total_*_krw`(지연 트리거 교차 검증), `ledger_lines.account_name`(불변 감사 스냅샷), `daily_store_settlements`(읽기 집계 투영)는 각각 데이터베이스 트리거·트랜잭션 내 원자적 업서트·불변성 정책으로 정합성을 관리하며, 그 외 일반 마스터/트랜잭션 테이블에는 반정규화를 허용하지 않습니다.\n- **배달 플랫폼 코드 테이블 미분리**: `platform_code`는 코드 문자열로 유지하며, 향후 플랫폼별 정산 메타데이터(정산 주기, 세금계산서 발행 주체 등)가 독립적으로 관리되어야 할 시점에만 별도 마스터 테이블 도입을 검토합니다.\n\n## 4. 전체 아키텍처 검증 기준 (Verify · 9계층 테스트 피라미드)\n- **L1 단위 + 속성 기반(`QuickTheories`)**: `DomainModelInvariantTest`·`SettlementCalculationEngine*Test` + `SettlementPropertyBasedTest` 5개 속성 × 500회(총 `2,500`건 자동 축소 검증)\n- **L2 아키텍처 피트니스(`ArchUnit`)**: 23개 경계 규칙 자동 검증 통과 (공유 커널 무외부의존, 도메인 모델 무영속성, 응용 서비스 원시 `DSLContext`·`JdbcTemplate`·`EntityManager` 차단, `LedgerPostingRepository` 순수 `JPA` 쓰기, 저장소 `JdbcTemplate` 차단, `OpenFeature` 영속성 격리, 엔티티·도메인 캡슐화 및 `private` 필드 강제, `JPA` 연관관계 `FetchType.LAZY` 강제 포함)\n- **L3 초고속 HTTP 슬라이스(`MockMvc`)**: `WebMvcSliceTest` (컨테이너 없이 `RFC 9110/9111/8288/9457` 헤더·쿠키·`ETag 304` 검증)\n- **L4 계약 스냅샷(`OpenAPI 3`)**: `OpenApiContractSnapshotTest` (`contracts/openapi/settlebook-v1.openapi.json` 16개 경로·25개 스키마 회귀 차단)\n- **L5 통합 + 동시성(`Testcontainers PostgreSQL 18` + `Pub/Sub Emulator`)**: `M1~M4` + `ConcurrencyStressIntegrationTest` 9건 + `AccountingErpSimulatorTests` 20스레드 CAS 포함 멀티스레드 동시성 11종 통과\n- **L6 종단 간(`HTTPS`)**: 실운영 `https://settlebook.8-232-76-212.sslip.io` 7단계 검증 통과\n- **L7 비기능·보안·비용**: `gitleaks`(0건), `Trivy`(이미지 3종·IaC 25대상 `HIGH/CRITICAL 0건`), `k6` 실운영 `HTTPS`(`335` 요청, `100%`, `p(95) 27.51 ms`), 오프라인·`Infracost` `$10` 실부담 비용 게이트(`.github/workflows/cost.yml`) + `GCP` 실부담 `15,000 KRW` 예산 경보\n- **L8 변이 테스트(`PIT / Pitest 1.19.0`)**: 핵심 금융·도메인 모델 `316`개 변이 중 **`288`개 사멸 (`91%`, 하한 `80%`, 변이 대상 줄 커버리지 `98%`)** — 기계 생성 리포트: [docs/reports/VERIFICATION_REPORT.md](../reports/VERIFICATION_REPORT.md)\n- **L9 커버리지 게이트(`JaCoCo 0.8.16`)**: 전체 줄 **`86.41%`**(하한 `80%`), `kernel` `100%`/`100%`, `settlement.engine` `98.4%`/`92.7%`, `settlement.rule` `98.2%`/`93.2%` 통과\n\n## 5. 전체 경계 및 대가 (Limit & Trade-off)\n- 실제 상용 배달사·회계사의 비공개 가맹점 인증 정보가 없으므로 독립 컨테이너(`external-simulator`)로 상이한 전문·장애 패턴(`HTTP 503`/`429`/타임아웃)을 재현하고, 포트·어댑터 인터페이스로 추후 실제 파트너 교체 가능성을 보장합니다.\n- `spring-cloud-gcp-dependencies:9.0.0`과 `Spring Boot 4.2.0` 간 `opentelemetry-api` 버전 충돌을 방지하기 위해 `io.opentelemetry:opentelemetry-bom:1.68.0`을 명시적으로 고정했습니다."
    },
    {
      "id": "pillar-adr-0002",
      "badge": "ADR-0002 · PG 18 소거 실측",
      "title": "PostgreSQL 18 월별 범위 파티셔닝·복합 인덱스·키셋 5단계 실측",
      "summary": "24만 행 대칭 LOGGED 원장에서 복합 인덱스(4.8배)·키셋(87~142배)·파티션 프루닝 기여도를 분리 검증한 기록.",
      "path": "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
      "markdown": "# ADR-0002: `PostgreSQL 18` 월별 범위 파티셔닝 · 복합 인덱스 · 키셋 페이지네이션 실측 기록\n\n<\!-- [왜] 비파티션 깊은 OFFSET 원장 조회의 힙 스캔·정렬 비용 문제를 해결한 구조를 기록하고, 5단계 단일 변인 소거(ablation)·반복 실측으로 복합 인덱스·키셋 탐색·파티셔닝의 개별 기여도와 한계를 투명하게 분리 공개한다. -->\n<\!-- [동작] 24만 행 대칭 LOGGED 합성 원장에 대해 S0(비파티션·무인덱스·OFFSET)부터 S4(파티션·복합인덱스·키셋·행 수준 보안)까지 각 3회 워밍업 + 15회 반복 EXPLAIN (ANALYZE, BUFFERS) 실측치와 과거 단발 이력을 기록한다. -->\n<\!-- [확인] M4ReconciliationAndQueryOptimizationTest 실행 및 JUnit XML 로그로 11개 파티션 프루닝, 단계별 공유 버퍼 절감, 중앙값 실행 시간 단축을 검증한다. -->\n<\!-- [한계] 로컬 단일 Testcontainers PostgreSQL 18 핫 캐시 환경 실측치이며, S3·S4는 운영과 동일하게 행 수준 보안(RLS)을 활성화해 비RLS 기준선(S0~S2) 대비 보수적 조건에서 측정했다. -->\n\n- **상태**: 5단계 변인 분리·반복 실측 완료 (`Verified`, 2026-12-19 대칭 `LOGGED` 워밍업 3회 + 15회 반복 소거 실험 반영)\n- **일자**: 2026-12-13 (개정 2026-12-19)\n- **현행 런타임 판본**: `PostgreSQL 18` (`docker-compose.yml` · `TestcontainersConfiguration.java` `postgres:18-alpine`, 원시 테스트 로그 기준 `PostgreSQL 18.7`, 운영 `Cloud SQL PostgreSQL 18`)\n- **재현 테스트**: [M4ReconciliationAndQueryOptimizationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/M4ReconciliationAndQueryOptimizationTest.java)\n- **커밋된 원시 실행 로그**: [TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml](../reports/raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml)\n\n## 1. 문제와 배경 (Why)\n다점포 배달 원장(`ledger_entries`, `ledger_lines`)이 수십만~수천만 행으로 누적될 때, 단일 비파티션 테이블에서 복합 인덱스 없이 깊은 `OFFSET` 페이지네이션으로 월별 원장을 조회하면 전체 테이블 스캔과 메모리 정렬·앞부분 행 버리기가 발생해 응답 시간이 선형으로 악화됩니다.\n\n## 2. 적용 구조 (How)\n1. **영업일 기준 월별 범위 파티셔닝**: `ledger_entries`, `ledger_lines`, `raw_delivery_events`를 `PARTITION BY RANGE (business_date)`로 분할해 조회 기간 외 파티션을 실행 계획 단계에서 제거(Partition Pruning)하고, 월별 인덱스 크기 상한과 `DROP TABLE` 기반 `O(1)` 보존 만료를 확보합니다.\n2. **복합 인덱스 설계**: `idx_ledger_entries_tenant_date_id (tenant_id, business_date DESC, id DESC)`로 행 수준 보안 조건(`tenant_id = current_app_tenant_id()`)과 기간 필터, 정렬 순서를 단일 인덱스 스캔으로 처리합니다.\n3. **키셋 페이지네이션(Keyset / Seek Pagination)**: `OFFSET N` 대신 `(business_date, id) < (:cursorDate, :cursorId)` 행 값 비교를 적용하고, 페이지 항목의 분개 행(`ledger_lines`)은 단일 `IN` 배치 질의로 일괄 적재해 `N+1` 질의를 원천 차단합니다.\n\n## 3. 실측 결과 (240,000건 대칭 `LOGGED` 합성 원장 · 5단계 단일 변인 소거 · 워밍업 3회 + 15회 반복)\n\n- **데이터셋**: 2026년 1월~12월 균등 분산 총 `240,000`행 (`월별 약 20,000행`), 기준선(`bench_ledger_unpartitioned`)과 운영 파티션 테이블(`ledger_entries`) 모두 대칭 `LOGGED` 테이블로 생성 후 `ANALYZE` 수행\n- **대상 질의**: 2026년 12월 기간 중 `15,000`번째 이후 20건 조회 (`EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)`, 단계별 워밍업 `3`회 폐기 후 `15`회 반복 측정)\n\n### 3.1 5단계 단일 변인 소거 실측 (`PostgreSQL 18.7` · `postgres:18-alpine`, 2026-12-19)\n\n| 단계 | 구성 (`LOGGED` 240,000행) | 중앙값 (`p50`) | `p95` | 평균 ± 표준편차 | 공유 버퍼 블록 (`Hit + Read`) | 스캔 파티션 |\n| :--- | :--- | ---: | ---: | ---: | ---: | :--- |\n| **`S0`** | 비파티션 · 복합 인덱스 없음 · `OFFSET 15000` | `26.534 ms` | `56.225 ms` | `29.490 ± 11.105 ms` | `20,674 blocks` | 비파티션 전체 힙 스캔 |\n| **`S1`** | 비파티션 · **+복합 인덱스** · `OFFSET 15000` | `5.538 ms` | `8.251 ms` | `5.548 ± 1.110 ms` | `30,260 blocks` | 비파티션 인덱스+힙 15,020건 |\n| **`S2`** | 비파티션 · +복합 인덱스 · **+키셋 탐색** | `0.039 ms` | `0.247 ms` | `0.066 ± 0.057 ms` | `46 blocks` | 비파티션 인덱스 탐색 20건 |\n| **`S3`** | **월별 `RANGE` 파티션** · +복합 인덱스 · `OFFSET 15000` · 행 수준 보안 | `10.040 ms` | `18.364 ms` | `9.996 ± 3.531 ms` | `45,426 blocks` | `ledger_entries_2026_12` 단독 |\n| **`S4`** | **월별 `RANGE` 파티션** · +복합 인덱스 · **+키셋 탐색** · 행 수준 보안 (운영) | `0.115 ms` | `0.717 ms` | `0.156 ± 0.155 ms` | `69 blocks` | `ledger_entries_2026_12` 단독 |\n\n### 3.2 기법별 단일 변인 기여도 분해\n\n| 분리 비교 | 분리된 변수 | 중앙값 실행 시간 변화 | 공유 버퍼 블록 변화 | 해석 |\n| :--- | :--- | :--- | :--- | :--- |\n| **`S0 → S1`** | 복합 인덱스 단독 | `26.534 → 5.538 ms` (**`4.8배`** 단축) | `20,674 → 30,260` (`+46.4%`) | 전체 힙 스캔·정렬을 제거해 실행 시간은 단축되나, `OFFSET 15000`이 무작위 `UUID` 15,020건을 힙에서 개별 조회하므로 공유 버퍼 히트 횟수는 오히려 증가 |\n| **`S1 → S2`** | 키셋 탐색 단독 (비파티션) | `5.538 → 0.039 ms` (**`142.0배`** 단축) | `30,260 → 46` (**`-99.85%`**) | 깊은 `OFFSET` 스킵 비용을 제거하는 **지연·버퍼 절감의 지배적 요인** |\n| **`S3 → S4`** | 키셋 탐색 단독 (파티션+행 수준 보안) | `10.040 → 0.115 ms` (**`87.3배`** 단축) | `45,426 → 69` (**`-99.85%`**) | 파티션+행 수준 보안 환경에서도 키셋 탐색이 버퍼 `99.85%`와 지연을 압도적으로 절감 |\n| **`S2 → S4`** | 월별 파티션 프루닝 + 행 수준 보안 | `0.039 → 0.115 ms` (`+0.076 ms`) | `46 → 69` (`+23 blocks`) | 24만 행 핫 캐시에서는 행 수준 보안 평가·파티션 라우팅 오버헤드로 단일 페이지 지연은 비RLS 비파티션보다 약간 높음. 파티셔닝의 주효과는 11/12 파티션 프루닝, 월별 인덱스 크기 상한, `DROP TABLE` 기반 `O(1)` 보존 만료 |\n| **`S0 → S4`** | 전체 결합 적용 | `26.534 → 0.115 ms` (**`230.7배`** 단축) | `20,674 → 69` (**`299.6배` · `-99.67%`**) | 복합 인덱스(`4.8배`) + 키셋 탐색(`87~142배`) + 파티션 프루닝(11/12 제외)의 결합 결과 |\n\n### 3.3 과거 단발(`N=1` · `UNLOGGED` 기준선) 측정 이력 보존\n\n| 측정 일자 · 판본 | 기준선 (`UNLOGGED` · 비파티션 · 무인덱스 · `OFFSET 15000`) | 결합 적용 (`S4` 상당) | 비고 |\n| :--- | :--- | :--- | :--- |\n| `2026-12-15` · `PostgreSQL 18.7` | `24.723 ms` · `20,674 blocks` | `0.145 ms` · `69 blocks` (`170.5배`) | 3중 교란 단발(`N=1`), 위 3.1 5단계 소거 실측으로 대체 |\n| `2026-12-13` · `PostgreSQL 17.12` | `34.182 ms` · `20,788 blocks` | `0.230 ms` · `69 blocks` (`148.6배`) | 최초 M4 판본 상향 전 단발 기록 |\n\n## 4. 경계 및 대가 (Limit & Trade-off)\n- **핫 캐시 및 행 수준 보안 비대칭 경계**: 본 실측은 로컬 단일 `Testcontainers PostgreSQL 18` 핫 캐시(메모리 적중) 기준입니다. 또한 `S0~S2`는 비RLS `LOGGED` 테이블이고 `S3~S4`는 운영과 동일한 행 수준 보안(`current_app_tenant_id()`)이 활성화된 `ledger_entries`이므로 `S3·S4` 수치는 보수적으로 측정되었습니다. 수천만 행 규모의 콜드 디스크(캐시 초과) 환경에서 파티션별 인덱스 적재 이점은 별도 대규모 디스크 벤치마크로 검증해야 합니다.\n- 키셋 페이지네이션은 임의 페이지 번호 직접 점프(`100페이지로 이동`)를 지원하지 않고 이전/다음 커서 탐색에 최적화됩니다.\n- 파티션 테이블의 기본 키·고유 제약에는 파티션 키(`business_date`)가 반드시 포함되어야 하며, 신규 월 진입 전 `ensure_monthly_partitions(DATE)`로 다음 월 파티션을 사전 생성해야 합니다."
    },
    {
      "id": "pillar-adr-0004",
      "badge": "ADR-0004 · 2계층 대사",
      "title": "2계층 외부 정본 3자 대사 및 회계기간 이중 승인 아키텍처",
      "summary": "내부 1계층 대사의 맹점(R1~R3)을 외부 정본 2계층 차집합 대사와 Read-Before-Retry로 해결한 설계 기록.",
      "path": "docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
      "markdown": "# ADR-0004: 2계층 외부 정본 3자 대사 및 비코드 장애 방어 아키텍처 (다음 마일스톤 M5)\n\n- **상태**: 적용 완료 (`Accepted & Implemented` · `V6` 마이그레이션 및 1인 운영자 즉시 실행 + 불변 감사 기본 모드 반영)\n- **일자**: 2026-12-17 (구현 완료: 2026-12-20)\n- **관련 코드**:\n  - [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java)\n  - [ReconciliationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java)\n  - [ReconciliationSnapshot.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/domain/ReconciliationSnapshot.java)\n  - [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java)\n  - [V6__accounting_period_close_and_external_recon_diffs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V6__accounting_period_close_and_external_recon_diffs.sql)\n  - [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java)\n\n---\n\n## 1. 왜 필요한가 (Why · 코드 외 3자 대사 장애 포인트)\n\n현재 Settlebook의 3자 대사는 내부 PostgreSQL 테이블 3곳(`normalized_orders`, `ledger_entries`, `accounting_vouchers`)의 합계를 `REPEATABLE READ` 스냅샷으로 비교합니다. 이 구조는 애플리케이션 내부 파이프라인 일관성은 검증하지만, 실제 운영에서 발생하는 다음 5가지 비코드(Non-Code) 장애를 막지 못합니다.\n\n1. **자기 장부 비교 착시 (Self-Referential Reconciliation)**\n   - 배달 플랫폼이 웹훅 발송 자체를 누락하거나 서명 비밀 키 만료(`401`)·네트워크 차단으로 수신 경계에서 탈락하면 3개 내부 테이블 모두에서 주문이 빠져, 실제 매출이 누락됐는데도 `MATCHED (차액 0원)`으로 판정됩니다.\n   - 외부 회계 전사적 자원 관리 시스템에서 담당자가 전송 완료(`SENT`) 전표를 수동 수정·삭제해도 Settlebook의 `accounting_vouchers.status`는 `SENT`로 남아 실제 회계 장부와 어긋난 상태를 감지하지 못합니다.\n2. **합계 상쇄 착시 및 시간·마감 경계 불일치**\n   - 영업일 금액 합계(`SUM`)만 비교하면 `+10,000원` 누락과 `-10,000원` 중복이 서로 상쇄돼 차액 `0원`으로 통과합니다.\n   - 비동기 아웃박스·구독자 전송 도중(`PENDING` 체류 중) 대사를 실행하면 거짓 불일치(`MISMATCHED`) 알람이 발생하고, 배달 플랫폼의 3~7일 지연 취소(카드 매입 취소·고객 환불)나 플랫폼 기준일(`00:00`)과 가맹점 영업일 마감 시각(`04:00`) 차이는 날짜별 버킷 불일치를 일으킵니다.\n3. **불확정 타임아웃(Ambiguous Timeout)과 외부 규칙 변동(Rule Drift)**\n   - 외부 회계 전사적 자원 관리 시스템이 전표를 저장한 직후 읽기 타임아웃(`readTimeout`)으로 응답이 유실되면 Settlebook은 실패(`FAILED`)로 기록합니다. 상용 회계 시스템이 멱등 키를 불완전하게 구현한 경우 재전송 시 이중 전표가 생성됩니다.\n   - 배달 플랫폼의 수수료율·쿠폰 분담 정책 변경을 Settlebook 정산 규칙 버전(`POST /api/v1/rules`)에 늦게 반영하면 전 주문에서 단가 차액이 누적됩니다.\n4. **데이터베이스 특정 시점 복구(Point-in-Time Recovery) 이후 분산 불일치**\n   - Cloud SQL 장애로 몇 분 전 시점으로 복구하면, 그 사이 외부 회계 시스템으로 이미 전송된 전표가 Settlebook 데이터베이스에서만 사라져 외부 시스템에 유령 전표(Orphan Voucher)가 남습니다.\n5. **수동 실행 의존과 사일런트 장애(Silent Drop)**\n   - 대사 실행이 운영자의 수동 호출에 의존하므로, 주기적 자동 대사와 경보가 없으면 장기 `MISMATCHED`나 특정 매장 웹훅 유입 `0건` 급감을 놓칩니다.\n\n---\n\n## 2. 어떻게 동작하는가 (How · 2계층 대사 아키텍처와 5대 방어 장치)\n\n단일 대사로 모든 문제를 풀지 않고 **1계층(실시간 내부 파이프라인 대사)**과 **2계층(D+1 외부 정본 교차 대사)**을 분리해 아래 5개 장치를 적용합니다.\n\n### 2.1. 2계층 외부 정본 교차 대사 (External Ground-Truth Pull + Set Difference)\n- **입력 (`In`)**:\n  - 배달 플랫폼 일일 정산 확정서(정산서 조회 응용 프로그래밍 인터페이스 또는 정산 파일 어댑터 포트 `PlatformSettlementStatementPort`)\n  - 외부 회계 전사적 자원 관리 시스템의 영업일 확정 전표 조회 결과(`AccountingErpQueryPort`: `GET /erp/v1/vouchers?businessDate=...`)\n  - Settlebook 내부 정규화 주문·복식부기 원장·전표 레코드\n- **처리**:\n  - 영업일 마감 시각 + 유예 시간(예: 마감 후 2시간)에 외부 두 시스템의 확정 내역을 직접 수집(Pull)합니다.\n  - 단순 합계(`SUM`) 비교뿐 아니라 `external_order_id` 및 `idempotency_key` 기준 **집합 차집합(Set Difference)**과 수수료·쿠폰·배달비 **항목별 단가 대조**를 수행합니다.\n- **출력 (`Out`)**:\n  - 누락 주문 목록(`MISSING_IN_SETTLEBOOK`), 외부 회계 유령·삭제 전표 목록(`ORPHAN_OR_DELETED_IN_ERP`), 상쇄·단가 차액 상세(`ITEMIZED_DRIFT`)를 포함한 2계층 대사 감사 스냅샷.\n\n### 2.2. 유예 창(Grace Window) 및 불일치 원인 자동 분류 (Reason Taxonomy)\n- **처리**:\n  - 생성 후 `5분` 이내 `PENDING` 전표만 남은 경우 불일치 경보 대신 `IN_FLIGHT`(정상 비동기 전송 중)로 구분해 거짓 양성 경보 피로를 줄입니다.\n  - 실제 불일치는 아래 4개 표준 원인 코드로 자동 분류해 운영 콘솔과 경보에 즉시 노출합니다.\n    1. `PIPELINE_IN_FLIGHT`: 비동기 아웃박스·구독자 정상 전송 대기\n    2. `ERP_DISPATCH_FAILED`: 외부 회계 전표 전송 실패·사서함 격리(`FAILED` · `DEAD_LETTER`) → 전표 재전송 절차 연결\n    3. `EXTERNAL_PLATFORM_DRIFT`: 외부 플랫폼 정산서와 주문 누락 또는 수수료·쿠폰 규칙 단가 차이 → 정산 규칙 점검·조정 분개 초안 연결\n    4. `ERP_LEDGER_DIVERGENCE`: 외부 회계 시스템 수동 수정·삭제 또는 시점 복구 유령 전표 → 회계 담당자 확인·역분개/조정 절차 연결\n\n### 2.3. 조회 후 재전송(Read-Before-Retry) 프로토콜\n- **처리**:\n  - 타임아웃·네트워크 단절 등 불확정 실패 전표를 재전송하기 전, 외부 회계 시스템 조회 포트(`GET /erp/v1/vouchers?idempotencyKey=...`)로 선행 존재 여부를 확인합니다.\n  - 이미 외부에 생성되어 있으면 중복 `POST` 없이 `externalVoucherNo`를 동기화해 `SENT`로 수렴시키고, 미존재가 확인된 경우에만 멱등 `POST` 재전송을 수행합니다.\n\n### 2.4. 회계 기간 마감 잠금(Accounting Period Close) 및 단독 운영자 수동 보정 (`SOLO_SELF_APPROVED` 기본 · `DUAL_APPROVED` 플래그 확장)\n- **처리**:\n  - 고객사별 마감 기준 영업일 불변 감사 로그 테이블(`accounting_periods`, `UPDATE`/`DELETE` 금지 트리거 + 행 수준 보안)을 도입했습니다.\n  - 이미 마감된 영업일로 유입된 완료 주문 및 수동 보정은 `409 Conflict`로 차단하며, 마감 영업일의 지연 취소(`ORDER_CANCELLED`)는 과거 마감 영업일 집계를 흔들지 않고 **마감 다음 개방 영업일(`closed_through_date + 1`)의 `REVERSAL` 분개(`[LATE_CANCEL orig=...]`)**로 자동 전기합니다.\n  - 단독 운영자 환경에서 즉시 작업할 수 있도록 `OpenFeature` 플래그 `settlement_adjustment_require_dual_approval = false`를 기본값(`SOLO_SELF_APPROVED`, 필수 사유 + 불변 감사 로그)으로 두고, 다인 조직 전환 시 플래그를 활성화해 2인 승인(`DUAL_APPROVED`)으로 전환할 수 있습니다.\n\n### 2.5. 무인 자동 일일 대사 스케줄러 및 운영 경보(Service Level Objective & Alerting)\n- **처리**:\n  - 매일 영업일 마감 + 유예 시간 후 모든 활성 고객사를 대상으로 자동 3자 대사(1계층 + D+1 2계층)를 실행합니다(다중 파드 환경에서는 PostgreSQL 자문 잠금 또는 분산 작업 잠금으로 단일 실행 보장).\n  - 아래 4개 경보 지표를 Prometheus 메트릭으로 노출하고 운영 경보 규칙(Alertmanager · Slack · PagerDuty)에 연결합니다.\n    1. `settlebook.reconciliations.total{status=\"MISMATCHED\"}` 증가\n    2. `settlebook.vouchers.dead_letter.count > 0`\n    3. `settlebook.outbox.oldest_pending_age_seconds > 300`\n    4. 고객사·플랫폼별 시간대 웹훅 수신 급감(`0건` 지속 시 사일런트 드롭 경보)\n\n---\n\n## 3. 무엇으로 확인하는가 (Verify · M5 완료 판정 기준)\n\n1. **외부 정본 장애 주입 통합 테스트 (`external-simulator` + `Testcontainers PostgreSQL 18`)**:\n   - 웹훅을 고의로 미발송한 주문(플랫폼 정산서에만 존재)을 2계층 대사가 `MISSING_IN_SETTLEBOOK`으로 100% 탐지한다.\n   - 전송 완료(`SENT`) 후 외부 시뮬레이터에서 임의 삭제·수정한 전표를 `ERP_LEDGER_DIVERGENCE`로 100% 탐지한다.\n   - `+10,000원` 누락과 `-10,000원` 중복으로 합계 차액이 `0원`인 상쇄 케이스를 주문·전표 집합 차집합으로 검출한다.\n2. **불확정 타임아웃 수렴 테스트**:\n   - 외부 시뮬레이터에 `저장 성공 후 지연 타임아웃` 카오스 모드를 추가해, `조회 후 재전송`이 외부 회계 시스템에 중복 전표를 0건 만들며 `SENT`로 수렴함을 검증한다.\n3. **마감 잠금·자동 대사·계약·프론트엔드 회귀 검증**:\n   - 마감된 영업일 지연 취소가 개방 영업일 역분개로 전기되어 과거 마감 스냅샷이 불변임을 검증한다.\n   - `OpenAPI 3.1.0` 계약 스냅샷, ArchUnit 경계 규칙, Vitest 및 Playwright 종단 간 회귀 시나리오(`IN_FLIGHT` · 원인 코드 배지 · 차집합 상세 화면)를 모두 통과한다.\n\n---\n\n## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)\n\n- **적용 경계**:\n  - 실시간 웹훅 경로만으로 외부 플랫폼의 미발송을 즉시 탐지하는 것은 원리적으로 불가능하므로, 실시간 1계층 대사는 내부 파이프라인 일관성 확인에 집중하고 실제 금전 확정은 D+1 2계층 외부 정본 대사가 담당합니다.\n  - 상용 배달 플랫폼·회계 시스템별 정산 파일·인증 규격 차이는 `PlatformSettlementStatementPort`, `AccountingErpQueryPort` 어댑터 경계 뒤에 격리하며, M5에서는 `external-simulator` 기준 참조 어댑터와 표준 계약을 먼저 완성합니다.\n- **대가·운영 고려사항**:\n  - 영업일 주문 건수가 수십만 건 이상일 때 전체 집합 차집합은 메모리 사용량이 커질 수 있으므로, 고객사·영업일 단위 청크 비교 또는 정렬 스트리밍 비교로 상한을 제한해야 합니다.\n  - `idempotencyKey` 단건 조회를 제공하지 않는 외부 회계 시스템 어댑터는 `(businessDate, totalAmountKrw, description)` 복합 조회 + 수동 확인 워크플로로 폴백합니다.\n\n---\n\n## 5. M5 단계별 구현 로드맵\n\n1. **스키마·도메인(`V6` 마이그레이션)**: `accounting_periods`(회계 기간 마감), `external_reconciliation_diffs`(주문·전표 단위 차집합 감사), 대사 상태 `IN_FLIGHT` 및 원인 코드 컬럼 확장\n2. **외부 시뮬레이터 확장 (`external-simulator`)**: D+1 플랫폼 정산 확정서 조회 엔드포인트, 외부 회계 전표 조회(`GET /erp/v1/vouchers?idempotencyKey=...` 및 `?businessDate=...`), 카오스 모드(웹훅 미발송·저장 후 타임아웃·전표 수동 삭제) 추가\n3. **백엔드 포트·서비스 (`settlebook-api`)**: `PlatformSettlementStatementPort`, `AccountingErpQueryPort`, `Read-Before-Retry` 전표 복구, 2계층 대사 엔진·원인 분류, 회계 기간 마감 가드, 무인 자동 일일 대사 스케줄러 및 Prometheus 경보 메트릭\n4. **계약·프론트엔드·운영 문서**: `contracts/openapi/settlebook-v1.openapi.json` 동기화, 대사 화면 원인 분류·차집합 목록·회계 기간 마감 제어 UI, `docs/runbooks/` 불일치 원인별 대응 절차서 갱신"
    },
    {
      "id": "pillar-adr-0008",
      "badge": "ADR-0008 · DDD-1 · React F1",
      "title": "백엔드 DDD-1 4계층 및 프론트엔드 Bulletproof React F1 구조",
      "summary": "백엔드 api/application/domain/infra 4계층, ArchUnit 49규칙, 프론트엔드 features/{components,hooks,model} 경계 결정.",
      "path": "docs/adr/0008-ddd-and-bulletproof-react-structure.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0008-ddd-and-bulletproof-react-structure.md",
      "markdown": "# ADR-0008: 백엔드 DDD-1 4계층(`api / application / domain / infra`) 및 프론트엔드 Bulletproof React F1 구조 표준\n\n- **상태**: 채택 (`Accepted`)\n- **일자**: 2026-12-24\n- **관련 문서**:\n  - [ADR-0005: 모듈러 모놀리스 4컨텍스트 및 실험 경계](0005-modular-monolith-and-experimentation-boundaries.md)\n  - [ADR-0006: 코드 복잡도·인지 부하 상한 기준 및 정적 게이트](0006-code-complexity-and-cognitive-load-standards.md)\n  - [통합 레퍼런스 허브 (`references/README.md`)](../../references/README.md)\n- **기계적 경계 검증**:\n  - 백엔드: [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) (ArchUnit 규칙 1~54, 균일 DDD-1 계층·순수성·소스 임포트·생성자 상한·응용→API 역의존 차단 규칙 46~54), [ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java) (8규칙)\n  - 프론트엔드: [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) (19규칙), [eslint.config.mjs](../../frontend/eslint.config.mjs)\n\n---\n\n## 1. 왜 필요한가 (Why · 문제와 배경)\n\n1. **백엔드 평탄 패키지와 DDD 계층 불일치 해소**:\n   - 기존 `com.settlebook.api.*` 하위에서 `settlement/`만 `api/engine/rule/service`로 나뉘어 있었고, `experiment`(29개), `security`(21개), `feature`(18개), `analytics`(17개), `ingestion`(17개), `caching`(13개), `reconciliation`(13개), `voucher`(11개), `admin`(10개), `order`(10개), `outbox`(10개)는 컨트롤러·서비스·도메인 모델·영속성 어댑터가 한 폴더에 평탄하게 혼재되어 탐색 부하가 컸다.\n   - 단순 Spring MVC 3계층(`controller/service/repository/dto`)은 Domain-Driven Design (도메인 주도 설계)의 의존성 역전 원칙과 충돌하므로, 핵심 정산 도메인의 순수 모델과 인프라 어댑터를 명확히 구분하는 DDD 표준 4계층(`api / application / domain / infra`)이 필요하다.\n2. **프론트엔드 평탄 `src/components/` 구조 해소**:\n   - 기존 `frontend/src/components/` 루트에 15개 파일이 평탄하게 놓여 있었고, `components/analytics`(17개), `components/admin`(15개), `components/reconciliation`(10개) 등 15개 도메인 폴더에 UI 컴포넌트(`.tsx`), 커스텀 훅(`use-*.ts`), 순수 모델(`*-catalog.ts`, `*-helpers.ts`)이 한 층에 섞여 있었다.\n   - 또한 `src/lib/overview-aggregates.ts`가 `src/components/overview/*`를 역참조하고 `src/components/shell/toast-stack.tsx`가 `auth-provider.tsx`를 역참조하는 계층 역전이 존재했다.\n\n---\n\n## 2. 어떻게 동작하는가 (How · 채택 구조 및 의존성 방향)\n\n### 2-1. 백엔드: 전 모듈 균일 DDD-1 4계층(`api / application / domain / infra`) 강제\n\n파일 수가 적은 지원·일반 하위 도메인(`maintenance`, `audit`, `accounting`, `analytics`, `experiment`, `external-simulator/chaos`)이라 하더라도 예외 없이 동일한 DDD 4계층을 적용해 향후 기능 확장 시 구조 재편 비용을 없앤다.\n\n- **`api/`**: HTTP 표현 경계(`@RestController`, HTTP 요청·응답 어댑터). `application/`과 `domain/`만 참조하며 `infra/` 직접 호출 금지. HTTP 진입점이 없는 내부·배경 모듈(`audit`, `caching`, `outbox`, `tenancy`)만 제외한다.\n- **`application/`**: 유스케이스 응용 서비스(`@Service`), 트랜잭션 조율, CQRS 읽기 모델(`*Views`, `*Criteria`), 정책 조정자. 19개 비즈니스 모듈(`settlebook-api` 16개 + `external-simulator` 3개) 모두 필수 구비.\n- **`domain/`**: 순수 도메인 모델·계산 엔진·전략 규칙·값 객체·아웃바운드 포트 인터페이스. 19개 비즈니스 모듈 모두 필수 구비하며 외부 `api`/`application`/`infra` 및 Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 `0`건.\n- **`infra/`**: 영속성 어댑터(jOOQ/JPA 리포지토리), 외부 HTTP·ERP·Valkey·CDN·Pub/Sub 어댑터, 서블릿 필터·암호화·설정(`security/infra/{filter,crypto,config,jwt}`), `tenancy/infra`, `analytics/infra/persistence`, `audit/infra/persistence`, 실험실 시나리오·gRPC(`experiment/infra/{persistence,scenario,grpc,http}`). 19개 비즈니스 모듈 모두 필수 구비하며 타 모듈에서의 직접 참조 전면 차단.\n- **공유 커널 이벤트(`com.settlebook.api.kernel.event`)**: 컨텍스트 간 도메인 이벤트 4종(`AccountingPeriodChangedEvent`, `OutboxFlushRequestedEvent`, `TenantOnboardedEvent`, `UserAuthenticatedEvent`)은 모두 `kernel/event/` 하위 불변 Java `record`로 통일한다.\n- **공유 영속성 엔티티(`com.settlebook.api.domain.*`) 유지 경계**: `domain/ledger`, `domain/settlement`, `domain/order`, `domain/voucher`, `domain/outbox`, `domain/tenant`, `domain/auth`는 정산 핵심 컨텍스트 내 다수 모듈이 단일 데이터베이스 ACID 트랜잭션에서 공유하므로 최상위 공유 `domain/`에 유지하고, 단일 바운디드 컨텍스트 전용 엔티티인 `analytics`와 `audit`은 각 모듈의 `infra/persistence/`로 격리한다.\n\n```text\napi (Presentation) ──▶ application (Use Case / CQRS Views) ──▶ domain (Pure Model / Ports)\n                                      │                                  ▲\n                                      ▼                                  │ (Implements / Uses)\n                               infra (jOOQ / ERP / Valkey / gRPC / Filters)\n```\n\n### 2-2. 프론트엔드: Bulletproof React F1 + 얇은 Next.js 16 App Router\n\n- **`src/app/`**: Next.js 16 App Router 라우트 파일(`page.tsx`, `layout.tsx`, `route.ts`)과 앱 전역 조립 셸(`src/app/_components/console-shell.tsx`)을 둔다. 모든 `src/app/**/page.tsx`는 100줄 이하 얇은 진입점으로 유지하고, 각 기능은 공개 배럴 `@/features/<domain>`을 통해서만 임포트한다.\n- **`src/features/<domain>/`**: 15개 도메인 기능(`admin`, `analytics`, `auth`, `caching-lab`, `concurrency-lab`, `labs`, `ledgers`, `orders`, `overview`, `reconciliation`, `rules`, `security`, `simulator`, `tenants`, `vouchers`)은 파일 수와 무관하게 모두 `components/`·`model/`·`index.ts`를 필수 구비한다(상태·부수효과가 있는 14개 기능은 `hooks/` 포함).\n  - `components/`: `.tsx` React UI 컴포넌트 전용 (`*Console` 최상위 콘솔 포함)\n  - `hooks/`: `use-*.ts` 커스텀 훅 전용\n  - `model/`: 순수 TypeScript 도메인 로직·정책·카탈로그·뷰 매퍼·화면별 `context-guide.ts` 전용 (`auth-policy.ts`, `totp-policy.ts`, `public-portal-view.ts`, `overview-aggregates.ts`, `sample-size.ts`, `web-vitals.ts` 포함)\n  - `index.ts`: Bulletproof React Public API 배럴 (외부 모듈은 내부 세그먼트 직접 임포트 금지, 최소 공개 표면만 노출)\n- **`src/components/`**: 앱 전역 재사용 프레젠테이션 셸·프로바이더·공통 UI만 3개 하위 폴더로 정리(`layout/`, `providers/`, `common/`). 루트에 평탄 파일 `0`건.\n- **`src/components/**`, `src/hooks/`, `src/lib/`, `src/api/`**: 공용 기반 계층으로 `src/features/` 및 `src/app/` 역참조 `0`건 강제 (`ConsoleShell`은 `src/app/_components/`로, `TenantSwitcher`는 `src/features/auth/components/`로, `useStableAccessToken`은 `src/hooks/`로 귀속).\n\n### 2-3. 왜 파일 수가 적은 모듈에도 예외 없이 균일 계층을 강제하는가 (빌드·정적 분석·장애 대응 근거)\n\n소규모 모듈에서 `domain/`이나 `application/`, 프론트엔드 `model/`을 생략하면 단기 파일 수는 줄지만, 아래 세 축의 자동화·운영 이점을 잃는다. 따라서 하위 도메인별 차등은 **폴더 생략이 아니라 `domain/` 내부 모델 복잡도**(핵심 도메인은 풍부한 계산 엔진·불변식, 지원·일반 도메인은 간결한 순수 정책·아웃바운드 포트)로만 조절하고, 외부 계층 구조는 전 모듈에 100% 균일하게 고정한다.\n\n1. **빌드 경로·컴파일 경계·선택 실행 (Build Path, Compilation Boundary & Granular Scoping)**\n   - 전 모듈이 동일한 `*/api/`, `*/application/`, `*/domain/`, `*/infra/` 경로를 가지면 Gradle 멀티 프로젝트 승격·컴파일 회피(Compile Avoidance)·소스셋 분리, Bazel 패키지 단위 가시성(`visibility`) 및 `glob()` 경계, `JaCoCo`·`PITest`·`Checkstyle`·`ESLint` 경로 필터를 모듈별 예외 목록(Allowlist) 없이 일괄 적용할 수 있다.\n   - 소규모 모듈(`maintenance`, `audit`, `chaos`, `tenants`)이 성장해 독립 서브모듈이나 별도 서비스로 분리될 때도 패키지 경로·임포트·빌드 스크립트 대량 재작성을 피할 수 있다.\n2. **정적 분석·자동 아키텍처 적합도 함수 (Static Analysis & Evolutionary Architecture Fitness Functions)**\n   - ArchUnit 패키지 와일드카드(`com.settlebook.api.*.domain..`, `..infra..`), Semgrep 경로 범위 규칙(`paths: include/exclude`), CodeQL 경로 기반 시맨틱 쿼리, ESLint `no-restricted-imports`, GitHub `CODEOWNERS` 경로 소유권 매핑이 예외 분기 없이 단일 전역 규칙으로 동작한다.\n   - *Software Engineering at Google*(\"Style Guides and Rules\", \"Static Analysis\")는 코드베이스 전체의 균일성(Uniformity)이 정적 분석기·자동 포매터·대규모 기계적 변경(Large-Scale Changes)이 예외 없이 확장되기 위한 선행 조건임을 명시한다.\n   - *Building Evolutionary Architectures*의 아키텍처 적합도 함수(Architectural Fitness Function) 원칙에 따라, 소규모 모듈에 계층 예외를 허용하면 경계 드리프트(Architecture Drift)의 우회 통로가 생기므로 ArchUnit 규칙 53·시뮬레이터 8규칙·프론트엔드 규칙 19로 전 모듈 균일 구조를 빌드 시점에 자동 강제한다.\n3. **장애 대응·스택트레이스 즉시 격리·인지 부하 절감 (Incident Response, Stack-Trace Triage & Cognitive Load)**\n   - 심각도 `SEV-1`/`SEV-2` 장애 대응 중 스택트레이스의 패키지 경로만으로 장애 발생 계층을 즉시 분리 판정할 수 있다: `*.api.*`(HTTP 요청 검증·역직렬화·권한 경계), `*.application.*`(트랜잭션 경계·유스케이스 오케스트레이션), `*.domain.*`(순수 업무 불변식·정산 규칙 위반), `*.infra.*`(PostgreSQL/jOOQ·외부 ERP·Valkey·네트워크 입출력 장애).\n   - Google Site Reliability Engineering Book(Ch. 9 *Simplicity*, Ch. 12 *Effective Troubleshooting*, Ch. 14 *Managing Incidents*)과 *Software Engineering at Google*이 근거로 제시하듯, 모듈 간 구조적 동질성(Uniformity/Homogeneity)은 온콜 담당자가 낯선 모듈에 진입할 때의 인지 부하(Cognitive Load)를 낮추고 영향 반경(Blast Radius) 격리를 가속해 평균 완화 시간(Mean Time to Mitigate)을 줄인다.\n\n---\n\n## 3. 무엇으로 확인하는가 (Verify · 기계적 경계 게이트)\n\n1. **백엔드 ArchUnit 규칙 46~54 ([ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)) 및 시뮬레이터 ArchUnit 8규칙 ([ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java))**:\n   - 규칙 46 (`moduleDomainLayersMustStayPureAndEnforceDependencyInversion`): 모든 모듈 내부 `com.settlebook.api.*.domain..`은 `api`/`application`/`infra`, 공유 `domain`, Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 0건.\n   - 규칙 47 (`crossModuleInfrastructureAdaptersMustRemainEncapsulated`): `config` 조립 루트를 제외한 어떤 모듈도 타 모듈의 `..infra..` 직접 참조 금지.\n   - 규칙 48 (`apiAndInfraLayersMustNotDependDirectlyOnEachOther`): `..api..`는 `..infra..` 직접 호출 금지.\n   - 규칙 49 (`infraAdaptersMustNotDependOnPresentationApiLayer`): `..infra..`는 `..api..` 역참조 금지.\n   - 규칙 50 (`moduleApplicationLayersMustNotDependOnTransportServletCryptoOrSdkInfra`): `..application..`은 서블릿(`jakarta.servlet`), `RestClient`, Pub/Sub, `javax.crypto`, Caffeine, `FeatureProvider`, `JwtEncoder` 직접 의존 금지.\n   - 규칙 51 (`sourceImportsMustRespectCrossModuleInfraAndDomainBoundaries`): `src/main/java` 소스 임포트 전수 스캔으로 컴파일 타임 상수 인라이닝을 통한 타 모듈 `infra` 참조 우회 차단.\n   - 규칙 52 (`springServiceAndControllerConstructorsMustStayBounded`): 모든 `@Service`·`@RestController` 생성자 파라미터 8개 이하 강제.\n   - 규칙 53 (`everyBusinessModuleMustDeclareUniformDddLayersWithZeroFlatClasses`): 파일 수와 무관하게 `settlebook-api` 모든 비즈니스 모듈(16개)에 `application/`·`domain/`·`infra/` 필수 존재 및 루트 평탄 `.java` 파일 0건 강제. `external-simulator` 3개 모듈(`chaos`/`delivery`/`erp`) 역시 `api/`·`application/`·`domain/`·`infra/` 4계층 모두 필수 존재 및 `application -> api` 역의존 0건 강제.\n   - 규칙 54 (`moduleApplicationLayersMustNotDependOnApiControllers`): `com.settlebook.api.*.application..`이 `com.settlebook.api.*.api..` 컨트롤러·HTTP 계층에 역의존하는 것을 빌드 시점에 차단.\n2. **프론트엔드 아키텍처 테스트 19규칙 ([frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts)) 및 ESLint 가드레일 2B·2C·2D ([eslint.config.mjs](../../frontend/eslint.config.mjs))**:\n   - 정적·상대·동적 `import()` 전 경로에서 타 기능·`src/app`의 `@/features/<X>/(components|hooks|model)/...` 딥 임포트 0건 (`index.ts` 배럴 경유 강제).\n   - 공용 계층 전체(`components/**`, `hooks`, `lib`, `api`)에서 `@/features/*` 및 `@/app/*` 역참조 0건 (ESLint 2B + Vitest 규칙 12·13 이중 강제).\n   - 모든 `src/app/**/page.tsx` 100줄 이하 얇은 진입점 유지, 피처 간 순환 의존성 0건, 동일 `@/` 배럴 중복 임포트 0건, 소스 헤더 `src/...` 깨진 경로 참조 0건 (규칙 6·16·17·18).\n   - `src/components/` 루트 평탄 파일 0건, `src/features/*/{components,hooks,model}` 세그먼트 파일 유형 순수성 100% 검증, 및 규칙 19로 15개 전 피처의 `index.ts` + `components/` + `model/` 균일 계층 구비와 루트 평탄 파일 0건 강제.\n   - ESLint 기계적 가드레일 2B·2C·2D(`no-restricted-imports`)로 공용 계층·`src/app`·개별 피처 경계를 편집기/린트 시점에 즉시 차단.\n3. **전체 무캐시 회귀 검증**: 백엔드 `./backend/gradlew -p backend check pitest --rerun-tasks --no-build-cache`, 프론트엔드 `npm --prefix frontend run verify` 및 Playwright E2E 전체 통과.\n\n---\n\n## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)\n\n- **적용 경계**:\n  - `com.settlebook.api.domain.*` 공유 JPA 엔티티는 Settlement Core 내 단일 ACID 트랜잭션과 무순환 모듈 경계 유지를 위해 최상위 공유 `domain/`에 유지했다. 향후 개별 바운디드 컨텍스트를 물리 마이크로서비스로 분리할 때 해당 컨텍스트별 스키마·엔티티 분리로 진화한다.\n  - 프론트엔드 `src/api/`와 `src/api/types/`는 OpenAPI 3.1.0 계약 1:1 검증(`builders.contract.test.ts`, `contract.test.ts`)의 단일 정본으로 유지했다.\n- **대가**:\n  - Java 하위 패키지 분리로 인해 모듈 내부 `application -> infra` 간 호출되는 리포지토리·어댑터 타입은 `package-private` 대신 `public`으로 공개된다. 대신 ArchUnit 규칙 47이 타 모듈에서의 접근을 빌드 시점에 동일하게 차단한다.\n  - 파일 3~4개 규모의 소규모 모듈(`maintenance`, `chaos`, `tenants`)에도 `domain/`·`application/`·`model/` 폴더와 최소 1개 파일이 생성되어 초기 파일 수와 디렉터리 깊이가 소폭 증가한다. 이는 빌드·정적 분석·장애 대응의 전 모듈 균일성을 확보하기 위해 의도적으로 감수하는 트레이드오프다.\n\n---\n\n## 5. 외부 참조 구현 및 공식 근거 링크\n\n### 5-1. Domain-Driven Design (도메인 주도 설계) · Spring Boot 대표 참조 구현\n\n| 참조 사례 | 출처 링크 | 핵심 구조 및 참고 지점 |\n| :--- | :--- | :--- |\n| **Eric Evans 공식 DDD 참조 구현 (`citerus/dddsample-core`)** | https://github.com/citerus/dddsample-core | `interfaces` / `application` / `domain.model` / `infrastructure` 4계층과 도메인 중심 의존성 역전 원본 사례 |\n| **Vaughn Vernon *Implementing Domain-Driven Design* (`VaughnVernon/IDDD_Samples`)** | https://github.com/VaughnVernon/IDDD_Samples | 바운디드 컨텍스트별 최상위 격리와 `domain.model` / `application` / `port.adapter` 포트·어댑터 구조 |\n| **현대 Java · Spring Boot DDD 참조 구현 (`ddd-by-examples/library`)** | https://github.com/ddd-by-examples/library | 바운디드 컨텍스트 및 애그리거트 단위 `model`(프레임워크 무의존 순수 모델) / `application` / `infrastructure` 분리 |\n| **최범균 *도메인 주도 개발 시작하기* (`madvirus/ddd-start2`)** | https://github.com/madvirus/ddd-start2 | 국내 Spring Boot DDD 실무 표준 4계층(`ui` / `application` / `domain` / `infra`) 및 CQRS 조회·명령 분리 |\n| **Kamil Grzybek 모듈러 모놀리스 + DDD (`kgrzybek/modular-monolith-with-ddd`)** | https://github.com/kgrzybek/modular-monolith-with-ddd | 모듈별 `API` / `Application` / `Domain` / `Infrastructure` 분리 및 아키텍처 테스트 기반 경계 자동 검증 |\n| **Spring 공식 모듈러 모놀리스 (`spring-projects/spring-modulith`)** | https://github.com/spring-projects/spring-modulith | Spring Boot 공식 모듈 경계 검증 및 내부 구현 은닉 원칙 |\n| **Vlad Khononov *Learning Domain-Driven Design* (O'Reilly)** | https://www.oreilly.com/library/view/learning-domain-driven-design/9781098100124/ | Core Subdomain(풍부한 Domain Model)과 Supporting/Generic Subdomain(간결한 정책·포트)의 내부 모델 복잡도 차등 적용 기준 |\n\n### 5-2. 균일 계층의 빌드·정적 분석·장애 대응 1차 근거\n\n| 분야 | 출처 및 공식 링크 | 핵심 근거 |\n| :--- | :--- | :--- |\n| **코드베이스 균일성 · 정적 분석** | Titus Winters, Tom Manshreck, Hyrum Wright, *Software Engineering at Google* (Abseil 무료 온라인판: https://abseil.io/resources/swe-book/html — *Style Guides and Rules*, *Static Analysis*, *Build Systems and Build Philosophy*) | 코드베이스 전체의 균일성(Uniformity)과 일관된 디렉터리·명명 규약이 정적 분석기(Tricorder), 대규모 기계적 변경(Large-Scale Changes), 온콜/리뷰 인지 부하 절감의 선행 조건 |\n| **아키텍처 적합도 함수** | Neal Ford, Rebecca Parsons, Patrick Kua, *Building Evolutionary Architectures* (https://evolutionaryarchitecture.com/) | 패키지·계층 경계를 문서가 아닌 CI 자동 적합도 함수(Fitness Function)로 고정해 아키텍처 드리프트와 빅 볼 오브 머드(Big Ball of Mud) 퇴화를 차단 |\n| **바이트코드 계층·슬라이스 정적 검증** | ArchUnit 공식 사용자 가이드 (https://www.archunit.org/userguide/html/000_Index.html) | 균일한 패키지 표현식(`..api..`, `..application..`, `..domain..`, `..infra..`)과 슬라이스 규칙으로 예외 없는 계층 의존성·무순환 자동 검증 |\n| **경로 기반 정적 분석 범위 제어** | Semgrep 공식 규칙 문법 — `paths` (`include`/`exclude`) (https://semgrep.dev/docs/writing-rules/rule-syntax/) | 일관된 디렉터리 계층 경로 글롭만으로 보안·영속성 격리 정적 분석 규칙을 전 저장소에 일괄 적용 |\n| **빌드 경로·가시성·멀티 프로젝트 경계** | Gradle 공식 매뉴얼 *Multi-Project Builds* (https://docs.gradle.org/current/userguide/multi_project_builds.html) · Bazel 공식 문서 *Visibility* (https://bazel.build/concepts/visibility) | 일관된 패키지·모듈 경계가 빌드 분석 단계의 정적 가시성 검증, 컴파일 회피(Compile Avoidance), 향후 멀티 모듈/서비스 승격 비용 최소화의 기반 |\n| **장애 대응·트러블슈팅·단순성** | Google *Site Reliability Engineering* Book — Ch. 9 *Simplicity*, Ch. 12 *Effective Troubleshooting*, Ch. 14 *Managing Incidents* (https://sre.google/sre-book/table-of-contents/) | 구조적 단순성·동질성(Homogeneity)이 장애 대응 시 가설 검증과 스택트레이스·영향 반경 격리를 가속하고 온콜 인지 부하와 완화 시간을 절감 |\n| **경로 기반 코드 소유권·리뷰 게이트** | GitHub 공식 문서 *About code owners* (https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) | `CODEOWNERS`가 디렉터리 경로 패턴으로 변경 리뷰 책임을 매핑하므로 균일 계층 경로가 보안·정산 민감 계층(`domain/`, `infra/`) 보호에 직접 유리 |\n\n### 5-3. React · Next.js App Router 구조 참조 구현\n\n| 참조 사례 | 출처 링크 | 핵심 구조 및 참고 지점 |\n| :--- | :--- | :--- |\n| **Bulletproof React (`alan2207/bulletproof-react`)** | https://github.com/alan2207/bulletproof-react | `src/features/<feature>/{components,hooks,model,index.ts}` 기능 단위 격리, 단방향 의존성 및 Public API 배럴 패턴 |\n| **Next.js App Router 공식 프로젝트 구조 문서** | https://nextjs.org/docs/app/getting-started/project-structure | 얇은 `src/app/` 라우팅 계층 분리 및 `src/` 기반 `@/*` 경로 별칭 구성 |"
    },
    {
      "id": "pillar-adr-0014",
      "badge": "ADR-0014 · Pub/Sub 버퍼 · 장애 훈련",
      "title": "Google Cloud Pub/Sub 원시 웹훅 버퍼(A안) 및 3대 장애 무유실 아키텍처",
      "summary": "월 10 GiB 무료 구간($0.00/월) 엣지 원시 웹훅 Pub/Sub 선적재, 7일 보존·5회 DLT, Valkey·DB·WAS 강제 종료 0건 유실·0원 대사 실측.",
      "path": "docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
      "markdown": "# ADR-0014: Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안) 및 Valkey · Database · Web Application Server 3대 장애 무유실 아키텍처\n\n<\!-- [왜] 기존 동기 웹훅 경로(settlebook-web -> settlebook-api -> PostgreSQL)에서는 Database 또는 Web Application Server(settlebook-api)가 중단되면 즉시 HTTP 502/503을 반환해 외부 플랫폼 재시도 창을 넘는 장애 시 원시 주문 페이로드가 유실될 수 있다. 월 $0.00 예산 안에서 평상시와 장애 시 동일한 단일 내구 수신 경로가 필요하다. -->\n<\!-- [동작] ① settlebook-web 엣지 라우트(/webhooks/{platform}/events)가 DB·비밀키 없이 형식·크기만 검사하고 원문 바이트·헤더·수신 시각을 Google Cloud Pub/Sub 토픽(settlebook.webhooks.raw)에 발행 후 HTTP 202 BUFFERED 반환(Pub/Sub 장애 시 503 Retry-After: 2). ② settlebook-api가 OIDC 인증 Push(/internal/pubsub/webhooks/raw) 또는 로컬 Pull 구독으로 소비해 HMAC 검증·원장 기장·ACK/NACK/DLT(5회 실패 격리, 7일 보존) 판정을 수행한다. ③ scripts/run_outage_resilience_drills.py가 실제 Docker Valkey·PostgreSQL·API 프로세스를 강제 종료해 복구 후 0건 유실·0원 대사를 실측한다. -->\n<\!-- [확인] OutageResilienceAndPubSubRawBufferIntegrationTest, webhook-pubsub-edge.test.ts, route.test.ts, gcp_stack.tftest.hcl, scripts/test_run_outage_resilience_drills.py 및 실스택 훈련 docs/reports/outage-drills/latest.json(verdict=PASS 3/3)으로 검증한다. -->\n<\!-- [한계] 202 응답 직후 원장 반영까지 수백 ms 비동기 지연이 생기며, 엣지 수신기와 Pub/Sub이 동시 불능일 때는 D+1 외부 정본 2계층 대사(verify-external)가 최종 안전망을 담당한다. -->\n\n- **상태**: 채택 (`Accepted`)\n- **일자**: 2026-12-28 (PR `#108`, 운영 `terraform apply` 완료, 기준 태그 `infra-prod-20270101-1`)\n- **관련 문서**:\n  - [운영 장애 대응 아키텍처 및 런북 (2.5절 3대 장애 유즈케이스·시퀀스 다이어그램·실측 결과)](../runbooks/incident-response.md)\n  - [1원 오차 불허의 집합론적·정수 보존 증명 명세서](../specs/ZERO_ONE_KRW_PROOF.md)\n  - [3대 장애 실측 훈련 결과 (`latest.json`)](../reports/outage-drills/latest.json)\n\n---\n\n## 1. 왜 필요한가 (`Why`)\n\n3대 컴포넌트 장애 진단 결과 Valkey 중단 시에는 `150 ms` 타임아웃 + Fail-Open + 20초 회로 차단기로 무중단 생존했지만, **Database (`Cloud SQL PostgreSQL 18`) 또는 Web Application Server (`settlebook-api`) 사망 시에는 원시 웹훅을 영속 보관할 독립 완충 계층이 없어** 장애가 배달 플랫폼 재시도 창을 넘기면 원시 주문이 유실될 수 있었다.\n\n### 검토 대안 비교\n\n| 후보 | 동작 원리 | 월 추가 비용 | 채택 여부 및 사유 |\n| :--- | :--- | :--- | :--- |\n| **A안 (채택)** | 경량 엣지 → **항상 `Google Cloud Pub/Sub`** → `settlebook-api` 소비 (평상시=장애 시 단일 경로) | **`$0.00/월`** (월 `10 GiB` 무료 구간, 첫 24시간 보관 무료) | **채택**: 비상 분기 부식(bit-rot) 없음, 기존 `pubsub.tf` 일관 확장, 7일 보관·지수 백오프·DLT 내장 |\n| **B안 (기각)** | 경량 엣지 → `Cloud Storage` 불변 객체 + `Cloud Tasks` 큐 | `~$0.00~$0.05/월` | 기각: 건당 소형 파일 생성으로 트래픽 증가 시 Class A 쓰기 연산비 선행 증가 |\n| **C안 (기각)** | 정상 시 직통 동기 + `502/503` 감지 시에만 비상 `Pub/Sub` 우회(Spillover) | `$0.00/월` | 기각: 평상시 미실행 비상 분기가 실장애 날 때 처음 동작하는 부식 위험 + 타임스탬프 창 우회 경계 추가 필요 |\n\n---\n\n## 2. 어떻게 동작하는가 (`How`)\n\n1. **프론트엔드 엣지 수신 ([route.ts](../../frontend/src/app/webhooks/[platform]/events/route.ts), [webhook-pubsub-edge.ts](../../frontend/src/lib/webhook-pubsub-edge.ts))**:\n   - Database 연결 `0개`·HMAC 비밀키 `0개` 상태에서 요청 형식·크기만 검증하고 원시 바이트·서명 헤더·수신 시각을 봉투로 직렬화해 `settlebook.webhooks.raw` 토픽에 발행 후 `HTTP 202 BUFFERED`를 반환한다. Pub/Sub 장애 시에는 `HTTP 503 Retry-After: 2`로 거절한다.\n2. **백엔드 인증·소비·판정**:\n   - [PubSubPushAuthenticationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/PubSubPushAuthenticationFilter.java): 운영에서 Google OIDC 토큰(발급자·대상 `audience`·기대 서비스 계정 `settlebook-pubsub-push`)을 기본 차단(Fail-Closed)으로 검증한다.\n   - [PubSubWebhookPushController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/api/PubSubWebhookPushController.java) (OpenAPI 비노출) 및 [PubSubRawWebhookSubscriber.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/PubSubRawWebhookSubscriber.java) (로컬 Pull 어댑터)가 [BufferedWebhookConsumerService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/BufferedWebhookConsumerService.java)에 위임해 서명 검증(`WebhookSignatureVerifier`)·멱등 기장·`ACK`(성공/중복/영구 위조)/`NACK`(DB·일시 장애 재시도)/`DLT`(5회 초과 격리)를 결정한다.\n3. **Terraform 인프라 ([pubsub.tf](../../infra/terraform/pubsub.tf), [cloudrun.tf](../../infra/terraform/cloudrun.tf), [iam_wif.tf](../../infra/terraform/iam_wif.tf))**:\n   - `settlebook.webhooks.raw` 토픽, `settlebook.webhooks.raw.dlt` 실패 보관 토픽, OIDC Push 구독(7일 보존, 10~600초 지수 백오프, 최대 5회 전달), `settlebook-pubsub-push` 최소 권한 서비스 계정을 `serverless` 모드에 프로비저닝한다.\n\n---\n\n## 3. 무엇으로 확인하는가 (`Verify`)\n\n- **실장애 강제 종료 훈련 (`make outage-drills`, [run_outage_resilience_drills.py](../../scripts/run_outage_resilience_drills.py), [latest.json](../reports/outage-drills/latest.json))**:\n  - **Valkey 강제 종료**: 읽기 요청 `5xx 0건`, Fail-Open 유지, 3자 대사 `MATCHED` (`0원`).\n  - **PostgreSQL 18 강제 종료 중 웹훅 5건 투입**: 엣지 `5/5 HTTP 202 BUFFERED` → DB 재기동 → 자동 소비 `5/5` 복구·중복 `0건`·3자 대사 `MATCHED` (`discrepancyKrw=0`).\n  - **`settlebook-api` 프로세스 강제 종료 중 웹훅 5건 투입**: 엣지 `5/5 HTTP 202 BUFFERED` → WAS 재기동 → 자동 소비 `5/5` 복구·중복 `0건`·3자 대사 `MATCHED` (`discrepancyKrw=0`).\n- **자동 테스트**: [OutageResilienceAndPubSubRawBufferIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OutageResilienceAndPubSubRawBufferIntegrationTest.java), [webhook-pubsub-edge.test.ts](../../frontend/src/lib/webhook-pubsub-edge.test.ts), [route.test.ts](../../frontend/src/app/webhooks/[platform]/events/route.test.ts), [test_run_outage_resilience_drills.py](../../scripts/test_run_outage_resilience_drills.py), [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl).\n- **운영 반영**: `settlebook-coralstay` `terraform apply` 완료(`POST_APPLY_PLAN_RC=0`), `drift-check.yml` `PLAN_RC=0`, 서명 기준 태그 `infra-prod-20270101-1` 검증 완료.\n\n---\n\n## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)\n\n- **대가**: 웹훅 `HTTP 202` 응답 직후 원장 반영까지 수백 ms 비동기 지연이 존재하며, 위조 요청은 소비 시점 HMAC 검증에서 폐기된다(따라서 엣지 앞단 본문 크기 제한·형식 검사·속도 제한 유지가 필수다).\n- **한계**: 실장애 강제 종료 훈련은 로컬 Docker 스택 기준이며, Cloud Run OIDC Push 경로는 Terraform 테스트·통합 테스트·운영 프로비저닝으로 검증했다. `1ddd05c` 애플리케이션 코드의 라이브 Cloud Run 이미지 배포는 별도 `deploy-cloudrun.yml` 실행으로 완료한다."
    },
    {
      "id": "pillar-sla",
      "badge": "SLA/SLO · 용량 계약",
      "title": "서비스 수준 계약(SLA)·목표(SLO) 및 6단계 스케일아웃 명세서",
      "summary": "99.5% 가용성 SLO, 오류 예산, 리틀의 법칙 기반 Tier 0/1/2 용량 한계 및 HikariCP 6단계 스케일아웃 임계치.",
      "path": "docs/reference/SLA_SLO_CONTRACT.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/reference/SLA_SLO_CONTRACT.md"
    },
    {
      "id": "pillar-deploy",
      "badge": "서버리스 카나리 · 롤백",
      "title": "Cloud Run v2 3계층 카나리·50:50 A/B·블루-그린 배포 전략",
      "summary": "1->5->25->50->100% 단계 승격, 10초 비상 롤백, 비공개 Direct VPC Egress 및 $10 비용 가드레일 설계.",
      "path": "docs/specs/DEPLOYMENT_STRATEGY.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/specs/DEPLOYMENT_STRATEGY.md"
    },
    {
      "id": "pillar-owasp",
      "badge": "OWASP · STRIDE 감사",
      "title": "OWASP Top 10 · API Security · STRIDE 보안 감사 리포트",
      "summary": "F1~F6 취약점 조치 이력, RS256 다중 키 회전, TOTP MFA, Nonce CSP, 행 수준 보안 격리 검증 기록.",
      "path": "docs/security/owasp-audit-report.md",
      "github_url": "https://github.com/coralstay/settlebook/blob/main/docs/security/owasp-audit-report.md"
    }
  ],
  "openapi_operations": [
    {
      "method": "POST",
      "path": "/api/v1/accounting/adjustments",
      "operation_id": "createManualAdjustment",
      "tag": "accounting-controller",
      "summary": "createManualAdjustment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/accounting/periods",
      "operation_id": "getPeriodStatus",
      "tag": "accounting-controller",
      "summary": "getPeriodStatus",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/accounting/periods/close",
      "operation_id": "closePeriod",
      "tag": "accounting-controller",
      "summary": "closePeriod",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/accounting/periods/reopen",
      "operation_id": "reopenPeriod",
      "tag": "accounting-controller",
      "summary": "reopenPeriod",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/audit-logs",
      "operation_id": "listAuditLogs",
      "tag": "admin-controller",
      "summary": "listAuditLogs",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/audit-logs/export.csv",
      "operation_id": "exportAuditLogsCsv",
      "tag": "admin-controller",
      "summary": "exportAuditLogsCsv",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/audit-logs/inspections",
      "operation_id": "recordMonthlyInspection",
      "tag": "admin-controller",
      "summary": "recordMonthlyInspection",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/audit-logs/summary",
      "operation_id": "summarizeAuditLogs",
      "tag": "admin-controller",
      "summary": "summarizeAuditLogs",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/compliance/offboard",
      "operation_id": "offboardTenant",
      "tag": "admin-controller",
      "summary": "offboardTenant",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/compliance/tenant-export",
      "operation_id": "exportTenantComplianceBundle",
      "tag": "admin-controller",
      "summary": "exportTenantComplianceBundle",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/compliance/usage-meter",
      "operation_id": "getTenantUsageMeter",
      "tag": "admin-controller",
      "summary": "getTenantUsageMeter",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/maintenance/retention",
      "operation_id": "triggerRetentionPurge",
      "tag": "maintenance-controller",
      "summary": "triggerRetentionPurge",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/ops/status",
      "operation_id": "getOpsStatus",
      "tag": "admin-controller",
      "summary": "getOpsStatus",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/stores",
      "operation_id": "listStores",
      "tag": "admin-controller",
      "summary": "listStores",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/stores",
      "operation_id": "createStore",
      "tag": "admin-controller",
      "summary": "createStore",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "PATCH",
      "path": "/api/v1/admin/stores/{storeId}",
      "operation_id": "updateStore",
      "tag": "admin-controller",
      "summary": "updateStore",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/tenants/onboard",
      "operation_id": "onboardTenant",
      "tag": "admin-controller",
      "summary": "onboardTenant",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/ui-profile",
      "operation_id": "getTenantUiProfile",
      "tag": "admin-controller",
      "summary": "getTenantUiProfile",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "PUT",
      "path": "/api/v1/admin/ui-profile",
      "operation_id": "updateTenantUiProfile",
      "tag": "admin-controller",
      "summary": "updateTenantUiProfile",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/users",
      "operation_id": "listUsers",
      "tag": "admin-controller",
      "summary": "listUsers",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/users",
      "operation_id": "createUser",
      "tag": "admin-controller",
      "summary": "createUser",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "PATCH",
      "path": "/api/v1/admin/users/{userId}",
      "operation_id": "updateUser",
      "tag": "admin-controller",
      "summary": "updateUser",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/users/{userId}/reset-mfa",
      "operation_id": "resetUserMfa",
      "tag": "admin-controller",
      "summary": "resetUserMfa",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/users/{userId}/unlock",
      "operation_id": "unlockUser",
      "tag": "admin-controller",
      "summary": "unlockUser",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/admin/webhook-secrets",
      "operation_id": "listWebhookSecrets",
      "tag": "admin-controller",
      "summary": "listWebhookSecrets",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/admin/webhook-secrets/rotate",
      "operation_id": "rotateWebhookSecret",
      "tag": "admin-controller",
      "summary": "rotateWebhookSecret",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/analytics/events",
      "operation_id": "ingestEvents",
      "tag": "ux-analytics-controller",
      "summary": "ingestEvents",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/experiments",
      "operation_id": "listExperiments",
      "tag": "ux-analytics-controller",
      "summary": "listExperiments",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/analytics/experiments",
      "operation_id": "createExperiment",
      "tag": "ux-analytics-controller",
      "summary": "createExperiment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "PATCH",
      "path": "/api/v1/analytics/experiments/{experimentKey}",
      "operation_id": "updateExperiment",
      "tag": "ux-analytics-controller",
      "summary": "updateExperiment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/analytics/experiments/{experimentKey}/archive",
      "operation_id": "archiveExperiment",
      "tag": "ux-analytics-controller",
      "summary": "archiveExperiment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/experiments/{experimentKey}/control",
      "operation_id": "getExperimentControl",
      "tag": "ux-analytics-controller",
      "summary": "getExperimentControl",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "PUT",
      "path": "/api/v1/analytics/experiments/{experimentKey}/control",
      "operation_id": "updateExperimentControl",
      "tag": "ux-analytics-controller",
      "summary": "updateExperimentControl",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/analytics/experiments/{experimentKey}/restore",
      "operation_id": "restoreExperiment",
      "tag": "ux-analytics-controller",
      "summary": "restoreExperiment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/reports/ab-summary",
      "operation_id": "getAbReport",
      "tag": "ux-analytics-controller",
      "summary": "getAbReport",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/reports/ab-summary.csv",
      "operation_id": "exportAbReportCsv",
      "tag": "ux-analytics-controller",
      "summary": "exportAbReportCsv",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/reports/acquisition-summary",
      "operation_id": "getAcquisitionSummary",
      "tag": "ux-analytics-controller",
      "summary": "getAcquisitionSummary",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/reports/tenant-bundle",
      "operation_id": "getTenantReportBundle",
      "tag": "ux-analytics-controller",
      "summary": "getTenantReportBundle",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/analytics/tenants",
      "operation_id": "listAccessibleTenants",
      "tag": "ux-analytics-controller",
      "summary": "listAccessibleTenants",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/change-password",
      "operation_id": "changePassword",
      "tag": "auth-controller",
      "summary": "changePassword",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/login",
      "operation_id": "login",
      "tag": "auth-controller",
      "summary": "login",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/logout",
      "operation_id": "logout",
      "tag": "auth-controller",
      "summary": "logout",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/logout-all",
      "operation_id": "logoutAllSessions",
      "tag": "auth-controller",
      "summary": "logoutAllSessions",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "GET",
      "path": "/api/v1/auth/me",
      "operation_id": "getSecurityProfile",
      "tag": "auth-controller",
      "summary": "getSecurityProfile",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/mfa/totp/disable",
      "operation_id": "disableTotp",
      "tag": "auth-controller",
      "summary": "disableTotp",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/mfa/totp/setup",
      "operation_id": "beginTotpSetup",
      "tag": "auth-controller",
      "summary": "beginTotpSetup",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/mfa/totp/verify",
      "operation_id": "confirmTotpSetup",
      "tag": "auth-controller",
      "summary": "confirmTotpSetup",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "POST",
      "path": "/api/v1/auth/refresh",
      "operation_id": "refresh",
      "tag": "auth-controller",
      "summary": "refresh",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "GET",
      "path": "/api/v1/auth/sessions",
      "operation_id": "listActiveSessions",
      "tag": "auth-controller",
      "summary": "listActiveSessions",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "DELETE",
      "path": "/api/v1/auth/sessions/{familyId}",
      "operation_id": "revokeSession",
      "tag": "auth-controller",
      "summary": "revokeSession",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "GET",
      "path": "/api/v1/capabilities",
      "operation_id": "getCapabilities",
      "tag": "capabilities-controller",
      "summary": "getCapabilities",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/capabilities/preview-probe",
      "operation_id": "previewProbe",
      "tag": "capabilities-controller",
      "summary": "previewProbe",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/labs/caching/benchmark",
      "operation_id": "runBenchmark",
      "tag": "caching-lab-controller",
      "summary": "runBenchmark",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/labs/caching/telemetry",
      "operation_id": "getTelemetry",
      "tag": "caching-lab-controller",
      "summary": "getTelemetry",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/labs/concurrency-lab/run",
      "operation_id": "runConcurrencyLab",
      "tag": "experiment-controller",
      "summary": "runConcurrencyLab",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/labs/concurrency-lab/runs",
      "operation_id": "listConcurrencyLabRuns",
      "tag": "experiment-controller",
      "summary": "listConcurrencyLabRuns",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/labs/report",
      "operation_id": "getReport",
      "tag": "experiment-controller",
      "summary": "getReport",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/labs/run",
      "operation_id": "runExperiment",
      "tag": "experiment-controller",
      "summary": "runExperiment",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/orders",
      "operation_id": "listOrders",
      "tag": "order-controller",
      "summary": "listOrders",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/orders/{orderId}",
      "operation_id": "getOrderDetail",
      "tag": "order-controller",
      "summary": "getOrderDetail",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/orders/{orderId}/partial-refund",
      "operation_id": "createPartialRefund",
      "tag": "order-controller",
      "summary": "createPartialRefund",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/public/analytics/acquisition",
      "operation_id": "recordPublicAcquisition",
      "tag": "public-acquisition-controller",
      "summary": "recordPublicAcquisition",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "GET",
      "path": "/api/v1/public/tenants/{tenantCode}",
      "operation_id": "getPublicTenantPortal",
      "tag": "public-acquisition-controller",
      "summary": "getPublicTenantPortal",
      "auth_scope": "공개 · 서명 경계"
    },
    {
      "method": "GET",
      "path": "/api/v1/reconciliations",
      "operation_id": "listRuns",
      "tag": "reconciliation-controller",
      "summary": "listRuns",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reconciliations/external-history",
      "operation_id": "listExternalHistory",
      "tag": "reconciliation-controller",
      "summary": "listExternalHistory",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/reconciliations/run",
      "operation_id": "runReconciliation",
      "tag": "reconciliation-controller",
      "summary": "runReconciliation",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/reconciliations/verify-external",
      "operation_id": "verifyExternalGroundTruth",
      "tag": "reconciliation-controller",
      "summary": "verifyExternalGroundTruth",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reports/daily-settlements",
      "operation_id": "listDailySettlements",
      "tag": "settlement-report-controller",
      "summary": "listDailySettlements",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reports/daily-settlements/export.csv",
      "operation_id": "exportDailySettlementsCsv",
      "tag": "settlement-report-controller",
      "summary": "exportDailySettlementsCsv",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reports/ledgers",
      "operation_id": "listLedgersKeyset",
      "tag": "settlement-report-controller",
      "summary": "listLedgersKeyset",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reports/ledgers/export.csv",
      "operation_id": "exportLedgersCsv",
      "tag": "settlement-report-controller",
      "summary": "exportLedgersCsv",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/reports/stores",
      "operation_id": "listStores_1",
      "tag": "settlement-report-controller",
      "summary": "listStores_1",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/rules",
      "operation_id": "listVersions",
      "tag": "tenant-rule-controller",
      "summary": "listVersions",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/rules",
      "operation_id": "createVersion",
      "tag": "tenant-rule-controller",
      "summary": "createVersion",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/rules/effective",
      "operation_id": "getEffectiveRule",
      "tag": "tenant-rule-controller",
      "summary": "getEffectiveRule",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/rules/preview",
      "operation_id": "preview",
      "tag": "tenant-rule-controller",
      "summary": "preview",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/vouchers",
      "operation_id": "listVouchers",
      "tag": "voucher-controller",
      "summary": "listVouchers",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "GET",
      "path": "/api/v1/vouchers/circuit-breaker",
      "operation_id": "circuitBreakerStatus",
      "tag": "voucher-controller",
      "summary": "circuitBreakerStatus",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/vouchers/generate-daily-batch",
      "operation_id": "generateDailyBatch",
      "tag": "voucher-controller",
      "summary": "generateDailyBatch",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/vouchers/replay-failed",
      "operation_id": "replayFailed",
      "tag": "voucher-controller",
      "summary": "replayFailed",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/api/v1/vouchers/{voucherId}/replay",
      "operation_id": "replayOne",
      "tag": "voucher-controller",
      "summary": "replayOne",
      "auth_scope": "인증(Bearer JWT)"
    },
    {
      "method": "POST",
      "path": "/webhooks/{platform}/events",
      "operation_id": "receiveEvent",
      "tag": "delivery-webhook-controller",
      "summary": "receiveEvent",
      "auth_scope": "인증(Bearer JWT)"
    }
  ],
  "tech_domains": [
    {
      "id": "01-backend-and-data",
      "title": "01. 백엔드 · 데이터베이스 · 메시징",
      "summary": "Java 25, Spring Boot 4.2, Spring Framework 7, Spring Security 7, JPA/Hibernate, jOOQ, Flyway, PostgreSQL 18, gRPC/Protobuf, Resilience4j, HikariCP, Gradle 등 핵심 백엔드·데이터 기술"
    },
    {
      "id": "02-frontend",
      "title": "02. 프론트엔드 · 브라우저 검증",
      "summary": "Next.js 16, React 19, TypeScript 6, Tailwind CSS 4, Recharts, Lucide, Ajv, gRPC-Node, Node.js 24, ESLint, Vitest, Playwright 등 웹 콘솔·계약·종단 검증 기술"
    },
    {
      "id": "03-infra-and-cd",
      "title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "summary": "Google Cloud Run, Cloud SQL, Artifact Registry, Secret Manager/VPC, Cloud Billing, Terraform 1.16, Docker/Compose, Helm, Argo CD, 카나리 롤아웃 엔진, Workload Identity Federation, CycloneDX SBOM, SLSA v1.0"
    },
    {
      "id": "04-ci-security-and-quality",
      "title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "summary": "GitHub Actions, TFLint, Checkov, Trivy, Infracost, Gitleaks, actionlint/ShellCheck, source-header, SonarQube, Dependabot, npm audit, JUnit, ArchUnit, QuickTheories, Testcontainers, JaCoCo, PITest, k6"
    },
    {
      "id": "05-observability",
      "title": "05. 관측성 · 추적 · 지표",
      "summary": "OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성"
    }
  ],
  "tech_stack": [
    {
      "id": "java-25",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Java 25 (Eclipse Temurin)",
      "version": "25",
      "category": "런타임 · 언어",
      "role": "가상 스레드(Virtual Threads), 압축 객체 헤더(Compact Object Headers), 사전 컴파일 캐시(Ahead-of-Time Cache), Record 불변 모델 기반 백엔드 런타임",
      "why": "서버리스(1 vCPU) 환경의 콜드 스타트 단축(AOT Cache), 저메모리 힙 밀도(Compact Object Headers), 고동시성 I/O(Virtual Threads)를 단일 장기 지원 런타임에서 확보하기 위해 채택했다.",
      "how": "빌드 시 unpacked JAR과 -XX:AOTCacheOutput으로 클래스·메서드 프로파일을 사전 컴파일하고, 런타임에 가상 스레드와 64비트 압축 객체 헤더로 요청을 처리한다.",
      "limit": "AOT 학습 시점과 런타임의 GC(-XX:+UseG1GC)·객체 헤더 플래그가 일치해야 하며, 컨테이너 이미지가 약 35~40 MiB 증가한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "Gradle Java 25 툴체인(JavaLanguageVersion.of(25)) 고정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/Dockerfile",
          "note": "eclipse-temurin:25-jre-alpine + Spring Boot unpacked 레이아웃 + -XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:AOTCache=/app/app.aot 콜드 스타트 단축",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/Dockerfile"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "spring.threads.virtual.enabled: true 전역 가상 스레드 활성화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java",
          "note": "record DTO 및 SequencedCollection.getLast() 활용",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "spring-boot",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Spring Boot",
      "version": "4.2.0",
      "category": "애플리케이션 프레임워크",
      "role": "모듈화 스타터, 자동 구성, 가상 스레드, 우아한 종료, 서버리스 프로파일, ECS 구조화 로깅 통합",
      "why": "보안·데이터·관측·우아한 종료·서버리스 프로파일을 모듈화 스타터와 선언적 설정으로 표준화해 보일러플레이트를 줄이기 위해 채택했다.",
      "how": "자동 구성(AutoConfiguration)과 프로파일(dev/serverless/demo)로 가상 스레드, Actuator 헬스 프로브, SIGTERM 우아한 종료, ECS 구조화 로깅을 배선한다.",
      "limit": "리플렉션·자동 구성 초기화로 순수 경량 런타임보다 기동 시간이 길어 Java 25 AOT Cache와 unpacked 레이아웃 보완이 필요하다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "Spring Boot 4.2.0 플러그인 및 webmvc/restclient/opentelemetry/flyway 스타터",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/external-simulator/build.gradle.kts",
          "note": "독립 시뮬레이터 서비스 Spring Boot 4.2.0 구성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/external-simulator/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "우아한 종료(graceful), HTTP/2, 구조화 콘솔 로깅, Actuator 프로브 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application-serverless.yaml",
          "note": "Cloud Run 스케일-투-제로용 serverless 프로파일(풀 4개, 스케줄러·Pub/Sub 비활성)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application-serverless.yaml"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "spring-framework",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Spring Framework",
      "version": "7.x (Spring Boot 4.2.0 관리)",
      "category": "코어 컨테이너 · 웹 · 트랜잭션",
      "role": "선언적 HTTP 인터페이스(@HttpExchange), RestClient, 프로그래매틱 트랜잭션(TransactionTemplate), RFC 9457 오류 응답",
      "why": "선언적 HTTP 클라이언트(@HttpExchange), 프로그래매틱 트랜잭션(TransactionTemplate), RFC 9457 표준 오류 응답을 단일 코어 모델로 통합하기 위해 채택했다.",
      "how": "IoC 컨테이너와 TransactionTemplate으로 테넌트 RLS 컨텍스트를 트랜잭션 단위로 묶고, RestClient와 ResponseEntityExceptionHandler로 외부 통신·오류 규격을 일관화한다.",
      "limit": "프록시 기반 선언적 @Transactional의 자기 호출(self-invocation) 함정 때문에 핵심 테넌트 경계는 명시적 TransactionTemplate 실행기로 강제한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java",
          "note": "@HttpExchange·@PostExchange·@GetExchange 선언적 외부 ERP 클라이언트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java",
          "note": "RestClient + JdkClientHttpRequestFactory + HttpServiceProxyFactory 배선",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java",
          "note": "@RestControllerAdvice + RFC 9457 ProblemDetail 표준 오류 직렬화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java",
          "note": "TransactionTemplate 기반 REQUIRES_NEW·REPEATABLE_READ 격리 실행",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "spring-security",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Spring Security",
      "version": "7.x (Spring Boot 4.2.0 관리)",
      "category": "인증 · 인가 · 웹 보안",
      "role": "이중 SecurityFilterChain(웹훅 HMAC vs API RS256 JWT), OAuth 2.0 리소스 서버, 메서드 권한 제어",
      "why": "외부 배달 웹훅(HMAC-SHA256)과 콘솔 API(RS256 JWT + 실시간 회수)를 물리적으로 분리된 보안 필터 체인으로 격리하기 위해 채택했다.",
      "how": "이중 SecurityFilterChain(@Order)과 메서드 단위 @PreAuthorize, PathContainer 경로 정규화, 다중 JWKS kid 회전으로 요청 인증·인가를 수행한다.",
      "limit": "필터 순서나 permitAll 패턴이 잘못되면 권한 우회 위험이 커 ArchUnit 규칙 #10과 Z3 RBAC 6정리 정형 증명으로 상시 감시한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java",
          "note": "@Order(1) /webhooks/** HMAC 체인 + @Order(2) /api/v1/** 무상태 JWT 리소스 서버 체인",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/config/JwtKeyConfig.java",
          "note": "RSA 2048비트 NimbusJwtEncoder/Decoder 및 발급자 검증기 구성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/config/JwtKeyConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/application/JwtTokenService.java",
          "note": "RS256 액세스 토큰 발급 및 32바이트 SecureRandom 리프레시 토큰 SHA-256 해싱",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/application/JwtTokenService.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java",
          "note": "테넌트별 HMAC-SHA256 서명 검증 및 재전송(Replay) 타임스탬프 창 차단",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "spring-data-jpa-hibernate",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Spring Data JPA & Hibernate ORM",
      "version": "Hibernate 7.x (Spring Boot 4.2.0 관리)",
      "category": "객체 관계 매핑 (ORM · 명령 모델)",
      "role": "명령/질의 분리(CQS)의 명령 측 영속화, 복합키 불변 원장 엔티티, PostgreSQL JSONB 매핑, 스키마 검증",
      "why": "주문·원장·규칙·사용자 같은 쓰기 애그리거트의 영속성 생명주기와 낙관적 잠금(@Version)을 객체 모델로 안전하게 관리하기 위해 채택했다.",
      "how": "open-in-view=false와 Persistable/@Immutable/@Version 규약 아래 단건 상태 전이·배치 삽입(batch_size=50)만 담당하고 대량 읽기는 jOOQ에 위임한다.",
      "limit": "대량 집계·키셋 페이지네이션·복잡 조인에서는 N+1과 1차 캐시 메모리 팽창 위험이 있어 ArchUnit으로 읽기 쿼리 용도를 제한한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "open-in-view: false, ddl-auto: validate, JDBC 배치 50건 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java",
          "note": "복합 @EmbeddedId 및 updatable=false 불변 월별 파티션 원장 엔티티",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleEntity.java",
          "note": "Hibernate @JdbcTypeCode(SqlTypes.JSON) 기반 PostgreSQL jsonb 매핑",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleEntity.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleRepository.java",
          "note": "JpaRepository 및 유효 시각 기준 최신 정산 규칙 조회",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleRepository.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/resources/application.yaml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "jooq",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "jOOQ",
      "version": "3.x (Spring Boot 4.2.0 관리)",
      "category": "타입 안전 SQL DSL (질의 · 고성능 쓰기)",
      "role": "실제 PostgreSQL 18 스키마 기반 코드 생성, 키셋 페이지네이션, SKIP LOCKED 아웃박스, 원자적 UPSERT",
      "why": "3자 대사 집계, 월별 파티션 키셋 페이지네이션, FOR UPDATE SKIP LOCKED 아웃박스 릴레이를 컴파일 타임 타입 안전 SQL로 작성하기 위해 채택했다.",
      "how": "빌드 시 Flyway가 적용된 실제 PostgreSQL 18 스키마에서 테이블·컬럼 메타데이터를 생성하고, DSLContext로 원시 SQL 문자열 없이 쿼리를 조립한다.",
      "limit": "스키마 변경 시 코드 생성 파이프라인 재실행이 필요하며, 허용된 18개 어댑터 외부의 무분별한 DSLContext 사용은 ArchUnit으로 금지한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java",
          "note": "Testcontainers PostgreSQL 18 + Flyway 실행 후 GenerationTool 코드 자동 생성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java",
          "note": "DSL.row(BUSINESS_DATE, ID).lt(...) 키셋 페이지네이션 및 N+1 없는 IN 배치 조회",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java",
          "note": "FOR UPDATE SKIP LOCKED 비차단 아웃박스 배치 점유",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java",
          "note": "ON CONFLICT DO NOTHING 멱등 수집 및 ON CONFLICT DO UPDATE 원자적 정산 델타 누적",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "flyway",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Flyway",
      "version": "11.x (Spring Boot 4.2.0 관리)",
      "category": "데이터베이스 스키마 마이그레이션",
      "role": "버전 관리형 SQL 마이그레이션, 관리자/앱 권한 분리 실행, 롤백 내성(*:future) 지원",
      "why": "PostgreSQL 18 파티션·RLS·트리거·인덱스 스키마 변경을 버전 이력과 체크섬으로 재현 가능하게 관리하기 위해 채택했다.",
      "how": "관리자 계정으로 V1~V23 SQL을 순차 적용하고, *:future 설정(S06)과 Expand-and-Contract 가드(S05)로 카나리 롤백 호환성을 유지한다.",
      "limit": "PostgreSQL 자문 락 트랜잭션 안에서 CREATE INDEX CONCURRENTLY 실행 시 자기 교착이 발생하므로 온라인 인덱스는 별도 사전 스크립트로 분리한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "특권 마이그레이션 계정 분리 및 ignore-migration-patterns: '*:future' 롤백 내성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
          "note": "12개 3NF 테이블, 월별 파티션, 복식부기 차대변 균형 트리거 정의",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql",
          "note": "2028~2029 파티션, DEFAULT 안전망 파티션 및 부분 복합 인덱스 추가",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql",
          "note": "자식 파티션 RLS 강제·직접 DML 차단·불변 원장 트리거 하드닝",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/resources/application.yaml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "postgresql-18",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "PostgreSQL",
      "version": "18 (운영 Cloud SQL · 통합 테스트)",
      "category": "관계형 데이터베이스",
      "role": "불변 복식부기 원장 저장, 월별 선언적 파티셔닝, 행 수준 보안(Row-Level Security), 트랜잭션 권고 잠금",
      "why": "불변 복식부기 원장의 ACID 원자성, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 지연 균형 트리거, 트랜잭션 자문 락을 단일 엔진에서 보장하기 위해 채택했다.",
      "how": "모든 운영 27테이블을 WAL 활성(LOGGED) 상태로 저장하고, set_config 기반 행 수준 보안과 복합 인덱스·키셋 탐색으로 다중 테넌트 격리와 저지연 조회를 달성한다.",
      "limit": "Tier 0 단일 존 db-f1-micro는 커넥션 수와 CPU 한계가 작아 pool=4·1초 읽기 타임아웃·503 부하 차단으로 보호하며, 대규모 워크로드는 Tier 1/2 승격이 필요하다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
          "note": "월별 RANGE 선언적 파티셔닝 + DEFERRABLE INITIALLY DEFERRED 복식부기 균형 트리거",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql",
          "note": "NOBYPASSRLS 앱 역할(settlebook_app) + fail-closed current_app_tenant_id() RLS 정책",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java",
          "note": "SET LOCAL ROLE settlebook_app + set_config('app.current_tenant_id', ?, true)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
          "note": "pg_try_advisory_xact_lock(hashtextextended(...)) 트랜잭션 단위 동시 대사 직렬화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "grpc-protobuf-java",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "gRPC Java & Protocol Buffers",
      "version": "protoc 4.33.6 · plugin 0.9.5 · grpc-java",
      "category": "원격 프로시저 호출 · 직렬화",
      "role": "실시간 동시성 실험 스트리밍(StreamExperimentRun)과 단항 키셋 조회(ListExperimentRuns)의 바이너리 계약",
      "why": "동시성 실험실의 실시간 진행 스트리밍과 강타입 바이너리 계약을 HTTP/2 다중화 위에서 저오버헤드로 제공하기 위해 채택했다.",
      "how": "contracts/proto/experiment_lab.proto 단일 정의에서 Java 스텁을 생성하고, Bearer JWT 검증 인터셉터를 거쳐 서버 스트리밍 RPC를 노출한다.",
      "limit": "브라우저에서 직접 호출할 수 없어 Next.js 서버 Route Handler가 gRPC 스트림을 Server-Sent Events(SSE)로 변환해 중계한다.",
      "used_in": [
        {
          "path": "contracts/proto/experiment_lab.proto",
          "note": "proto3 ExperimentLabGrpcService(서버 스트리밍 + 키셋 단항 호출) 계약",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/contracts/proto/experiment_lab.proto"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentGrpcServerLifecycle.java",
          "note": "Spring SmartLifecycle 연동 내장 NettyServerBuilder(포트 9091, 5초 우아한 드레인)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentGrpcServerLifecycle.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/JwtGrpcServerInterceptor.java",
          "note": "gRPC Metadata Bearer RS256 JWT 검증 후 Context.Key 전파",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/JwtGrpcServerInterceptor.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentLabGrpcEndpoint.java",
          "note": "Context.current().isCancelled() 취소 전파 포함 서버 스트리밍 구현",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentLabGrpcEndpoint.java"
        }
      ],
      "primary_path": "contracts/proto/experiment_lab.proto",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/contracts/proto/experiment_lab.proto",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "resilience4j",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Resilience4j",
      "version": "2.x (Spring Cloud 2026.0.0 관리)",
      "category": "회복 탄력성 · 장애 격리",
      "role": "외부 회계 ERP 장애 시 연쇄 지연 차단(COUNT_BASED 회로 차단기) 및 Micrometer 상태 지표 노출",
      "why": "외부 회계 ERP 장애(503/504)가 정산 API 스레드와 DB 커넥션 풀 전체로 전파되는 연쇄 장애를 차단하기 위해 채택했다.",
      "how": "COUNT_BASED 회로 차단기와 상태 전이 지표를 전표 발송 경계에 적용하고, 개방(OPEN) 시 재시도 예산을 소모하지 않는 일시 유예로 전환한다.",
      "limit": "회로 상태는 JVM 인스턴스 로컬 메모리 기준이므로 다중 인스턴스 간 공유 차단은 아웃박스 백오프와 DB 락이 보완한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java",
          "note": "COUNT_BASED CircuitBreaker + TaggedCircuitBreakerMetrics + 공정 Semaphore 벌크헤드",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java",
          "note": "트랜잭션 밖 executeSupplier 호출 및 CallNotPermittedException 시 시도 횟수 보존 지연",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "슬라이딩 윈도 4건·실패율 50%·개방 대기 30초 외부화 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "springdoc-openapi",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "springdoc-openapi",
      "version": "3.2.1",
      "category": "API 명세 · 계약 자동화",
      "role": "Spring MVC 어노테이션에서 OpenAPI 3.1 JSON 자동 생성, Swagger UI 제공, 커밋된 계약 파일 드리프트 검사",
      "why": "백엔드 Spring MVC 컨트롤러 코드가 OpenAPI 3.1 계약 문서의 단일 정본(SSOT)이 되도록 자동 추출하기 위해 채택했다.",
      "how": "런타임 어노테이션과 Java Record 타입을 분석해 /v3/api-docs JSON을 생성하고, OpenApiContractSnapshotTest로 커밋된 계약 파일과 필드 단위 일치 여부를 검증한다.",
      "limit": "상용 고객사 전환 시 공개 문서 노출 위험을 막기 위해 public-docs-enabled=false 설정으로 관리자 인증 뒤에 격리해야 한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java",
          "note": "OpenAPI 메타데이터 및 bearerAuth(JWT) 보안 스키마 빈 정의",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java",
          "note": "실서버 /v3/api-docs 출력과 contracts/openapi/settlebook-v1.openapi.json 1:1 회귀 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java"
        },
        {
          "path": "contracts/openapi/settlebook-v1.openapi.json",
          "note": "백엔드·프론트엔드 Ajv 양쪽이 공유하는 버전 관리 OpenAPI 계약 정본",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/contracts/openapi/settlebook-v1.openapi.json"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "spring-cloud-gcp-pubsub",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Spring Cloud GCP Pub/Sub",
      "version": "9.0.0",
      "category": "비동기 메시징 (GKE 선택 모드)",
      "role": "트랜잭션 아웃박스 릴레이 이벤트 발행·구독, 명시적 ack/nack, 로컬 에뮬레이터 자동 부트스트랩",
      "why": "DB·WAS 장애 시에도 배달 웹훅 원문과 전표 발행 이벤트를 0건 유실로 버퍼링·재시도·DLT 격리하기 위해 채택했다.",
      "how": "엣지에서 원시 웹훅을 Pub/Sub 토픽에 선적재하고, 워커가 명시적 ACK/NACK과 5회 실패 후 Dead-Letter Topic(DLT)으로 비동기 소비한다.",
      "limit": "최소 1회(at-least-once) 전달 및 역순 도착이 가능하므로 수신 측 복합 유니크 멱등 키와 역순 취소 수렴 로직이 필수다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java",
          "note": "PubSubTemplate.publish() + tenantId/voucherId 속성 부여 및 10초 발행 확인",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java",
          "note": "ApplicationReadyEvent 구독 등록 및 일시 오류/독성 메시지 명시적 ack/nack",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/GcpEmulatorConfig.java",
          "note": "로컬 Pub/Sub 에뮬레이터용 NoCredentialsProvider 및 토픽·구독 멱등 생성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/GcpEmulatorConfig.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "hikaricp",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "HikariCP",
      "version": "6.x (Spring Boot 4.2.0 관리)",
      "category": "JDBC 커넥션 풀",
      "role": "저지연 JDBC 커넥션 풀링, 누수 탐지(25초), 서버리스 Cloud SQL 소형 인스턴스 커넥션 예산 제어",
      "why": "Cloud SQL 소형 인스턴스(db-f1-micro)의 제한된 커넥션 예산을 초과하지 않으면서 낮은 획득 지연과 누수 감지를 보장하기 위해 채택했다.",
      "how": "서버리스 프로파일에서 pool=4·connectionTimeout·leak-detection-threshold(25s)를 고정하고, 풀 고갈 시 500 대신 503 Retry-After: 2로 빠르게 부하를 차단한다.",
      "limit": "pool=4 환경에서 REQUIRES_NEW 중첩 트랜잭션이 발생하면 즉시 자기 교착 위험이 있어 중첩 금지 불변식과 부하 테스트로 상시 차단한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "leak-detection-threshold: 25000 및 PostgreSQL statement_timeout/lock_timeout 적용",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application-serverless.yaml",
          "note": "db-f1-micro(최대 25 커넥션) 안전 예산용 maximum-pool-size: 4, minimum-idle: 0",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application-serverless.yaml"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/resources/application.yaml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "jackson-3",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Jackson 3 (tools.jackson)",
      "version": "3.x (Spring Boot 4.2.0 관리)",
      "category": "JSON 직렬화 · 역직렬화",
      "role": "웹훅 페이로드·정산 규칙 JSONB·3자 대사 스냅샷 직렬화 및 불변 ObjectMapper 운용",
      "why": "배달 웹훅 JSON, 정산 규칙 JSONB, 3자 대사 스냅샷, RFC 9457 오류 본문을 엄격하고 불변적인 ObjectMapper로 직렬화하기 위해 채택했다.",
      "how": "Spring Boot 4.2 기본 tools.jackson 엔진으로 Java Record DTO와 JSONB 컬럼을 매핑하고 알 수 없는 속성·날짜 직렬화 규약을 통일한다.",
      "limit": "대용량 비신뢰 JSON 페이로드는 메모리 고갈 위험이 있어 프록시·서블릿 필터에서 256 KiB 상한으로 선차단한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java",
          "note": "tools.jackson.databind.ObjectMapper 및 비검사 JacksonException 처리",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java",
          "note": "대사 감사 스냅샷 JSONB 직렬화·역직렬화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "lombok-jspecify-validation",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Lombok · JSpecify · Jakarta Bean Validation",
      "version": "Boot 4.2 관리 · JSpecify 1.0 · Jakarta Validation",
      "category": "컴파일 타임 코드 생성 · 널 안전성 · 입력 검증",
      "role": "생성자/빌더 보일러플레이트 절감(@Setter/@Data 금지), @Nullable 명시적 계약, 요청 DTO 선언적 제약 검증",
      "why": "불변 도메인 모델의 생성자·로그 보일러플레이트를 줄이면서 JSpecify @Nullable과 Jakarta Bean Validation으로 널·입력 경계를 명시하기 위해 채택했다.",
      "how": "@RequiredArgsConstructor·@Slf4j만 허용하고 @Setter/@Data는 ArchUnit으로 금지하며, 모든 요청 DTO에 @Valid와 @Nullable 계약을 강제한다.",
      "limit": "어노테이션 프로세서 의존성이 있어 IDE·Gradle 컴파일 설정이 필요하며, 과도한 Lombok 사용을 막기 위해 허용 어노테이션을 엄격 제한한다.",
      "used_in": [
        {
          "path": "backend/lombok.config",
          "note": "addLombokGeneratedAnnotation=true(JaCoCo/PITest 제외) 및 @NonNull IllegalArgumentException 매핑",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/lombok.config"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java",
          "note": "JSpecify @Nullable + Jakarta @Valid/@NotBlank/@Email/@Size 조합",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java"
        },
        {
          "path": "backend/external-simulator/src/main/java/com/settlebook/simulator/erp/api/AccountingErpController.java",
          "note": "중첩 @Valid·@NotEmpty·@Min(1) 외부 시뮬레이터 요청 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/external-simulator/src/main/java/com/settlebook/simulator/erp/api/AccountingErpController.java"
        }
      ],
      "primary_path": "backend/lombok.config",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/lombok.config",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "openfeature-java-sdk",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "OpenFeature Java SDK (CNCF)",
      "version": "1.23.0",
      "category": "피처 플래그 표준 · 런타임 토글 라우팅",
      "role": "벤더 중립 Cloud Native Computing Foundation(CNCF) 피처 플래그 표준 평가 파이프라인, 인프로세스 공급자, 생명주기 훅 및 전략 라우팅",
      "why": "A/B 실험과 카나리·시뮬레이터 기능 토글을 특정 SaaS 벤더에 종속되지 않는 CNCF 표준 API로 평가하기 위해 채택했다.",
      "how": "인프로세스 공급자와 DB 오버라이드(experiment_rollout_overrides)를 통해 테넌트·세션 단위 결정론적 변형(control/treatment)을 평가한다.",
      "limit": "전용 외부 플래그 서버 없이 DB·캐시 기반으로 동작하므로 초저지연 전역 실시간 킬스위치는 캐시 무효화 전파 지연(수 초 이내)을 감수한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "dev.openfeature:sdk:1.23.0 의존성 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/OpenFeatureConfig.java",
          "note": "OpenFeatureAPI 공급자 등록, AuditTelemetryHook 바인딩 및 Client 빈 구성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/OpenFeatureConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java",
          "note": "Java 25 sealed ActivationRule 기반 $0/월 인프로세스 FeatureProvider 구현",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java",
          "note": "EvaluationContext 조합·Boolean 평가·클라이언트 역량 응답 제공",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "gradle",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Gradle (Kotlin DSL)",
      "version": "9.9.4",
      "category": "JVM 빌드 자동화",
      "role": "멀티 모듈 빌드, Java 25 툴체인 고정, Flyway+jOOQ 코드 생성 파이프라인, 런타임 라이선스 POM 수집",
      "why": "백엔드 멀티 모듈(settlebook-api, external-simulator)의 Java 25 툴체인 고정, jOOQ 코드 생성, 9계층 검증, 런타임 라이선스 추출을 선언적으로 통합하기 위해 채택했다.",
      "how": "Kotlin DSL 빌드 스크립트로 checkstyleMain, test, jacocoTestCoverageVerification, pitest, exportRuntimeLicenses를 단일 check 파이프라인으로 연결한다.",
      "limit": "로컬·CI 첫 실행 시 의존성·Testcontainers 이미지 캐시 예열 시간이 필요하며, Gradle 데몬 메모리 관리에 유의해야 한다.",
      "used_in": [
        {
          "path": "backend/gradle/wrapper/gradle-wrapper.properties",
          "note": "Gradle 9.9.4 Wrapper 버전 고정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/gradle/wrapper/gradle-wrapper.properties"
        },
        {
          "path": "backend/build.gradle.kts",
          "note": "XXE 방어 적용 exportRuntimeLicenses 커스텀 태스크(직접·부모 POM 크롤링)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "generateJooq -> compileJava 의존 그래프 및 JaCoCo·PITest·JUnit 6.1.3 정렬",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        }
      ],
      "primary_path": "backend/gradle/wrapper/gradle-wrapper.properties",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/gradle/wrapper/gradle-wrapper.properties",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "caffeine-cache",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Caffeine",
      "version": "3.3.1",
      "category": "JVM 로컬 인메모리 캐시",
      "role": "W-TinyLFU 퇴출·±15% TTL 지터·2초 Negative Cache·Single-Flight 기반 L4a 허용 4종 캐시",
      "why": "Tier 0($0~$10/월)에서 유료 분산 캐시 없이도 허용 4종 비금융 읽기(UI 프로필·A/B·규칙·마감 월)의 DB 부하를 서브 밀리초로 흡수하기 위해 채택했다.",
      "how": "W-TinyLFU 퇴출 정책, ±15% TTL 지터, 2초 Negative Cache, Single-Flight 병합과 V21 8B PostgreSQL 에포크 검증으로 로컬 캐시를 운영한다.",
      "limit": "JVM 힙 로컬 상태이므로 인스턴스가 3대 이상 늘어나면 미스율이 증가하며, 이때 Tier 1 중앙 Valkey 8 단독 권위로 전환한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "com.github.ben-manes.caffeine:caffeine 런타임 의존성 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java",
          "note": "네임스페이스별 Caffeine.newBuilder().maximumSize().expireAfter(Expiry).recordStats() 관리",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "lettuce-valkey",
      "domain": "01-backend-and-data",
      "domain_title": "01. 백엔드 · 데이터베이스 · 메시징",
      "name": "Lettuce (Valkey / Redis Client)",
      "version": "7.8.0.RELEASE",
      "category": "분산 캐시 · Key-Only Pub/Sub 클라이언트",
      "role": "Netty 비동기 RESP3 기반 L4b Valkey/Redis 공유 캐시·MGET 배치 풀링·50ms 타임아웃·Key-Only 무효화 전파",
      "why": "다중 인스턴스 스케일아웃(Tier 1/2) 시 단일 권위 중앙 캐시와 Key-Only 무효화 전파를 비동기 논블로킹으로 제공하기 위해 채택했다.",
      "how": "Netty 기반 RESP3 클라이언트로 단일 RTT MGET 배치 조회, 50ms 타임아웃, 사설 CA TLS 검증, 장애 시 Fail-Open(DB 직행)을 구현한다.",
      "limit": "Tier 0에서는 월 $10 비용 상한 준수를 위해 클라우드 Memorystore를 프로비저닝하지 않고 로컬 실스택·Testcontainers로만 검증한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "io.lettuce:lettuce-core 런타임 의존성 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java",
          "note": "50ms RedisURI 타임아웃·Resilience4j Fail-Open 회로 차단기·MGET·Key-Only Pub/Sub 구현",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/01-backend-and-data.md"
    },
    {
      "id": "nextjs-16",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Next.js",
      "version": "16.5.1",
      "category": "풀스택 React 프레임워크",
      "role": "App Router, standalone 경량 컨테이너 출력, 런타임 백엔드 리버스 프록시(proxy.ts), gRPC-to-SSE Route Handler",
      "why": "운영 콘솔 7메뉴·실험실 5메뉴·공개 포털과 서버 측 보안 리버스 프록시(proxy.ts)·gRPC-to-SSE 중계를 단일 풀스택 배포 단위로 통합하기 위해 채택했다.",
      "how": "App Router와 standalone 경량 빌드 출력으로 컨테이너 크기를 줄이고, proxy.ts에서 요청별 128비트 Nonce CSP·경로 탈출 차단·Cloud Run IAM OIDC 토큰 주입을 수행한다.",
      "limit": "standalone 미들웨어는 상대 Location 리다이렉트 시 ERR_INVALID_URL 오류가 나므로 신뢰 request.url 오리진 기반 절대 URL 변환 규약을 지켜야 한다.",
      "used_in": [
        {
          "path": "frontend/next.config.ts",
          "note": "output: 'standalone', serverExternalPackages(@grpc), OWASP 보안 헤더 구성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/next.config.ts"
        },
        {
          "path": "frontend/src/proxy.ts",
          "note": "런타임 INTERNAL_API_URL/INTERNAL_SIM_URL로 /api·/webhooks·/sim 동적 리라이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/proxy.ts"
        },
        {
          "path": "frontend/src/app/layout.tsx",
          "note": "App Router 서버 컴포넌트 루트 레이아웃 및 next/font/google 최적화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/layout.tsx"
        },
        {
          "path": "frontend/src/app/api/labs/grpc/stream/route.ts",
          "note": "force-dynamic Route Handler로 서버 gRPC 스트림을 브라우저 SSE로 중계",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/api/labs/grpc/stream/route.ts"
        }
      ],
      "primary_path": "frontend/next.config.ts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/next.config.ts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "react-19",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "React",
      "version": "19.3.1",
      "category": "UI 컴포넌트 런타임",
      "role": "선언적 콘솔 UI, Context 기반 단일 플라이트 인증 상태 관리, 역할·기능 플래그 가드 컴포넌트",
      "why": "복잡한 정산·원장 T-계정·3자 대사·실험실 상태를 선언적 컴포넌트와 단방향 데이터 흐름으로 안정적으로 렌더링하기 위해 채택했다.",
      "how": "AuthProvider 단일 플라이트 세션 갱신, 역할·테넌트 전환 시 <main key> 상태 격리, 커스텀 훅으로 비동기 경쟁 상태를 통제한다.",
      "limit": "클라이언트 상태 관리와 비동기 effect가 커지면 경쟁 상태와 리렌더가 늘어나므로 ESLint 복잡도·300줄 상한·AbortController 규율로 제어한다.",
      "used_in": [
        {
          "path": "frontend/src/features/auth/components/auth-provider.tsx",
          "note": "React Context + BroadcastChannel + Web Locks API 기반 다중 탭 세션 동기화",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/features/auth/components/auth-provider.tsx"
        },
        {
          "path": "frontend/src/app/_components/console-shell.tsx",
          "note": "인증 하이드레이션 가드, 반응형 사이드바, 권한별 메뉴 분기",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/_components/console-shell.tsx"
        },
        {
          "path": "frontend/src/lib/feature-flags.ts",
          "note": "/api/v1/capabilities 응답 기반 기본 기능 플래그 및 환경 판정 유틸리티",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/feature-flags.ts"
        }
      ],
      "primary_path": "frontend/src/features/auth/components/auth-provider.tsx",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/features/auth/components/auth-provider.tsx",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "typescript",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "TypeScript",
      "version": "6.0.3",
      "category": "정적 타입 시스템",
      "role": "초엄격 타입 검사(noUncheckedIndexedAccess, exactOptionalPropertyTypes)로 프론트엔드-OpenAPI 계약 정합 보장",
      "why": "OpenAPI 3.1 계약 필드·금액 타입·선택 속성 불일치를 브라우저 런타임 이전 컴파일 시점에 100% 차단하기 위해 채택했다.",
      "how": "strict, noUncheckedIndexedAccess, exactOptionalPropertyTypes 등 초엄격 컴파일러 옵션과 tsc --noEmit CI 게이트를 적용한다.",
      "limit": "런타임 네트워크 JSON 자체는 검증하지 않으므로 테스트·E2E 단계의 Ajv2020 JSON Schema 검증과 결합해 빈틈을 메운다.",
      "used_in": [
        {
          "path": "frontend/tsconfig.json",
          "note": "strict + noUncheckedIndexedAccess + exactOptionalPropertyTypes + allowJs: false",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/tsconfig.json"
        },
        {
          "path": "frontend/src/api/types.ts",
          "note": "OpenAPI 스키마와 1:1 대응하는 판별 유니언 및 인터페이스 계약 정의",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/api/types.ts"
        },
        {
          "path": "frontend/src/api/client.ts",
          "note": "제네릭 fetch 클라이언트 + AbortSignal.any 타임아웃 + RFC 9457 타입 오류 처리",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/api/client.ts"
        }
      ],
      "primary_path": "frontend/tsconfig.json",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/tsconfig.json",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "tailwindcss-4",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Tailwind CSS",
      "version": "4.3.5",
      "category": "유틸리티 우선 CSS 엔진",
      "role": "CSS-first 설정(@import 'tailwindcss'), 클래스 기반 다크 모드(@custom-variant dark), 반응형 콘솔 스타일링",
      "why": "운영 콘솔의 다크·라이트 테마, 반응형 레이아웃, 일관된 디자인 토큰을 별도 런타임 CSS-in-JS 오버헤드 없이 유지하기 위해 채택했다.",
      "how": "CSS-first(@import 'tailwindcss')와 @custom-variant dark 설정으로 사용된 유틸리티 클래스만 정적 CSS 번들(gzip 36.6 KiB)로 컴파일한다.",
      "limit": "동적 문자열 조합 클래스명은 정적 스캐너가 누락할 수 있어 정적 조건부 매핑만 허용한다.",
      "used_in": [
        {
          "path": "frontend/postcss.config.mjs",
          "note": "@tailwindcss/postcss v4 PostCSS 플러그인 연결",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/postcss.config.mjs"
        },
        {
          "path": "frontend/src/app/globals.css",
          "note": "@import 'tailwindcss', @custom-variant dark 및 라이트/다크 CSS 변수 토큰",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/globals.css"
        }
      ],
      "primary_path": "frontend/postcss.config.mjs",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/postcss.config.mjs",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "recharts",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Recharts",
      "version": "3.11.3",
      "category": "데이터 시각화 (SVG 차트)",
      "role": "일별 매출·수수료·정산액 추이 반응형 막대 차트 및 명시적 범례 순서 보장",
      "why": "일별 배달 매출·수수료·순정산액 추이와 A/B 전환 비교를 React 선언적 SVG 차트로 시각화하기 위해 채택했다.",
      "how": "초기 번들 비대화를 막기 위해 next/dynamic(ssr: false)으로 지연 분할 로딩하고, Playwright E2E에서 축·범례·막대 순서를 검증한다.",
      "limit": "청크 크기가 커서 루트('/')와 '/login' 초기 JS 청크 포함을 check_frontend_bundle_budget.py로 금지한다.",
      "used_in": [
        {
          "path": "frontend/src/features/overview/components/daily-sales-trend-chart.tsx",
          "note": "ResponsiveContainer·BarChart·Bar·Legend(명시적 itemSorter로 알파벳 자동 정렬 교정)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/features/overview/components/daily-sales-trend-chart.tsx"
        },
        {
          "path": "frontend/e2e/dashboard.spec.ts",
          "note": "Chromium 실렌더링 .recharts-wrapper SVG 막대·축 눈금·범례 색상 일치 E2E 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/e2e/dashboard.spec.ts"
        }
      ],
      "primary_path": "frontend/src/features/overview/components/daily-sales-trend-chart.tsx",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/features/overview/components/daily-sales-trend-chart.tsx",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "lucide-react",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Lucide React",
      "version": "1.91.0",
      "category": "벡터 아이콘 라이브러리",
      "role": "트리 셰이킹 지원 SVG 아이콘으로 대시보드 KPI·내비게이션·테마 토글 표현",
      "why": "외부 CDN 폰트·아이콘 요청 없이 트리 셰이킹 가능한 경량 인라인 SVG 아이콘으로 엄격 CSP를 유지하기 위해 채택했다.",
      "how": "사용하는 개별 아이콘만 ES 모듈로 임포트해 번들에 포함시켜 외부 리소스 의존성을 0건으로 유지한다.",
      "limit": "배럴 전체 임포트 시 번들이 커질 수 있어 개별 명명 임포트와 번들 크기 예산 게이트로 관리한다.",
      "used_in": [
        {
          "path": "frontend/src/components/layout/console-sidebar.tsx",
          "note": "사이드바 내비게이션·운영 메뉴 아이콘 임포트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/components/layout/console-sidebar.tsx"
        },
        {
          "path": "frontend/src/features/overview/components/overview-kpi-cards.tsx",
          "note": "정산·대사·보안 KPI 상태 아이콘",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/features/overview/components/overview-kpi-cards.tsx"
        }
      ],
      "primary_path": "frontend/src/components/layout/console-sidebar.tsx",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/components/layout/console-sidebar.tsx",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "ajv",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Ajv & ajv-formats",
      "version": "8.20.0 · 3.0.1",
      "category": "JSON Schema 2020-12 계약 검증기",
      "role": "프론트엔드 테스트 픽스처와 Playwright 모의 백엔드 요청/응답을 OpenAPI 계약에 대해 강제 검증",
      "why": "프론트엔드 단위 테스트 픽스처와 Playwright 모의 백엔드가 실제 OpenAPI 3.1 계약과 1필드라도 어긋나는 드리프트를 차단하기 위해 채택했다.",
      "how": "Ajv2020 + ajv-formats에 additionalProperties: false를 주입해 123개 전체 스키마와 모든 E2E /api 요청·응답·RFC 9457 오류를 실시간 검증한다.",
      "limit": "테스트·E2E 검증 전용이며 브라우저 프로덕션 번들에는 포함하지 않아 런타임 크기와 성능을 보호한다.",
      "used_in": [
        {
          "path": "frontend/src/test/contract.ts",
          "note": "Ajv2020 + ajv-formats + int32/int64 포맷 및 additionalProperties: false 강제",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/test/contract.ts"
        },
        {
          "path": "frontend/src/test/contract.test.ts",
          "note": "ISO/IEC/IEEE 29119-4 동치 분할·경계값 계약 검증기 자체 테스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/test/contract.test.ts"
        },
        {
          "path": "frontend/e2e/support/mock-backend.ts",
          "note": "Playwright 모든 HTTP 응답이 OpenAPI 3.1 계약과 100% 일치하는지 단언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/e2e/support/mock-backend.ts"
        }
      ],
      "primary_path": "frontend/src/test/contract.ts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/test/contract.ts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "grpc-node",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "@grpc/grpc-js & @grpc/proto-loader",
      "version": "1.14.7 · 0.8.1",
      "category": "Node.js 순수 JS gRPC 클라이언트",
      "role": "Next.js 서버에서 백엔드 gRPC 서버 스트림을 호출해 브라우저 SSE로 안전하게 중계",
      "why": "Next.js 서버에서 백엔드 gRPC 서버 스트리밍 실험실 API를 네이티브 C++ 바이너리 의존 없이 호출하기 위해 채택했다.",
      "how": "@grpc/proto-loader로 공유 proto 파일을 동적 로드하고 Bearer 메타데이터를 붙여 스트림을 수신한 뒤 Web ReadableStream SSE로 브라우저에 전달한다.",
      "limit": "프론트엔드와 백엔드의 proto 파일 사본이 달라질 위험이 있어 experiment-client.test.ts가 바이트 동일성을 CI에서 강제한다.",
      "used_in": [
        {
          "path": "frontend/src/lib/grpc/experiment-client.ts",
          "note": "experiment_lab.proto 동적 로드, Bearer Metadata 전달, gRPC->HTTP 상태 매핑",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/grpc/experiment-client.ts"
        },
        {
          "path": "frontend/src/app/api/labs/grpc/stream/route.ts",
          "note": "StreamExperimentRun 서버 스트림을 SSE ReadableStream으로 변환 및 AbortSignal 취소 전파",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/api/labs/grpc/stream/route.ts"
        },
        {
          "path": "frontend/src/lib/grpc/experiment-client.test.ts",
          "note": "로컬 loopback grpc.Server 대상 실제 와이어 프로토콜 통합 테스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/grpc/experiment-client.test.ts"
        }
      ],
      "primary_path": "frontend/src/lib/grpc/experiment-client.ts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/grpc/experiment-client.ts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "nodejs-24",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Node.js 24 & Web Streams",
      "version": "24 (node:24-alpine)",
      "category": "서버 JavaScript 런타임",
      "role": "Next.js 16 standalone 서버 실행, 표준 ReadableStream SSE 전송, npm audit 공급망 검사",
      "why": "Next.js 16 standalone 운영 서버, Web Streams API, 그리고 프론트엔드 빌드·테스트·npm audit 도구 체인을 단일 LTS 런타임으로 실행하기 위해 채택했다.",
      "how": "Alpine 기반 비루트 컨테이너에서 standalone server.js를 실행하고, 스트리밍 웹훅 프록시 256 KiB 상한 및 SSE 응답을 처리한다.",
      "limit": "단일 스레드 이벤트 루프 특성상 CPU 집약 연산은 금지하며, 프록시 스트리밍·SSR 경량 중계에만 사용한다.",
      "used_in": [
        {
          "path": "frontend/Dockerfile",
          "note": "node:24-alpine 3단계 멀티스테이지 빌드 및 런타임에서 npm/npx/corepack 제거",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/Dockerfile"
        },
        {
          "path": "frontend/src/app/api/labs/grpc/stream/route.ts",
          "note": "표준 Web ReadableStream으로 text/event-stream 프레임 스트리밍",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/api/labs/grpc/stream/route.ts"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "actions/setup-node v7.2.0(Node 24) 기반 프론트엔드 빌드·검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        }
      ],
      "primary_path": "frontend/Dockerfile",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/Dockerfile",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "eslint",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "ESLint & typescript-eslint",
      "version": "10.16.0 · 8.75.0",
      "category": "프론트엔드 정적 분석 린터",
      "role": "타입 정보 기반 엄격 린트(strictTypeChecked) 및 경고 0건(--max-warnings 0) 하드 게이트",
      "why": "프론트엔드 코드의 타입 안전성, Bulletproof React 계층 격리, 순환 복잡도(TS<=7/TSX<=8), 보안 금지 패턴(eval·Math.random·원시 fetch)을 자동 차단하기 위해 채택했다.",
      "how": "Flat Config(eslint.config.mjs)에서 typescript-eslint strictTypeChecked와 15피처 경계 규칙을 --max-warnings 0 하드 게이트로 실행한다.",
      "limit": "타입 정보 기반 린트는 실행 시간이 수 초 더 걸리며, 파일 줄 수·순환 의존 같은 구조 규칙은 frontend-architecture.test.ts가 보완한다.",
      "used_in": [
        {
          "path": "frontend/eslint.config.mjs",
          "note": "Flat config + eslint-config-next + typescript-eslint strictTypeChecked(projectService: true)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/eslint.config.mjs"
        },
        {
          "path": "frontend/package.json",
          "note": "eslint . --max-warnings 0 스크립트 및 npm run verify 게이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/package.json"
        }
      ],
      "primary_path": "frontend/eslint.config.mjs",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/eslint.config.mjs",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "vitest",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Vitest, Testing Library & fast-check",
      "version": "5.1.2 · @testing-library/react 16.3.3 · fast-check 5.0.1",
      "category": "프론트엔드 단위 · 슬라이스 · 속성 기반 테스트",
      "role": "jsdom/node 이중 환경 테스트, fast-check 속성 기반 자동 축소(PBT), V8 커버리지 하한(줄 80%), 콘솔 경고 자동 실패 가드",
      "why": "프론트엔드 단위·컴포넌트·계약·fast-check 속성·아키텍처 19규칙 테스트를 빠른 병렬 실행과 v8 커버리지 하한으로 통합하기 위해 채택했다.",
      "how": "jsdom 환경과 setup.ts 콘솔 경고 0건 가드, v8 커버리지 하한(줄 80%·분기 67%)을 CI frontend-verify에서 강제한다.",
      "limit": "jsdom은 실제 브라우저 레이아웃·CSP 헤더·네트워크 스택을 구현하지 못하므로 Playwright Chromium E2E로 보완한다.",
      "used_in": [
        {
          "path": "frontend/vitest.config.mts",
          "note": "jsdom 환경, v8 커버리지 임계치(lines 80%, branches 67%), 자동 모의 복원",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/vitest.config.mts"
        },
        {
          "path": "frontend/src/test/setup.ts",
          "note": "console.error/console.warn 발생 시 즉시 테스트 실패 처리 및 DOM 정리",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/test/setup.ts"
        },
        {
          "path": "frontend/src/app/_components/console-shell.test.tsx",
          "note": "Testing Library 접근성 역할 기반 컴포넌트 회귀 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/app/_components/console-shell.test.tsx"
        },
        {
          "path": "frontend/src/lib/property-invariants.test.ts",
          "note": "fast-check 속성당 500회 생성·자동 축소로 프록시 경로·오류 파서·환불 검증·타이머 불변식 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/src/lib/property-invariants.test.ts"
        }
      ],
      "primary_path": "frontend/vitest.config.mts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/vitest.config.mts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "playwright",
      "domain": "02-frontend",
      "domain_title": "02. 프론트엔드 · 브라우저 검증",
      "name": "Playwright",
      "version": "1.66.0",
      "category": "브라우저 종단(E2E) 테스트",
      "role": "실제 Next.js standalone 서버 + Chromium(데스크톱·모바일)에서 ARIA 스냅샷·동적 계획법 경로 전수 검증",
      "why": "실제 프로덕션 standalone 빌드와 Chromium 브라우저에서 Nonce CSP, OWASP 헤더, Core Web Vitals(CLS/LCP), 동적 계획법 100% 경로 커버리지를 검증하기 위해 채택했다.",
      "how": "standalone server.js를 기동하고 Ajv 계약 검증이 내장된 모의 백엔드 위에서 데스크톱·모바일 49개 E2E 시나리오를 retries=0으로 실행한다.",
      "limit": "백엔드 응답을 모킹하므로 실제 Cloud Run·PostgreSQL 종단 동작은 synthetic-traffic.yml과 백엔드 Testcontainers가 보완한다.",
      "used_in": [
        {
          "path": "frontend/playwright.config.ts",
          "note": "desktop-chromium + Pixel 7 모바일 프로젝트 및 실제 standalone server.js webServer 구동",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/playwright.config.ts"
        },
        {
          "path": "frontend/e2e/auth-and-navigation.spec.ts",
          "note": "toMatchAriaSnapshot 접근성 트리 및 권한별 네비게이션 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/e2e/auth-and-navigation.spec.ts"
        },
        {
          "path": "frontend/e2e/dp-exhaustive-paths.spec.ts",
          "note": "오일러 경로·Held-Karp 비트마스크·상태 전이 그래프 전수 회귀 테스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/e2e/dp-exhaustive-paths.spec.ts"
        },
        {
          "path": "frontend/e2e/support/mock-backend.ts",
          "note": "page.route 네트워크 인터셉터 + Ajv OpenAPI 0건 위반 강제",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/e2e/support/mock-backend.ts"
        }
      ],
      "primary_path": "frontend/playwright.config.ts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/playwright.config.ts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/02-frontend.md"
    },
    {
      "id": "google-cloud-run",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Google Cloud Run (v2)",
      "version": "Cloud Run v2 (hashicorp/google ~> 6.12)",
      "category": "서버리스 컨테이너 런타임 (CD 타깃)",
      "role": "3개 서비스(web·api·simulator) 스케일-투-제로 운영, 내부 전용 인그레스 격리, 무트래픽 dev 프리뷰 및 카나리 트래픽 분할",
      "why": "유휴 시 0원(min_instance_count=0) 서버리스 과금과 내장 TLS 1.3·HTTP/2·리비전 트래픽 분할(카나리 1->100%)·10초 롤백을 월 $10 예산 안에서 구현하기 위해 채택했다.",
      "how": "settlebook-web만 공개 노출하고 settlebook-api와 external-simulator는 ingress=internal 및 Direct VPC Egress($0) 뒤에 격리해 운영한다.",
      "limit": "min=0 설정으로 유휴 후 첫 요청에 11~18초 콜드 스타트가 발생하며, 상용 2초 이하 SLA가 필요하면 Tier 1(min>=2) 전환이 필요하다.",
      "used_in": [
        {
          "path": "infra/terraform/cloudrun.tf",
          "note": "min=0, cpu_idle=true, $0 Direct VPC Egress, API/Simulator INTERNAL_ONLY 격리",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudrun.tf"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "dev 0% 태그 프리뷰(--no-traffic --tag=dev) 및 prod 계층 순차 카나리 배포",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        },
        {
          "path": "deploy/rollout.json",
          "note": "simulator -> api -> web 3계층 Cloud Run 카나리 매니페스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/rollout.json"
        }
      ],
      "primary_path": "infra/terraform/cloudrun.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudrun.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "google-cloud-sql",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Google Cloud SQL (PostgreSQL 18)",
      "version": "POSTGRES_18 · ENTERPRISE · db-f1-micro",
      "category": "관리형 관계형 데이터베이스",
      "role": "사설 IP 전용(공인 IP 없음), TLS 암호화 강제, 7일 PITR, Query Insights 기반 원장 데이터베이스 운영",
      "why": "PostgreSQL 18 패치·자동 백업·7일 시점 복구(PITR)·Query Insights·사설 IP TLS 강제를 직접 VM 관리 없이 운영하기 위해 채택했다.",
      "how": "Private Service Access 사설 IP 전용(공인 IPv4 0개), ENCRYPTED_ONLY TLS, 7일 PITR, lock_timeout/idle_in_transaction 플래그로 구성한다.",
      "limit": "Tier 0 단일 존 db-f1-micro는 지역 고가용성(HA)과 읽기 복제본이 없으며, 디스크 축소가 불가능해 스케일다운 시 디스크 크기를 유지해야 한다.",
      "used_in": [
        {
          "path": "infra/terraform/cloudsql.tf",
          "note": "ipv4_enabled=false, ssl_mode=ENCRYPTED_ONLY, PITR 7일, ZONAL, lifecycle postcondition",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudsql.tf"
        },
        {
          "path": "infra/terraform/checks.tf",
          "note": "커넥션 수학(max_instances*4+2 <= 25) 및 디스크 <=20GB 연속 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/checks.tf"
        }
      ],
      "primary_path": "infra/terraform/cloudsql.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudsql.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "google-artifact-registry",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Google Artifact Registry",
      "version": "Docker Format · asia-northeast3",
      "category": "컨테이너 이미지 레지스트리",
      "role": "서울 리전 불변 컨테이너 이미지(@sha256) 저장 및 최근 5개 버전 유지 자동 정리 정책",
      "why": "서울 리전(asia-northeast3) 내부에 서명·스캔된 불변(@sha256) 컨테이너 이미지를 보관하고 오래된 버전을 자동 정리해 저장 비용을 통제하기 위해 채택했다.",
      "how": "Cloud Run과 동일 리전에 이미지를 푸시하고 최근 5개 버전 유지 정리 정책으로 저장소를 관리한다.",
      "limit": "무료 구간(0.5 GiB)을 초과하면 소액 저장비가 발생하므로 정리 정책과 멀티스테이지 경량 이미지를 유지해야 한다.",
      "used_in": [
        {
          "path": "infra/terraform/gke.tf",
          "note": "google_artifact_registry_repository + keep_count=5 cleanup_policies 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/gke.tf"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "이미지 푸시 직후 RepoDigests @sha256 다이제스트 추출 및 불변 배포(S14)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        }
      ],
      "primary_path": "infra/terraform/gke.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/gke.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "google-secret-manager-vpc",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Google Cloud Secret Manager & VPC",
      "version": "GCP Managed (hashicorp/google ~> 6.12)",
      "category": "비밀 관리 · 사설 네트워크",
      "role": "DB 자격 증명·RS256 JWT 키 버전 관리 주입 및 사설 VPC/Direct VPC Egress/Private Service Access 격리",
      "why": "DB 비밀번호·RS256 개인키·웹훅 AES-GCM 키를 코드나 평문 환경변수가 아닌 버전 관리 시크릿으로 주입하고 내부 트래픽을 사설 VPC에 격리하기 위해 채택했다.",
      "how": "시크릿별 최소 권한 IAM으로 런타임 서비스 계정만 접근을 허용하고, Direct VPC Egress($0)로 유료 VPC Access Connector($15/월)를 제거했다.",
      "limit": "시크릿 버전이 6개를 넘으면 활성 버전당 $0.06/월이 과금되며, 자동 키 회전은 Tier 1 상용화 시 추가 구성한다.",
      "used_in": [
        {
          "path": "infra/terraform/secrets.tf",
          "note": "5종 비밀(DB 관리자/앱 비밀번호, JDBC URL, RSA 개인/공개키) 자동 복제 저장",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/secrets.tf"
        },
        {
          "path": "infra/terraform/network.tf",
          "note": "커스텀 VPC, 10.40.0.0/24 Direct VPC Egress 서브넷, Cloud SQL 사설 서비스 피어링",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/network.tf"
        },
        {
          "path": "infra/terraform/cloudarmor.tf",
          "note": "선택 GKE 모드용 Cloud Armor OWASP CRS WAF 및 로그인 속도 제한 정책",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/cloudarmor.tf"
        }
      ],
      "primary_path": "infra/terraform/secrets.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/secrets.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "google-cloud-billing",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Google Cloud Billing Budget & Catalog API",
      "version": "Billing Budgets · Catalog API v1",
      "category": "클라우드 비용 통제 · 단가 실측",
      "role": "크레딧 포함 월간 예산 경보(50/80/100%)와 서울 리전 실시간 SKU 단가·주문당 원가 시뮬레이션",
      "why": "크레딧 소진·오설정으로 인한 예기치 않은 클라우드 과금을 예산 경보와 공식 SKU 실시간 단가 조회로 이중 통제하기 위해 채택했다.",
      "how": "INCLUDE_ALL_CREDITS 50/80/100% 월 $10 예산 경보를 Terraform으로 선언하고, live_pricing.py가 서울 리전 공식 Billing Catalog API로 주문당 원가를 시뮬레이션한다.",
      "limit": "예산 경보는 알림 기반이며 하드 과금 차단은 오프라인 정적 비용 가드레일과 Infracost CI 게이트가 선행 차단한다.",
      "used_in": [
        {
          "path": "infra/terraform/iam_wif.tf",
          "note": "google_billing_budget.monthly_guard (INCLUDE_ALL_CREDITS, 50/80/100% 알림)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/iam_wif.tf"
        },
        {
          "path": "scripts/live_pricing.py",
          "note": "Google Cloud Billing Catalog API v1 서울 리전 실시간 단가 조회 및 원가 모델링",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/live_pricing.py"
        },
        {
          "path": ".github/workflows/weekly-ops-report.yml",
          "note": "주간 서비스 운영 리포트에서 실시간 단가 스냅샷 자동 수집",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/weekly-ops-report.yml"
        }
      ],
      "primary_path": "infra/terraform/iam_wif.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/iam_wif.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "terraform",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Terraform (IaC · Test · Check · Drift)",
      "version": "1.16.0",
      "category": "코드형 인프라 (Infrastructure as Code)",
      "role": "전체 GCP 리소스 선언적 관리, GCS 원격 상태, 생명주기 조건·연속 check·오프라인 mock 테스트·일일 읽기 전용 드리프트 감지",
      "why": "GCP 네트워크·Cloud Run·Cloud SQL·Pub/Sub·IAM WIF·모니터링을 선언적 코드와 원격 상태·오프라인 모의 테스트·드리프트 감시로 일관 관리하기 위해 채택했다.",
      "how": "GCS 원격 백엔드, 4개 연속 check 블록, 16개 mock 단위 테스트(gcp_stack.tftest.hcl), 서명 Git 태그(infra-prod-*) 격리 worktree 롤백으로 운용한다.",
      "limit": "상태 파일 외부의 수동 콘솔 변경은 일간 drift-check.yml과 check_deploy_status.py 고아 자원 감사로 보완 탐지한다.",
      "used_in": [
        {
          "path": "infra/terraform/versions.tf",
          "note": "backend 'gcs' 원격 상태 및 프로바이더 버전·user_project_override 고정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/versions.tf"
        },
        {
          "path": "infra/terraform/checks.tf",
          "note": "연속 검증 check 블록 3종(서버리스 0원·Cloud SQL 커넥션 예산·WIF 브랜치 잠금)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/checks.tf"
        },
        {
          "path": "infra/terraform/tests/gcp_stack.tftest.hcl",
          "note": "mock_provider + override_data 오프라인 단위 테스트 5종(expect_failures 포함)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/tests/gcp_stack.tftest.hcl"
        },
        {
          "path": ".github/workflows/drift-check.yml",
          "note": "매일 09:30 KST 읽기 전용 plan -detailed-exitcode -lock=false 드리프트 감지",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/drift-check.yml"
        }
      ],
      "primary_path": "infra/terraform/versions.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/versions.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "docker-compose",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Docker & Docker Compose",
      "version": "Multi-stage · Compose v5",
      "category": "컨테이너 패키징 · 로컬 오케스트레이션",
      "role": "비루트 최소 Alpine 멀티스테이지 이미지 빌드 및 로컬 PostgreSQL 18·Pub/Sub·OTEL 통합 기동",
      "why": "로컬 개발·실험실·3대 장애 훈련에서 운영과 동일한 PostgreSQL 18·Valkey 8·Pub/Sub 에뮬레이터·비루트 컨테이너를 재현하기 위해 채택했다.",
      "how": "멀티스테이지 Alpine Dockerfile(appuser·HEALTHCHECK)과 docker-compose.yml로 로컬 실스택을 원클릭 기동한다.",
      "limit": "로컬 Docker 환경은 Cloud Run GFE·IAM OIDC·Cloud SQL 프록시 동작을 100% 모사하지 못해 원격 합성 트래픽이 보완한다.",
      "used_in": [
        {
          "path": "frontend/Dockerfile",
          "note": "3단계 빌드(deps->builder->runtime), 비루트 nextjs(UID 1001), HEALTHCHECK",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/Dockerfile"
        },
        {
          "path": "backend/settlebook-api/Dockerfile",
          "note": "2단계 빌드(builder AOT 캐시 학습 -> runtime Alpine JRE 25), 비루트 appuser, Actuator readiness HEALTHCHECK",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/Dockerfile"
        },
        {
          "path": "docker-compose.yml",
          "note": "PostgreSQL 18 + Pub/Sub 에뮬레이터 + Grafana OTEL LGTM 로컬 개발 스택",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/docker-compose.yml"
        }
      ],
      "primary_path": "frontend/Dockerfile",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/frontend/Dockerfile",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "helm",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Helm",
      "version": "Chart API v2 · Helm v4.3.3",
      "category": "Kubernetes 패키지 매니저 (선택 GKE 모드)",
      "role": "3개 서비스 차트 템플릿화, 무중단 RollingUpdate·preStop 드레인·보안 컨텍스트·HPA·PodMonitoring 선언",
      "why": "향후 GKE(deploy_mode=gke) 전환 시 3개 서비스의 매니페스트·HPA·PodMonitoring·보안 컨텍스트를 환경별 값 파일로 패키지화하기 위해 유지한다.",
      "how": "values-prod.yaml 기준 무중단 RollingUpdate, preStop 드레인, 비루트 securityContext를 선언하고 매 PR마다 3/3 helm lint를 강제한다.",
      "limit": "기본 운영 모드는 비용 절감을 위해 Cloud Run 서버리스이며, Helm 차트는 선택 GKE 모드의 검증된 청사진으로 유지한다.",
      "used_in": [
        {
          "path": "deploy/helm/settlebook-api/Chart.yaml",
          "note": "settlebook-api Chart API v2 메타데이터 및 values-prod.yaml",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/helm/settlebook-api/Chart.yaml"
        },
        {
          "path": "deploy/helm/settlebook-api/templates/deployment.yaml",
          "note": "maxUnavailable: 0, preStop 10s, readOnlyRootFilesystem, seccompProfile RuntimeDefault",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/helm/settlebook-api/templates/deployment.yaml"
        },
        {
          "path": "deploy/helm/settlebook-web/templates/ingress.yaml",
          "note": "GCE Ingress + ManagedCertificate + FrontendConfig 라우팅",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/helm/settlebook-web/templates/ingress.yaml"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "3개 차트 대상 helm lint 자동 문법 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        }
      ],
      "primary_path": "deploy/helm/settlebook-api/Chart.yaml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/helm/settlebook-api/Chart.yaml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "argocd",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Argo CD (GitOps)",
      "version": "argoproj.io/v1alpha1 · v3.x",
      "category": "선언적 GitOps 지속적 배포 (선택 GKE 모드)",
      "role": "Git 저장소와 클러스터 상태 자동 동기화(selfHeal, prune), AppProject 권한 경계, 불변 태그 PR 릴리스",
      "why": "선택 GKE 운영 모드에서 Git 단일 정본과 클러스터 상태를 자동 동기화(GitOps)하고 권한 경계를 AppProject로 제한하기 위해 구성했다.",
      "how": "selfHeal·prune 활성화와 불변 이미지 태그 PR 기반 배포(cd-image-release.yml)로 선언적 클러스터 동기화를 정의한다.",
      "limit": "기본 서버리스 운영에서는 비활성 상태이며, GKE 상시 클러스터($73+/월) 전환 시에만 활성화한다.",
      "used_in": [
        {
          "path": "deploy/argocd/applications.yaml",
          "note": "3개 Helm Application(automated: prune=true, selfHeal=true)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/argocd/applications.yaml"
        },
        {
          "path": "deploy/argocd/project-settlebook.yaml",
          "note": "허용 sourceRepos 및 대상 네임스페이스 제한 AppProject",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/argocd/project-settlebook.yaml"
        },
        {
          "path": ".github/workflows/cd-image-release.yml",
          "note": "CVE·SBOM·SLSA 통과 후 values-prod.yaml 이미지 태그를 커밋 SHA로 갱신하는 GitOps PR",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/cd-image-release.yml"
        }
      ],
      "primary_path": "deploy/argocd/applications.yaml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/argocd/applications.yaml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "canary-rollout-lab",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Progressive Delivery & Canary Rollout (canary-rollout-lab)",
      "version": "pinned SHA b73134a3b33b",
      "category": "점진적 배포 · 자동 롤백 · SQL 마이그레이션 가드",
      "role": "3계층 순차 카나리(1→5→25→50→100%), 30분 감시 자동 롤백, 10초 비상 수동 롤백, 파괴적 SQL 차단(S05/S06)",
      "why": "1%->5%->25%->50%->100% 점진적 카나리 승격, 30분 자동 롤백, 10초 비상 롤백, 파괴적 SQL 차단(S05/S06)을 검증된 외부 고정 커밋 엔진으로 표준화하기 위해 채택했다.",
      "how": "40자 커밋 SHA로 고정 체크아웃해 deploy/rollout.json 임계치(최소 표본 15/10, 오류율 2%, p95 4s)와 SQL 마이그레이션 가드를 집행한다.",
      "limit": "표본이 부족한 저트래픽 시간대에는 synthetic-traffic.yml(canary-fill)로 대조군·카나리 동등 예열이 필요하다.",
      "used_in": [
        {
          "path": "deploy/rollout.json",
          "note": "1,5,25,50 단계·불변 다이제스트 필수·오류율/p95/크래시 롤백 임계치 매니페스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/rollout.json"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "simulator->api 선행 승격 후 web 카나리 1단계 개방 + 실패 시 S11 자동 롤백",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        },
        {
          "path": ".github/workflows/rollout-control.yml",
          "note": "빌드 없이 10~20초 만에 실행하는 사람 승인 advance/promote 및 비상 rollback",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/rollout-control.yml"
        },
        {
          "path": ".github/workflows/canary-watchdog.yml",
          "note": "30분 주기 Cloud Monitoring 기준선 대비 카나리 퇴행 감시 및 자동 롤백",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/canary-watchdog.yml"
        }
      ],
      "primary_path": "deploy/rollout.json",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/rollout.json",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "workload-identity-federation",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "Workload Identity Federation (Keyless OIDC)",
      "version": "google-github-actions/auth v3 (SHA 고정)",
      "category": "무키 클라우드 인증 (CD 보안)",
      "role": "장기 JSON 서비스 계정 키 없이 GitHub Actions OIDC 단기 토큰을 GCP IAM 단기 액세스 토큰으로 교환",
      "why": "유출 시 장기 피해가 큰 정적 GCP JSON 서비스 계정 키를 완전히 제거하고 GitHub Actions OIDC 단기 토큰만 허용하기 위해 채택했다.",
      "how": "repository_owner·refs/heads/main·job_workflow_ref·environment 조건으로 deployer/rollback/drift-ro 3개 서비스 계정을 엄격 분리한다.",
      "limit": "워크플로 파일명이나 환경 이름이 바뀌면 WIF attribute_condition과 IAM 바인딩도 Terraform에서 함께 갱신해야 한다.",
      "used_in": [
        {
          "path": "infra/terraform/iam_wif.tf",
          "note": "OIDC 풀·프로바이더 및 repository_owner/repository/refs/heads/main attribute_condition 잠금",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/iam_wif.tf"
        },
        {
          "path": "infra/terraform/checks.tf",
          "note": "wif_repository_owner_guard 연속 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/checks.tf"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "id-token: write 기반 무키 GCP 인증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        }
      ],
      "primary_path": "infra/terraform/iam_wif.tf",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/iam_wif.tf",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "cyclonedx-sbom",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "CycloneDX SBOM",
      "version": "1.6 (Trivy 생성)",
      "category": "소프트웨어 자재 명세서 (공급망 투명성)",
      "role": "컨테이너 3종의 OS·앱 패키지 구성 요소를 기계 판독 가능한 JSON으로 추출해 라이선스·취약점 추적",
      "why": "프로덕션 컨테이너 3종의 OS·애플리케이션 패키지 구성을 기계 판독 가능한 표준 자재 명세서로 남겨 취약점·라이선스를 추적하기 위해 채택했다.",
      "how": "Trivy로 3종 이미지의 CycloneDX JSON을 생성해 check_license_policy.py 입력으로 검증하고 워크플로 아티팩트로 보존한다.",
      "limit": "정적 빌드 시점 스냅샷이므로 런타임 신규 CVE는 일간 security.yml 재스캔으로 추적한다.",
      "used_in": [
        {
          "path": ".github/workflows/security.yml",
          "note": "3종 컨테이너 CycloneDX SBOM 생성·라이선스 정책 검증·아티팩트 보관",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "릴리스 직전 이미지 3종 SBOM 생성 및 오픈소스 라이선스 컴플라이언스 게이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        }
      ],
      "primary_path": ".github/workflows/security.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "slsa-provenance",
      "domain": "03-infra-and-cd",
      "domain_title": "03. 인프라 · 지속적 배포(CD) · 공급망",
      "name": "SLSA v1.0 Build Provenance",
      "version": "actions/attest-build-provenance v4",
      "category": "빌드 출처 암호화 증명 (공급망 무결성)",
      "role": "Artifact Registry에 푸시된 @sha256 컨테이너 다이제스트에 서명된 SLSA v1.0 빌드 출처 증명서 부착",
      "why": "Artifact Registry에 배포되는 컨테이너 이미지가 변조 없이 본 저장소의 공식 GitHub Actions 워크플로에서 빌드되었음을 암호학적으로 증명하기 위해 채택했다.",
      "how": "불변 @sha256 다이제스트 푸시 직후 actions/attest-build-provenance로 서명된 SLSA v1.0 출처 증명서를 발급한다.",
      "limit": "증명서 생성은 배포 파이프라인에서 수행하며, Cloud Run 측 Binary Authorization 강제 검증은 상용 전환 시 선택 활성화한다.",
      "used_in": [
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "settlebook-api/external-simulator/settlebook-web @sha256 SLSA v1.0 출처 증명",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        },
        {
          "path": ".github/workflows/cd-image-release.yml",
          "note": "GitOps 릴리스 PR 생성 전 3종 이미지 다이제스트 증명",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/cd-image-release.yml"
        }
      ],
      "primary_path": ".github/workflows/deploy-cloudrun.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/03-infra-and-cd.md"
    },
    {
      "id": "github-actions",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "GitHub Actions & Ephemeral App Tokens",
      "version": "ubuntu-24.04 · 40자 SHA 고정 · 13개 워크플로",
      "category": "지속적 통합 · 지속적 배포 오케스트레이션",
      "role": "재사용 가능한 CI(workflow_call), 보안·비용·드리프트·주간 리포트 자동화, 최소 권한 GitHub App 단기 토큰",
      "why": "PR 검증, 보안·비용·드리프트·카오스·주간 리포트·사람 승인 배포를 단일 플랫폼에서 무우회 필수 상태 검사로 자동화하기 위해 채택했다.",
      "how": "전 워크플로에 ubuntu-24.04·40자 SHA 액션 고정·최소 권한 permissions·권한 분리 잡·단기 GitHub App 토큰을 적용한다.",
      "limit": "공용 러너 대기열 지연이나 월간 실행 시간 제약이 있을 수 있으나, 어떤 경우에도 필수 CI 검사 우회는 금지한다.",
      "used_in": [
        {
          "path": ".github/workflows/ci.yml",
          "note": "4개 잡(source-header, backend-verify, frontend-verify, infra-and-security) 재사용 CI",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        },
        {
          "path": ".github/workflows/weekly-report.yml",
          "note": "actions/create-github-app-token + GraphQL 서명 커밋 주간 리포트 PR",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/weekly-report.yml"
        },
        {
          "path": "scripts/create_verified_pr_commit.py",
          "note": "GitHub GraphQL createCommitOnBranch 기반 서버 서명 Verified 커밋 생성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/create_verified_pr_commit.py"
        },
        {
          "path": ".github/workflows/codeql.yml",
          "note": "Java 25·TypeScript·Python·GitHub Actions 4개 언어 CodeQL security-extended 정적 애플리케이션 보안 분석(SAST)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/codeql.yml"
        },
        {
          "path": ".github/workflows/weekly-tech-stack-link-check.yml",
          "note": "매주 월요일 09:45 KST 기술 스택 공식 문서·HTML 앵커·오픈소스 코드 슬라이스 자동 실측",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/weekly-tech-stack-link-check.yml"
        }
      ],
      "primary_path": ".github/workflows/ci.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "tflint",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "TFLint",
      "version": "0.64.0",
      "category": "Terraform 정적 분석 린터 (CI)",
      "role": "오프라인 Terraform 추천 규칙 집합으로 폐기 문법·미사용 선언·미문서화 변수 정적 차단",
      "why": "terraform validate가 잡지 못하는 폐기 문법, 미사용 선언, 미문서화·미타입 변수를 오프라인 정적 분석으로 조기 차단하기 위해 채택했다.",
      "how": "infra/terraform/.tflint.hcl의 recommended 프리셋과 6개 추가 규칙을 매 PR infra-and-security 잡에서 실행한다.",
      "limit": "GCP 라이브 리소스 할당량이나 런타임 권한 오류는 검증하지 못하며, 실제 적용 시 plan/apply 단계가 확인한다.",
      "used_in": [
        {
          "path": "infra/terraform/.tflint.hcl",
          "note": "terraform recommended preset + unused_declarations/typed_variables/documented_variables 강제",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/.tflint.hcl"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "terraform-linters/setup-tflint(40자 SHA 고정)으로 매 PR 자동 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        },
        {
          "path": "Makefile",
          "note": "make gcp-validate 로컬 인프라 일괄 검증 포함",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/Makefile"
        }
      ],
      "primary_path": "infra/terraform/.tflint.hcl",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/.tflint.hcl",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "checkov",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Checkov",
      "version": "v12 (Action) · 3.3.10",
      "category": "IaC · Dockerfile · 워크플로 정적 보안 스캐너 (CI)",
      "role": "Dockerfile과 GitHub Actions 워크플로의 보안 오구성을 하드 게이트(soft_fail: false)로 차단",
      "why": "Dockerfile과 GitHub Actions 워크플로의 컨테이너 권한 상승·보안 오구성을 하드 게이트로 자동 차단하기 위해 채택했다.",
      "how": "security.yml에서 dockerfile·github_actions 프레임워크를 soft_fail=false로 실행해 0건 위반을 강제한다.",
      "limit": "의도적 수동 입력(workflow_dispatch)에 대한 CKV_GHA_7만 명시 제외하며, 추가 정책 예외는 코드 리뷰가 필요하다.",
      "used_in": [
        {
          "path": ".github/workflows/security.yml",
          "note": "framework: dockerfile,github_actions 하드 게이트(soft_fail: false)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml"
        },
        {
          "path": "infra/terraform/iam_wif.tf",
          "note": "인라인 감사 사유 주석(# checkov:skip=CKV_GCP_125)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/iam_wif.tf"
        }
      ],
      "primary_path": ".github/workflows/security.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "trivy",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Trivy",
      "version": "v0.74.0 (Action v0.36.0)",
      "category": "취약점 · IaC 오구성 · SBOM 통합 스캐너 (CI/CD)",
      "role": "Terraform·Docker 설정 오구성 차단, 컨테이너 3종 HIGH/CRITICAL CVE 게이트, SARIF 보안 탭 업로드, CycloneDX SBOM 생성",
      "why": "IaC 오설정(Terraform·Helm·Docker), 컨테이너 3종 OS/앱 CVE, SARIF 코드 스캐닝, CycloneDX SBOM을 단일 스캐너로 통합하기 위해 채택했다.",
      "how": "ci.yml·security.yml·배포 워크플로에서 CRITICAL/HIGH exit-code 1 하드 게이트와 SARIF 업로드를 수행한다.",
      "limit": "ignore-unfixed=true 적용 시 아직 업스트림 패치가 없는 취약점은 차단하지 않으므로 일간 재스캔으로 패치 출시 즉시 탐지한다.",
      "used_in": [
        {
          "path": ".github/workflows/ci.yml",
          "note": "trivy config HIGH/CRITICAL exit-code=1 게이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        },
        {
          "path": ".github/workflows/security.yml",
          "note": "IaC + 컨테이너 3종 CVE 게이트 + SARIF 업로드 + CycloneDX SBOM",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml"
        },
        {
          "path": ".github/workflows/deploy-cloudrun.yml",
          "note": "릴리스 직전 이미지 3종 Pre-release CVE 차단",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/deploy-cloudrun.yml"
        }
      ],
      "primary_path": ".github/workflows/ci.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "infracost",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Infracost & 오프라인 정적 비용 가드레일",
      "version": "CLI v2.24.0 / v0.10.47 + check_cost_guardrails.py",
      "category": "클라우드 FinOps 비용 게이트 (CI)",
      "role": "Terraform 변경분 월간 추정 비용 산출(정가 <=$20, 실부담 <=$10) + API 키 없이 동작하는 오프라인 정적 비용 가드레일",
      "why": "Terraform 변경으로 월 실부담 $10 상한을 넘는 리소스(NAT, GKE, 고사양 DB 등)가 PR에서 머지되는 비용 사고를 사전 차단하기 위해 채택했다.",
      "how": "오프라인 정적 비용 가드레일(check_cost_guardrails.py)과 Infracost(Gross <= $20, Net <= $10) 이중 게이트를 cost.yml에서 강제한다.",
      "limit": "트래픽 변동성 사용량은 infracost-usage.yml 가정치에 의존하므로 실제 과금은 Cloud Billing 예산 경보가 보완한다.",
      "used_in": [
        {
          "path": "infracost.yml",
          "note": "infra/terraform 서버리스 변수 및 infracost-usage.yml 사용량 모델 연결",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infracost.yml"
        },
        {
          "path": ".github/workflows/cost.yml",
          "note": "오프라인 정적 가드레일 + Infracost v2/v1 월 정가 $20/실부담 $10 상한 및 PR 코멘트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/cost.yml"
        },
        {
          "path": "infra/terraform/check_cost_guardrails.py",
          "note": "API 키 없이 min=0·cpu_idle·db-f1-micro·VPC 커넥터 금지를 정적 강제",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/infra/terraform/check_cost_guardrails.py"
        }
      ],
      "primary_path": "infracost.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/infracost.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "gitleaks",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Gitleaks",
      "version": "v8.30.1 (Action v3.0.0)",
      "category": "비밀 유출 탐지 (CI · Git pre-push 훅)",
      "role": "전체 커밋 이력 및 푸시 직전 발신 커밋 범위에서 API 키·개인키·토큰 유출을 fail-closed 차단",
      "why": "API 키·개인키·토큰이 Git 커밋 이력이나 로컬 푸시에 실수로 포함되는 비밀 유출 사고를 차단하기 위해 채택했다.",
      "how": "로컬 .githooks/pre-push에서 발신 커밋을 fail-closed 검사하고, CI/Security에서 fetch-depth: 0 전체 이력을 스캔한다.",
      "limit": "패턴 기반 탐지이므로 테스트용 가짜 비밀은 .gitleaks.toml에 최소 범위로만 허용하고 실제 키는 Secret Manager에만 둔다.",
      "used_in": [
        {
          "path": ".gitleaks.toml",
          "note": "기본 규칙 확장 및 최소 허용 경로 지정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.gitleaks.toml"
        },
        {
          "path": ".githooks/pre-push",
          "note": "공개 저장소 푸시 직전 SSH 전용·금지 경로·gitleaks git --redact 강제 차단",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.githooks/pre-push"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "fetch-depth: 0 전체 커밋 이력 비밀 스캔",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        }
      ],
      "primary_path": ".gitleaks.toml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.gitleaks.toml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "actionlint-shellcheck",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "actionlint & ShellCheck",
      "version": "actionlint v1.7.12 · ShellCheck",
      "category": "CI 워크플로 · 셸 스크립트 정적 분석",
      "role": "GitHub Actions YAML 구문·표현식 타입·권한 오류와 워크플로 내장 bash 스크립트 결함(SC 코드)을 동시 차단",
      "why": "GitHub Actions YAML 표현식 오타·컨텍스트 오용과 워크플로 인라인 셸 스크립트 주입·쿼팅 결함을 푸시 전·CI에서 차단하기 위해 채택했다.",
      "how": "SHA-256 검증된 actionlint v1.7.12 바이너리와 내장 shellcheck를 전체 .github/workflows/*.yml에 실행한다.",
      "limit": "외부 호출 Python 스크립트 내부 로직은 검사하지 않으므로 ruff와 scripts/test_*.py가 보완한다.",
      "used_in": [
        {
          "path": ".github/workflows/ci.yml",
          "note": "SHA-256 검증된 actionlint v1.7.12 + 러너 내장 shellcheck 자동 연계",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        },
        {
          "path": "Makefile",
          "note": "make lint 로컬 워크플로 검증 포함",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/Makefile"
        }
      ],
      "primary_path": ".github/workflows/ci.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "source-header",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "source-header",
      "version": "pinned SHA e3b8c121f6a4",
      "category": "문서·코드 헤더 및 4절 주석 계약 린터 (CI · pre-commit)",
      "role": "모든 파일의 YAML 헤더와 소스·테스트 파일의 [왜][동작][확인][한계] 4절 주석을 커밋·CI에서 엄격 강제",
      "why": "모든 소스·테스트·문서가 작성 이유·동작·검증·한계([왜][동작][확인][한계])와 YAML 메타데이터를 일관 유지하도록 기계 강제하기 위해 채택했다.",
      "how": "PreToolUse 훅(삭제 차단), git pre-commit 훅, CI source-header --strict 3겹으로 헤더와 4절 주석을 보호한다.",
      "limit": "형식·필수 절 존재를 기계 검증하며, 주석 내용이 실제 코드 변경을 정확히 반영하는지는 code_doc_impact_guard와 리뷰가 보완한다.",
      "used_in": [
        {
          "path": ".source-header.json",
          "note": "검사 포함·제외 경로 및 *.bak 격리 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.source-header.json"
        },
        {
          "path": ".githooks/pre-commit",
          "note": "커밋 직전 fix --staged + lint --staged --strict fail-closed 실행",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.githooks/pre-commit"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "전용 source-header 잡에서 전체 저장소 strict 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        }
      ],
      "primary_path": ".source-header.json",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.source-header.json",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "docsync",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "docsync",
      "version": "v2.1.0 (pinned SHA 47be8c12ca58)",
      "category": "오프라인 결정론적 문서일치·프로젝트 문서 매트릭스·README 규격·슬롯·SVG 배지 (CI · 로컬 CLI)",
      "role": "프로젝트 유형별 필수 문서 매트릭스·통일 5절 README 가독성 규격 검증, 원시 산출물 재파싱 기반 facts.v1.json 생성, README 마커 슬롯 자동 주입 및 오프라인 WCAG SVG 배지 생성",
      "why": "README·GUIDE·배지의 테스트 수·커버리지·변이 점수가 코드와 어긋나는 문서 거짓말을 원천 차단하기 위해 채택했다.",
      "how": "12개 원시 산출물을 재파싱해 SHA-256 봉인된 facts.v1.json을 만들고, 5개 마커 슬롯과 3개 SVG 배지를 오프라인 strict 검증한다.",
      "limit": "주간 스냅샷 갱신 시점(weekly-report.yml)과 최신 PR 사이 일시적 수치 차이가 날 수 있어 facts 생성 커밋 해시를 함께 표기한다.",
      "used_in": [
        {
          "path": ".docsync.json",
          "note": "schema_version 2 선언적 문서 매트릭스·README 규격·원시 수집기·마커 슬롯·오프라인 배지 매니페스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.docsync.json"
        },
        {
          "path": "Makefile",
          "note": "docsync-sync 및 docsync-check 로컬 검증 타깃",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/Makefile"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "source-header 잡 내 40자리 커밋 해시 고정 복합 액션으로 오프라인 문서일치 게이트 강제",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        },
        {
          "path": ".github/workflows/weekly-report.yml",
          "note": "주간 검증 리포트 생성 직후 docsync v2 사실 원장·배지·README 슬롯 자동 동기화 및 엄격 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/weekly-report.yml"
        },
        {
          "path": ".github/workflows/weekly-ops-report.yml",
          "note": "주간 운영 리포트 생성 직후 docsync v2 사실 원장·배지·README 슬롯 자동 동기화 및 엄격 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/weekly-ops-report.yml"
        }
      ],
      "primary_path": ".docsync.json",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.docsync.json",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "sonarqube",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "SonarQube Community",
      "version": "sonarqube:community · scanner-cli 11",
      "category": "정적 코드 품질 · 보안 핫스팟 게이트 (CI)",
      "role": "매 PR마다 임시 SonarQube 서비스 컨테이너를 기동해 Java 25(JaCoCo 연동)와 TypeScript 품질 게이트 검증",
      "why": "Java 25와 TypeScript의 인지 복잡도(S3776), 버그, 취약점, 보안 핫스팟, JaCoCo 커버리지를 단일 품질 게이트로 차단하기 위해 채택했다.",
      "how": "매 PR마다 임시 PostgreSQL 17 + SonarQube Community 컨테이너를 기동해 -Dsonar.qualitygate.wait=true로 병합을 제어한다.",
      "limit": "임시 컨테이너 기동과 스캔에 약 6~9분이 소요되며, 과거 PR 간 히스토리 추세 저장 없이 PR 단위 품질 게이트로 동작한다.",
      "used_in": [
        {
          "path": "sonar-project.properties",
          "note": "Java 25 바이트코드·JaCoCo XML·frontend/src 멀티 언어 분석 범위 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/sonar-project.properties"
        },
        {
          "path": ".github/workflows/sonar.yml",
          "note": "임시 PostgreSQL 17 + SonarQube 컨테이너 기동 후 -Dsonar.qualitygate.wait=true 게이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/sonar.yml"
        }
      ],
      "primary_path": "sonar-project.properties",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/sonar-project.properties",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "dependabot",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Dependabot",
      "version": "version: 2",
      "category": "의존성 자동 보안 패치 (CI)",
      "role": "Gradle·npm·Docker·Terraform·GitHub Actions 5개 생태계의 주간 그룹화 버전 업데이트 PR 자동 생성",
      "why": "Gradle·npm·Docker·Terraform·GitHub Actions 5대 생태계의 보안 패치와 버전 노후화를 수동 추적 없이 자동화하기 위해 채택했다.",
      "how": ".github/dependabot.yml에서 5개 생태계 그룹화 주간 업데이트 PR을 열고 전체 필수 CI 통과 후 병합한다.",
      "limit": "메이저 업그레이드가 lint·계약 규칙과 충돌할 수 있어 모든 Dependabot PR도 무우회 필수 CI를 통과해야 한다.",
      "used_in": [
        {
          "path": ".github/dependabot.yml",
          "note": "매주 월요일 09:00 KST 5개 생태계 그룹 업데이트 및 호환 불가 메이저 버전 제외 규칙",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/dependabot.yml"
        }
      ],
      "primary_path": ".github/dependabot.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/dependabot.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "npm-audit-license-gate",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "npm audit & SPDX 오픈소스 라이선스 게이트",
      "version": "npm (Node 24) · check_license_policy.py",
      "category": "의존성 취약점 · 라이선스 컴플라이언스 (CI/CD)",
      "role": "프론트엔드 MODERATE 이상 취약점 차단 및 Gradle·npm·CycloneDX SBOM 전체 대상 재귀 SPDX 라이선스 정책 강제",
      "why": "프론트엔드 중등급(moderate) 이상 취약점과 Apache-2.0 상용 납품에 위배되는 강카피레프트(AGPL/SSPL/순수 GPL) 라이선스 혼입을 차단하기 위해 채택했다.",
      "how": "npm audit --audit-level=moderate와 재귀 SPDX 파서(check_license_policy.py)로 npm·Gradle POM·컨테이너 CycloneDX SBOM을 fail-closed 검사한다.",
      "limit": "권고 DB에 아직 등록되지 않은 제로데이 취약점은 탐지할 수 없으며, 신규 패키지 라이선스 미식별 시 license-policy.json 확인이 필요하다.",
      "used_in": [
        {
          "path": ".github/workflows/security.yml",
          "note": "npm audit --audit-level=high 및 check_license_policy.py 통합 게이트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml"
        },
        {
          "path": "license-policy.json",
          "note": "Allow/Notice/Deny(AGPL/GPL/SSPL/BUSL) 정책 및 앱/OS PURL 분리 규칙",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/license-policy.json"
        },
        {
          "path": "scripts/check_license_policy.py",
          "note": "OR/AND/WITH 재귀 하강 SPDX 평가기로 Apache-2.0 호환성 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/check_license_policy.py"
        }
      ],
      "primary_path": ".github/workflows/security.yml",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/security.yml",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "junit-5",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "JUnit (Jupiter API · Platform 6.1.3)",
      "version": "Platform 6.1.3 (Boot 4.2 정렬)",
      "category": "Java 테스트 실행 프레임워크",
      "role": "단위·WebMVC 슬라이스·실제 PostgreSQL/PubSub 통합·동시성·계약 회귀 9계층 백엔드 테스트 실행",
      "why": "단위·WebMVC·Testcontainers·계약·동시성·적대적 보안 9계층 백엔드 검증을 표준 플랫폼 위에서 실행·XML 수집하기 위해 채택했다.",
      "how": "JUnit Platform 6.1.3과 @Nested·@ParameterizedTest로 71+ 스위트를 실행하고 원시 XML을 docsync·검증 리포트에 봉인한다.",
      "limit": "테스트 자체의 단언 품질 부족은 JUnit만으로 탐지할 수 없어 PITest 변이 테스트(90% 게이트)로 보완한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "useJUnitPlatform() 및 junit-platform-launcher:6.1.3 버전 정렬",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/WebMvcSliceTest.java",
          "note": "MockMvc 기반 경량 컨트롤러·보안 슬라이스 테스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/WebMvcSliceTest.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java",
          "note": "도메인 모델 불변식 순수 단위 테스트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "archunit",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "ArchUnit",
      "version": "1.5.1",
      "category": "아키텍처 경계 피트니스 테스트 (CI)",
      "role": "바이트코드·소스 정적 분석으로 도메인 순수성·전 모듈 균일 DDD-1 4계층·JPA/jOOQ 경계·Lombok @Setter/@Data 금지 등 54규칙(+ external-simulator 8규칙) 강제",
      "why": "DDD-1 4계층, 순수 금융 코어(부동소수점·IO 금지), JPA/jOOQ CQRS, 열린 금융 캐시 금지(#44)가 코드 리뷰 실수로 무너지는 것을 빌드 시점 차단하기 위해 채택했다.",
      "how": "바이트코드 및 소스 임포트 스캔으로 settlebook-api 54규칙과 external-simulator 8규칙(총 62규칙)을 매 PR 강제한다.",
      "limit": "구조·의존성 경계만 검증하며 비즈니스 수식 정확성은 속성·차분·정형 검증이 담당한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java",
          "note": "54개 @ArchTest 규칙으로 패키지 의존성·전 모듈 균일 DDD 계층·응용→API 역의존 차단·순환 의존·엔티티 불변성 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java"
        },
        {
          "path": "backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java",
          "note": "8개 @ArchTest 규칙으로 시뮬레이터 전 모듈 균일 4계층·도메인 순수성·무순환 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "quicktheories",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "jqwik & QuickTheories",
      "version": "jqwik 1.9.3 · QuickTheories 0.26",
      "category": "속성 기반 · 상태 머신 · 메타모픽 테스트",
      "role": "무작위 주문·수수료·할인·부분 환불 입력 생성, ActionChain 상태 머신 참조 모델 대조, 메타모픽 관계(MR-1~6) 및 자동 반례 축소(Shrinking) 검증",
      "why": "예시 몇 건으로는 놓치는 경계값·반올림 1원 누수·상태 전이 순열·합계 상쇄 오류를 수천 건 무작위 생성과 자동 축소로 반증하기 위해 채택했다.",
      "how": "jqwik(집합론·ActionChain·메타모픽·독립 차분 오라클)과 QuickTheories(PITest 호환 L1 속성)를 고정 시드로 매 PR 실행한다.",
      "limit": "확률적 탐색이므로 고정 시드 외 전체 상태 공간 완전 증명은 Z3 SMT와 TLA+ 모델 체킹이 보완한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java",
          "note": "QuickTheories 2,500+ 무작위 정산 시나리오에서 차변합=대변합 및 원단위 보존 불변식 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java",
          "note": "jqwik @Property 2,000건 생성·축소로 정산 항등식·역분개 상계·다회 부분 환불 부가세 0원 해소 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java",
          "note": "jqwik ActionChain 4종 상태 머신(부분 환불·회계 전표·아웃박스·회계 기간) 참조 모델 전 단계 대조",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/verification/FinancialStateMachineActionChainTest.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java",
          "note": "jqwik 6대 메타모픽 관계(MR-1~6: 역분개 대합·누진 순열 불변·단조성·구간 가법성·k-분할 동치·A/B 반대칭) 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/settlement/domain/engine/SettlementPropertyBasedTest.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "testcontainers",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Testcontainers Java",
      "version": "Spring Boot 4.2 관리 (PostgreSQL · GCloud · Grafana)",
      "category": "실제 컨테이너 기반 통합 테스트 (CI)",
      "role": "임시 PostgreSQL 18·GCP Pub/Sub 에뮬레이터 컨테이너를 기동해 RLS·파티션·동시성·jOOQ 코드 생성을 실환경 검증",
      "why": "H2 같은 인메모리 DB 모의로는 검증 불가능한 PostgreSQL 18 월별 파티션·FORCE RLS·자문 락·EXPLAIN ANALYZE·Valkey 8 TLS·Pub/Sub를 실컨테이너로 검증하기 위해 채택했다.",
      "how": "CI와 로컬 Docker 데몬에서 임시 PostgreSQL 18·Valkey 8·Pub/Sub 컨테이너를 기동해 통합·동시성·장애 테스트를 실행한다.",
      "limit": "Docker 런타임이 필요하고 단위 테스트보다 실행 시간이 길어 순수 도메인 테스트와 계층을 분리해 운영한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java",
          "note": "@ServiceConnection 기반 PostgreSQL 18 컨테이너 자동 바인딩",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java"
        },
        {
          "path": "backend/settlebook-api/src/test/java/com/settlebook/api/M3PubSubEmulatorIntegrationTest.java",
          "note": "PubSubEmulatorContainer 기반 실제 발행/구독/ack 통합 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/M3PubSubEmulatorIntegrationTest.java"
        },
        {
          "path": "backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java",
          "note": "빌드 시점 임시 PostgreSQL 18 기동으로 jOOQ 코드 생성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/test/java/com/settlebook/api/TestcontainersConfiguration.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "jacoco-pitest",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "JaCoCo & PITest",
      "version": "JaCoCo 0.8.16 · PITest 1.19.0",
      "category": "코드 커버리지 · 바이트코드 변이 테스트 (CI)",
      "role": "전체 줄 >=80%·핵심 패키지 줄 >=90%/분기 >=80% 강제 + 핵심 28패턴 바이트코드 변이 살상률 >=90%로 테스트 변별력 실측",
      "why": "실행만 되고 검증하지 않는 허위 테스트를 걸러내기 위해 줄/분기 커버리지(JaCoCo)와 바이트코드 변이 사멸률(PITest >= 90%)을 함께 강제하기 위해 채택했다.",
      "how": "JaCoCo(전역 줄 80% · 금융 코어 줄 90%/분기 80%)와 PITest 1.19.0(핵심 28개 패턴 90% 사멸)을 Gradle check/pitest 게이트로 집행한다.",
      "limit": "PITest는 바이트코드 변이 실행 비용이 커 핵심 금융·보안·캐시·통계 28개 클래스 패턴에 집중 적용한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "jacocoTestCoverageVerification 규칙 및 pitest mutationThreshold=80(핵심 정산·아웃박스 클래스)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": ".github/workflows/ci.yml",
          "note": "./gradlew check pitest 실행 및 XML 리포트 아티팩트 업로드",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/.github/workflows/ci.yml"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "k6",
      "domain": "04-ci-security-and-quality",
      "domain_title": "04. 지속적 통합(CI) · 보안 · 품질 검증",
      "name": "Grafana k6",
      "version": "k6 (Go 기반 부하 엔진)",
      "category": "성능 · 무중단 부하 검증",
      "role": "웹훅 대량 수집·24만 행 키셋 원장 조회·롤아웃 무중단 스모크 부하 시나리오 및 p95/오류율 임계치 검증",
      "why": "HikariCP pool=4 포화 부하 차단(503), 120 RPS 혼합 트래픽 대사 0원 유지, A/A 통계 건전성, 무중단 배포 스모크를 실부하로 계측하기 위해 채택했다.",
      "how": "loadtest/k6/*.js 시나리오로 로컬 실스택과 원격 Cloud Run(synthetic-traffic.yml)에 부하를 인가해 p95·오류율 임계치를 검증한다.",
      "limit": "단일 부하 생성기 환경에서는 대규모 다지역 분산 DDoS 특성까지 재현하지 못하며, 운영 부하 테스트는 저용량 제한으로 실행한다.",
      "used_in": [
        {
          "path": "loadtest/k6/webhook-ingestion-load.js",
          "note": "고동시성 HMAC 서명 배달 웹훅 수집 부하 스크립트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/loadtest/k6/webhook-ingestion-load.js"
        },
        {
          "path": "loadtest/k6/ledger-keyset-query-load.js",
          "note": "키셋 페이지네이션 원장 조회 지연 실측 스크립트",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/loadtest/k6/ledger-keyset-query-load.js"
        },
        {
          "path": "loadtest/k6/zero-downtime-smoke.js",
          "note": "롤아웃 중 HTTP 5xx 0건 무중단 스모크 검증",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/loadtest/k6/zero-downtime-smoke.js"
        }
      ],
      "primary_path": "loadtest/k6/webhook-ingestion-load.js",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/loadtest/k6/webhook-ingestion-load.js",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/04-ci-security-and-quality.md"
    },
    {
      "id": "opentelemetry",
      "domain": "05-observability",
      "domain_title": "05. 관측성 · 추적 · 지표",
      "name": "OpenTelemetry Java",
      "version": "BOM 1.69.0",
      "category": "분산 추적 · 관측성 표준",
      "role": "W3C TraceContext 전파, HTTP/DB/gRPC 구간(Span) 추적, OTLP 내보내기 및 Spring Boot OTEL 통합",
      "why": "웹 게이트웨이·API·DB·시뮬레이터 간 분산 요청을 벤더 중립 W3C TraceContext 표준 스팬과 로그 상관관계(traceId/spanId)로 추적하기 위해 채택했다.",
      "how": "spring-boot-starter-opentelemetry와 MDC 로깅을 연결해 요청별 traceId·spanId·tenantId를 구조화 로그와 OTLP 엔드포인트로 내보낸다.",
      "limit": "JDBC 단위 SQL 바인딩 프록시(p6spy 등)는 의도적으로 제외하고 Cloud SQL Query Insights로 쿼리 지연을 관측한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "spring-boot-starter-opentelemetry + opentelemetry-bom:1.69.0 버전 고정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "OTLP 추적·샘플링 및 구조화 로그 traceId/spanId 상관관계 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        },
        {
          "path": "docker-compose.yml",
          "note": "로컬 Grafana OTEL LGTM(Tempo/Prometheus/Loki) 수신 스택 연결",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/docker-compose.yml"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/05-observability.md"
    },
    {
      "id": "micrometer",
      "domain": "05-observability",
      "domain_title": "05. 관측성 · 추적 · 지표",
      "name": "Micrometer",
      "version": "1.x (Spring Boot 4.2.0 관리)",
      "category": "애플리케이션 지표 파사드",
      "role": "정산 대사·아웃박스·회로 차단기·JVM 지표를 벤더 중립 MeterRegistry로 계측해 Prometheus 포맷으로 노출",
      "why": "부하 차단(503), 회로 차단기 상태, 캐시 히트/폴백, HMAC 유예 키 사용량 같은 비즈니스·회복성 지표를 벤더 중립 계측 API로 노출하기 위해 채택했다.",
      "how": "MeterRegistry 카운터·타이머로 핵심 장애·보안 지표를 계측하고 /actuator/prometheus 및 통합 테스트 단언에 연결한다.",
      "limit": "고카디널리티 태그(주문 ID·사용자 ID 등)를 넣으면 메모리 폭발 위험이 있어 저카디널리티 열거형 태그만 허용한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
          "note": "MeterRegistry 커스텀 대사 불일치 카운터·타이머 계측",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java",
          "note": "Resilience4j TaggedCircuitBreakerMetrics를 MeterRegistry에 바인딩",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java"
        }
      ],
      "primary_path": "backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/05-observability.md"
    },
    {
      "id": "prometheus",
      "domain": "05-observability",
      "domain_title": "05. 관측성 · 추적 · 지표",
      "name": "Prometheus",
      "version": "v3.1.0 (GKE Managed · 로컬 LGTM)",
      "category": "시계열 지표 수집 · 경보",
      "role": "/actuator/prometheus 풀(Pull) 방식 지표 수집 및 Google Managed Prometheus PodMonitoring 연동",
      "why": "애플리케이션과 JVM·HikariCP·Resilience4j 시계열 지표를 표준 Pull 포맷으로 수집하고 GKE/로컬 Grafana 대시보드와 연동하기 위해 채택했다.",
      "how": "/actuator/prometheus 스크래핑 엔드포인트와 deploy/helm PodMonitoring 선언으로 지표를 수집한다.",
      "limit": "Tier 0 Cloud Run 서버리스 환경에서는 상시 Prometheus 서버를 띄우지 않고 Cloud Monitoring 로그 기반 지표와 합성 프로브로 대체한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "micrometer-registry-prometheus 런타임 의존성 추가",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "deploy/helm/settlebook-api/templates/podmonitoring.yaml",
          "note": "GKE Google Managed Prometheus PodMonitoring 스크래핑 선언",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/deploy/helm/settlebook-api/templates/podmonitoring.yaml"
        },
        {
          "path": "backend/settlebook-api/src/main/resources/application.yaml",
          "note": "Actuator prometheus 엔드포인트 노출 설정",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/resources/application.yaml"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/05-observability.md"
    },
    {
      "id": "p6spy",
      "domain": "05-observability",
      "domain_title": "05. 관측성 · 추적 · 지표",
      "name": "P6Spy",
      "version": "3.9.1",
      "category": "JDBC SQL 관측 · 이상 탐지",
      "role": "JPA(상태 변경 CUD)·jOOQ(복잡 정산 집계)·행 수준 보안 배관이 공유하는 단일 DataSource에서 바인딩 파라미터 비노출 SQL 템플릿과 4대 이상 징후(슬로우·N+1·위험 패턴·오류)를 통합 관측",
      "why": "JPA(CUD)·jOOQ(복잡 정산 집계)·RLS 배관이 각각 다른 로깅 경로를 타던 한계를 해소하고, 단일 DataSource 블랙박스에서 슬로우·N+1·위험 SQL·오류를 개인정보 유출 없이 탐지해 주간 LLM SQL 감사관에 연계하기 위해 채택했다.",
      "how": "BeanPostProcessor가 기본 dataSource 빈만 P6DataSource로 감싸 SimpleJdbcEventListener로 ? 템플릿과 실행 시간만 계측하고, 운영은 4대 이상 징후만 P6SPY_SQL_ANOMALY JSONL과 Micrometer 지표로, CI는 전체 스냅샷을 SHA-256 봉인 SQL 리포트로 집계한다.",
      "limit": "보안 정책(PIPA·OWASP A09)상 바인딩 실제 값은 절대 기록하지 않으며, Flyway 관리자 연결(settlebook_admin)은 최소 권한 격리 유지를 위해 별도 분리 유지한다.",
      "used_in": [
        {
          "path": "backend/settlebook-api/build.gradle.kts",
          "note": "p6spy:p6spy:3.9.1(Apache-2.0) 직접 의존성 추가(Spring Boot 4.2 + Java 25 AOT 호환)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpyDataSourceConfig.java",
          "note": "BeanPostProcessor로 기본 dataSource 빈만 P6DataSource로 래핑(Flyway admin DataSource 격리 유지)",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpyDataSourceConfig.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/SettlebookP6SpyJdbcEventListener.java",
          "note": "statementInformation.getSql()(플레이스홀더 ? 원형)만 수집하고 getSqlWithValues() 전면 차단",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/SettlebookP6SpyJdbcEventListener.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlNormalizer.java",
          "note": "리터럴 '[REDACTED]' 치환·CWE-117 정제·RLS_PLUMBING/DDL/CUD/SELECT 분류·위험 패턴 탐지",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlNormalizer.java"
        },
        {
          "path": "backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlTelemetryRegistry.java",
          "note": "4대 이상 징후 판정·Micrometer 카운터·P6SPY_SQL_ANOMALY JSONL 출력 및 리포트 JSONL 내보내기",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlTelemetryRegistry.java"
        },
        {
          "path": "scripts/generate_sql_telemetry_report.py",
          "note": "파라미터 비노출 JSONL 집계·민감정보 유출 차단·SHA-256 봉인 SQL 리포트(latest.json · SQL_QUERY_REPORT.md) 생성",
          "github_url": "https://github.com/coralstay/settlebook/blob/main/scripts/generate_sql_telemetry_report.py"
        }
      ],
      "primary_path": "backend/settlebook-api/build.gradle.kts",
      "primary_github_url": "https://github.com/coralstay/settlebook/blob/main/backend/settlebook-api/build.gradle.kts",
      "domain_doc_url": "https://github.com/coralstay/settlebook/blob/main/docs/tech-stack/05-observability.md"
    }
  ]
};
