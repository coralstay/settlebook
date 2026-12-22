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
- **기준 커밋 (`HEAD`)**: `48a4999e4df9e354a1c167fbb1aaaa10260c4904`
- **생성 시각 (`UTC`)**: `2026-12-22T04:29:14Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 468/468 통과 (66 스위트, ArchUnit 37/37, 220.16s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `16fa8a6c14a2be2e...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 91.86% (10456/11383) · 분기 72.84% (3589/4927) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `36f59c8ab41a84bc...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 82.57% (777/941 사멸, 미커버 19) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `d424e3e3cf20fd30...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 276/276 통과 (87 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `0a075ea07c8b4e09...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `5de4488c32f6fb8e...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`66`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `14.801s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `1de83ff8f39dffbb...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `5.646s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `b9736bacdb1c322a...` |
| `ArchitectureBoundaryTest` | `37/37` | `5.431s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `01b5aea64aee4ed9...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.697s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `67107486d21e995d...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `6.529s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `f2cabfff5e98a06f...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `7.731s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `e741c4e50e0efa46...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `8.882s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `285e897c335b2c54...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `6.527s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `a00d4cd37afb8ce6...` |
| `DomainModelInvariantTest` | `9/9` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `9b36691d807f1e0b...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `8e360b50c0ce95f8...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `102077d3ad579739...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `7fd7f6aaf473bc4e...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.064s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `11dcbddf8901edd9...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `fd0efa8a00dcd85b...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `76194c0a8c5fa7b4...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.009s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `55aedc26f29969f8...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `101/101` | `0.168s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `301247f84acb8203...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.018s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `51373c8f4442f88a...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.023s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `885c7bce0e943301...` |
| `ExperimentLabIntegrationTest` | `3/3` | `14.713s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `84a3f1f84ef8d6f8...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `3cb7b0b20f8e6244...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.619s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `86114ff085149a07...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.128s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `71424cbb429bb524...` |
| `FeatureFlagServiceTest` | `2/2` | `0.06s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `a2561109e5f6063b...` |
| `M1FoundationIntegrationTest` | `3/3` | `9.704s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `7b9c3dddda608f10...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.988s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `1c0b8d22e030df17...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `21.16s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `4ce86a585632d265...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `50.104s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `b86fe1ee411f148a...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `8.971s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `522971fecd8f1694...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.41s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `a09af8b3c8037624...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.654s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `031de29b4feded08...` |
| `OpenFeatureOopTest` | `6/6` | `0.059s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `2f2a7d24b4b728e8...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `5.33s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `e6ec43364e475d97...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `5.797s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `10ec7c937eb91322...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `5.7s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `567cd03dc0bdea42...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `5.02s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `53af44abdd3f9156...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.141s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `f2ef672a88af55f4...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `7cf1bd33ab9b6530...` |
| `SettlementIntegrityRegressionTest` | `4/4` | `4.554s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `a411a9bddf0dd7be...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.868s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `ef3a6d4aa141d91d...` |
| `UxAnalyticsIntegrationTest` | `2/2` | `0.969s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `55956018c0500743...` |
| `WebMvcSliceTest` | `4/4` | `0.419s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `495199417e3ed566...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.516s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `8f0e30580c691fb4...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.048s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `12b05ef3b94057c2...` |
| `AbExperimentStatisticsTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `5860def19b946691...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `f8d9a596cbad7f10...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.0s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `5df3049ea4c76a07...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `4.868s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `ae9889eef0dba8ec...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.018s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `c9f769aa206fe603...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.277s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `cda739d6b91fdf28...` |
| `PartialRefundCalculatorTest` | `4/4` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `341a72325385f279...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.34s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `65c1390ef9480ce2...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `7138905d54e1113c...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `5e6b3e1678da3a6c...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `b53a2ab24a3b21e7...` |
| `JwtKeyConfigTest` | `2/2` | `0.331s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `bebab9607cad7767...` |
| `RateLimitFilterTest` | `3/3` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `9e31201580976a14...` |
| `TotpAuthenticatorTest` | `19/19` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `8653ab70fae05392...` |
| `WebhookSecretCipherTest` | `2/2` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `8bcbdf1f0624fa6c...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `23175f2fcc423857...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `4ddb6735ae5bdf3e...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.054s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `c7f75d25df7c49fd...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.168s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `953ec3862b95ef61...` |
| `AccountingErpSimulatorTests` | `7/7` | `2.234s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `14a4e9168609e203...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.242s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `bc4ef7c6a08fe866...` |
| `ChaosControlStateTest` | `8/8` | `0.032s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `40846fb0f584cfdc...` |
