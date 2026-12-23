---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-23'
updated_date: '2026-12-23'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `d80418ccc649106443568f7ca4e5669d4a14cb17`
- **생성 시각 (`UTC`)**: `2026-12-23T14:22:06Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 500/500 통과 (69 스위트, ArchUnit 43/43, 180.52s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `1e892905cb9b4270...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.95% (12454/13398) · 분기 74.11% (3892/5252) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `6ee5f4ad28c7714c...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 83.4% (789/946 사멸, 미커버 20) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `cb7d1a688bcc8358...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 295/295 통과 (93 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `6676b31b8cb831d3...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `e32dd51808045820...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`69`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `19.157s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `3024b775fb644a3c...` |
| `AcquisitionAttributionIntegrationTest` | `1/1` | `5.753s` | [`raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml) | `ad9c553a3debb3dd...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `1.384s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `a4c2302a0f25eb11...` |
| `ArchitectureBoundaryTest` | `43/43` | `4.684s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `71ac50231abcbe77...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.865s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `d014eb0f3911cb96...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `7.89s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `923f95440a4e02ca...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `6.393s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `7acea0c8fe75dc1f...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `7.058s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `0ab23419f3777759...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `5.325s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `e6a63c716e848652...` |
| `DomainModelInvariantTest` | `9/9` | `0.037s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `451427b127a6a0cd...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `d672c03bc8a2b287...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `27cbe0e70bbd4d07...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `da0fec7367553b54...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.045s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `9dfaf397294e536d...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `791a838bdb18b8f1...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `f6dcb483c70282bb...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `2255153aee867369...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `115/115` | `0.123s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `d50a06a67e6ad5c4...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.022s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `bb5ad7ccef7a8dd3...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.023s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `4ea3f085867f8cd3...` |
| `ExperimentLabIntegrationTest` | `3/3` | `6.95s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `3c1ff9090eefdb92...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.02s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `35f0aba690635afa...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.613s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `4cf7c56f65ad4d05...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.036s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `f4ac3f0b1152ffa6...` |
| `FeatureFlagServiceTest` | `2/2` | `0.072s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `849fe3c196a535da...` |
| `M1FoundationIntegrationTest` | `3/3` | `7.081s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `8586896b1b0b53fb...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.823s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `eff1ef821410de41...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.544s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `10928020673ebf72...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `5.453s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `270f6ce165b1c7de...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `10.648s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `9c228aa5cfde2f09...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `14.17s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `ae310296b403366a...` |
| `ModularMonolithDomainEventTest` | `2/2` | `6.668s` | [`raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml`](./raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml) | `327376b799a3d681...` |
| `OpenApiContractSnapshotTest` | `2/2` | `1.006s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `90747f3b4c265fac...` |
| `OpenFeatureOopTest` | `6/6` | `0.107s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `b816eebce8087c7c...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `6.193s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `dfa9f9446c346e73...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `6.872s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `a3fa54b5f215ca3d...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `7.056s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `1450bd3c3c6eb24f...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `6.579s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `41e1965306cbb9eb...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.17s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `3f0ff735cf31ab93...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `f1f7876cd2dcd907...` |
| `SettlementIntegrityRegressionTest` | `8/8` | `6.381s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `d5a0b1e1c9c3b6ba...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.765s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `42e06a4ba867acdf...` |
| `TenantUiProfileIntegrationTest` | `1/1` | `0.605s` | [`raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml) | `ea608c4173b74734...` |
| `UxAnalyticsIntegrationTest` | `3/3` | `2.112s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `679fd3871f26fdd4...` |
| `WebMvcSliceTest` | `4/4` | `0.788s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `4e4276d7f59a8a30...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.861s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `2ff3f3846fc93585...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.06s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `25b66a80da4643ee...` |
| `AbExperimentStatisticsTest` | `4/4` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `5f671ef3324917b0...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `78b8d36663ef67db...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.0s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `4b7374ad4f5a32c2...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `6.111s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `b360158f0ad436fb...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.037s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `4260d66978b07f93...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.439s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `d7dca98f38768830...` |
| `PartialRefundCalculatorTest` | `5/5` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `cb037caed3fa095f...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.473s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `3a01b617b27b637c...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `da306c305cdcf959...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.03s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `4022a0aec80dd978...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `131f9cc125c1f661...` |
| `JwtKeyConfigTest` | `2/2` | `0.534s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `1ff7e205bced27d3...` |
| `RateLimitFilterTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `439213828fb92f11...` |
| `TotpAuthenticatorTest` | `19/19` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `03984658f84ab066...` |
| `WebhookSecretCipherTest` | `2/2` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `f68e7d96d09a9e55...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `80461a4076e58541...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `a81cf01e767c68f3...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.118s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `f212fae988f2b37f...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.419s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `7c1165c06c6b3f06...` |
| `AccountingErpSimulatorTests` | `8/8` | `5.014s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `2a6eac36680f298a...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.761s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `420d9dddd2cda8aa...` |
| `ChaosControlStateTest` | `8/8` | `0.075s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `0628a135b35b92e0...` |
