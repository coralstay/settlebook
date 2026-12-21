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
- **기준 커밋 (`HEAD`)**: `3d663a7f30870cf11cc71581bcfe355b65b90a78`
- **생성 시각 (`UTC`)**: `2026-12-21T12:16:53Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 429/429 통과 (63 스위트, ArchUnit 23/23, 146.89s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `a93a11fd826ddda5...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.6% (9103/9830) · 분기 74.88% (3064/4092) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `95f10a67bdf7b55b...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 86.78% (663/764 사멸, 미커버 16) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `a11da6c748ab3d9a...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 234/234 통과 (72 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `fd15756826e1f999...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `8a03b90c3789deb5...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`63`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `17.466s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `f0100db5bfb837f3...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `6.069s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `40cc4ec69b47b601...` |
| `ArchitectureBoundaryTest` | `23/23` | `4.112s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `8ff107abf5568f19...` |
| `ComplianceHardeningIntegrationTest` | `2/2` | `3.033s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `9b433bbaa88cc4c3...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `7.12s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `9f8ac50d996d563c...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `6.135s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `1ae6eea0b8cf1932...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `6.586s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `7d3cd8dcb792a30f...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `4.876s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `584d8a316c7cc495...` |
| `DomainModelInvariantTest` | `9/9` | `0.02s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `ed81c40cdd0b621b...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `df8bb59bb9578460...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `9fcced73f0aaf648...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `eda382707db492fc...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.066s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `46a6c7942c8f3764...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `c6546a66829255bf...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `c3f7d0d19ae227e2...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `0b95ab3033a3ad14...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `87/87` | `0.117s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `a563388dfc6c5cbd...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `e86effbe6899083e...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.026s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `e324615eec572c9c...` |
| `ExperimentLabIntegrationTest` | `3/3` | `6.55s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `95053f7f86386051...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `02e90d8be2b29475...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.543s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `efec0b19b172d905...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.146s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `20b8244f9ad7758b...` |
| `FeatureFlagServiceTest` | `2/2` | `0.066s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `834f00f523fb22a0...` |
| `M1FoundationIntegrationTest` | `3/3` | `6.594s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `b31f38894bdfae54...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.842s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `99def60311cbb66b...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `6.985s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `eb4ea2b3a8572d8e...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `4.993s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `e78eb8eefb7a59a1...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `9.47s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `1f003c9ad1836da0...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `11.531s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `1ab9f8f835c8b46f...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.779s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `68c9b51b371446c1...` |
| `OpenFeatureOopTest` | `6/6` | `0.085s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `cf43cf42585aed6a...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `6.999s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `3ecb364fbadad270...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `7.421s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `4ff9b69f44661bd8...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `5.772s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `c03a5ca9c00c6111...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `5.569s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `7fdb752adc67f28b...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.204s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `5318ca94e39571d2...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.01s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `2ca4caa651390804...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.338s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `6d281a723d5f0e6c...` |
| `WebMvcSliceTest` | `4/4` | `0.394s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `16988262453b1cbd...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.608s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `e0ad61b628a60e2a...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.055s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `71b62e7abf8b3093...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `1803a5976d8e77fd...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `555b1446c123a33a...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `5.647s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `5ad4cf9eea89b479...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.026s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `ffc45fb5224bca4e...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.351s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `202439cf07d34b48...` |
| `PartialRefundCalculatorTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `41d4db186362084d...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.417s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `3d01e075edddba78...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `2304b55faa488540...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `c225f0dc43196e4b...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `0f79cc0f8edc6fcc...` |
| `JwtKeyConfigTest` | `2/2` | `0.272s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `f1486685b2a6b393...` |
| `RateLimitFilterTest` | `3/3` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `975b7f7ed183c418...` |
| `TotpAuthenticatorTest` | `19/19` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `a35e6fa9b5ea5147...` |
| `WebhookSecretCipherTest` | `2/2` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `cfb2b6116397fb3f...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `67f4f9f616474730...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.005s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `d9fa60e155d93cc8...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.068s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `bed45fc8b3d59796...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.229s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `3832c118bbe123f8...` |
| `AccountingErpSimulatorTests` | `7/7` | `2.801s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `a280eada5ce51ef3...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.292s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `7969f4ce8cb7af42...` |
| `ChaosControlStateTest` | `8/8` | `0.048s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `663e034d73135fb2...` |
