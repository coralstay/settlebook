---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-22'
updated_date: '2026-12-22'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `ac86db52188f68f6115ab80feb001a840aa5721c`
- **생성 시각 (`UTC`)**: `2026-12-22T06:39:12Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 468/468 통과 (66 스위트, ArchUnit 37/37, 179.69s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `a43155a59dea678f...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 91.83% (10484/11417) · 분기 72.85% (3601/4943) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `0d6b4ff12d76e2a7...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 82.57% (777/941 사멸, 미커버 19) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `d592b041522583ba...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 276/276 통과 (87 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `2425e3e16ab8ab58...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `45f23e035439770b...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`66`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `12.564s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `bb2f28b0c24297b2...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `1.717s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `577a9cd5891ac89f...` |
| `ArchitectureBoundaryTest` | `37/37` | `4.173s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `febe91a67a7aad7f...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.969s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `854f8677f92342bc...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `8.21s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `cc185d067d685702...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `6.216s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `ace7ac4cc4561d1f...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `8.09s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `31b6be601f6a4452...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `5.271s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `69e139f85e1e98da...` |
| `DomainModelInvariantTest` | `9/9` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `30b3c5d7b843bac4...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `794e27942a42e06a...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `a6385a8030224eb2...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `08e01fe7b1b73fd1...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.046s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `f73868c5bb9689dc...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `e94fcdd78081d5c6...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `5cc606e2ee38fc9e...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `383a3302a77d178e...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `101/101` | `0.093s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `92ef8b139d8ba295...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `c16e729c83024a56...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `30f1b94e8d3579f8...` |
| `ExperimentLabIntegrationTest` | `3/3` | `6.667s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `dee8eed1cd3ee05c...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `c72d826b4253170a...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.556s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `1d15b987949e9b3d...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.138s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `fbd5254a7167aa6d...` |
| `FeatureFlagServiceTest` | `2/2` | `0.067s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `ddb253d972087f4b...` |
| `M1FoundationIntegrationTest` | `3/3` | `6.784s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `6ff16d2df5d16266...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.732s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `881e1ab0ba55606b...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.352s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `c1237b82cdd30245...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `4.865s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `3e9603508827820e...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `9.196s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `397705973908ccad...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `11.832s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `dd8f8a1d52804c8f...` |
| `OpenApiContractSnapshotTest` | `2/2` | `17.697s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `e34d12d58ede3f49...` |
| `OpenFeatureOopTest` | `6/6` | `0.113s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `176d45458ade3e2c...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `7.282s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `412d27f18062b323...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `6.832s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `20d2c7ed49e884b1...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `7.188s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `1b842ef16178a1b6...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `9.41s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `7b014233f76680e5...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.408s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `9569e11f55f4e02f...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.034s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `2767b2f120265171...` |
| `SettlementIntegrityRegressionTest` | `4/4` | `6.721s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `ae63625fed65cdf6...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `6.05s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `9c7d9b44d5276a45...` |
| `UxAnalyticsIntegrationTest` | `2/2` | `1.244s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `f727f2eae079d7b7...` |
| `WebMvcSliceTest` | `4/4` | `0.45s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `49141e80475e2ae5...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `1.672s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `6ed00e2e5442310b...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.098s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `0671e7c80b00b008...` |
| `AbExperimentStatisticsTest` | `3/3` | `0.091s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `04e8591f52e18034...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `86afa985a4bb65ec...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `cf6ef1e792cada62...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `11.0s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `c0d026b199eb8377...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.022s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `030a0839905e8609...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.372s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `9f32a5a8a8612e4d...` |
| `PartialRefundCalculatorTest` | `4/4` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `38ddf955acb2ac18...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.448s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `ea70a9ec31008a98...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `74691f100972ab12...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.031s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `357937f9cb4b5423...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `513855bc09e4be7d...` |
| `JwtKeyConfigTest` | `2/2` | `0.387s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `e9bc7391309db3f2...` |
| `RateLimitFilterTest` | `3/3` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `d66b4b924ed0d949...` |
| `TotpAuthenticatorTest` | `19/19` | `0.026s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `0702b1117cdb9a1b...` |
| `WebhookSecretCipherTest` | `2/2` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `a7325db99c456d3e...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `04ec89523a16e1f7...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `953ec9b073b223a6...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.08s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `47aa7b55bd24b438...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.218s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `8dae482abd0e5bd7...` |
| `AccountingErpSimulatorTests` | `7/7` | `2.83s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `ad392909dbf5db70...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.27s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `31c26aacdc55ea0a...` |
| `ChaosControlStateTest` | `8/8` | `0.03s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `37934c4dbf998a83...` |
