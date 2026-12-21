---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-21'
updated_date: '2026-12-21'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `c8b13c7f9797376452c4093821a4fbeeba027a58`
- **생성 시각 (`UTC`)**: `2026-12-21T04:18:04Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 369/369 통과 (55 스위트, ArchUnit 23/16, 172.42s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `4db0020701248d0b...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.55% (7370/7963) · 분기 74.19% (2400/3235) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `1f33ef1dfb549c45...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 86.96% (440/506 사멸, 미커버 13) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `7db7987d6723eaba...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 203/203 통과 (68 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `eaefbf5413bbbe74...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `01a216e106b0f9a8...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`55`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `18.542s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `f50d78d88dcd09ec...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `7.019s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `d5ee091dc6420a92...` |
| `ArchitectureBoundaryTest` | `23/23` | `5.277s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `b25ca284f190c492...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `8.862s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `ee14708890b589c2...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `8.709s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `d337a9ac6d297449...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `6.717s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `20e6a29163d3e6ea...` |
| `DomainModelInvariantTest` | `9/9` | `0.167s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `6f8b1973ca043cad...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `b508c7e4c7fbc180...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `77109622436c5030...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `1e281dce3257734f...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.058s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `c20ab5087b99f136...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `a80349e703cbc424...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `f45f6b863c892eb7...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `eabfdf3a2d22e0fd...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `69/69` | `0.106s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `a802696b9237a72b...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.02s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `01f048d69e93e06f...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.026s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `ea3d2aba762fa524...` |
| `ExperimentLabIntegrationTest` | `3/3` | `7.805s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `ac1369b89751272b...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `af2f15335d672454...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.596s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `78c49c0c7fbeb630...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.192s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `c46ab6a3437f48a8...` |
| `FeatureFlagServiceTest` | `2/2` | `0.079s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `38298c4eddce0c43...` |
| `LockLabIntegrationTest` | `1/1` | `9.284s` | [`raw/junit/TEST-com.settlebook.api.LockLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.LockLabIntegrationTest.xml) | `25c98a076af104ae...` |
| `M1FoundationIntegrationTest` | `3/3` | `5.68s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `f7fcd9f0a70b5f62...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.679s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `806f48f595ef21a9...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.554s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `f9ddf86a92eeedab...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `5.769s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `4354786745beb182...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `29.615s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `be6bb7c3bcfee393...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `11.241s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `cb3d4deacd59b9b1...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.479s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `511c5343d83854a4...` |
| `OpenFeatureOopTest` | `6/6` | `0.093s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `a40dddc290ff66e2...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `7.723s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `6837b6261f876b66...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `6.947s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `6b5c1829c05be247...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `6.064s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `393b081fe84c7cdf...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.145s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `d80897075e71202f...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `7c4ae07e04ddfa3b...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.721s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `cfc59993bace3928...` |
| `WebMvcSliceTest` | `4/4` | `0.396s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `c630d7304b87ab77...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.083s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `fcec904cddd29f23...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `3a49da8eef201fe3...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `5.709s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `abc6080f5a692d67...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.03s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `3dc339ef6dd5da03...` |
| `MaintenanceRetentionWorkerTest` | `2/2` | `0.353s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `8bd73464045a94ca...` |
| `OutboxAndSubscriberSafeguardTest` | `6/6` | `0.519s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `8332150b865c3c04...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `40b2eb0f11e8b099...` |
| `CsvExportFormatterPropertyTest` | `9/9` | `0.02s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `2e3262ad6f048dd8...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `048b0f6f47774580...` |
| `RateLimitFilterTest` | `3/3` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `2f23f723b0a73528...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `678bd4eb73d705b2...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `71b739e5c63e2050...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.115s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `f281519020ce232c...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.266s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `e03a4fdd6eecfa44...` |
| `AccountingErpSimulatorTests` | `7/7` | `3.278s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `e12f1b95d9de2cf0...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.313s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `d6059b7246f2c1d3...` |
| `ChaosControlStateTest` | `8/8` | `0.044s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `4c12013428b60cc5...` |
