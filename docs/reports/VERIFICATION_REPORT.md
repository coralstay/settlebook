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

> 이 문서는 수작업 전사 없이 [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)가 각 검증 도구의 **네이티브 원시 출력(`docs/reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_verification_reports.py`](../../scripts/generate_verification_reports.py)
- **자동 실행 워크플로**: [`.github/workflows/weekly-report.yml`](../../.github/workflows/weekly-report.yml)
- **기준 커밋 (`HEAD`)**: `8e0eba9066f52390f1eca73296449790c1ab55d4`
- **생성 시각 (`UTC`)**: `2026-12-24T06:48:02Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 519/519 통과 (71 스위트, ArchUnit 45/45, 197.59s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `39f3f2e1c93e2412...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 92.8% (13154/14174) · 분기 74.0% (4062/5489) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `bec5189e4766bf70...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 83.51% (790/946 사멸, 미커버 20) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `9d46c282b28a6c3a...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 303/303 통과 (95 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `3326700ce6cd1eea...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `d230024c6e9109ee...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`71`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `27.425s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `c282414d821858b8...` |
| `AcquisitionAttributionIntegrationTest` | `1/1` | `8.249s` | [`raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml) | `9c0a5c7fdf677db5...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `1.366s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `721f5f33e46fa182...` |
| `ArchitectureBoundaryTest` | `45/45` | `6.804s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `679a27aaaf8893a0...` |
| `CachingStrategyIntegrationTest` | `5/5` | `3.588s` | [`raw/junit/TEST-com.settlebook.api.CachingStrategyIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.CachingStrategyIntegrationTest.xml) | `97270633bd79f077...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `3.867s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `9ce0f0017c811a00...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `8.535s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `2c721a4c2ff31b24...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `8.067s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `fea63010bfa77177...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `8.473s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `920ba28cf94da04b...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `6.751s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `d4c2bc8b9c711f74...` |
| `DomainModelInvariantTest` | `9/9` | `0.041s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `6878e47fc42eaae7...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `70e790f4b8e33c08...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `29bd712c976be12e...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.039s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `54cd456fe76097b3...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.085s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `935a5014a8e59b3b...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.042s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `0ca5bf13b91db419...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.012s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `ccf8bf104d980fc4...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `79383020ee9991b8...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `122/122` | `0.478s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `cac2a40a871e3424...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.07s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `d7cee01703fc1ed5...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.076s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `52bf31d90e539810...` |
| `ExperimentLabIntegrationTest` | `3/3` | `7.88s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `7e5b99065222d3a3...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.031s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `16ff4af322fd5097...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.714s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `47487968d86d88bf...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.046s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `8b2bf5da1ac4f058...` |
| `FeatureFlagServiceTest` | `2/2` | `0.077s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `35f7a0cb11f055ea...` |
| `M1FoundationIntegrationTest` | `3/3` | `7.129s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `60a22c25303ee00c...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.945s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `172d3f4c67de9161...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.795s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `010661c2600f0c90...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `5.683s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `11b50e2d9ceef29e...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `10.21s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `99437e3d50e5ee86...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.888s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `73830cb1f0d88c0e...` |
| `ModularMonolithDomainEventTest` | `2/2` | `5.311s` | [`raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml`](./raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml) | `a7cfd45b90a81fa8...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.648s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `9cbbeff54c5641f0...` |
| `OpenFeatureOopTest` | `6/6` | `0.065s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `74ed7e1ad7cbbef3...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `5.169s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `0d568c0635225aa6...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `6.37s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `24fd9f200421840c...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `7.128s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `1c70b13ca273c2df...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `8.083s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `38df133315f48b06...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.193s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `ef8e89e850d4e0f3...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `19f1d0da7c3a63ad...` |
| `SettlementIntegrityRegressionTest` | `8/8` | `7.15s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `b43bc1697f9d05ac...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `5.981s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `4529ae6a00150ead...` |
| `TenantUiProfileIntegrationTest` | `1/1` | `0.875s` | [`raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml) | `e1f9b8b0cb18c7f1...` |
| `UxAnalyticsIntegrationTest` | `3/3` | `2.015s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `2814559ca2bff5d1...` |
| `WebMvcSliceTest` | `4/4` | `0.59s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `ce51c065089f187c...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.803s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `876add320033f2fd...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.089s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `81654b636d51a127...` |
| `AbExperimentStatisticsTest` | `4/4` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `ca0b2b874892223e...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `e42398c067f857f4...` |
| `CacheKeyPolicyTest` | `5/5` | `0.048s` | [`raw/junit/TEST-com.settlebook.api.caching.CacheKeyPolicyTest.xml`](./raw/junit/TEST-com.settlebook.api.caching.CacheKeyPolicyTest.xml) | `ec6208d09ac0008d...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `a0992b9d0062ad69...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `6.558s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `c2f1a7ef6789df45...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.021s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `e39d8f3205752ef2...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.361s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `8055306b558367a2...` |
| `PartialRefundCalculatorTest` | `5/5` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `baa4949cfc3eaeae...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.456s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `b1c441ed6037a219...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `04107d2525a80165...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.03s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `fbb48f3119db8a2b...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `b6d123a40b003f31...` |
| `JwtKeyConfigTest` | `2/2` | `0.319s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `dacf820d0307090d...` |
| `RateLimitFilterTest` | `3/3` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `913b13fab691cd33...` |
| `TotpAuthenticatorTest` | `19/19` | `0.022s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `696c6a46b338c275...` |
| `WebhookSecretCipherTest` | `2/2` | `0.059s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `5c222cd778b37909...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.013s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `541391812e9d293d...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `4385680eb979d4ba...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.195s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `17080eabb36646d4...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.486s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `99ba42e82d531dc6...` |
| `AccountingErpSimulatorTests` | `8/8` | `2.779s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `2618f0d18942832e...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.277s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `69019e9a2034bd56...` |
| `ChaosControlStateTest` | `8/8` | `0.038s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `247973e240c1a4b5...` |
