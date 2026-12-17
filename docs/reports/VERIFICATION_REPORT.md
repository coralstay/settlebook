---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-15'
updated_date: '2026-12-17'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `9e3743a1e7a8446ff7f655562639fb138fae4307`
- **생성 시각 (`UTC`)**: `2026-12-15T00:45:16Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 89/89 통과 (20 스위트, ArchUnit 16/16, 111.18s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `973286dce844a291...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 86.06% (2526/2935) · 분기 68.29% (534/782) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `5e1460c39ea0fa88...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 91.14% (288/316 사멸, 미커버 0) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `72a809da3b8b8959...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 72/72 통과 (36 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `2f8346f457a9bb85...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 309건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `e8ce6726452b357e...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `06fea0cad99e4896...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`20`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `ArchitectureBoundaryTest` | `16/16` | `4.857s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `1ebdb492a0fddb86...` |
| `ConcurrencyStressIntegrationTest` | `9/9` | `21.931s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `d7fff02ec6befdb1...` |
| `DomainModelInvariantTest` | `8/8` | `0.032s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `f4ee8324337ca42e...` |
| `FeatureFlagServiceTest` | `2/2` | `0.15s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `db030478c82b843d...` |
| `M1FoundationIntegrationTest` | `3/3` | `5.561s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `69e1d3f052295d3f...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `6.52s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `1c8baefb6cb047bf...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `6.644s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `13ae389aacd6420b...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `6.416s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `b029cddf70b8c03e...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `32.764s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `ddfdb8172a888ebd...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `11.032s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `f9f108163882d02f...` |
| `OpenApiContractSnapshotTest` | `1/1` | `0.346s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `b8eea25459fca72e...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `8.575s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `7d0702af9c302ed0...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `ae41f4e6e9d56981...` |
| `WebMvcSliceTest` | `4/4` | `0.675s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `493a8511e8e99fee...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.308s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `4e7c1cd1517d2122...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.096s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `f4473f2640e642ce...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `90f40b1c4eac990c...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.23s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `7fac45e5a79ac64f...` |
| `AccountingErpSimulatorTests` | `4/4` | `4.593s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `1f5358b702da69db...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.432s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `43d5c7213e06f0ee...` |
