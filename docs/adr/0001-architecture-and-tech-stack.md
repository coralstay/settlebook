---
title: ADR-0001 핵심 아키텍처 및 기술 스택 결정
description: 'Settlebook 런타임·함수형 코어·불변 복식부기 원장·비동기 파이프라인 결정 기록'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-14'
---

# ADR-0001: Settlebook 핵심 아키텍처 및 기술 스택 결정 기록

- **상태**: 확정 (`Accepted`)
- **일자**: 2026-12-13

## 1. 왜 필요한가 (Why · 문제와 배경)
외식 프랜차이즈·다점포 환경에서는 복수 배달 플랫폼(상이한 `JSON` 구조, 중복·지연 콜백)에서 유입되는 매출 데이터를 고객사별 정산 규칙(영업일 마감 시각, 수수료, 쿠폰 분담, 구간 누진 로열티, 부가가치세 처리)으로 계산하고, 금전 오차 없이 복식부기 원장 생성 및 회계 전사적 자원 관리 시스템 전표 전송·차액 대사까지 자동화해야 합니다.

## 2. 결정 사항 (How · 핵심 설계)
1. **백엔드 런타임**: `Java 25 (장기 지원 버전)` + `Spring Boot 4.2.0` + `Gradle 9.9.4` (`Kotlin` 빌드 스크립트) + `Java` 가상 스레드 활성화
2. **함수형 코어 · 명령형 셸 경계 + `ArchUnit` 강제**: `settlement.engine`·`settlement.rule`은 입출력·데이터베이스·부동소수점이 전혀 없는 정수 원 단위(`BIGINT`) 순수 함수형 코어로 분리하고, `ArchitectureBoundaryTest` (`ArchUnit 1.5.1`)로 12개 아키텍처 경계 규칙(순환 의존성 0, 컨트롤러 영속성 직접 접근 차단, 모든 관리 엔드포인트 `@PreAuthorize` 필수 등)을 빌드 단계에서 강제합니다.
3. **데이터베이스 및 접근 계층**: `PostgreSQL 18` + `Flyway`(스키마 단일 정본) + `Spring Data JPA`(`Hibernate 7`, `ddl-auto=validate`) + `jOOQ`(실제 `PostgreSQL 18` 기반 자동 코드 생성). 모든 고객사 스코프 테이블에 비슈퍼유저 역할(`settlebook_app`, `NOBYPASSRLS`) 기반 행 수준 보안(`Row-Level Security`)을 적용합니다.
4. **불변 복식부기 원장**: 수정 덮어쓰기 대신 역분개(`REVERSAL`)를 추가하고, `PostgreSQL` 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`)로 `COMMIT` 시점 차변 합계 = 대변 합계를 엔진 수준에서 강제합니다.
5. **비동기 연동 및 회복 탄력성**: `PostgreSQL` 트랜잭션 아웃박스(`FOR UPDATE SKIP LOCKED`) → `Google Cloud Pub/Sub` → 선언형 `@HttpExchange` + `Resilience4j` 회로 차단기로 데이터베이스 트랜잭션과 외부 `HTTP` 통신을 엄격히 분리합니다.
6. **배포·관측성·보안**: `Next.js 16 + React 19 + TypeScript` `standalone` 분리 배포, `OpenTelemetry` + `Micrometer` + `Managed Service for Prometheus` + `Cloud Monitoring` + `Grafana`, `Google Kubernetes Engine Autopilot` + `Cloud SQL PostgreSQL 18` + `Secret Manager` + `Cloud Armor` + `Cloud Build` + `Cloud Deploy` + `Infrastructure Manager` + `Terraform` + `Helm` + `Argo CD`.

## 3. 무엇으로 확인하는가 (Verify)
- `ArchUnit` 12개 경계 규칙 자동 검증 통과
- `Testcontainers` (`PostgreSQL 18` + `Google Cloud Pub/Sub Emulator`) 통합 테스트 및 장애 주입·8 스레드 동시 아웃박스 경합 테스트 통과
- `k6` 부하 테스트 및 `GitHub Actions` 지속적 통합 게이트 통과

## 4. 경계 및 대가 (Limit & Trade-off)
- 실제 상용 배달사·회계사의 비공개 가맹점 인증 정보가 없으므로 독립 컨테이너(`external-simulator`)로 상이한 전문·장애 패턴(`HTTP 503`/`429`/타임아웃)을 재현하고, 포트·어댑터 인터페이스로 추후 실제 파트너 교체 가능성을 보장합니다.
- `spring-cloud-gcp-dependencies:9.0.0`과 `Spring Boot 4.2.0` 간 `opentelemetry-api` 버전 충돌을 방지하기 위해 `io.opentelemetry:opentelemetry-bom:1.68.0`을 명시적으로 고정했습니다.
