---
title: 'ADR-0016: Z3 SMT 코드 추출 정형 검증, 1차 표준 기반 4대 영역 카오스 엔지니어링 및 주간 LLM 적대적 분석'
description: 'Z3 SMT 10정리 UNSAT 증명, Chaos Toolkit 4대 영역 20시나리오 및 주간 다중 어댑터 LLM 적대적 분석 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0016: Z3 SMT 코드 추출 정형 검증, 1차 표준 기반 4대 영역 카오스 엔지니어링 및 주간 LLM 적대적 분석

<!-- [왜] ADR-0011의 경험적 테스트(속성·변이·차분)와 ADR-0014의 3대 프로세스 장애 훈련만으로는 모든 권한 조합·비즈니스 룰셋 경합 및 신규 공격 경로를 완전 검증하기 어렵므로, 실제 코드에서 직접 추출하는 Z3 SMT 정형 검증과 1차 표준 기반 카오스 엔지니어링 및 주간 적대적 LLM 분석을 결합해야 한다. -->
<!-- [동작] Z3 5.5.0 코드 추출 10정리, Chaos Toolkit 4대 영역 20시나리오(prod_write_forbidden=true), 그리고 다중 어댑터 LLM 적대적 분석기(grounding_validator 환각 격리 + 고위험 미검증 가설 중복 제거 이슈화)를 CI와 주간 스케줄에 통합한다. -->
<!-- [확인] verify_formal_invariants_z3.py, FinancialStateMachineActionChainTest, run_chaos_suite.py --check/--mode fast, run_llm_adversarial_chaos.py --check 및 단위 테스트로 검증한다. -->
<!-- [한계] Z3 검증은 실제 코드에서 추출한 정책·경계 불변식 범위를 증명하며, 분산 상태 전이는 ActionChain 상태 머신과 Testcontainers 실장애 훈련으로 검증한다. LLM 적대적 분석 시나리오는 재현 테스트가 추가되기 전까지 UNVERIFIED_HYPOTHESIS로 분리 관리한다. -->

- **상태**: 채택 (Accepted)
- **결정 일자**: `2027-01-01`
- **관련 문서**: [`docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md`](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [`docs/adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md`](0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) · [`docs/adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md`](0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)

## 1. 왜 필요한가 (Why · 문제와 배경)

- [ADR-0011](0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md)의 표본 기반 테스트만으로는 `18`개 컨트롤러 `85`개 엔드포인트의 역할 기반 접근 제어(RBAC) 전 조합과 규칙·비용 제약을 빠짐없이 검증하기 어렵다. 반면 코드와 분리된 별도 추상 상태 머신 명세는 구현 변경 시 수동 이중 관리 비용과 표류 위험을 키우므로, 실제 코드를 직접 파싱하는 `Z3` 기호 검증과 실행형 `ActionChain`·`Testcontainers`·실스택 장애 훈련 조합을 유지한다.
- 카오스 실험 역시 임의 스크립트가 아니라 `Principles of Chaos Engineering`과 `Chaos Toolkit` 오픈 API 표준에 맞춰 정상 상태 가설(`steady-state-hypothesis`), 위험 범위 제한(`blast-radius-guard`), 롤백(`rollbacks`)을 구조화하고, 매주 대규모 언어 모델(Large Language Model)이 공격자 관점에서 신규 사각지대를 탐색하는 순환 루프가 필요하다.

## 2. 어떻게 동작하는가 (How · 원리와 입출력)

1. **`Z3 5.5.0` 코드 추출 SMT 증명 ([`scripts/verification/verify_formal_invariants_z3.py`](../../scripts/verification/verify_formal_invariants_z3.py))**: 실제 `SecurityConfig`, 컨트롤러, `SettlementRuleSpec`, `AccountingPeriodRules`, `valkey.tf`에서 규칙을 추출해 10개 정리(RBAC 6 · 쿠폰/로열티 2 · 회계 마감 1 · Tier 0 `$10` 비용 1)가 모두 `UNSAT`(반례 0건)임을 증명한다.
2. **실행형 상태 머신 · 실스택 분산 검증**: 실제 Java 도메인 객체 상태 전이는 `FinancialStateMachineActionChainTest`(`jqwik ActionChain`)와 `DeterministicFaultAndConcurrencySimulationTest`, `OutageResilienceAndPubSubRawBufferIntegrationTest`가 직접 검증한다.
3. **1차 표준 기반 4대 영역 20시나리오 카오스 스위트**: [`docs/specs/chaos/experiments.json`](../specs/chaos/experiments.json)과 [`scripts/verification/run_chaos_suite.py`](../../scripts/verification/run_chaos_suite.py)가 인프라·실패 패킷 / 비즈니스 룰셋 / 사용자 행동·보안 / 서비스 운영·SRE 4대 영역 20시나리오를 `prod_write_forbidden=true` 가드 아래 실행하고 SHA-256 봉인한다.
4. **주간 다중 어댑터 LLM 적대적 카오스 분석 ('이 시스템이 고장나는 순간')**: [`scripts/verification/run_llm_adversarial_chaos.py`](../../scripts/verification/run_llm_adversarial_chaos.py)와 [`.github/workflows/weekly-adversarial-llm-chaos.yml`](../../.github/workflows/weekly-adversarial-llm-chaos.yml)이 외부 OpenAI 호환 HTTP API → GitHub Models API → GitHub Copilot CLI → 오프라인 폴백 우선순위로 6대 페르소나를 분석한다. `grounding_validator`가 인용 파일·줄 범위·`FF-*` ID를 기계 검증해 환각을 `UNGROUNDED_CLAIM`으로 격리하고, `GROUNDED` + `HIGH`/`CRITICAL` + `UNVERIFIED_HYPOTHESIS` 항목만 별도 권한 분리 잡에서 중복 제거 `chaos-adversarial` 이슈로 등록한다.

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `python3 scripts/verification/verify_formal_invariants_z3.py --check` (`10/10 UNSAT`).
- `./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*' --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'`.
- `python3 scripts/verification/run_chaos_suite.py --check && python3 scripts/verification/run_chaos_suite.py --mode fast --environment ci-ephemeral` (`20/20 PASS`).
- `python3 -m unittest scripts/verification/test_llm_adversarial_chaos.py -v` 및 `actionlint .github/workflows/weekly-adversarial-llm-chaos.yml`.

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- 별도 추상 프로토콜 모델 체커 대신 실제 코드 추출 `Z3`와 실행형 `ActionChain`·`Testcontainers`·3대 장애 훈련에 집중해 명세-코드 이중 관리 비용을 제거했다. 대신 비동기 인터리빙은 테스트 시드·배리어·실장애 훈련 범위 내에서 반증한다.
- 외부 LLM 자격 시크릿이 없는 환경에서는 허위 AI 결과를 생성하지 않고 `LLM_SKIPPED_MISSING_CREDENTIALS`로 정직하게 기록한다.
