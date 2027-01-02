#!/usr/bin/env python3
# ---
# title: scripts.docs.showcase_catalog
# description: Settlebook GitHub Pages 정적 쇼케이스 실측 실험·아키텍처 계층·핵심 문서 기둥 정적 메타데이터 정본
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-25'
# updated_date: '2027-01-02'
# ---
# [왜] Settlebook 정적 GitHub Pages 쇼케이스의 실측 실험 8종, 모듈 계층 6종, 핵심 설계 문서 목록을
#   빌더 로직과 분리해 단일 정본으로 유지하고, 모든 참조 경로·명령어를 결정론적으로 감사한다.
# [동작] 입력: 없음(정적 상수 튜플·사전) ->
#   처리: 저장소 URL, 라이브 Cloud Run URL, 실험 8종 정의, 모듈 계층 6종 정의, 핵심 문서 기둥 9종 정의 제공 ->
#   출력: scripts/docs/site_data.py가 코드베이스 실측값과 결합해 docs/data.json을 조립한다.
# [확인] python3 -B scripts/docs/build_site.py --check --strict --json, scripts/docs/test_showcase_site.py, ruff check, source-header lint.
# [한계] 정적 메타데이터의 수치와 파일 개수는 하드코딩하지 않고 scripts/docs/site_data.py가 저장소 원시 산출물에서 동적 결합한다.

"""Curated catalog definitions for the Settlebook GitHub Pages showcase."""

from __future__ import annotations

from typing import Any

REPO_URL = "https://github.com/coralstay/settlebook"
BLOB_BASE = f"{REPO_URL}/blob/main"
LIVE_APP_URL = "https://settlebook-web-nwdgfa6bwq-du.a.run.app"
PAGES_URL = "https://coralstay.github.io/settlebook/"

EXPERIMENT_DEFINITIONS: tuple[dict[str, Any], ...] = (
    {
        "id": "01-c1-webhook-contention",
        "order": 1,
        "category": "concurrency",
        "category_label": "동시성 · 정합성",
        "title": "C1. 매장 정산 쓰기 락 — 정액제 vs 누진제 동시 웹훅 경합",
        "summary": (
            "중복 웹훅 선차단과 정액제 무잠금·월매출 조회 생략으로 동일 워밍업(W=2, R=5) 대조에서 "
            "정액제(wall 57 ms · freshP50 47 ms)가 누진제(wall 110 ms · freshP50 82 ms) 대비 1.93배 단축되고 "
            "쓰기 스큐·오류 0건을 유지한다."
        ),
        "tools": ["PostgreSQL 18", "Advisory Lock", "Idempotency"],
        "metrics_badge": "정액 57 ms vs 누진 110 ms · 오류 0건",
        "command": "make experiment SCENARIO=C1",
        "followup_command": (
            "make experiment-compare BEFORE=docs/reports/experiments/baseline.json "
            "AFTER=docs/reports/experiments/after.json"
        ),
        "evidence_path": "docs/reports/experiments/after.json",
        "evidence_source": "experiment_c1",
    },
    {
        "id": "02-c2-r4-voucher-dispatch",
        "order": 2,
        "category": "concurrency",
        "category_label": "동시성 · 회복성",
        "title": "C2 · R4. 단일 전표 8스레드 폭주 억제 및 Read-Before-Retry",
        "summary": (
            "동일 전표에 8스레드가 동시 전송을 시도할 때 외부 ERP POST 호출을 8 -> 1회로 수렴해 "
            "Resilience4j 회로 차단기 오작동(OPEN -> CLOSED)을 방지하고, 504 타임아웃 재시도 시 "
            "선조회 GET 1회로 중복 발행을 차단한다."
        ),
        "tools": ["Resilience4j", "Single-Flight", "Read-Before-Retry"],
        "metrics_badge": "ERP POST 8 -> 1회 · 차단기 CLOSED",
        "command": "make experiment SCENARIO=C2",
        "followup_command": "make experiment SCENARIO=R4",
        "evidence_path": "docs/reports/experiments/after.json",
        "evidence_source": "experiment_c2_r4",
    },
    {
        "id": "03-c3-r1-r3-reconciliation",
        "order": 3,
        "category": "concurrency",
        "category_label": "3자 대사 · 격리",
        "title": "C3 · R1~R3. 스냅샷 격리 및 외부 정본 2계층 차집합 대사",
        "summary": (
            "실시간 대사 시 스냅샷 고정 시점과 5분 유예로 찢어진 읽기 0건·진행 중 거짓 경보 3 -> 0건을 "
            "달성하고, 웹훅 무음 유실(R1)·ERP 수동 삭제/고아(R2)·합계 상쇄 키 불일치(R3)를 외부 2계층 대사로 3/3 탐지한다."
        ),
        "tools": ["REPEATABLE READ", "Tier-2 Diff", "jOOQ"],
        "metrics_badge": "거짓 경보 3 -> 0 · 외부 장애 3/3 탐지",
        "command": "make experiment SCENARIO=C3",
        "followup_command": "make experiment SCENARIO=R1",
        "evidence_path": "docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md",
        "evidence_source": "experiment_c3_r1_r3",
    },
    {
        "id": "04-pg18-ablation-keyset",
        "order": 4,
        "category": "database",
        "category_label": "데이터베이스 · SQL",
        "title": "PostgreSQL 18 24만 행 5단계 변인 소거 실측 (ADR-0002)",
        "summary": (
            "대칭 LOGGED 24만 행 원장(워밍업 3회 + 15회 반복)에서 복합 인덱스(4.8배), 키셋 탐색(87~142배 · "
            "공유 버퍼 -99.85%), 월별 RANGE 파티션 11/12 프루닝 기여도를 개별 분리 실측했다(S0 26.534 ms -> S4 0.115 ms)."
        ),
        "tools": ["PostgreSQL 18", "RANGE Partition", "Keyset Seek"],
        "metrics_badge": "26.534 -> 0.115 ms (230.7배) · 버퍼 -99.67%",
        "command": "./backend/gradlew -p backend :settlebook-api:test --tests '*M4ReconciliationAndQueryOptimizationTest*'",
        "followup_command": "make sql-guard",
        "evidence_path": "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
        "evidence_source": "pg18_ablation",
    },
    {
        "id": "05-caching-6layer-live",
        "order": 5,
        "category": "caching",
        "category_label": "6계층 캐싱 · Fail-Fast",
        "title": "전 계층(L1~L6) 단일 권위 캐싱(A안) · 단일 RTT MGET · 사설 CA TLS (ADR-0007)",
        "summary": (
            "열린 금융 금액은 ArchUnit #44와 no-store로 전면 차단하고, 허용 4종만 Tier 0 로컬 Caffeine 또는 "
            "Tier 1/2 중앙 Valkey 8 단독(단일 RTT MGET · 사설 CA TLS · 재기동 0->1 오염 차단)으로 서빙해 "
            "1,000 req/s에서 p50 0.88 ms · p95 4.38 ms · 회로 차단기 오발 22,657 -> 0건을 달성했다."
        ),
        "tools": ["Valkey 8 MGET", "Private-CA TLS", "ArchUnit #44"],
        "metrics_badge": "1,000 RPS p50 0.88 ms · CB 오발 0건 · 실스택 8/8",
        "command": "./backend/gradlew -p backend :settlebook-api:test --tests '*RuntimeResilienceAndValkeyHardeningIntegrationTest*'",
        "followup_command": (
            "python3 scripts/ops/verify_caching_strategy_live.py --api-url http://127.0.0.1:18080 "
            "--web-url http://127.0.0.1:13000 --require-valkey"
        ),
        "evidence_path": "docs/specs/CACHING_STRATEGY.md",
        "evidence_source": "caching_live",
    },
    {
        "id": "06-k6-capacity-hikaricp",
        "order": 6,
        "category": "load-runtime",
        "category_label": "부하 · 스케일아웃",
        "title": "k6 실부하 수용량 · pool=4 과부하 503 차단 · Cycle 1 비정상 경로 견고화",
        "summary": (
            "pool=4 쓰기 폭주(200 RPS)에서 미처리 HTTP 500 209건을 0건(503 Retry-After: 2)으로 제거하고 "
            "p95를 4,417 -> 1,945 ms(-56%), max를 13,691 -> 5,809 ms(-58%)로 단축했으며, "
            "mixed 120 RPS 실패 0.00% · 3자 대사 오차 0 KRW · A/A p=0.9774를 유지한다."
        ),
        "tools": ["k6", "HikariCP 503 Shed", "RemoteIpValve"],
        "metrics_badge": "HTTP 500 209 -> 0건 · p95 -56% · 대사 0 KRW",
        "command": "k6 run -e SCENARIO_MODE=mixed loadtest/k6/settlement-capacity-ramp.js",
        "followup_command": "k6 run -e SCENARIO_MODE=ux_analytics_mixed loadtest/k6/settlement-capacity-ramp.js",
        "evidence_path": "loadtest/k6/settlement-capacity-ramp.js",
        "evidence_source": "k6_capacity",
    },
    {
        "id": "07-java25-aot-coldstart",
        "order": 7,
        "category": "load-runtime",
        "category_label": "런타임 · 카나리 배포",
        "title": "Java 25 Ahead-of-Time Cache + Unpacked 컨테이너 콜드 스타트 단축",
        "summary": (
            "Java 25 AOT Cache(JEP 514/515)와 Spring Boot unpacked 레이아웃 적용으로 1 vCPU 콜드 스타트 중앙값을 "
            "settlebook-api 17.17s -> 11.01s(-35.9%), external-simulator 4.58s -> 2.30s(-49.8%)로 단축했다."
        ),
        "tools": ["Java 25 AOT", "Cloud Run v2", "Canary 1->100%"],
        "metrics_badge": "API -35.9% (11.01s) · Sim -49.8% (2.30s)",
        "command": "make rollout-status",
        "followup_command": "make pricing && make deploy-status",
        "evidence_path": "docs/specs/DEPLOYMENT_STRATEGY.md",
        "evidence_source": "java25_aot",
    },
    {
        "id": "08-nine-layer-verification",
        "order": 8,
        "category": "load-runtime",
        "category_label": "9계층 검증 · docsync",
        "title": "백엔드 9계층 · 프론트엔드 · 인프라 · 보안 기계 실측 봉인",
        "summary": (
            "원시 XML/JSON 산출물 SHA-256 봉인과 docsync v2 재파싱으로 JUnit·ArchUnit·JaCoCo·PITest·Vitest·"
            "Trivy·Gitleaks·Terraform·Helm 지표를 단일 사실 원장(facts.v1.json)에서 자동 동기화한다."
        ),
        "tools": ["JUnit 5", "PITest", "docsync v2"],
        "metrics_badge": "JUnit 523/523 · PIT 83.72% · Trivy 0/0",
        "command": "make report-check && make docsync-check",
        "followup_command": "make verify-cost && make tech-stack-check && make site-check",
        "evidence_path": "docs/docsync/facts.v1.json",
        "evidence_source": "facts_snapshot",
    },
)

ARCHITECTURE_LAYER_DEFINITIONS: tuple[dict[str, Any], ...] = (
    {
        "id": "layer-pure-core",
        "layer": "Layer 1 · Pure Core",
        "name": "순수 함수형 정산·복식부기·통계 코어",
        "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java",
        "count_key": "core_java_files",
        "count_unit": "Java 코어 파일",
        "responsibilities": "원화 오버플로 차단, 반올림·로열티 전략, 복식부기 차대변 균형, 누적 비례 부분 환불, 2표본 Z·SRM 검정",
        "components": ["kernel/", "settlement/domain/", "order/domain/", "CsvCellSanitizer"],
        "gates": ["PITest 94% (임계치 90%)", "jqwik PBT·ActionChain·메타모픽·차분", "Checkstyle CC<=7"],
        "verify_cmd": "./backend/gradlew -p backend :settlebook-api:pitest",
        "limit": "외부 입출력·프레임워크 의존성 0개 유지(ArchUnit 강제); 통화 단위는 원화(KRW) 정수 한정",
    },
    {
        "id": "layer-persistence",
        "layer": "Layer 2 · Persistence",
        "name": "PostgreSQL 18 · Flyway V1~V24 · JPA 쓰기 / jOOQ 읽기 · P6Spy",
        "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java",
        "count_key": "persistence_files",
        "count_unit": "영속성·SQL 파일",
        "responsibilities": "월별 RANGE 파티션·DEFAULT 오염 격리(V22)·비슈퍼유저 분리 역할 타임아웃(V24), 비슈퍼유저 FORCE RLS, @Version 낙관적 잠금, SKIP LOCKED 아웃박스, P6Spy 바인딩 비노출 SQL 관측·4대 이상 탐지, 커버링 인덱스·REPEATABLE READ",
        "components": ["db/migration/V1~V24", "domain/", "tenancy/", "jOOQ Repositories", "P6Spy"],
        "gates": ["ArchUnit 54/54", "sql-guard S05/S06", "Testcontainers PG 18"],
        "verify_cmd": "./backend/gradlew -p backend :settlebook-api:test --tests '*ArchitectureBoundaryTest*'",
        "limit": "키셋 탐색은 임의 페이지 점프 미지원; 신규 월 진입 전 파티션 자동 생성(V9) 유지 필수",
    },
    {
        "id": "layer-security-caching",
        "layer": "Layer 3 · Security & Caching",
        "name": "보안 · 실시간 JWT 회수 · B2B 컴플라이언스 · 6계층 캐싱",
        "source_path": "backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java",
        "count_key": "security_caching_files",
        "count_unit": "보안·캐싱·실험 파일",
        "responsibilities": "RS256 다중 JWKS·sid/pwd_ver 실시간 회수·PathContainer 퍼센트 인코딩 정규화·원자 MFA 복구코드·전역 자문 락·RemoteIpValve, 오프보딩 BEFORE_COMMIT/AFTER_COMMIT L4·CDN 즉시 퇴출, 단일 권위 캐싱(Caffeine OR 중앙 Valkey 8 MGET·사설 CA TLS)",
        "components": ["security/", "admin/", "analytics/", "caching/", "feature/"],
        "gates": ["ArchUnit #44/#54", "Cycle 2 보안·회수 통합", "Valkey 8 TLS·Fail-Open"],
        "verify_cmd": "./backend/gradlew -p backend :settlebook-api:test --tests '*SecurityAndFinancialHardeningCycle2IntegrationTest*'",
        "limit": "Tier 0($0~$10/월)은 V21 8B 에포크로 운영하며 유료 Memorystore Valkey·Cloud CDN은 Tier 1 전환 시 활성화",
    },
    {
        "id": "layer-simulator",
        "layer": "Layer 4 · External Simulator",
        "name": "배달 플랫폼 3사 · 외부 회계 ERP 카오스 시뮬레이터",
        "source_path": "backend/external-simulator/src/main/java/com/settlebook/simulator/ExternalSimulatorApplication.java",
        "count_key": "simulator_java_files",
        "count_unit": "시뮬레이터 Java 파일",
        "responsibilities": "배달의민족·쿠팡이츠·요기요 HMAC-SHA256 웹훅 생성, 외부 ERP 503/504 타임아웃·수동 삭제·고아 전표 카오스 주입",
        "components": ["delivery/", "erp/", "chaos/", "ExternalSimulatorArchitectureTest"],
        "gates": ["Java 25 AOT 2.30s", "HMAC-SHA256", "C2/R1~R4 재현"],
        "verify_cmd": "./backend/gradlew -p backend :external-simulator:check",
        "limit": "상용 배달사·ERP 비공개 가맹점 인증 대신 계약 스키마와 장애 패턴 검증 전용",
    },
    {
        "id": "layer-frontend",
        "layer": "Layer 5 · Bulletproof React",
        "name": "Next.js 16 + React 19 운영 7메뉴 · 실험실 5메뉴 콘솔",
        "source_path": "frontend/src/proxy.ts",
        "count_key": "frontend_files",
        "count_unit": "TS/TSX·E2E 파일",
        "responsibilities": "운영·실험실 워크스페이스 분리, Nonce CSP · /sim/* JWT/Cookie 제거 · Fail-Closed · ..; 경로 탈출 차단, authGeneration 세션 부활 차단 · 지터 Web Lock 갱신, SUPER_ADMIN 전 계층 tenantId 전파 · <main key> 격리, 무리렌더 토스트/텔레메트리 · 가변 폰트 CSS -65%",
        "components": ["features/* (15모듈)", "proxy.ts", "OpenAPI 1:1 계약", "Playwright E2E"],
        "gates": ["Vitest 382/382 (fast-check 차분·증분)", "ESLint TS<=7/TSX<=8", "CSS 36.6 KB gzip"],
        "verify_cmd": "npm --prefix frontend run verify",
        "limit": "브라우저 E2E는 모킹 API 기반 standalone 빌드 검증; 실클라우드 라이브 E2E는 별도 합성 트래픽 워크플로 수행",
    },
    {
        "id": "layer-infra-automation",
        "layer": "Layer 6 · IaC & Verification",
        "name": "GCP Terraform · 카나리 배포 · k6 부하 · 자동 검증 CLI",
        "source_path": "infra/terraform/cloudrun.tf",
        "count_key": "infra_scripts_files",
        "count_unit": "IaC·배포·스크립트 파일",
        "responsibilities": "Tier 0/1/2 Cloud Run v2(WAF LB 인그레스·OIDC) + Cloud SQL 18(6432 풀링/5432 Flyway·database_flags) + Valkey 8 + 조건부 Cloud NAT, 상용 프로필 보존 배포·GKE RemoteIpValve·Argo CD HPA 격리",
        "components": ["infra/terraform/", "deploy/", "loadtest/k6/", "scripts/"],
        "gates": ["Terraform 16/16", "Helm 3/3", "Trivy 0/0 · $10 가드"],
        "verify_cmd": "make gcp-validate && make test-pricing && make site-check",
        "limit": "월 실부담 $10 상한 준수를 위해 단일 존 db-f1-micro·min=0 유지(상용 고가용성 전환 시 별도 승인)",
    },
)

REFERENCE_PILLAR_DEFINITIONS: tuple[dict[str, Any], ...] = (
    {
        "id": "pillar-start-here",
        "badge": "START HERE · 업무별 절차",
        "title": "START HERE — 기능 추가 · 스키마 변경 · 버그 수정 · 배포 표준 체크리스트",
        "summary": "신규 API·Flyway 마이그레이션·규칙 변경·프론트엔드 화면·CI/Terraform 변경 시 사전 확인부터 커밋·PR·배포 완료까지 따르는 6대 업무별 실무 안내서.",
        "path": "START_HERE.md",
        "embed_markdown": False,
    },
    {
        "id": "pillar-fitness-functions",
        "badge": "피트니스 함수 · 5중 근거 계보",
        "title": "아키텍처 피트니스 함수 단일 정본 (88종 · 6대 영역 100% 역방향 커버리지)",
        "summary": "백엔드·정형 검증·k6·프론트엔드·인프라·보안·카오스·P6Spy SQL·SSOT 전 게이트의 코드 줄 범위·워크플로·1차 표준/ADR·실측 증거 5중 근거 매트릭스.",
        "path": "docs/specs/fitness-functions/README.md",
        "embed_markdown": False,
    },
    {
        "id": "pillar-slices-hub",
        "badge": "액터 · 12개 수직 슬라이스",
        "title": "액터·관점·수직 슬라이스 온보딩 허브 (catalog.json 단일 정본)",
        "summary": "7대 액터, 5대 독자 5분 진입 경로, 4대 관점 12개 수직 슬라이스와 OpenAPI 76경로·Flyway 27테이블·워크플로 19종·화면 14종 100% 역방향 커버리지 정본.",
        "path": "docs/specs/slices/README.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-blueprint",
        "badge": "해부도 · 3단계 목표",
        "title": "00. 전체 파일 의존성 역추적 해부도 (1차 -> 2차 -> 3차 목표)",
        "summary": "백엔드 순수 코어·Flyway V1~V24·보안/캐싱·Bulletproof React·Terraform/k6/스크립트를 의존성 순서로 연결한 전체 지도.",
        "path": "docs/anatomy/00_full_dependency_blueprint.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-caching",
        "badge": "6계층 캐싱 정본",
        "title": "전 계층(L1~L6) 단일 권위 캐싱 전략 및 실측 검증 명세서",
        "summary": "금융 API no-store 실측 근거, 단일 권위 계층(A안), 중앙 Valkey 단일 RTT MGET·사설 CA TLS·Cycle 1 전후 k6 실측 대조.",
        "path": "docs/specs/CACHING_STRATEGY.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-zero-one-krw",
        "badge": "집합론적 1원 오차 증명",
        "title": "1원 오차 불허의 집합론적·정수 보존 증명 명세서",
        "summary": "합계 비교 상쇄 착시(R3) 반례, 키 단위 차집합 대사 필요충분조건(MATCHED ⇔ P = L), 누적 정수 안분 1원 잔차 소거 및 3대 장애 무유실 증명.",
        "path": "docs/specs/ZERO_ONE_KRW_PROOF.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-strategies-roadmap",
        "badge": "15대 횡단 전략 로드맵",
        "title": "전 계층(L1~L6) 시스템 아키텍처 전략 로드맵 (01~15)",
        "summary": "캐싱 전략과 동등한 층위의 15대 시스템 전략(동시성·멱등성·과부하·일관성·보안·카오스·FinOps·프론트엔드·반증) 현황과 Cycle 1~6·PR #106~#108 해소 이력.",
        "path": "docs/reference/SYSTEM_STRATEGIES_ROADMAP.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-adr-0001",
        "badge": "ADR-0001 · 아키텍처",
        "title": "핵심 아키텍처 및 기술 스택 결정 (DDD + JPA + jOOQ)",
        "summary": "Java 25, Spring Boot 4.2, 제3정규형 테이블 상한, 쓰기/읽기 분리, 9계층 테스트 피라미드 설계 결정 기록.",
        "path": "docs/adr/0001-architecture-and-tech-stack.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-adr-0002",
        "badge": "ADR-0002 · PG 18 소거 실측",
        "title": "PostgreSQL 18 월별 범위 파티셔닝·복합 인덱스·키셋 5단계 실측",
        "summary": "24만 행 대칭 LOGGED 원장에서 복합 인덱스(4.8배)·키셋(87~142배)·파티션 프루닝 기여도를 분리 검증한 기록.",
        "path": "docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-adr-0004",
        "badge": "ADR-0004 · 2계층 대사",
        "title": "2계층 외부 정본 3자 대사 및 회계기간 이중 승인 아키텍처",
        "summary": "내부 1계층 대사의 맹점(R1~R3)을 외부 정본 2계층 차집합 대사와 Read-Before-Retry로 해결한 설계 기록.",
        "path": "docs/adr/0004-two-tier-external-ground-truth-reconciliation.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-adr-0008",
        "badge": "ADR-0008 · DDD-1 · React F1",
        "title": "백엔드 DDD-1 4계층 및 프론트엔드 Bulletproof React F1 구조",
        "summary": "백엔드 api/application/domain/infra 4계층, ArchUnit 49규칙, 프론트엔드 features/{components,hooks,model} 경계 결정.",
        "path": "docs/adr/0008-ddd-and-bulletproof-react-structure.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-adr-0014",
        "badge": "ADR-0014 · Pub/Sub 버퍼 · 장애 훈련",
        "title": "Google Cloud Pub/Sub 원시 웹훅 버퍼(A안) 및 3대 장애 무유실 아키텍처",
        "summary": "월 10 GiB 무료 구간($0.00/월) 엣지 원시 웹훅 Pub/Sub 선적재, 7일 보존·5회 DLT, Valkey·DB·WAS 강제 종료 0건 유실·0원 대사 실측.",
        "path": "docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md",
        "embed_markdown": True,
    },
    {
        "id": "pillar-sla",
        "badge": "SLA/SLO · 용량 계약",
        "title": "서비스 수준 계약(SLA)·목표(SLO) 및 6단계 스케일아웃 명세서",
        "summary": "99.5% 가용성 SLO, 오류 예산, 리틀의 법칙 기반 Tier 0/1/2 용량 한계 및 HikariCP 6단계 스케일아웃 임계치.",
        "path": "docs/reference/SLA_SLO_CONTRACT.md",
        "embed_markdown": False,
    },
    {
        "id": "pillar-deploy",
        "badge": "서버리스 카나리 · 롤백",
        "title": "Cloud Run v2 3계층 카나리·50:50 A/B·블루-그린 배포 전략",
        "summary": "1->5->25->50->100% 단계 승격, 10초 비상 롤백, 비공개 Direct VPC Egress 및 $10 비용 가드레일 설계.",
        "path": "docs/specs/DEPLOYMENT_STRATEGY.md",
        "embed_markdown": False,
    },
    {
        "id": "pillar-owasp",
        "badge": "OWASP · STRIDE 감사",
        "title": "OWASP Top 10 · API Security · STRIDE 보안 감사 리포트",
        "summary": "F1~F6 취약점 조치 이력, RS256 다중 키 회전, TOTP MFA, Nonce CSP, 행 수준 보안 격리 검증 기록.",
        "path": "docs/security/owasp-audit-report.md",
        "embed_markdown": False,
    },
)
