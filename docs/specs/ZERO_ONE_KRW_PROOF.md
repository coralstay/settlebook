---
title: Settlebook 1원 오차 불허의 집합론적·정수 보존 증명 명세서
description: '합계 비교의 상쇄 착시(R3) 반례, 키 단위 집합 차집합 대사의 필요충분조건(MATCHED ⇔ P = L), 누적 정수 안분 1원 잔차 소거 및 불변 원장·장애 경계 보존을 코드·속성 테스트로 증명하는 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# Settlebook "1원의 오차도 허용하지 않는다"의 집합론적·정수 보존 증명

<!-- [왜] 정산·복식부기 시스템에서 "1원의 오차도 허용하지 않는다"는 문장은 일별 금액 합계(SUM)가 일치한다는 사실만으로 증명되지 않는다. 누락과 과기장이 서로 상쇄되면 합계 차액은 0원이지만 장부는 두 건이 틀린다(상쇄 착시 R3). 또한 부분 환불을 회차별로 독립 반올림하면 원화 1원 잔차가 누적된다. 따라서 1원 오차 불허를 집합론적 함수 동일성, 정수 원화 보존, 불변 복식부기 제약, 3대 장애 무유실 경계의 4개 축으로 형식화하고 실행 가능한 반례·속성 테스트로 고정한다. -->
<!-- [동작] ① 집합론적 대사(ExternalReconciliationEvaluator): 주문 키->금액 부분함수 두 개(P, L)에 대해 누락=P\L, 초과=L\P, 금액차이={k∈P∩L: P(k)≠L(k)}, MATCHED ⇔ P=L을 jqwik 1,000회 고정 시드(20261228)로 검증. ② 누적 정수 안분(PartialRefundCalculator): 7회 분할 환불 반례에서 독립 반올림(911원) 대 누적 정수 안분(910원, 원 부가가치세 0원 오차) 비교. ③ PostgreSQL 18 불변 복식부기·차분/증분 동치. ④ Google Cloud Pub/Sub 원시 버퍼와 3대 장애 실측 훈련(0건 유실·0원 오차) 연결. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*' (고정 시드 20261228, 속성당 1,000회) 및 Cycle 5·6·3대 장애 훈련 실측으로 검증한다. -->
<!-- [한계] 통화 단위는 원화(KRW) 64비트 정수(long)로 한정하며 다중 통화 환차손은 범위 밖이다. 엣지 수신기 자체 전면 장애 시 최종 안전망은 D+1 외부 원천 2계층 대사(verify-external)다. -->

- **관련 아키텍처 결정 기록**: [ADR-0004 (2계층 외부 정본 3자 대사)](../adr/0004-two-tier-external-ground-truth-reconciliation.md) · [ADR-0011 (9계층 반증 및 집합론적 1원 오차 불허 모델)](../adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) · [ADR-0014 (Google Cloud Pub/Sub 원시 웹훅 버퍼 및 3대 장애 훈련)](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)
- **실행 검증 코드**: [`ZeroOneKrwSetTheoreticProofTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java)

---

## 1. 왜 합계 일치(`SUM(P) == SUM(L)`)는 증명이 아닌가 (`Why`)

정산 정확성을 "오늘 들어온 합계에서 나간 합계를 뺐더니 0원이다"로 정의하면 두 가지 치명적 반례를 막지 못한다.

1. **상쇄 착시 (`R3`, Offsetting Error Illusion)**
   - 외부 플랫폼 정산서 $P$: `ORD-A = 10,000원`, `ORD-B = 20,000원`, `ORD-C = 15,000원` → 합계 `45,000원`.
   - 내부 정산 원장 $L$: `ORD-A` 웹훅 유실(누락), `ORD-B = 30,000원`(+10,000원 과기장), `ORD-C = 15,000원` → 합계 `45,000원`.
   - $\sum P - \sum L = 0\text{원}$ 이지만 실제 장부는 주문 2건이 틀렸다. 합계 일치는 **필요조건**일 뿐 **충분조건**이 아니다.
2. **회차별 독립 반올림의 1원 잔차 누수 (Penny Leak)**
   - 과세 매출 `10,000원`(원 부가가치세 `910원`, 절사 기준)을 `1,428원 × 6회 + 1,432원 × 1회 = 10,000원`으로 7회 분할 환불할 때, 회차마다 독립적으로 부가가치세를 계산해 합산하면 `130 × 6 + 131 = 911원`이 되어 원 부가가치세 `910원`보다 **`+1원`** 초과 환급된다.

따라서 Settlebook에서 **"1원의 오차도 허용하지 않는다"**는 다음 4개 불변식의 논리곱(AND)으로 정의한다.

```text
Zero-1-KRW Invariant
  := (1) 집합론적 함수 동일성 (P = L, L_voucher = E_erp)
   ∧ (2) 정수 원화 보존 (부동소수점 0건 · 누적 정수 안분 · 마지막 회차 잔여 해소)
   ∧ (3) 불변 복식부기 차대변 균형 (Σ Debit = Σ Credit, UPDATE/DELETE 물리 금지)
   ∧ (4) 동시성·장애 경계 보존 (Pub/Sub 원시 버퍼 + 멱등 재생 -> 유실 0건 · 중복 0건 · 차액 0원)
```

---

## 2. 4축 형식 모델과 구현 매핑 (`How`)

### 축 1. 집합론적 1:1 대응(Function Equality) 기반 대사

각 장부를 **유한 부분함수(Finite Partial Function, 키 → 정수 원화)** 로 모델링한다.

- 플랫폼 정산서 $P: K_{\text{order}} \rightharpoonup \mathbb{Z}$, 내부 주문 원장 $L: K_{\text{order}} \rightharpoonup \mathbb{Z}$ (키 $k = (\text{platformCode}, \text{externalOrderId})$)
- 내부 전송 전표 $V: K_{\text{voucher}} \rightharpoonup \mathbb{Z}$, 외부 회계 전표 $E: K_{\text{voucher}} \rightharpoonup \mathbb{Z}$ (키 $k = \text{idempotencyKey}$)

[`ExternalReconciliationEvaluator.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java)는 합계가 아니라 세 집합을 직접 계산한다.

| 집합 정의 | 의미 | 보고서 필드 |
| :--- | :--- | :--- |
| $M(P, L) = \operatorname{dom}(P) \setminus \operatorname{dom}(L)$ | 외부 정본에는 있으나 내부에 누락된 키 | `missingInSettlebookOrders` / `missingInExternalErpVouchers` |
| $X(P, L) = \operatorname{dom}(L) \setminus \operatorname{dom}(P)$ | 내부(또는 외부 회계)에만 존재하는 초과·고아 키 | `extraInSettlebookOrders` / `orphanInExternalErpVouchers` |
| $D(P, L) = \{ k \in \operatorname{dom}(P) \cap \operatorname{dom}(L) \mid P(k) \neq L(k) \}$ | 동일 키이나 원화 금액이 1원 이상 다른 키 | `platformAmountDriftOrders` / `erpAmountDriftVouchers` |

이때 다음 필요충분조건이 성립한다.

$$
\text{status} = \texttt{MATCHED} \iff M(P,L) = \emptyset \;\land\; X(P,L) = \emptyset \;\land\; D(P,L) = \emptyset \iff P = L
$$

- **상쇄 이동 변이(Offsetting Transfer)**: 임의의 서로 다른 두 키 $k_1, k_2$에 대해 $L'(k_1) = P(k_1) + \delta,\; L'(k_2) = P(k_2) - \delta\; (\delta \neq 0)$ 를 적용하면 $\sum L' = \sum P$ 이지만 $\{k_1, k_2\} \subseteq D(P, L')$ 이므로 **항상 `MISMATCHED`**로 판정된다.

### 축 2. 부동소수점 배제와 누적 정수 안분 (Penny Conservation)

- **원화 값 객체**: [`MoneyKrw.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java)가 모든 금액 연산에 `double`/`float`를 금지하고 `long` + `Math.addExact`/`Math.subtractExact`로 64비트 오버플로를 즉시 차단한다.
- **누적 정수 안분**: [`PartialRefundCalculator.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java)는 $i$회차 단독 금액이 아니라 **누적 환불액 기준 목표 부가가치세에서 직전 누적 환불 부가가치세를 차감**하고, 마지막 전액 환불 회차에서 원 부가가치세 잔여 전액을 정확히 해소한다.
  - 따라서 임의의 분할 횟수 $k$와 임의의 양의 정수 분할 $r_1 + r_2 + \dots + r_k = G$ 에 대해 $\sum_{i=1}^{k} \operatorname{vat}_i = \operatorname{vat}(G)$ 가 정확히 보존된다(0원 잔차).

### 축 3. 불변 복식부기와 데이터베이스 물리 제약

- **지연 제약 트리거**: [`V1__init_settlement_ledger.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) 및 [`V5__security_rls_child_partitions_and_immutability.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql)가 모든 월별 자식 파티션에 `verify_ledger_entry_balance`(커밋 시점 $\sum \text{Debit} = \sum \text{Credit}$ 강제), `verify_ledger_entry_has_lines`(빈 전표 금지), `prevent_immutable_audit_mutation`(`UPDATE`/`DELETE` 물리 차단)을 설치한다.
- **오류 수정 원칙**: 원장을 덮어쓰지 않고 대칭 역분개(Reversal) 또는 보정 전표를 추가하므로 증분 합계와 전체 재계산 합계가 항상 동치다.

### 축 4. 동시성·3대 장애 경계에서의 집합 보존

- **쓰기 경합 직렬화**: `TIERED_PROGRESSIVE` 로열티 매장 행 `FOR NO KEY UPDATE` 잠금, `ORDER_CANCELLED` 선행 잠금, `@Version` 낙관적 잠금, `REPEATABLE READ` 대사 스냅샷으로 찢어진 읽기와 갱신 유실을 차단한다.
- **Valkey · Database · Web Application Server 3대 장애 무유실**: [`Pub/Sub` 원시 웹훅 내구 버퍼](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)가 엣지에서 원문 바이트를 먼저 내구 적재한 뒤 복구 후 멱등 재생하므로, 장애 전후로 집합 $P$와 집합 $L$의 원소 유실 0건·중복 0건·차액 0원이 유지된다.

---

## 3. 실행 가능한 검증 근거표 (`Verify`)

| 축 | 검증 대상 | 실행 명령 및 테스트 파일 | 확인 결과 기준 |
| :---: | :--- | :--- | :--- |
| **1축** | 상쇄 착시 반례(`R3`) + 플랫폼·ERP 축 `MATCHED ⇔ P = L` + 상쇄 이동 탐지 (`jqwik` 속성당 1,000회, 고정 시드 `20261228`) | `./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'` ([`ZeroOneKrwSetTheoreticProofTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ZeroOneKrwSetTheoreticProofTest.java)) | 5/5 테스트 통과 (구체 반례 2건 + 속성 3건 × 1,000회 = 3,000+회 반례 0건) |
| **2축** | 7회 분할 환불 반례(`911원` vs `910원`) + 독립 BigDecimal 오라클 차분(3,000+건) + 메타모픽(MR-1~6) + 변이 점수 `94%+` | [`SettlementEnginePropertyJqwikTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementEnginePropertyJqwikTest.java) · [`DifferentialSettlementOracleTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialSettlementOracleTest.java) · [`SettlementMetamorphicVerificationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/SettlementMetamorphicVerificationTest.java) | 오라클 오차 `0 KRW`, PITest 임계치 `>= 90%` |
| **3축** | PostgreSQL 18 월별 파티션 경계(`2026_11 -> 2026_12`) SQL 차분 + 15단계 증분 델타 `f(S_t)-f(S_{t-1})` + k-분할 쌍둥이 동치 | [`DifferentialPostgreSqlReconciliationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DifferentialPostgreSqlReconciliationTest.java) · [`IncrementalProjectionAndDeltaParityIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/IncrementalProjectionAndDeltaParityIntegrationTest.java) | 원시 테이블 순수 자바 오라클 대비 `0 KRW` · `0건` 오차 |
| **4축** | 실 PostgreSQL 18 롤백·동시성 배리어·ERP `[503, 504, 200]` + 실 Docker 3대 장애(Valkey·DB·WAS) 강제 종료 훈련 | [`DeterministicFaultAndConcurrencySimulationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/DeterministicFaultAndConcurrencySimulationTest.java) · [`OutageResilienceAndPubSubRawBufferIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/OutageResilienceAndPubSubRawBufferIntegrationTest.java) · `make outage-drills` ([`latest.json`](../reports/outage-drills/latest.json)) | `verdict=PASS` (Valkey `5xx 0건`, DB `5/5`·`MATCHED`·`0원`, WAS `5/5`·`MATCHED`·`0원`) |

---

## 4. 적용 경계와 한계 (`Limit & Trade-off`)

- **통화 경계**: 대한민국 원화(`KRW`, 최소 단위 1원 정수) 단일 통화 기준이다. 소수점 화폐(`USD` 센트 등)나 다중 통화 환율 정산은 통화별 최소 화폐 단위(Minor Unit) 정수 확장과 환차손 계정 분리가 추가로 필요하다.
- **수신 엣지 자체 전면 장애**: `settlebook-web` 엣지 수신기와 `Google Cloud Pub/Sub`가 동시에 불능 상태가 되면 웹훅은 `HTTP 503 Retry-After: 2`로 거절된다. 이 경우 외부 플랫폼 재시도 창을 넘긴 누락 건은 D+1 외부 정본 2계층 대사(`POST /api/v1/reconciliations/verify-external`)가 집합 차집합 $P \setminus L$로 검출해 사후 보완한다.
- **정형 검증(Formal Verification)과의 경계**: 본 증명은 Coq/Lean/TLA+ 기반 기계 정리 증명이 아니라, 수학적 불변식($P = L$, 누적 정수 보존)을 실제 운영 자바 구현체(`ExternalReconciliationEvaluator`, `PartialRefundCalculator`, PostgreSQL 18 트리거)에 직접 대입해 고정 시드 속성·차분·증분·장애 주입으로 반증 탐색하는 실행형 검증이다.
