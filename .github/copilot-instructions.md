---
title: .github/copilot-instructions.md
description: 'settlebook 저장소의 GitHub Copilot 코드 리뷰 기준과 정산 원장·보안·아키텍처 경계 지침'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2026-12-19'
---

# GitHub Copilot 코드 리뷰 지침 (`settlebook`)

이 저장소는 배달 매출 통합 정산 및 회계 자동 전표화 백엔드 플랫폼(`backend`, `frontend`, `contracts`, `infra`, `deploy`, `scripts`)입니다. 코드 리뷰 시 아래 기준을 우선 적용합니다.

## 1. 정산 원장·도메인·아키텍처 경계

- 화폐·금액·수수료·부가가치세 계산에 부동소수점(`float`, `double`)을 사용하지 않고 `BigDecimal` 및 명시적 반올림 규칙을 지키는지 확인합니다.
- 불변 복식부기 원장(역분개 원칙, 차변·대변 균형 검증)과 영업일 월별 `RANGE` 파티셔닝·키셋 탐색 조회 회귀를 확인합니다.
- **`DDD + JPA + jOOQ` 3계층 책임 분리 및 `ArchUnit` 23규칙** 준수를 점검합니다: 순수 도메인 모델(`AccountingVoucher`, `OutboxMessage`, `NormalizedOrder`, `ReconciliationSnapshot`, `LedgerDraft`)의 무영속성, 단건 애그리거트 쓰기·잠금·상태 전이의 `Spring Data JPA` 경유(`LedgerPostingRepository`, `AccountingVoucherJpaRepository`, `OutboxEventJpaRepository`, `NormalizedOrderJpaRepository`, `ReconciliationRunJpaRepository`), 대량 3자 대사·집합 집계·키셋 페이지네이션·`FOR UPDATE SKIP LOCKED`의 `jOOQ` 격리, 응용 서비스·저장소의 원시 `JdbcTemplate` 차단, 엔티티·도메인 캡슐화 및 `private` 필드 강제, `JPA` `FetchType.LAZY` 및 `open-in-view=false`, 순환 의존성 `0`.
- `PostgreSQL 18` 트랜잭션 아웃박스(단건 쓰기 `JPA` · 배치 `FOR UPDATE SKIP LOCKED` 선점 `jOOQ`)와 `Google Cloud Pub/Sub` 멱등 소비·재시도·실패 메시지 보관 토픽(`Dead Letter Topic`) 처리 누락을 확인합니다.

## 2. 보안·다중 테넌트 격리·비용 가드

- `Row-Level Security(행 수준 보안)` 테넌트 컨텍스트 누락이나 우회 가능성, 관리 엔드포인트의 `@PreAuthorize` 누락을 최우선(`High` 이상)으로 지적합니다.
- 이중 `Spring Security` 체인(`RS256` 제이슨 웹 토큰·리프레시 토큰 재사용 탐지 / 외부 콜백 `HMAC-SHA256` 및 5분 재전송 차단)의 검증 약화를 확인합니다.
- `infra/terraform/`과 `deploy/helm/` 변경이 월간 실부담 비용 가드(`~$10 USD`)나 비루트 컨테이너 보안 설정을 깨뜨리지 않는지 확인합니다.
- 신규·실험 기능이 프론트엔드 `FeatureGate` 숨김에만 의존하지 않고 백엔드 클라우드 네이티브 컴퓨팅 재단(`CNCF`) `OpenFeature` (`ProgrammableOpenFeatureProvider` + `FeatureStrategyRouter` + `@RequiresFeature` 인터셉터)로 서버 측 `403` 차단을 강제하는지, 그리고 `FlagLifecycleAuditor` 기준 만료된 임시 출시·실험 플래그(`RELEASE`/`EXPERIMENT`)가 방치되지 않았는지 점검합니다.

## 3. 리뷰 출력 원칙

- 한국어로 작성하고, 임의의 줄임말 대신 풀 네임(예: 풀 리퀘스트, 명령줄 인터페이스, 행 수준 보안)을 사용합니다.
- 확인되지 않은 추측은 적지 말고, 반드시 **파일 경로·줄 번호(또는 변경 조각)·구체적 근거·재현 또는 검증 방법**을 함께 제시합니다.
- `docs/reviews/`, `docs/reports/`, `references/`, `*.bak` 경로는 리뷰 대상에서 제외합니다.
