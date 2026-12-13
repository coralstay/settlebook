---
title: Settlebook 운영 장애 대응 런북
description: '외부 회계 시스템 장애·3자 대사 불일치·Argo CD 무중단 롤백 대응 절차'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-13'
---

# Settlebook 운영 장애 대응 런북 (Incident Response Runbook)

## 1. 외부 회계 전사적 자원 관리 시스템 장애 (`HTTP 503` / 회로 차단기 `OPEN`)
- **징후**: `Grafana`의 `resilience4j_circuitbreaker_state{name="accounting-erp",state="open"} == 1` 경보 발생, `accounting_vouchers.status`에 `FAILED` 또는 `DEAD_LETTER` 증가.
- **영향 범위**: 배달 플랫폼 웹훅 수집·복식부기 원장 생성·일별 집계는 정상 지속됩니다(트랜잭션 아웃박스와 회로 차단기로 장애 격리). 외부 회계 전표 발행만 일시 지연됩니다.
- **대응 절차**:
  1. `/api/v1/vouchers/circuit-breaker`로 실패율과 차단 건수 확인.
  2. 외부 회계 시스템(또는 `external-simulator`의 `GET /sim/chaos`) 상태 복구 확인.
  3. 회로 차단기가 `HALF_OPEN` → `CLOSED`로 복구되면 운영 콘솔 또는 `POST /api/v1/vouchers/replay-failed` 실행(동일 `idempotency_key`로 이중 전표 없이 재전송).
  4. `POST /api/v1/reconciliations/run`으로 해당 영업일 `status=MATCHED`, `discrepancyKrw=0` 최종 확인.

## 2. 3자 차액 대사 불일치 (`MISMATCHED`)
- **징후**: `settlebook_reconciliations_total{status="MISMATCHED"}` 증가.
- **대응 절차**:
  1. `GET /api/v1/reconciliations`의 `details`에서 `pendingVoucherCount`, `failedVoucherCount`, `deadLetterVoucherCount` 확인.
  2. 아웃박스 미발행 건(`outbox_events.status = 'PENDING' | 'DEAD_LETTER'`) 존재 시 `Google Cloud Pub/Sub` 실패 메시지 보관 토픽(`settlebook.vouchers.created.dlt`)과 `OutboxRelayWorker` 로그(`traceId`, `tenantId`) 대조.
  3. 실패 전표 재전송 후 대사 재실행으로 원 단위 오차 `0원` 확인.

## 3. 배포 이상 및 무중단 롤백 (`Argo CD` + `Helm`)
- **징후**: 배포 직후 `Readiness Probe` 실패, `HTTP 5xx` 급증 또는 `k6/zero-downtime-smoke.js` 실패.
- **대응 절차**:
  1. `Argo CD` 히스토리 확인: `argocd app history settlebook-api`
  2. 직전 안정 리비전으로 즉시 롤백: `argocd app rollback settlebook-api <REVISION>` (또는 `Git` 저장소의 `deploy/helm/settlebook-api/values-prod.yaml` 이미지 태그 커밋 되돌리기 후 자동 동기화).
  3. 주의: `Flyway` 스키마 마이그레이션은 전진 전용(확장 후 축소 패턴)이므로 애플리케이션 롤백 시에도 이전 버전이 호환되도록 파괴적 열 삭제를 즉시 실행하지 않습니다.
