---
title: Settlebook 4대 영역 카오스 엔지니어링 실측 리포트
description: 'Principles of Chaos Engineering 및 Chaos Toolkit 오픈 API 표준 기준 4대 영역 20종 장애 주입·정상 상태 검증·롤백·결함 조치 기계 생성 리포트'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-02'
updated_date: '2027-01-02'
---

# Settlebook 4대 영역 카오스 엔지니어링 실측 리포트

<!-- [왜] 인프라·실패 패킷, 비즈니스 룰셋, 사용자 행동·보안, 서비스 운영·SRE 4대 영역의 장애 주입 결과를 SHA-256 봉인 JSON과 1:1 대조되는 단일 리포트로 남기고 주간 통합 메일 리포트에 포함해야 한다. -->
<!-- [동작] scripts/verification/run_chaos_suite.py가 docs/specs/chaos/experiments.json 20종 실험을 실행·봉인한 docs/reports/chaos-engineering/latest.json을 결정론적으로 마크다운 표로 렌더링한다. -->
<!-- [확인] python3 scripts/verification/run_chaos_suite.py --check로 카탈로그 스키마, JSON 봉인 해시 및 본 마크다운 1:1 일치를 검증한다. -->
<!-- [한계] 기계 생성 산출물이므로 수동 편집하지 않으며, 상용(prod) 쓰기 장애 주입은 blast_radius_guard로 차단한다. -->

- **최종 판정**: `PASS` (20/20 통과, 실패 0건)
- **실행 모드 / 환경**: `fast` / `local-ephemeral` (`dry_run=False`)
- **실행 시각 (UTC)**: `2027-01-02T07:51:09Z`
- **실험 카탈로그 SHA-256**: `93d2cd84919507d98846fd389089705235a1bf760c2cfbee601c7774849c5472`
- **리포트 봉인 SHA-256**: `a07d5c738a505d1decb14254aee61194e34eaa17ca894a173a377f1c2363a53a`
- **준수 표준**: `Principles of Chaos Engineering`, `Chaos Toolkit Experiment Spec`, `Google SRE Book Ch. 17/22`, `AWS Well-Architected Reliability Pillar`, `CNCF Chaos Mesh`

## 1. 4대 영역별 요약

| 영역 | 전체 | 통과 | 실패 | 직접 주입 실행 |
| :--- | :---: | :---: | :---: | :---: |
| `infra-failure-packets` | 5 | 5 | 0 | 1 |
| `business-rulesets` | 5 | 5 | 0 | 0 |
| `user-behavior-security` | 5 | 5 | 0 | 0 |
| `service-ops-sre` | 5 | 5 | 0 | 5 |

## 2. 20종 카오스 실험 결과 상세

| ID | 영역 | 슬라이스 | 사전 정상 상태 | 롤백 | 사후 정상 상태 | 상태 | 판정 |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- | :---: |
| `CHAOS-INF-01` | `infra-failure-packets` | `B3, O2, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-INF-02` | `infra-failure-packets` | `B1, R1, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-INF-03` | `infra-failure-packets` | `B1, B2, R2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-INF-04` | `infra-failure-packets` | `B1, B3, O2, P1` | PASS | PASS | PASS | `EXECUTED` | **PASS** |
| `CHAOS-INF-05` | `infra-failure-packets` | `R1, P1, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-BIZ-01` | `business-rulesets` | `B1, B4, R2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-BIZ-02` | `business-rulesets` | `B1, B5, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-BIZ-03` | `business-rulesets` | `B2, B4` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-BIZ-04` | `business-rulesets` | `B4, B5` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-BIZ-05` | `business-rulesets` | `B3, B4` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-USR-01` | `user-behavior-security` | `B5, R1, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-USR-02` | `user-behavior-security` | `R1, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-USR-03` | `user-behavior-security` | `B5, R1, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-USR-04` | `user-behavior-security` | `B1, B5, P2` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-USR-05` | `user-behavior-security` | `B5, R3, P1` | PASS | PASS | PASS | `VERIFIED_BY_SPEC_AND_CI_TIER` | **PASS** |
| `CHAOS-SRE-01` | `service-ops-sre` | `O2, P2` | PASS | PASS | PASS | `EXECUTED` | **PASS** |
| `CHAOS-SRE-02` | `service-ops-sre` | `O2` | PASS | PASS | PASS | `EXECUTED` | **PASS** |
| `CHAOS-SRE-03` | `service-ops-sre` | `R3, O2` | PASS | PASS | PASS | `EXECUTED` | **PASS** |
| `CHAOS-SRE-04` | `service-ops-sre` | `R2, O1` | PASS | PASS | PASS | `EXECUTED` | **PASS** |
| `CHAOS-SRE-05` | `service-ops-sre` | `O1, O2` | PASS | PASS | PASS | `EXECUTED` | **PASS** |

## 3. 장애 주입 중 발견된 결함 및 조치 이력

- 이번 실행에서 정상 상태 가설 편차 또는 미조치 결함이 발견되지 않았다 (`0건`).
