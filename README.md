---
title: Settlebook 플랫폼 개요
description: '배달 매출 통합 정산 및 회계 자동 전표화 백엔드 플랫폼 아키텍처·실행·배포 안내'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2027-01-01'
---

# Settlebook

[![검증 체계](docs/badges/verification.svg)](docs/docsync/VERIFICATION.md)
[![커버리지](docs/badges/coverage.svg)](docs/docsync/VERIFICATION.md)
[![변이 테스트](docs/badges/mutation.svg)](docs/docsync/VERIFICATION.md)

<!-- docsync:start id="verification.summary" -->
> **표준 문서일치 요약 (`docsync v2`)**: 종합 판정 **`PASS`** · `JUnit 523/523` (`71 스위트`) · `ArchUnit 49/49` · `JaCoCo 줄 92.8% / 분기 73.98%` · `PIT 변이 83.72% (792/946)` · `Vitest 307/307` — [표준 실측 리포트](docs/docsync/VERIFICATION.md)
<!-- docsync:end id="verification.summary" -->

- **소개**: 외식 프랜차이즈·다점포 기업을 위한 배달 매출 통합 정산 및 회계 자동 전표화 플랫폼입니다. 복수 배달 플랫폼 이벤트를 수집·정규화하고 버전 관리되는 정산 규칙으로 불변 복식부기 원장·트랜잭션 아웃박스 전표 발행·3자 차액 대사를 수행합니다.
- **실측 · 특징**: 커밋된 원시 산출물 기준 <!-- ds:readme.live_metrics -->`JUnit 523/523` (`ArchUnit 49/49`), `JaCoCo` 줄 `92.8%`·분기 `73.98%`, `PIT` 변이 사멸률 `83.72%` (`792/946`), `Vitest 307/307`, `Trivy` `CRITICAL 0 / HIGH 0건`, 서버리스 월 추정 정가 `$15.04 USD` (크레딧 적용 실부담 `$0.0`)<!-- /ds:readme.live_metrics -->. 대용량 조회는 5단계 변인 소거(`3`워밍업+`15`반복)로 키셋(`87~142배`)·복합 인덱스(`4.8배`)·파티션 프루닝 기여도를 분리 실측했고, `C1` 동시성은 워밍업 `2`회·교차 `5`회 반복에서 정액제(`57ms`)가 누진제(`110ms`) 대비 `1.93배` 단축됨을 확인했습니다. Java 25 Ahead-of-Time Cache (사전 컴파일 캐시) + unpacked 컨테이너 적용으로 `1 vCPU` 콜드 스타트 기동 중앙값을 `settlebook-api` `-35.9%`(`17.17s → 11.01s`), `external-simulator` `-49.8%`(`4.58s → 2.30s`) 단축했습니다.
- **웹 · API**: 라이브 운영 콘솔 [`https://settlebook-web-nwdgfa6bwq-du.a.run.app`](https://settlebook-web-nwdgfa6bwq-du.a.run.app) (`Cloud Run v2`, `asia-northeast3`) · [GitHub Pages 쇼케이스 · 반증 기반 코드베이스 해부 9장](https://coralstay.github.io/settlebook/) · [HTTP/REST API 설계](docs/adr/0003-http-rfc-and-rest-api-design.md) · [`contracts/openapi/settlebook-v1.openapi.json`](contracts/openapi/settlebook-v1.openapi.json) (`76개 경로`)
- **설계 · 운영 문서**: [업무별 시작 안내서 (`START_HERE.md`)](START_HERE.md) · [아키텍처 (`ADR-0001`)](docs/adr/0001-architecture-and-tech-stack.md) · [ADR 전체 (`0001~0018`)](docs/adr/README.md) · [피트니스 함수 정본 (`91종`)](docs/specs/fitness-functions/README.md) · [코드 연동 명세 (`docs/specs/`)](docs/specs/README.md) ([배포](docs/specs/DEPLOYMENT_STRATEGY.md) · [캐싱](docs/specs/CACHING_STRATEGY.md) · [1원 오차 증명](docs/specs/ZERO_ONE_KRW_PROOF.md)) · [프로젝트 표준·참고 (`docs/reference/`)](docs/reference/README.md) ([SRE](docs/reference/SRE_OPERATIONS_STANDARD.md) · [SLA/SLO](docs/reference/SLA_SLO_CONTRACT.md) · [SaaS·KISA 규제](docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)) · [CI/CD 가이드](docs/runbooks/cicd-and-code-review.md) · [장애 런북](docs/runbooks/incident-response.md) · [보안 감사](docs/security/owasp-audit-report.md) · [기술 스택 66종](docs/tech-stack/README.md) · [상세 가이드](docs/GUIDE.md) · [전체 문서 색인](docs/README.md)
- **주간 실측 · 근거**: [표준 실측 리포트](docs/docsync/VERIFICATION.md) · [주간 운영 리포트](docs/ops-reports/OPS_REPORT.md) · [P6Spy SQL 리포트](docs/reports/sql-telemetry/SQL_QUERY_REPORT.md) · [LLM 적대적 카오스](docs/reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md) · [주간 코드 리뷰](docs/reviews/LATEST.md) · [동시성·3자 대사 실측](docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) · [외부 1차 원문](references/README.md)

---

## 1. 핵심 구조

```mermaid
flowchart LR
    Web["운영 콘솔 · 게이트웨이 (Cloud Run v2 · Next.js 16 + React 19)"] -->|"Direct VPC Egress ($0 · 비공개 내부 호출)"| Api["정산 본체 서버 (Cloud Run v2 · ingress=internal)"]
    SimDel["배달 플랫폼 시뮬레이터 (external-simulator)"] -->|"외부 이벤트 콜백 + HMAC-SHA256"| Api

    Api -->|"트랜잭션 쓰기 + PostgreSQL 행 수준 보안 (JPA)"| Pg["PostgreSQL 18 (Cloud SQL 비공개 VPC)"]
    Api -->|"복잡 대사·키셋 집계·배치 선점 (jOOQ)"| Pg

    Pg -->|"트랜잭션 아웃박스 (SKIP LOCKED)"| PubSub["Google Cloud Pub/Sub"]
    PubSub -->|"전표 전송 구독자 (Workload Identity)"| Worker["비동기 워커 (settlebook-api)"]
    PubSub -->|"재시도 한도 초과"| Dlt["실패 메시지 보관 토픽"]

    Worker -->|"선언형 @HttpExchange + Resilience4j 회로 차단기"| SimAcct["외부 회계 시뮬레이터"]
    Worker -->|"전송 결과·일별 집계 기록"| Pg

    Api -->|"OpenTelemetry 지표·로그·추적"| Obs["Managed Prometheus · Cloud Monitoring · Grafana"]
```

| 계층 | 핵심 구성 (상세 기술 스택 11개 영역 · 비용 · 마일스톤은 [docs/GUIDE.md](docs/GUIDE.md) 참조) |
| :--- | :--- |
| **백엔드 코어** | `Java 25`, `Spring Boot 4.2.1`, `Gradle 9.9.4`, 가상 스레드, Ahead-of-Time Cache (사전 컴파일 캐시), 순수 함수형 정산·복식부기 엔진, `OpenFeature` 피처 플래그, `DDD-1` 4계층(`api/application/domain/infra`) |
| **데이터·영속성** | `PostgreSQL 18` 27개 논리 테이블(+ `_default` 파티션 3개), `Flyway V1~V24` (`2030+` 월별 파티션 자동 보장·불변 보안 감사 로그·TOTP/세션 메타데이터·UX/A·B 실험·V21 8B 캐시 에포크·V22 스케일 인덱스/DEFAULT 오염 격리·V23 무중단 인덱스·V24 비슈퍼유저 분리 역할 타임아웃), 월별 `RANGE` 파티셔닝, 비슈퍼유저 행 수준 보안, `DDD + JPA(단건 쓰기·잠금) + jOOQ(대사·키셋·배치) + P6Spy(바인딩 비노출 SQL 관측·4대 이상 탐지)` |
| **인증·보안** | 이중 `Spring Security` 체인 (`RS256` 다중 `JWKS kid` 회전·`/.well-known/jwks.json`·`/.well-known/security.txt`·`RFC 6238 TOTP` 2차 인증·리프레시 회전·다중 기기 세션 폐기·5회 실패 15분 잠금·KISA 비밀번호 규칙·월간 접속기록 점검/이상행위 탐지·테넌트 이식/오프보딩 / 외부 웹훅 `HMAC-SHA256` + `AES-256-GCM`), Cloud Run `X-Serverless-Authorization` 프록시, 요청별 `Nonce` `CSP`, `HSTS preload`, `COOP/CORP`, 시크릿별 최소 권한 `Secret Manager` |
| **비동기·회복** | `PostgreSQL` 트랜잭션 아웃박스(`FOR UPDATE SKIP LOCKED`) + `Google Cloud Pub/Sub` + `@HttpExchange` + `Resilience4j` 회로 차단기 |
| **프론트엔드** | `Next.js 16`, `React 19`, `TypeScript 6.0.3`, `Tailwind CSS 4`, `Recharts`, `Bulletproof React F1` 15개 기능 모듈·14개 화면(운영 콘솔 7종·엔지니어링 실험실 5종·로그인·공개 테넌트 포털), 비루트 `standalone` 컨테이너 |
| **클라우드·배포** | 기본 `Google Cloud Run v2` 서버리스(`min=0`, `Direct VPC Egress`, 비공개 `Cloud SQL 18`), `production` 승인 + 3계층 카나리(`1% → 5% → 25% → 50%`)·`50:50` A/B 창·블루-그린(`0% green` 스테이징→일괄 전환) |

- **정산 · 전표 · 대사 흐름**: ① 배달 플랫폼 웹훅 서명 검증·복합 유니크 중복 억제 → ② 고객사 버전 규칙 기반 수수료·로열티·부가가치세 계산 및 불변 복식부기 원장(지연 균형 트리거)·아웃박스 원자 기록 → ③ `Pub/Sub` + 회로 차단기 + `idempotencyKey` 기반 외부 회계 전표 발행 → ④ 내부 1계층 및 외부 정본 2계층 3자 차액 대사.

---

## 2. 저장소 구조

```text
settlebook/
├── backend/                # Gradle 멀티 모듈 (settlebook-api 정산 본체 · external-simulator 배달/회계/장애 시뮬레이터)
├── frontend/               # Next.js 16 + React 19 + TypeScript 운영 콘솔 (+ 비루트 standalone Dockerfile)
├── contracts/openapi/      # 백엔드·프론트엔드 공유 OpenAPI 3.1 계약 스냅샷 (76개 경로)
├── infra/                  # 로컬 PostgreSQL·Grafana 초기화(local/) 및 GCP Terraform + 오프라인 비용 가드(terraform/)
├── deploy/                 # 서버리스 롤아웃 매니페스트(rollout.json), 선택 GKE Helm·Cloud Deploy·Argo CD
├── loadtest/k6/            # k6 웹훅 유입·키셋 원장 조회·무중단 롤링 배포 검증 스크립트
├── docs/                   # 코드 연동(specs/·adr/ 0001~0018·anatomy/·runbooks/·security/·tech-stack/) · 실측(docsync/·reports/·ops-reports/) · 프로젝트 참고(reference/)
├── START_HERE.md           # 신규 기능·스키마·규칙·화면·CI/인프라 업무별 착수·검증·완료 체크리스트
├── scripts/                # 단가 시뮬레이션·배포/고아 자원 감시·리포트/기술 스택/동시성 실험 자동화 및 단위 테스트
├── references/             # 도서·법령 목록, 공식 문서·표준·법령·KISA·카오스 가이드라인 209건 스냅샷 및 동기화 도구
├── .github/workflows/      # CI · 보안 · SonarQube · 비용 · 수동 Cloud Run 배포 · 카나리 감시 · 드리프트 · 주간 자동화
└── Makefile                # hooks · lint · security · pricing · verify-cost · docsync-check · deploy-status · experiment 진입점
```

---

## 3. 빠른 시작

```bash
# 1. 클론 직후 1회: source-header git pre-commit 훅 연결
make hooks

# 2. 로컬 인프라 기동 (PostgreSQL 18 + Pub/Sub Emulator + Grafana LGTM)
cp .env.example .env && docker compose up -d

# 3. 백엔드 9계층 전체 검증 (JUnit · QuickTheories · ArchUnit · Testcontainers · JaCoCo · PIT)
./backend/gradlew -p backend check pitest bootJar

# 4. 프론트엔드 정적·단위·빌드 검증 및 계약·문서·비용 오프라인 일괄 점검
npm --prefix frontend ci && npm --prefix frontend run verify
make verify-cost && make tech-stack-check && make docsync-check

# 5. 로컬 통합 실행 (dev 프로필 데모 프랜차이즈 CHICKEN_KING 자동 시딩)
SPRING_PROFILES_ACTIVE=dev ./backend/gradlew -p backend :settlebook-api:bootRun
./backend/gradlew -p backend :external-simulator:bootRun
npm --prefix frontend run dev

# 6. 실시간 서울 리전 서버리스 단가 시뮬레이션 · 동시성 리포트 · 고아 과금 자원 0건 점검
make pricing && make experiment-report-check && make deploy-status
```

- `Playwright` 브라우저 종단 간 테스트, OpenAPI 계약 갱신 및 `Terraform` 클라우드 배포 상세 명령은 [docs/GUIDE.md](docs/GUIDE.md)를 참조합니다.

---

## 4. 문서 지도

전체 디렉토리 색인은 [docs/README.md](docs/README.md)를 단일 정본으로 유지하며, 아래 5개 진입점으로 분기합니다.

| 관점 · 용도 | 단일 정본 진입점 | 다루는 범위 |
| :--- | :--- | :--- |
| **5분 온보딩 · 업무별 시작** | [업무별 시작 안내서 (`START_HERE.md`)](START_HERE.md) · [GitHub Pages 온보딩 허브](https://coralstay.github.io/settlebook/#onboarding) · [액터·관점·12슬라이스 허브 (`docs/specs/slices/`)](docs/specs/slices/README.md) | 기능 추가·스키마·배포 업무별 체크리스트, 7대 액터, 5대 독자 경로, 12개 수직 슬라이스, `Z3`/`TLA+` 정형 검증 |
| **코드 연동 명세 · 피트니스 · ADR** | [피트니스 함수 정본 (`91종`)](docs/specs/fitness-functions/README.md) · [명세 허브 (`docs/specs/`)](docs/specs/README.md) · [ADR 0001~0018 (`docs/adr/`)](docs/adr/README.md) · [코드베이스 해부 9장 (`docs/anatomy/00`)](docs/anatomy/00_full_dependency_blueprint.md) | 91종 피트니스 5중 근거 계보, 배포·6계층 캐싱·1원 오차 증명, [ADR-0001](docs/adr/0001-architecture-and-tech-stack.md) ~ [ADR-0018](docs/adr/0018-code-as-ssot-cochange-fitness-reverse-coverage-and-weekly-digest.md), 의존성 역추적 해부 |
| **운영 · 보안 · 기술 스택** | [운영 런북 (`docs/runbooks/`)](docs/runbooks/README.md) · [보안 감사 (`docs/security/`)](docs/security/README.md) · [기술 스택 66종 (`docs/tech-stack/`)](docs/tech-stack/README.md) | 워크플로 19종·장애 대응·도구 인벤토리, OWASP/CodeQL/STRIDE 감사, 코드→공식 문서→오픈소스·Why/Where/How/Limit 4축 추적 |
| **기계 실측 · SQL · 주간 운영** | [표준 실측 리포트 (`docsync v2`)](docs/docsync/VERIFICATION.md) · [주간 운영 리포트](docs/ops-reports/OPS_REPORT.md) · [P6Spy SQL 리포트](docs/reports/sql-telemetry/SQL_QUERY_REPORT.md) · [카오스·LLM 적대적 분석](docs/reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md) | 원시 XML/JSON `SHA-256` 봉인, P6Spy 바인딩 비노출 SQL·4대 이상 징후, 4대 영역 카오스 20종·LLM 적대적 분석 및 주간 통합 메일 리포트 |
| **상세 가이드 · 표준 · 원문** | [전체 문서 단일 색인 (`docs/README.md`)](docs/README.md) · [상세 가이드 (`docs/GUIDE.md`)](docs/GUIDE.md) · [프로젝트 표준 (`docs/reference/`)](docs/reference/README.md) · [외부 1차 원문 (`references/`)](references/README.md) | 마일스톤 M1~M7·Priority 0 감사·로컬/클라우드 실행 절차, SLA/SLO·SRE·SaaS/KISA 규제, 도서·공식 문서 209건 |

---

## 5. 적용 경계 및 라이선스

- **서버리스 데모 및 비용 게이트 경계**: 월 실부담 `$10` 예산 가드레일 준수를 위해 기본 운영은 `Cloud Run v2` (`min=0`) + 단일 존 `Cloud SQL db-f1-micro` + `serverless,demo` 프로필로 유지합니다. 상용 고객사 전환 시 지역 고가용성 데이터베이스·자체 도메인·무중단 다중 `HMAC`/`JWKS` 키 회전·별도 워커 분리가 필요합니다.
- **실측 방법론 경계**: [ADR-0002](docs/adr/0002-postgresql-partitioning-and-keyset-benchmark.md)의 5단계 소거 실측은 로컬 단일 `PostgreSQL 18` 핫 캐시 기준이며 `S3·S4`는 행 수준 보안이 활성화된 보수적 조건입니다. [동시성·3자 대사 실측 리포트](docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md)의 구 `baseline.json`은 콜드 `N=1` 기록이므로, 동등 조건 지연 대조는 워밍업 `2`회·교차 `5`회 실행 내 정액제 대 누진제 비교를 기준으로 삼습니다(상세 경계는 [docs/GUIDE.md](docs/GUIDE.md) 참조).
- **외부 연동 범위**: 상용 배달 플랫폼·외부 회계 시스템의 비공개 가맹점 인증 정보 대신 독립 `external-simulator` 컨테이너로 전문·장애 패턴을 검증합니다.
- **라이선스**: [Apache License 2.0](LICENSE)
