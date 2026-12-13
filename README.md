# Settlebook

외식 프랜차이즈·다점포 기업을 위한 **배달 매출 통합 정산 및 회계 자동 전표화 백엔드 플랫폼**입니다.

복수 배달 플랫폼에서 들어오는 주문·취소·쿠폰·배달비 이벤트를 수집·정규화하고, 고객사별로 버전 관리되는 정산 규칙에 따라 수수료·로열티·부가가치세를 계산해 불변 복식부기 원장을 생성합니다. 이후 트랜잭션 아웃박스와 비동기 메시징 파이프라인을 거쳐 외부 회계 전사적 자원 관리 시스템에 전표를 자동 발행하고 3자 차액 대사를 수행합니다.

---

## 시스템 아키텍처

```mermaid
flowchart LR
    Web["운영 콘솔 (Vite + React)"] -->|"HTTP JSON + 제이슨 웹 토큰"| Api["정산 본체 서버 (settlebook-api)"]
    SimDel["배달 플랫폼 시뮬레이터 A·B (external-simulator)"] -->|"외부 이벤트 콜백 + HMAC-SHA256"| Api

    Api -->|"트랜잭션 쓰기 + PostgreSQL 행 수준 보안"| Pg["PostgreSQL 17 (Cloud SQL)"]
    Api -->|"복잡 대사·집계 조회 (jOOQ)"| Pg

    Pg -->|"트랜잭션 아웃박스 (SKIP LOCKED)"| PubSub["Google Cloud Pub/Sub"]
    PubSub -->|"전표 전송·집계 구독자"| Worker["비동기 워커 (settlebook-api)"]
    PubSub -->|"재시도 한도 초과"| Dlt["실패 메시지 보관 토픽"]

    Worker -->|"선언형 @HttpExchange + Resilience4j 회로 차단기"| SimErp["회계 전사적 자원 관리 시뮬레이터"]
    Worker -->|"전송 결과·일별 집계 기록"| Pg

    Api -->|"OpenTelemetry 지표·로그·추적"| Obs["Prometheus · Grafana · Loki · Tempo"]
```

---

## 확정 기술 스택

| 영역 | 기술 스택 |
| :--- | :--- |
| **백엔드 런타임** | `Java 25 (장기 지원 버전)`, `Spring Boot 4.2.0`, `Gradle 9.9.4` (`Kotlin` 빌드 스크립트), `Java` 가상 스레드 |
| **데이터베이스·접근** | `PostgreSQL 17`, `Spring Data JPA` (`Hibernate 7`, `ddl-auto=validate`), `jOOQ` (자동 코드 생성), `Flyway` |
| **원장·격리·최적화** | 불변 복식부기 원장(역분개 + 지연 균형 검증 트리거), 영업일 월별 `RANGE` 파티셔닝, `Row-Level Security (행 수준 보안)` |
| **인증·보안** | 이중 `Spring Security` 체인 (`RS256` 제이슨 웹 토큰·역할 기반 접근 제어·리프레시 로테이션 재사용 탐지 / 외부 콜백 `HMAC-SHA256` + 5분 재전송 차단) |
| **비동기·회복 탄력성** | `PostgreSQL` 트랜잭션 아웃박스, `Google Cloud Pub/Sub` (`Spring Framework on Google Cloud 9.0.0`), `@HttpExchange` + `Resilience4j` |
| **프론트엔드** | `Vite + React + TypeScript` (단일 페이지 애플리케이션 분리 배포) |
| **관측성·성능 검증** | `OpenTelemetry`, `Micrometer`, `Prometheus`, `Grafana`, `Loki`, `Tempo`, `Testcontainers`, `k6` |
| **클라우드·배포** | `Google Cloud Platform` (`Google Kubernetes Engine Autopilot`, `Cloud SQL`, `Artifact Registry`), `Terraform`, `GitHub Actions`, `Helm`, `Argo CD` |

---

## 저장소 구조

```text
settlebook/
├── backend/
│   ├── settings.gradle.kts          # Gradle 멀티 모듈 루트
│   ├── settlebook-api/              # 정산·복식부기·보안·파이프라인 본체
│   └── external-simulator/          # 배달 플랫폼 2종 + 회계 시스템 독립 시뮬레이터
├── infra/local/                     # 로컬 PostgreSQL 역할 초기화 및 관측성 설정
├── references/                      # 확정 기술 스택 공식 문서 48건 스냅샷·도서 목록·오픈소스 동기화 도구
├── docker-compose.yml               # PostgreSQL 17 + Pub/Sub Emulator + Grafana LGTM
└── .env.example                     # 로컬 환경 변수 템플릿
```

---

## 마일스톤 진행 현황

- [x] **M1. 기반 인프라·스키마·테스트 토대**: `Docker Compose`, `Flyway` V1·V2(12개 테이블, 월별 범위 파티셔닝, 지연 복식부기 균형 트리거, 비슈퍼유저 행 수준 보안), `jOOQ` 자동 코드 생성, `Testcontainers` 통합 검증
- [x] **M2. 이중 보안 체인·버전 관리 규칙 엔진·복식부기 분개 엔진**: `Flyway` V3, `RS256` 제이슨 웹 토큰·리프레시 토큰 가족 폐기, 역할 기반 접근 제어, `HMAC-SHA256` 웹훅 필터, 전략 레지스트리(정률·구간 누진·정액 로열티 및 반올림), 순수 함수형 복식부기 분개·역분개 엔진
- [ ] **M3. 외부 시뮬레이터 및 비동기 파이프라인**: 배달앱 2종·회계 시스템·장애 주입 시뮬레이터, 원시 수집·정규화·아웃박스 릴레이 → `Google Cloud Pub/Sub` → `@HttpExchange` + `Resilience4j` 전표 전송·재처리
- [ ] **M4. 3자 차액 대사·집계·대용량 쿼리 최적화**: `jOOQ` 대사·키셋 페이지네이션, 수백만 건 합성 원장 `EXPLAIN (ANALYZE, BUFFERS)` 벤치마크
- [ ] **M5. 프론트엔드 운영 콘솔**: `Vite + React + TypeScript`
- [ ] **M6. 관측성·부하 테스트·지속적 통합**: `OpenTelemetry`·`Grafana` 대시보드, `k6` 부하 스크립트, `GitHub Actions` 게이트
- [ ] **M7. `Google Cloud Platform` 운영 배포**: `Terraform` + `Helm` + `Argo CD`

---

## 로컬 실행 및 검증

### 사전 요구사항
- `Java 25 (장기 지원 버전)`
- `Docker` (또는 `OrbStack`)

### 전체 빌드 및 `Testcontainers` 통합 테스트 실행
```bash
cd backend
./gradlew clean check
```

### 로컬 의존 서비스 기동 (`PostgreSQL 17` + `Pub/Sub Emulator` + `Grafana LGTM`)
```bash
cp .env.example .env
docker compose up -d
```

### 공식 문서 및 오픈소스 레퍼런스 동기화
```bash
python3 references/sync_references.py --all
```
