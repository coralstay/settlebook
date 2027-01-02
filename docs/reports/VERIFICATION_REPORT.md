---
title: verification-report
description: 'Settlebook 백엔드·인프라·보안 검증 도구의 네이티브 기계 출력(XML/JSON)을 자동 파싱해 생성한 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2026-12-24'
---

# Settlebook 기계 생성 실측 검증 리포트 (Machine-Generated Verification Report)

> 이 문서는 수작업 전사 없이 [`scripts/reports/generate_verification_reports.py`](../../scripts/reports/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/reports/generate_verification_reports.py`](../../scripts/reports/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `c61dda574a1047137fb1c5b89b1d50125f6d79b0`
- **생성 시각 (`UTC`)**: `2026-12-24T10:06:23Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/reports/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 523/523 통과 (71 스위트, ArchUnit 49/49, 216.32s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `4034b31681083776...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.8% (13154/14174) · 분기 73.98% (4061/5489) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `d4fca98bb2da5cf0...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 83.72% (792/946 사멸, 미커버 20) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `1a1539058da3c5c3...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 307/307 통과 (95 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `ff6b0b3ae19b7eb6...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `161f03590c876c0b...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`71`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `24.374s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `95209a718045e1ad...` |
| `AcquisitionAttributionIntegrationTest` | `1/1` | `7.184s` | [`raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml) | `f9dd8c52a6360734...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `1.45s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `3c02a40e9efbed5a...` |
| `ArchitectureBoundaryTest` | `49/49` | `23.533s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `018a76ab63d3b6a0...` |
| `CachingStrategyIntegrationTest` | `5/5` | `3.789s` | [`raw/junit/TEST-com.settlebook.api.CachingStrategyIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.CachingStrategyIntegrationTest.xml) | `33d41a908f8b24f0...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.856s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `de461fbb5ff18f8a...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `8.479s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `a5adcd4a8511a95d...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `7.413s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `78565bbc61b8668c...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `11.078s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `3de0c9d3dadb6170...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `6.147s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `380d2a435452ea3f...` |
| `DomainModelInvariantTest` | `9/9` | `0.025s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `5be29057517a19ed...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `9bb4e60a5399c692...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `4574142a9c091a2d...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.016s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `f461e797598b926e...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.069s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `8551501438994bcd...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.062s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `1d790cadf526e3f6...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `2df0a29bc91bfce4...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `6e554155add80971...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `122/122` | `0.177s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `582746d7aec301b5...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.023s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `7d7cec8383e05aa1...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.037s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `c212a0efaf26cb1c...` |
| `ExperimentLabIntegrationTest` | `3/3` | `8.488s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `0b069cf83e721d45...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `339625f1a0dba460...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.62s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `57a4a61d3d51a748...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.032s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `5809faf79dc19788...` |
| `FeatureFlagServiceTest` | `2/2` | `0.061s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `8c45e2975bdf7d75...` |
| `M1FoundationIntegrationTest` | `3/3` | `7.134s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `bc3cbcfcebcc8e3d...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.789s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `55301ab58cde4533...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.885s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `e07689bc3cdaeff5...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `6.07s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `bf9e243c6a81377e...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `10.484s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `0970e3a21bb3916e...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `12.723s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `2aaf787f5ddc7df8...` |
| `ModularMonolithDomainEventTest` | `2/2` | `6.69s` | [`raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml`](./raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml) | `32e99133cb90f2ce...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.638s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `a0343f5d53337c34...` |
| `OpenFeatureOopTest` | `6/6` | `0.078s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `fc9f8252b5abd7ab...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `6.371s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `5d34db9d3258fe05...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `8.307s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `ae0dd0b5c19c1458...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `6.712s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `fc05bc77f4aa3b4f...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `5.849s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `42237f993f9ae2cf...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.16s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `68beced18e282a68...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `43e8dd163b942e28...` |
| `SettlementIntegrityRegressionTest` | `8/8` | `5.813s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `01e7c4c4fd2fbedf...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `6.691s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `245b36de2add4d71...` |
| `TenantUiProfileIntegrationTest` | `1/1` | `0.728s` | [`raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml) | `14ee270c069bd860...` |
| `UxAnalyticsIntegrationTest` | `3/3` | `1.95s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `b1553587bd16c2cb...` |
| `WebMvcSliceTest` | `4/4` | `0.5s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `50da161ad9fe294f...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.692s` | [`raw/junit/TEST-com.settlebook.api.accounting.application.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.application.AccountingPeriodDualApprovalTest.xml) | `c7fc0d843e1559e1...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.062s` | [`raw/junit/TEST-com.settlebook.api.admin.application.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.application.AdminSecretMaskerPropertyTest.xml) | `6c5ea25baa13d46a...` |
| `AbExperimentStatisticsTest` | `4/4` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.analytics.application.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.application.AbExperimentStatisticsTest.xml) | `2237917687a89e47...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.audit.application.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.application.SecurityAuditAnomalyAnalyzerTest.xml) | `92681e7b807841a2...` |
| `CacheKeyPolicyTest` | `5/5` | `0.04s` | [`raw/junit/TEST-com.settlebook.api.caching.domain.CacheKeyPolicyTest.xml`](./raw/junit/TEST-com.settlebook.api.caching.domain.CacheKeyPolicyTest.xml) | `2c0e3d5955489b9b...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `7e9f4c930a34d532...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `7.974s` | [`raw/junit/TEST-com.settlebook.api.experiment.infra.grpc.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.infra.grpc.ExperimentGrpcIntegrationTest.xml) | `65fc0571eb11d2d3...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.026s` | [`raw/junit/TEST-com.settlebook.api.ingestion.infra.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.infra.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `c172b086cba66260...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.452s` | [`raw/junit/TEST-com.settlebook.api.maintenance.application.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.application.MaintenanceRetentionWorkerTest.xml) | `989e6b6fb755c049...` |
| `PartialRefundCalculatorTest` | `5/5` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.order.domain.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.domain.PartialRefundCalculatorTest.xml) | `8a51d60ecc4d85ab...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.635s` | [`raw/junit/TEST-com.settlebook.api.outbox.application.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.application.OutboxAndSubscriberSafeguardTest.xml) | `1be9320e7a692cd9...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.outbox.application.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.application.PubSubVoucherSubscriberTest.xml) | `e1f6369a57d16a6b...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.028s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.application.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.application.CsvExportFormatterPropertyTest.xml) | `9863d28cb33b9196...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluatorUnitTest.xml) | `877ea5ff5469305e...` |
| `WebhookSecretCipherTest` | `2/2` | `0.023s` | [`raw/junit/TEST-com.settlebook.api.security.application.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.application.WebhookSecretCipherTest.xml) | `29352366a4ca9c21...` |
| `JwtKeyConfigTest` | `2/2` | `0.528s` | [`raw/junit/TEST-com.settlebook.api.security.infra.config.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.infra.config.JwtKeyConfigTest.xml) | `2323bef2bab7e7b4...` |
| `TotpAuthenticatorTest` | `19/19` | `0.018s` | [`raw/junit/TEST-com.settlebook.api.security.infra.crypto.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.infra.crypto.TotpAuthenticatorTest.xml) | `d670e81c71ad383f...` |
| `RateLimitFilterTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.security.infra.filter.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.infra.filter.RateLimitFilterTest.xml) | `fcab923281fd27a0...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `2fe5626de984f8bc...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementCalculationEngineTest.xml) | `948dc6f3c68b09a4...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.063s` | [`raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.domain.engine.SettlementPropertyBasedTest.xml) | `22144075c8c17209...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.438s` | [`raw/junit/TEST-com.settlebook.api.voucher.application.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.application.VoucherDispatchSafeguardTest.xml) | `3a0fab44d602b841...` |
| `AccountingErpSimulatorTests` | `8/8` | `2.519s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `2fcd5939ad095f58...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.203s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `197f14662d2f44bb...` |
| `ChaosControlStateTest` | `8/8` | `0.029s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `d765960a3713170d...` |
