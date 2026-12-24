---
title: settlebook 기술 스택 추적 — 05. 관측성 · 추적 · 지표
description: 'OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-24'
---

# 05. 관측성 · 추적 · 지표 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성

## 목차

- [OpenTelemetry Java (`BOM 1.69.0` — 분산 추적 · 관측성 표준)](#opentelemetry-java-bom-1690)
- [Micrometer (`1.x (Spring Boot 4.2.0 관리)` — 애플리케이션 지표 파사드)](#micrometer-1x-spring-boot-420-관리)
- [Prometheus (`v3.1.0 (GKE Managed · 로컬 LGTM)` — 시계열 지표 수집 · 경보)](#prometheus-v310-gke-managed--로컬-lgtm)

---

## OpenTelemetry Java (`BOM 1.69.0`)

- **분류 · 역할**: `분산 추적 · 관측성 표준` — W3C TraceContext 전파, HTTP/DB/gRPC 구간(Span) 추적, OTLP 내보내기 및 Spring Boot OTEL 통합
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
