---
title: Settlebook 코드 연동 명세·증명 문서 허브
description: '코드·인프라·테스트 변경 시 같은 Pull Request에서 함께 갱신해야 하는 배포·캐싱·1원 오차 증명 정본 명세 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# 코드 연동 명세 · 증명 문서 (`docs/specs/`)

<!-- [왜] 코드·인프라·검증 테스트가 바뀌면 반드시 함께 바뀌어야 하는 구현 명세와 수학적 증명 정본을, 코드 커밋마다 변하지 않는 프로젝트 표준·참고 문서(docs/reference/) 및 외부 1차 원문(references/)과 물리적으로 분리한다. -->
<!-- [동작] 배포 전략, 전 계층 캐싱 전략, 집합론적 1원 오차 불허 증명 3종 정본과 각 문서의 검증 게이트·관련 ADR을 단일 표로 안내한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict ., scripts/build_site.py --check --strict --json, scripts/test_pipeline_and_reports.py로 링크와 계약 정합성을 검증한다. -->
<!-- [한계] 아키텍처 의사결정 이력은 docs/adr/에, 코드 역추적 해부 9장은 docs/anatomy/에, 운영 절차는 docs/runbooks/에 유지한다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 프로젝트 표준·참고 문서: [`docs/reference/README.md`](../reference/README.md) · 결정 기록: [`docs/adr/README.md`](../adr/README.md)

## 1. 코드 연동 명세 목록

| 문서 | 관련 결정 기록 | 다루는 범위 | 기계적 검증 게이트 |
| :--- | :--- | :--- | :--- |
| [배포 전략 — 서버리스 카나리·A/B·블루-그린 결합 명세](DEPLOYMENT_STRATEGY.md) | [ADR-0009](../adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md) · [ADR-0012](../adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | Cloud Run v2 3계층 카나리(`1% → 5% → 25% → 50%`), `50:50` A/B 창, 블루-그린(`0% green` → 일괄 전환), 10~20초 비상 롤백 | `scripts/test_pipeline_and_reports.py`, `docsync` (`deployment` 역할) |
| [전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](CACHING_STRATEGY.md) | [ADR-0007](../adr/0007-end-to-end-caching-strategy.md) · [ADR-0009](../adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md) | 금융 `no-store` 불변식, 단일 권위 캐시(Caffeine vs 중앙 Valkey 8 MGET·사설 CA TLS), 1초 읽기 Fail-Fast, 5단계 스탬피드 스케일아웃 | `ArchUnit #44/#45`, `RuntimeResilienceAndValkeyHardeningIntegrationTest`, `k6` 4종 |
| [1원 오차 불허의 집합론적·정수 보존 증명 명세서](ZERO_ONE_KRW_PROOF.md) | [ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md) · [ADR-0011](../adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) · [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | 합계 상쇄 착시(`R3`) 반례, 키 단위 집합 대사 필요충분조건(`MATCHED ⇔ P = L`), 누적 정수 안분 1원 잔차 소거, 불변 원장·3대 장애 보존 | `ZeroOneKrwSetTheoreticProofTest` (`jqwik` 속성당 1,000회), `DifferentialPostgreSqlReconciliationTest`, `make outage-drills` |
| [액터·관점·수직 슬라이스 온보딩 허브 (`slices/`)](slices/README.md) | [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) · [ADR-0013](../adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md) | 7대 액터, 5대 독자 5분 진입 경로, 4대 관점 12개 수직 슬라이스(비즈니스 5 · 런타임/DB/통계 3 · Cloud Native CI/CD 2 · 횡단 정책 2) 및 정형 검증(`Z3`·`TLA+`) | `scripts/sync_use_cases.py --check --strict` (100% 역방향 커버리지), `verify_formal_invariants_z3.py`, `verify_tla_protocol.py` |
| [재해 복구 및 4대 영역 카오스 엔지니어링 전략 명세서](DR_AND_CHAOS_ENGINEERING_STRATEGY.md) | [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | `Principles of Chaos Engineering`·`Chaos Toolkit` 오픈 API 기준 4대 영역 20종 실험([`experiments.json`](chaos/experiments.json))·위험 범위 가드·주간 장애 주입·수정 사이클 | `scripts/run_chaos_suite.py --check`, `scripts/test_chaos_suite.py`, `ChaosFailurePacketAndRulesetIntegrationTest` |

## 2. 갱신 규약

1. 배포 워크플로·캐시 계층·정산/대사 불변식 코드를 수정하면 같은 Pull Request (풀 리퀘스트)에서 대응 명세를 함께 갱신한다.
2. 신규 명세를 추가할 때는 `docs/` 루트에 두지 않고 `docs/specs/` 아래에 배치한 뒤 [`docs/README.md`](../README.md)와 `make site`를 갱신한다(`docs/` 루트 미분류 마크다운은 `UNCLASSIFIED_ROOT_DOC` 게이트가 차단한다).
