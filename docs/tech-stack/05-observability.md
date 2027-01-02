---
title: settlebook 기술 스택 추적 — 05. 관측성 · 추적 · 지표
description: 'OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# 05. 관측성 · 추적 · 지표 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성

## 목차

- [OpenTelemetry Java (`BOM 1.69.0` — 분산 추적 · 관측성 표준)](#opentelemetry-java-bom-1690)
- [Micrometer (`1.x (Spring Boot 4.2.0 관리)` — 애플리케이션 지표 파사드)](#micrometer-1x-spring-boot-420-관리)
- [Prometheus (`v3.1.0 (GKE Managed · 로컬 LGTM)` — 시계열 지표 수집 · 경보)](#prometheus-v310-gke-managed--로컬-lgtm)
- [P6Spy (`3.9.1` — JDBC SQL 관측 · 이상 탐지)](#p6spy-391)

---

## OpenTelemetry Java (`BOM 1.69.0`)

- **분류 · 역할**: `분산 추적 · 관측성 표준` — W3C TraceContext 전파, HTTP/DB/gRPC 구간(Span) 추적, OTLP 내보내기 및 Spring Boot OTEL 통합
- **왜 사용했는가 (Why)**: 웹 게이트웨이·API·DB·시뮬레이터 간 분산 요청을 벤더 중립 W3C TraceContext 표준 스팬과 로그 상관관계(traceId/spanId)로 추적하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: spring-boot-starter-opentelemetry와 MDC 로깅을 연결해 요청별 traceId·spanId·tenantId를 구조화 로그와 OTLP 엔드포인트로 내보낸다.
- **한계 · 대가 (Limit)**: JDBC 단위 SQL 바인딩 프록시(p6spy 등)는 의도적으로 제외하고 Cloud SQL Query Insights로 쿼리 지연을 관측한다.
- **공식 문서 루트**: [https://opentelemetry.io/docs/languages/java/](https://opentelemetry.io/docs/languages/java/)
- **오픈소스 저장소 (고정 기준 `v1.69.1`)**: [https://github.com/open-telemetry/opentelemetry-java](https://github.com/open-telemetry/opentelemetry-java)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | spring-boot-starter-opentelemetry + opentelemetry-bom:1.69.0 버전 고정 |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | OTLP 추적·샘플링 및 구조화 로그 traceId/spanId 상관관계 설정 |
| [`docker-compose.yml`](../../docker-compose.yml) | 로컬 Grafana OTEL LGTM(Tempo/Prometheus/Loki) 수신 스택 연결 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **OpenTelemetry Trace API 및 W3C Context 전파** | [바로가기](https://opentelemetry.io/docs/specs/otel/trace/api/) | traceparent 헤더로 서비스 경계를 넘어 부모-자식 스팬 트리를 연결하는 표준 명세 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **SdkTracerProvider 스팬 파이프라인 (SdkTracerProvider.java)** | [소스 코드 보기](https://github.com/open-telemetry/opentelemetry-java/blob/v1.69.1/sdk/trace/src/main/java/io/opentelemetry/sdk/trace/SdkTracerProvider.java#L34-L64) | Sampler·SpanProcessor·Resource를 조합해 스팬을 배치 내보내기하는 SDK 코어 |

---

## Micrometer (`1.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `애플리케이션 지표 파사드` — 정산 대사·아웃박스·회로 차단기·JVM 지표를 벤더 중립 MeterRegistry로 계측해 Prometheus 포맷으로 노출
- **왜 사용했는가 (Why)**: 부하 차단(503), 회로 차단기 상태, 캐시 히트/폴백, HMAC 유예 키 사용량 같은 비즈니스·회복성 지표를 벤더 중립 계측 API로 노출하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: MeterRegistry 카운터·타이머로 핵심 장애·보안 지표를 계측하고 /actuator/prometheus 및 통합 테스트 단언에 연결한다.
- **한계 · 대가 (Limit)**: 고카디널리티 태그(주문 ID·사용자 ID 등)를 넣으면 메모리 폭발 위험이 있어 저카디널리티 열거형 태그만 허용한다.
- **공식 문서 루트**: [https://docs.micrometer.io/micrometer/reference/](https://docs.micrometer.io/micrometer/reference/)
- **오픈소스 저장소 (고정 기준 `v1.18.1`)**: [https://github.com/micrometer-metrics/micrometer](https://github.com/micrometer-metrics/micrometer)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) | MeterRegistry 커스텀 대사 불일치 카운터·타이머 계측 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | Resilience4j TaggedCircuitBreakerMetrics를 MeterRegistry에 바인딩 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Micrometer 핵심 계측 개념 (Counter · Timer · Gauge)** | [바로가기](https://docs.micrometer.io/micrometer/reference/concepts.html) | 저카디널리티 태그와 다차원 미터 추상화로 Prometheus/OTLP 백엔드 교체 비용 최소화 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **MeterRegistry 추상 레지스트리 (MeterRegistry.java)** | [소스 코드 보기](https://github.com/micrometer-metrics/micrometer/blob/v1.18.1/micrometer-core/src/main/java/io/micrometer/core/instrument/MeterRegistry.java#L69-L99) | Meter.Id 기반 동시성 맵에 Counter/Timer/Gauge 인스턴스를 등록하고 필터링·내보내기 수행 |

---

## Prometheus (`v3.1.0 (GKE Managed · 로컬 LGTM)`)

- **분류 · 역할**: `시계열 지표 수집 · 경보` — /actuator/prometheus 풀(Pull) 방식 지표 수집 및 Google Managed Prometheus PodMonitoring 연동
- **왜 사용했는가 (Why)**: 애플리케이션과 JVM·HikariCP·Resilience4j 시계열 지표를 표준 Pull 포맷으로 수집하고 GKE/로컬 Grafana 대시보드와 연동하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: /actuator/prometheus 스크래핑 엔드포인트와 deploy/helm PodMonitoring 선언으로 지표를 수집한다.
- **한계 · 대가 (Limit)**: Tier 0 Cloud Run 서버리스 환경에서는 상시 Prometheus 서버를 띄우지 않고 Cloud Monitoring 로그 기반 지표와 합성 프로브로 대체한다.
- **공식 문서 루트**: [https://prometheus.io/docs/introduction/overview/](https://prometheus.io/docs/introduction/overview/)
- **오픈소스 저장소 (고정 기준 `v3.1.0`)**: [https://github.com/prometheus/prometheus](https://github.com/prometheus/prometheus)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | micrometer-registry-prometheus 런타임 의존성 추가 |
| [`deploy/helm/settlebook-api/templates/podmonitoring.yaml`](../../deploy/helm/settlebook-api/templates/podmonitoring.yaml) | GKE Google Managed Prometheus PodMonitoring 스크래핑 선언 |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | Actuator prometheus 엔드포인트 노출 설정 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Prometheus 시계열 데이터 모델 및 스크래핑** | [바로가기](https://prometheus.io/docs/concepts/data_model/) | 메트릭명과 레이블 집합으로 시계열을 식별하고 주기적 HTTP GET으로 시계열 DB(TSDB)에 적재 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Prometheus 스크래프 루프 (scrape/scrape.go)** | [소스 코드 보기](https://github.com/prometheus/prometheus/blob/v3.1.0/scrape/scrape.go#L1356-L1386) | 설정된 간격마다 대상 HTTP 엔드포인트에서 텍스트/OpenMetrics 지표를 수집해 TSDB에 기록 |

---

## P6Spy (`3.9.1`)

- **분류 · 역할**: `JDBC SQL 관측 · 이상 탐지` — JPA(상태 변경 CUD)·jOOQ(복잡 정산 집계)·행 수준 보안 배관이 공유하는 단일 DataSource에서 바인딩 파라미터 비노출 SQL 템플릿과 4대 이상 징후(슬로우·N+1·위험 패턴·오류)를 통합 관측
- **왜 사용했는가 (Why)**: JPA(CUD)·jOOQ(복잡 정산 집계)·RLS 배관이 각각 다른 로깅 경로를 타던 한계를 해소하고, 단일 DataSource 블랙박스에서 슬로우·N+1·위험 SQL·오류를 개인정보 유출 없이 탐지해 주간 LLM SQL 감사관에 연계하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: BeanPostProcessor가 기본 dataSource 빈만 P6DataSource로 감싸 SimpleJdbcEventListener로 ? 템플릿과 실행 시간만 계측하고, 운영은 4대 이상 징후만 P6SPY_SQL_ANOMALY JSONL과 Micrometer 지표로, CI는 전체 스냅샷을 SHA-256 봉인 SQL 리포트로 집계한다.
- **한계 · 대가 (Limit)**: 보안 정책(PIPA·OWASP A09)상 바인딩 실제 값은 절대 기록하지 않으며, Flyway 관리자 연결(settlebook_admin)은 최소 권한 격리 유지를 위해 별도 분리 유지한다.
- **공식 문서 루트**: [https://p6spy.readthedocs.io/en/latest/](https://p6spy.readthedocs.io/en/latest/)
- **오픈소스 저장소 (고정 기준 `p6spy-3.9.1`)**: [https://github.com/p6spy/p6spy](https://github.com/p6spy/p6spy)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | p6spy:p6spy:3.9.1(Apache-2.0) 직접 의존성 추가(Spring Boot 4.2 + Java 25 AOT 호환) |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpyDataSourceConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpyDataSourceConfig.java) | BeanPostProcessor로 기본 dataSource 빈만 P6DataSource로 래핑(Flyway admin DataSource 격리 유지) |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/SettlebookP6SpyJdbcEventListener.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SettlebookP6SpyJdbcEventListener.java) | statementInformation.getSql()(플레이스홀더 ? 원형)만 수집하고 getSqlWithValues() 전면 차단 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlNormalizer.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlNormalizer.java) | 리터럴 '[REDACTED]' 치환·CWE-117 정제·RLS_PLUMBING/DDL/CUD/SELECT 분류·위험 패턴 탐지 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlTelemetryRegistry.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/P6SpySqlTelemetryRegistry.java) | 4대 이상 징후 판정·Micrometer 카운터·P6SPY_SQL_ANOMALY JSONL 출력 및 리포트 JSONL 내보내기 |
| [`scripts/reports/generate_sql_telemetry_report.py`](../../scripts/reports/generate_sql_telemetry_report.py) | 파라미터 비노출 JSONL 집계·민감정보 유출 차단·SHA-256 봉인 SQL 리포트(latest.json · SQL_QUERY_REPORT.md) 생성 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **P6Spy 아키텍처 및 P6DataSource 프록싱** | [바로가기](https://p6spy.readthedocs.io/en/latest/install.html) | JDBC DataSource 최상단을 프록시 래핑해 ORM(JPA)·SQL 빌더(jOOQ)·원시 JDBC 호출을 단일 계측 지점으로 통합 |
| **JdbcEventListener 확장 포인트** | [바로가기](https://p6spy.readthedocs.io/en/latest/configandusage.html) | 파일 로거(spy.log) 대신 커스텀 SimpleJdbcEventListener 콜백으로 바인딩 파라미터 치환 없이 저오버헤드 SQL 템플릿과 지연 시간만 계측 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **P6DataSource 래퍼 및 이벤트 리스너 주입 (P6DataSource.java)** | [소스 코드 보기](https://github.com/p6spy/p6spy/blob/p6spy-3.9.1/src/main/java/com/p6spy/engine/spy/P6DataSource.java#L45-L95) | 원본 DataSource를 래핑하고 setJdbcEventListenerFactory로 주입된 리스너로 모든 Connection/PreparedStatement 이벤트를 가로채는 핵심 클래스 |
