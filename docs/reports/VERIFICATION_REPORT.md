---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2026-12-14'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **기준 커밋 (`HEAD`)**: `2826666d55a708c2c5331dfce6b59ec0f4a6aa88`
- **생성 시각 (`UTC`)**: `2026-12-14T15:06:46Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 309건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `59c42c8050de17dd...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `06fea0cad99e4896...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 87/87 통과 (19 스위트, ArchUnit 16/16, 85.34s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `6721e98b0226c944...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 85.64% (2404/2807) · 분기 67.88% (486/716) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `eb399d224492f15c...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 91.14% (288/316 사멸, 미커버 0) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `8a53c304d966135c...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 9/9 통과 (6 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `3c4fc22ee7b72a52...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`19`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `ArchitectureBoundaryTest` | `16/16` | `3.289s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `29c5cf01b4b982ea...` |
| `ConcurrencyStressIntegrationTest` | `9/9` | `16.845s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `3a6f545c68d1f9ee...` |
| `DomainModelInvariantTest` | `8/8` | `0.049s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `fd6feb2bac0bf01c...` |
| `M1FoundationIntegrationTest` | `3/3` | `4.72s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `d26ff19ec1cec7fc...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `5.336s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `6a43f5052a5cb4f9...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `5.61s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `ed6de2bc1b10159a...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `4.982s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `4dcbc342cbde6a78...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `23.937s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `44168d64064b464b...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `8.923s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `b8a646e433159ae8...` |
| `OpenApiContractSnapshotTest` | `1/1` | `0.196s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `df880f1c3fa8f5c5...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `7.103s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `106654438cbbe5fa...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `92c908748df0fce0...` |
| `WebMvcSliceTest` | `4/4` | `0.598s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `925b99a4ec20de4b...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.253s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `339215e3704966fe...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.069s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `0d18ecf57dc59b57...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `6cafb50815bc8aa2...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.166s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `492215b95f5661c9...` |
| `AccountingErpSimulatorTests` | `4/4` | `2.958s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `8e8e28f32a980bf4...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.288s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `0854dbc8072b7842...` |
