---
title: ADR-0004 2계층 외부 정본 3자 대사 및 비코드 장애 방어 아키텍처
description: '실시간 내부 파이프라인 대사와 D+1 외부 정본(배달 플랫폼 정산서·외부 회계 전표) 교차 대사를 분리해 웹훅 누락·수동 삭제·상쇄 착시·불확정 타임아웃·사일런트 장애를 차단하는 다음 마일스톤(M5) 설계'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-17'
updated_date: '2026-12-24'
---

# ADR-0004: 2계층 외부 정본 3자 대사 및 비코드 장애 방어 아키텍처 (다음 마일스톤 M5)

- **상태**: 적용 완료 (`Accepted & Implemented` · `V6` 마이그레이션 및 1인 운영자 즉시 실행 + 불변 감사 기본 모드 반영)
- **일자**: 2026-12-17 (구현 완료: 2026-12-20)
- **관련 코드**:
  - [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java)
  - [ReconciliationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java)
  - [ReconciliationSnapshot.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/domain/ReconciliationSnapshot.java)
  - [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java)
  - [V6__accounting_period_close_and_external_recon_diffs.sql](../../backend/settlebook-api/src/main/resources/db/migration/V6__accounting_period_close_and_external_recon_diffs.sql)
  - [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java)

---

## 1. 왜 필요한가 (Why · 코드 외 3자 대사 장애 포인트)

현재 Settlebook의 3자 대사는 내부 PostgreSQL 테이블 3곳(`normalized_orders`, `ledger_entries`, `accounting_vouchers`)의 합계를 `REPEATABLE READ` 스냅샷으로 비교합니다. 이 구조는 애플리케이션 내부 파이프라인 일관성은 검증하지만, 실제 운영에서 발생하는 다음 5가지 비코드(Non-Code) 장애를 막지 못합니다.

1. **자기 장부 비교 착시 (Self-Referential Reconciliation)**
   - 배달 플랫폼이 웹훅 발송 자체를 누락하거나 서명 비밀 키 만료(`401`)·네트워크 차단으로 수신 경계에서 탈락하면 3개 내부 테이블 모두에서 주문이 빠져, 실제 매출이 누락됐는데도 `MATCHED (차액 0원)`으로 판정됩니다.
   - 외부 회계 전사적 자원 관리 시스템에서 담당자가 전송 완료(`SENT`) 전표를 수동 수정·삭제해도 Settlebook의 `accounting_vouchers.status`는 `SENT`로 남아 실제 회계 장부와 어긋난 상태를 감지하지 못합니다.
2. **합계 상쇄 착시 및 시간·마감 경계 불일치**
   - 영업일 금액 합계(`SUM`)만 비교하면 `+10,000원` 누락과 `-10,000원` 중복이 서로 상쇄돼 차액 `0원`으로 통과합니다.
   - 비동기 아웃박스·구독자 전송 도중(`PENDING` 체류 중) 대사를 실행하면 거짓 불일치(`MISMATCHED`) 알람이 발생하고, 배달 플랫폼의 3~7일 지연 취소(카드 매입 취소·고객 환불)나 플랫폼 기준일(`00:00`)과 가맹점 영업일 마감 시각(`04:00`) 차이는 날짜별 버킷 불일치를 일으킵니다.
3. **불확정 타임아웃(Ambiguous Timeout)과 외부 규칙 변동(Rule Drift)**
   - 외부 회계 전사적 자원 관리 시스템이 전표를 저장한 직후 읽기 타임아웃(`readTimeout`)으로 응답이 유실되면 Settlebook은 실패(`FAILED`)로 기록합니다. 상용 회계 시스템이 멱등 키를 불완전하게 구현한 경우 재전송 시 이중 전표가 생성됩니다.
   - 배달 플랫폼의 수수료율·쿠폰 분담 정책 변경을 Settlebook 정산 규칙 버전(`POST /api/v1/rules`)에 늦게 반영하면 전 주문에서 단가 차액이 누적됩니다.
4. **데이터베이스 특정 시점 복구(Point-in-Time Recovery) 이후 분산 불일치**
   - Cloud SQL 장애로 몇 분 전 시점으로 복구하면, 그 사이 외부 회계 시스템으로 이미 전송된 전표가 Settlebook 데이터베이스에서만 사라져 외부 시스템에 유령 전표(Orphan Voucher)가 남습니다.
5. **수동 실행 의존과 사일런트 장애(Silent Drop)**
   - 대사 실행이 운영자의 수동 호출에 의존하므로, 주기적 자동 대사와 경보가 없으면 장기 `MISMATCHED`나 특정 매장 웹훅 유입 `0건` 급감을 놓칩니다.

---

## 2. 어떻게 동작하는가 (How · 2계층 대사 아키텍처와 5대 방어 장치)

단일 대사로 모든 문제를 풀지 않고 **1계층(실시간 내부 파이프라인 대사)**과 **2계층(D+1 외부 정본 교차 대사)**을 분리해 아래 5개 장치를 적용합니다.

### 2.1. 2계층 외부 정본 교차 대사 (External Ground-Truth Pull + Set Difference)
- **입력 (`In`)**:
  - 배달 플랫폼 일일 정산 확정서(정산서 조회 응용 프로그래밍 인터페이스 또는 정산 파일 어댑터 포트 `PlatformSettlementStatementPort`)
  - 외부 회계 전사적 자원 관리 시스템의 영업일 확정 전표 조회 결과(`AccountingErpQueryPort`: `GET /erp/v1/vouchers?businessDate=...`)
  - Settlebook 내부 정규화 주문·복식부기 원장·전표 레코드
- **처리**:
  - 영업일 마감 시각 + 유예 시간(예: 마감 후 2시간)에 외부 두 시스템의 확정 내역을 직접 수집(Pull)합니다.
  - 단순 합계(`SUM`) 비교뿐 아니라 `external_order_id` 및 `idempotency_key` 기준 **집합 차집합(Set Difference)**과 수수료·쿠폰·배달비 **항목별 단가 대조**를 수행합니다.
- **출력 (`Out`)**:
  - 누락 주문 목록(`MISSING_IN_SETTLEBOOK`), 외부 회계 유령·삭제 전표 목록(`ORPHAN_OR_DELETED_IN_ERP`), 상쇄·단가 차액 상세(`ITEMIZED_DRIFT`)를 포함한 2계층 대사 감사 스냅샷.

### 2.2. 유예 창(Grace Window) 및 불일치 원인 자동 분류 (Reason Taxonomy)
- **처리**:
  - 생성 후 `5분` 이내 `PENDING` 전표만 남은 경우 불일치 경보 대신 `IN_FLIGHT`(정상 비동기 전송 중)로 구분해 거짓 양성 경보 피로를 줄입니다.
  - 실제 불일치는 아래 4개 표준 원인 코드로 자동 분류해 운영 콘솔과 경보에 즉시 노출합니다.
    1. `PIPELINE_IN_FLIGHT`: 비동기 아웃박스·구독자 정상 전송 대기
    2. `ERP_DISPATCH_FAILED`: 외부 회계 전표 전송 실패·사서함 격리(`FAILED` · `DEAD_LETTER`) → 전표 재전송 절차 연결
    3. `EXTERNAL_PLATFORM_DRIFT`: 외부 플랫폼 정산서와 주문 누락 또는 수수료·쿠폰 규칙 단가 차이 → 정산 규칙 점검·조정 분개 초안 연결
    4. `ERP_LEDGER_DIVERGENCE`: 외부 회계 시스템 수동 수정·삭제 또는 시점 복구 유령 전표 → 회계 담당자 확인·역분개/조정 절차 연결

### 2.3. 조회 후 재전송(Read-Before-Retry) 프로토콜
- **처리**:
  - 타임아웃·네트워크 단절 등 불확정 실패 전표를 재전송하기 전, 외부 회계 시스템 조회 포트(`GET /erp/v1/vouchers?idempotencyKey=...`)로 선행 존재 여부를 확인합니다.
  - 이미 외부에 생성되어 있으면 중복 `POST` 없이 `externalVoucherNo`를 동기화해 `SENT`로 수렴시키고, 미존재가 확인된 경우에만 멱등 `POST` 재전송을 수행합니다.

### 2.4. 회계 기간 마감 잠금(Accounting Period Close) 및 단독 운영자 수동 보정 (`SOLO_SELF_APPROVED` 기본 · `DUAL_APPROVED` 플래그 확장)
- **처리**:
  - 고객사별 마감 기준 영업일 불변 감사 로그 테이블(`accounting_periods`, `UPDATE`/`DELETE` 금지 트리거 + 행 수준 보안)을 도입했습니다.
  - 이미 마감된 영업일로 유입된 완료 주문 및 수동 보정은 `409 Conflict`로 차단하며, 마감 영업일의 지연 취소(`ORDER_CANCELLED`)는 과거 마감 영업일 집계를 흔들지 않고 **마감 다음 개방 영업일(`closed_through_date + 1`)의 `REVERSAL` 분개(`[LATE_CANCEL orig=...]`)**로 자동 전기합니다.
  - 단독 운영자 환경에서 즉시 작업할 수 있도록 `OpenFeature` 플래그 `settlement_adjustment_require_dual_approval = false`를 기본값(`SOLO_SELF_APPROVED`, 필수 사유 + 불변 감사 로그)으로 두고, 다인 조직 전환 시 플래그를 활성화해 2인 승인(`DUAL_APPROVED`)으로 전환할 수 있습니다.

### 2.5. 무인 자동 일일 대사 스케줄러 및 운영 경보(Service Level Objective & Alerting)
- **처리**:
  - 매일 영업일 마감 + 유예 시간 후 모든 활성 고객사를 대상으로 자동 3자 대사(1계층 + D+1 2계층)를 실행합니다(다중 파드 환경에서는 PostgreSQL 자문 잠금 또는 분산 작업 잠금으로 단일 실행 보장).
  - 아래 4개 경보 지표를 Prometheus 메트릭으로 노출하고 운영 경보 규칙(Alertmanager · Slack · PagerDuty)에 연결합니다.
    1. `settlebook.reconciliations.total{status="MISMATCHED"}` 증가
    2. `settlebook.vouchers.dead_letter.count > 0`
    3. `settlebook.outbox.oldest_pending_age_seconds > 300`
    4. 고객사·플랫폼별 시간대 웹훅 수신 급감(`0건` 지속 시 사일런트 드롭 경보)

---

## 3. 무엇으로 확인하는가 (Verify · M5 완료 판정 기준)

1. **외부 정본 장애 주입 통합 테스트 (`external-simulator` + `Testcontainers PostgreSQL 18`)**:
   - 웹훅을 고의로 미발송한 주문(플랫폼 정산서에만 존재)을 2계층 대사가 `MISSING_IN_SETTLEBOOK`으로 100% 탐지한다.
   - 전송 완료(`SENT`) 후 외부 시뮬레이터에서 임의 삭제·수정한 전표를 `ERP_LEDGER_DIVERGENCE`로 100% 탐지한다.
   - `+10,000원` 누락과 `-10,000원` 중복으로 합계 차액이 `0원`인 상쇄 케이스를 주문·전표 집합 차집합으로 검출한다.
2. **불확정 타임아웃 수렴 테스트**:
   - 외부 시뮬레이터에 `저장 성공 후 지연 타임아웃` 카오스 모드를 추가해, `조회 후 재전송`이 외부 회계 시스템에 중복 전표를 0건 만들며 `SENT`로 수렴함을 검증한다.
3. **마감 잠금·자동 대사·계약·프론트엔드 회귀 검증**:
   - 마감된 영업일 지연 취소가 개방 영업일 역분개로 전기되어 과거 마감 스냅샷이 불변임을 검증한다.
   - `OpenAPI 3.1.0` 계약 스냅샷, ArchUnit 경계 규칙, Vitest 및 Playwright 종단 간 회귀 시나리오(`IN_FLIGHT` · 원인 코드 배지 · 차집합 상세 화면)를 모두 통과한다.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**:
  - 실시간 웹훅 경로만으로 외부 플랫폼의 미발송을 즉시 탐지하는 것은 원리적으로 불가능하므로, 실시간 1계층 대사는 내부 파이프라인 일관성 확인에 집중하고 실제 금전 확정은 D+1 2계층 외부 정본 대사가 담당합니다.
  - 상용 배달 플랫폼·회계 시스템별 정산 파일·인증 규격 차이는 `PlatformSettlementStatementPort`, `AccountingErpQueryPort` 어댑터 경계 뒤에 격리하며, M5에서는 `external-simulator` 기준 참조 어댑터와 표준 계약을 먼저 완성합니다.
- **대가·운영 고려사항**:
  - 영업일 주문 건수가 수십만 건 이상일 때 전체 집합 차집합은 메모리 사용량이 커질 수 있으므로, 고객사·영업일 단위 청크 비교 또는 정렬 스트리밍 비교로 상한을 제한해야 합니다.
  - `idempotencyKey` 단건 조회를 제공하지 않는 외부 회계 시스템 어댑터는 `(businessDate, totalAmountKrw, description)` 복합 조회 + 수동 확인 워크플로로 폴백합니다.

---

## 5. M5 단계별 구현 로드맵

1. **스키마·도메인(`V6` 마이그레이션)**: `accounting_periods`(회계 기간 마감), `external_reconciliation_diffs`(주문·전표 단위 차집합 감사), 대사 상태 `IN_FLIGHT` 및 원인 코드 컬럼 확장
2. **외부 시뮬레이터 확장 (`external-simulator`)**: D+1 플랫폼 정산 확정서 조회 엔드포인트, 외부 회계 전표 조회(`GET /erp/v1/vouchers?idempotencyKey=...` 및 `?businessDate=...`), 카오스 모드(웹훅 미발송·저장 후 타임아웃·전표 수동 삭제) 추가
3. **백엔드 포트·서비스 (`settlebook-api`)**: `PlatformSettlementStatementPort`, `AccountingErpQueryPort`, `Read-Before-Retry` 전표 복구, 2계층 대사 엔진·원인 분류, 회계 기간 마감 가드, 무인 자동 일일 대사 스케줄러 및 Prometheus 경보 메트릭
4. **계약·프론트엔드·운영 문서**: `contracts/openapi/settlebook-v1.openapi.json` 동기화, 대사 화면 원인 분류·차집합 목록·회계 기간 마감 제어 UI, `docs/runbooks/` 불일치 원인별 대응 절차서 갱신
