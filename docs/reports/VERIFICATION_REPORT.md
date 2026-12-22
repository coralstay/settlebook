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
- **기준 커밋 (`HEAD`)**: `6ea4ca5aea1cf47fab42949c4b03073593cc774d`
- **생성 시각 (`UTC`)**: `2026-12-22T03:58:06Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 465/465 통과 (66 스위트, ArchUnit 37/37, 224.97s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `7861f8af79dc27e0...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 91.96% (10254/11150) · 분기 73.28% (3488/4760) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `a179ea846ba8a673...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 82.57% (777/941 사멸, 미커버 19) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `4baa30c542e113cd...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 275/275 통과 (87 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `1728db796500740c...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `2fe09bc2e7f92994...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`66`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `19.202s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `00f7e2349491620e...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `5.802s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `bb5f62b23e3052c3...` |
| `ArchitectureBoundaryTest` | `37/37` | `10.748s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `701950d6b3b155dc...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.675s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `adc8fb2782ffaa79...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `6.858s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `28ed9ab28fc72a83...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `7.704s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `e2d33cd3a05b15a0...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `8.818s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `b5327b8f97e6d707...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `11.067s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `02c8f0777ea3a1b9...` |
| `DomainModelInvariantTest` | `9/9` | `0.04s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `2036fa9731929013...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `50091109b05a1dd5...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `f819eee276e71805...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.028s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `07e312bdefade3d5...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.132s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `1166b047bdea795e...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.075s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `34c2d8ba5a4a9d27...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `17243bc9324d3585...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.036s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `cc341126afe78164...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `99/99` | `0.573s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `dea43de848e78f20...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.062s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `2cf0473c4390a5cc...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.1s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `b7a725faaabc4e08...` |
| `ExperimentLabIntegrationTest` | `3/3` | `10.93s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `cf0fed1e9607b6d2...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.023s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `eeb867ed512e54cd...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.973s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `1bb7010bbbcd4818...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.483s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `82437869d0aacac4...` |
| `FeatureFlagServiceTest` | `2/2` | `0.133s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `7b7c95c61035a544...` |
| `M1FoundationIntegrationTest` | `3/3` | `10.828s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `b155616d974032f4...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `1.264s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `1410a53a1cb3ba4a...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `49.621s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `3e352e6f27af979b...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `17.229s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `10ad3df2e780bf24...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `7.744s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `8bc38f0e418c5af1...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.034s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `4dfe41d840590286...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.662s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `6d0ecc8e8bfecced...` |
| `OpenFeatureOopTest` | `6/6` | `0.063s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `170b0f3f58f5ed35...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `5.443s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `f59da5d3719245f1...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `5.527s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `f7eed6fbf6f1b108...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `5.47s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `af2dfb799e12ea6b...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `4.821s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `95eeaa86e4a512ec...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.136s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `489d77d3036e9b06...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `ad64657ded2605f1...` |
| `SettlementIntegrityRegressionTest` | `4/4` | `4.309s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `6b0c429665df4a67...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `4.374s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `8e4f212d87a3c643...` |
| `UxAnalyticsIntegrationTest` | `1/1` | `0.413s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `8b5976f5ecf0088a...` |
| `WebMvcSliceTest` | `4/4` | `0.411s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `bfad4daf26981fe3...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.512s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `1f4db492f636871b...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.039s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `83b0a6d4df34a57a...` |
| `AbExperimentStatisticsTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `a36a9175635dd3ea...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `fd2d693ccfe512f1...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `061fa080b945ff21...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `4.64s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `633f754e344f12f1...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.018s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `3d0aba1ae210d12b...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.272s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `97679fd45821633c...` |
| `PartialRefundCalculatorTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `843f8588009eea37...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.335s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `35a5cc9c81e22e37...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `edf551898600b440...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `179078d79b3aca1d...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `5012ed03c40d876c...` |
| `JwtKeyConfigTest` | `2/2` | `0.318s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `1c37a1a27cbf3c46...` |
| `RateLimitFilterTest` | `3/3` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `8f9620e50f467eff...` |
| `TotpAuthenticatorTest` | `19/19` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `0535bb8c67559590...` |
| `WebhookSecretCipherTest` | `2/2` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `056da794e02fcde7...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `40892ee0bf4d5297...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `5f7b4db7f3d2f777...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.056s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `3c91b98ea20ef2b9...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.168s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `fd2705364534283f...` |
| `AccountingErpSimulatorTests` | `7/7` | `2.44s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `6e1a02923512ea19...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.228s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `6c9c4712eff67b1c...` |
| `ChaosControlStateTest` | `8/8` | `0.036s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `238e0d925d33f477...` |
