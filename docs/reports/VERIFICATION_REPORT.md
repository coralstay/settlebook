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
- **기준 커밋 (`HEAD`)**: `95a2d1a0f3a38e23d5c9908fcb3c3589e45c0fe0`
- **생성 시각 (`UTC`)**: `2026-12-21T10:20:09Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 388/388 통과 (60 스위트, ArchUnit 23/23, 132.94s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `5603b1ce46ca9837...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.58% (8205/8863) · 분기 74.62% (2723/3649) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `c9a41420ff5bf80a...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 86.47% (473/547 사멸, 미커버 13) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `311eae65be9d765f...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 221/221 통과 (70 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `1a2902674e6f341e...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `d96751c601d6b47d...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`60`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `15.109s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `4841b7d3fd3cd318...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `5.493s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `8baa331052704b0a...` |
| `ArchitectureBoundaryTest` | `23/23` | `3.562s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `b22a2b62fcce6908...` |
| `ComplianceHardeningIntegrationTest` | `1/1` | `1.283s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `971e0f46d34a11a3...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `6.486s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `0a55cbb57df1d5cb...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `5.358s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `33210363323b47e0...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `6.283s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `739d502a1596d3b4...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `4.732s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `16a271d5c168d618...` |
| `DomainModelInvariantTest` | `9/9` | `0.02s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `873bdae2ae0a47a7...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `c7946589e2b9a304...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `e280c3eda0d64313...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `ca6b933215e012b2...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.054s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `35ec2059857b308a...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `c7f3194bbc08f9e9...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `b089ea58415fc175...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `76a4ae06ab05a132...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `74/74` | `0.086s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `6cd1e3aebb7c48f0...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `df4cb3ce622a4fc6...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `fb92e39c2eb920f6...` |
| `ExperimentLabIntegrationTest` | `3/3` | `6.998s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `eb5448a66c38912e...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `9fb1d10eab9e63c4...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.468s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `e0cf24b7ca3f397f...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.114s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `2b4dbd7b424f09f2...` |
| `FeatureFlagServiceTest` | `2/2` | `0.054s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `270a874511f22078...` |
| `M1FoundationIntegrationTest` | `3/3` | `5.634s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `0a79122e269e1a5e...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.772s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `f3a44bef96500b50...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `6.792s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `cb5f75091d6fca39...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `4.771s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `87ca80fe99f14778...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `8.455s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `1a50a3ea026e361b...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.34s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `a487b455a2bcdb0a...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.476s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `0ce9d1beca73cb8f...` |
| `OpenFeatureOopTest` | `6/6` | `0.067s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `6f9f16ef83088c94...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `5.438s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `ff089f222b906a4f...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `6.183s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `fae74a7b2fbc05b4...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `5.466s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `97c52dd198368282...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `5.424s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `9ac4ffdbb810d9ce...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.294s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `d776733be95bae96...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `a16d701ee55d0daa...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.395s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `1e9004fd549d5847...` |
| `WebMvcSliceTest` | `4/4` | `0.392s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `873eb5426a516035...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.58s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `64f3cc7913318ba9...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.046s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `6f1d9e1ad9027e24...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `e204b51ea2d5bc62...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `5.453s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `f97ae0506f8ad13b...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `3b8f14cb217b8bb8...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.285s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `8b2fd33eb407cab7...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.394s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `a410460e36122f48...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `a38e16a59589e981...` |
| `CsvExportFormatterPropertyTest` | `9/9` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `8539d6380e4d1c22...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `8be0d9317bea1c3c...` |
| `JwtKeyConfigTest` | `2/2` | `0.314s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `80e07d9e00b59714...` |
| `RateLimitFilterTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `f88e3be60bba292e...` |
| `WebhookSecretCipherTest` | `2/2` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `b380c5cb342afa9d...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `15f44231f7e6077d...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `1c1d863a3b32ab4f...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.065s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `4941db88d4649f61...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.188s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `7f3c3b31e3abdd3d...` |
| `AccountingErpSimulatorTests` | `7/7` | `3.088s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `50b13341b2a3998e...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.32s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `373380338a264a20...` |
| `ChaosControlStateTest` | `8/8` | `0.047s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `312f179291cd0d76...` |
