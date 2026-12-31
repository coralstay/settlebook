---
title: Settlebook 통합 레퍼런스 허브
description: '도서 목록·공식 문서 스냅샷·오픈소스 미러 구성 및 동기화 안내'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2027-01-01'
---

# `settlebook` 통합 레퍼런스 허브 (`/references`)

확정된 7단계 기술 스택과 **배달 매출 통합 정산 및 회계 자동 전표화 플랫폼** 도메인에 필요한 보유 도서·법령 목록, 공식 문서 로컬 스냅샷, 오픈소스 소스코드를 한곳에 모아 관리합니다.

---

## 1. 디렉토리 구성

```text
references/
├── README.md                     # 통합 안내 및 재현 동기화 가이드 (Git 추적)
├── manifest.json                 # 공식 문서 주소 · 오픈소스 저장소 · 로컬 미러 단일 정본 (Git 추적)
├── sync_references.py            # Python 3 표준 라이브러리 기반 동기화 스크립트 (Git 추적)
├── books/
│   └── curated-book-list.md      # ~/githubs/freeride 도서·논문·법령 선별 목록 및 마일스톤 매핑 (Git 추적)
├── docs/                         # 공식 문서·표준·법령·KISA 가이드라인 209건 로컬 마크다운 스냅샷 (Git 추적)
│   ├── README.md                 # 공식 문서 209건 전체 목차
│   ├── chaos-engineering/        # 카오스 엔지니어링 공식 원칙·실험 명세·SRE/AWS/CNCF 원문 8건
│   ├── caching-strategy/         # 브라우저~PostgreSQL 6계층·금융 API 근거·Valkey/CDN Key-Only 원문 45건
│   └── http-rest-useful-patterns/ # PRG·HTTP/REST 실무 패턴·SEO/GEO 공식 원문 27건
└── oss/                          # 오픈소스 소스코드 및 로컬 미러 (Git 제외, sync_references.py로 재현)
    ├── cloned/                   # 2026 확정 버전 신규 얕은 클론 14종 (약 636MB)
    └── linked/                   # ~/githubs 로컬 최신 미러 21종 심볼릭 링크 (추가 용량 0MB)
```

---

## 2. 보유 도서·논문·법령 선별 목록 (`books/`)

- 상세 매핑표: [curated-book-list.md](books/curated-book-list.md)
- `~/githubs/freeride` 하위 트랙(`handcrafted-java`, `databases`, `software-architecture`, `cloud-devops`, `coding-style-refactoring-principles`, `business`, `law`, `research`, `handcrafted-ts`, `networking`, `learning`)에서 `settlebook`의 M1~M7 마일스톤에 직결되는 핵심 도서·논문·한국 기업회계기준·부가가치세법·전자금융거래법·개인정보 보호법을 우선순위별로 정리했습니다.

---

## 3. 확정 기술 스택 · 표준 · 법령 · KISA 가이드라인 공식 스냅샷 (`docs/`)

- 전체 209건 목차: [docs/README.md](docs/README.md)
- 포함 영역:
  - **카오스 엔지니어링 1차 표준 원문 (8건, `docs/chaos-engineering/`)**: `Principles of Chaos Engineering`(영문·한국어), `Chaos Toolkit` 오픈 API 실험 명세(`steady-state-hypothesis`·`method`·`rollbacks`·`controls`), `Google SRE Book Ch. 17/22`, `AWS Well-Architected Reliability Pillar`(`REL12`·장애 관리), `CNCF Chaos Mesh` 개요
  - **캐싱 전략 전용 및 금융 API 근거 원문 (45건, [docs/caching-strategy/README.md](docs/caching-strategy/README.md))**: `RFC 5861/6749/8246/9211/9213`, OpenID `FAPI 2.0`, UK Open Banking `v3.1.10`, Stripe Ledger·Idempotency, Square Books, Adyen Idempotency, MDN HTTP Caching, `bfcache`, OWASP `WSTG-ATHN-06`, Next.js 16 캐시·헤더·프록시, React 19 `cache`, Google Cloud CDN(`Cache-Tag`)·Fastly(`Surrogate-Key`)·Cloudflare(`Purge by Tags`)·Cloud Run·Memorystore Valkey·Cloud SQL 복제본, Valkey/Redis `CLIENT TRACKING`, Spring Framework 7·Spring Boot 4.2·Spring Security 7 캐시, Caffeine, Micrometer, Hibernate 1·2차 캐시, jOOQ, `pgjdbc`, PostgreSQL 18 `shared_buffers`·`pg_buffercache`·구체화 뷰·통계
  - **HTTP · REST 유용한 패턴 및 SEO/GEO (27건, [docs/http-rest-useful-patterns/README.md](docs/http-rest-useful-patterns/README.md))**: Post/Redirect/Get(`303`), `307`/`308`, 조건부 요청(`If-Match`/`ETag`), `RFC 5789/6585/6902/7240/7396/8594/9309/9745`, IETF `RateLimit`, Google AIP(`151/154/155/158/193`), Zalando REST 가이드라인, Google Search Central SEO 5종(`Redirects`, `HTTP Status Codes`, `Canonicalization`, `Crawl Budget`, `Robots Meta/X-Robots-Tag`), Sitemaps `0.9`, `llmstxt.org`
  - **확정 기술 스택 (66건)**: `Spring Boot 4.2`, `Spring Framework 7`, `Spring Security 7`, `Java 25`·`Gradle`, `PostgreSQL`, `jOOQ`·`Flyway`, `Resilience4j`·`Google Cloud Pub/Sub`, `Testcontainers`, `OpenTelemetry`·`Micrometer`·`Prometheus`·`k6`, `Google Cloud Platform`·`Argo CD`·`Helm`·`Terraform`·`GitHub Actions`, `Next.js`·`Vite`·`React`·`TypeScript`, `HTTP/REST RFC 15건` (`RFC 7538`·`9110`·`9111` 포함), `OWASP Top 10`
  - **SLA · SRE · 클라우드 계약 표준 (16건)**: `Google SRE Book/Workbook`, `Google Cloud Run/SQL/Secret Manager SLA`, `ISO/IEC 25010`, `Google Cloud ISO 27001/27017/27018/K-ISMS/SOC 2`
  - **보안 · 암호 · 웹 표준 (21건)**: `RFC 4226/6238/7515/7517/7638/9116`, `W3C CSP Level 3`, `NIST SP 800-38D/53r5/57/63B-4/88`, `OWASP Cheat Sheets` 9종
  - **대한민국 법령·행정규칙 전문 (15건)**: `개인정보 보호법`·시행령·`안전성 확보조치 기준(제2026-9호)`, `클라우드컴퓨팅법`·시행령·`품질·성능 기준`·`CSAP 고시`, `ISMS-P 고시`, `공공시스템 구축·운영 지침`, `약관규제법`, `정보통신망법`, `전자금융거래법`, `국세기본법`, `상법`, `부가가치세법`
  - **KISA · 개인정보보호위원회 공식 안내서 (11건)**: `소프트웨어 개발보안 가이드`, `보안약점 진단가이드`, `JavaScript 시큐어코딩 가이드`, `제로트러스트 2.0`, `ISMS-P 인증기준 안내서`, `양자내성암호 전환 가이드 2026`, `SEED 검증대상 암호알고리즘`, `개인정보의 안전성 확보조치 기준 안내서(2026.11.)`, `개인정보 유출등 대응 안내서(2026.09.)`

---

## 4. 오픈소스 소스코드 및 로컬 미러 (`oss/`)

### 4-1. 신규 얕은 클론 14종 (`oss/cloned/`, `--depth 1`)

| 저장소 | 체크아웃 기준 | 용량 | 역할 |
| :--- | :--- | :--- | :--- |
| `spring-boot` | `v4.2.0` (`3a36e91f`) | 78MB | `Spring Boot 4.2.0` 공식 소스 및 Antora 공식 문서 |
| `spring-framework` | `main` (`c4ba29f`) | 99MB | `Spring Framework 7` (`@HttpExchange`, 내장 회복 탄력성, 트랜잭션) |
| `spring-security` | `main` (`2d74e6b`) | 76MB | `Spring Security 7` (`OAuth 2.0` 리소스 서버, 다중 보안 필터 체인) |
| `spring-cloud-gcp` | `v9.0.0` (`ee3ec1c`) | 27MB | `Spring Framework on Google Cloud 9.0.0` (`Pub/Sub`, `Cloud SQL`) |
| `spring-cloud-circuitbreaker` | `main` (`445db46`) | 1.1MB | `Spring Cloud Circuit Breaker` (`Resilience4j` 통합) |
| `resilience4j` | `master` (`87b88b1`) | 10MB | `Resilience4j` (회로 차단기·요청 속도 제한·재시도) |
| `jooq` | `main` (`3c57fa4`) | 35MB | `jOOQ` 오픈소스 판 (`PostgreSQL` 타입 안전 질의 및 코드 생성) |
| `flyway` | `main` (`dab3ae7`) | 13MB | `Flyway` 데이터베이스 스키마 마이그레이션 |
| `testcontainers-java` | `main` (`d11cd85`) | 9.7MB | `Testcontainers Java` (`PostgreSQL`, `GCloud Pub/Sub`, `Grafana`) |
| `micrometer` | `main` (`5d56f62`) | 36MB | `Micrometer` 지표·관측성 계측 |
| `opentelemetry-java` | `main` (`e71782b`) | 25MB | `OpenTelemetry Java` 분산 추적·지표 소프트웨어 개발 도구 |
| `argo-cd` | `master` (`d3d3ae7`) | 172MB | `Argo CD` (깃 기반 선언적 쿠버네티스 배포 및 `docs/`) |
| `helm` | `main` (`3d66be1`) | 12MB | `Helm` 쿠버네티스 패키지 매니저 |
| `vite` | `main` (`b021d81`) | 41MB | `Vite` 프론트엔드 빌드 도구 및 `docs/` |

### 4-2. 로컬 최신 미러 연결 21종 (`oss/linked/`, 심볼릭 링크)

로컬 `~/githubs`에 이미 최신·호환 버전으로 존재하는 저장소를 중복 복사 없이 연결했습니다.

- **도서 공식 예제**: `Pro-Spring-7` (`Spring Framework 7` 예제 코드)
- **데이터베이스·관측성·컨테이너·프론트엔드**: `postgres` (`REL_17_2`), `prometheus` (`v3.1.0`), `opentelemetry-specification` (`v1.40.0`), `kubernetes-website` (`release-1.32`), `docker-docs`, `react` (`v19.0.0`), `react.dev`, `TypeScript` (`v5.7.2`), `TypeScript-Website`
- **운영·보안·품질 도구**: `k6` (`v2.2.0`), `trivy` (`v0.74.0`), `terraform` (`v1.16.0`), `tflint` (`v0.64.0`), `terraform-docs` (`v0.24.0`), `checkov` (`3.3.10`), `kubeconform` (`v0.8.0`), `actionlint` (`v1.7.12`), `gitleaks` (`v8.30.1`), `sqlfluff` (`4.3.0`), `docker-compose` (`v5.6.1`)

### 4-3. 아키텍처·패키지 구조 외부 참조 구현 링크 (ADR-0008 근거)

- **Domain-Driven Design (도메인 주도 설계) · Spring Boot**:
  - Eric Evans 공식 DDD 참조 구현 (`citerus/dddsample-core`): https://github.com/citerus/dddsample-core
  - Vaughn Vernon *Implementing Domain-Driven Design* (`VaughnVernon/IDDD_Samples`): https://github.com/VaughnVernon/IDDD_Samples
  - 현대 Java · Spring Boot DDD 참조 구현 (`ddd-by-examples/library`): https://github.com/ddd-by-examples/library
  - 최범균 *도메인 주도 개발 시작하기* (`madvirus/ddd-start2`): https://github.com/madvirus/ddd-start2
  - Kamil Grzybek 모듈러 모놀리스 + DDD (`kgrzybek/modular-monolith-with-ddd`): https://github.com/kgrzybek/modular-monolith-with-ddd
  - Spring 공식 모듈러 모놀리스 (`spring-projects/spring-modulith`): https://github.com/spring-projects/spring-modulith
  - Vlad Khononov *Learning Domain-Driven Design* (O'Reilly): https://www.oreilly.com/library/view/learning-domain-driven-design/9781098100124/
- **React · Next.js App Router**:
  - Bulletproof React (`alan2207/bulletproof-react`): https://github.com/alan2207/bulletproof-react
  - Next.js App Router 공식 프로젝트 구조: https://nextjs.org/docs/app/getting-started/project-structure

---

## 5. 재현 및 갱신 명령

```bash
# 공식 문서 스냅샷과 오픈소스 전체 동기화
python3 references/sync_references.py --all

# 공식 문서 스냅샷만 갱신
python3 references/sync_references.py --docs

# 오픈소스 클론 및 로컬 링크만 동기화
python3 references/sync_references.py --oss
```
