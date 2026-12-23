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
- **기준 커밋 (`HEAD`)**: `a467a0fb9be261c394ececcc88e7bc0caab1101c`
- **생성 시각 (`UTC`)**: `2026-12-23T06:01:52Z`
- **전체 판정**: **`PASS`** (`11/11` 도구 통과)
- **무결성 검증 명령**: `python3 scripts/generate_verification_reports.py --check`

## 1. 도구별 기계 실측 결과 요약

| 검증 항목 | 판정 | 기계 추출 실측 수치 | 원시 리포트 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | :--- | :--- | :--- |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | 494/494 통과 (69 스위트, ArchUnit 43/43, 162.5s) | [`raw/junit-summary.json`](./raw/junit-summary.json) | `49850abda275ddaf...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | 줄 91.9% (11803/12844) · 분기 72.67% (4100/5642) | [`raw/jacocoTestReport.xml`](./raw/jacocoTestReport.xml) | `5ec868b45f26fdc8...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | 변이 82.43% (802/973 사멸, 미커버 19) | [`raw/pitest-mutations.xml`](./raw/pitest-mutations.xml) | `b8fa929f95c6e248...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | 294/294 통과 (93 스위트, 실패 0) | [`raw/frontend-vitest.json`](./raw/frontend-vitest.json) | `23983b1c7d8a976e...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | 비밀 유출 0건 | [`raw/gitleaks.json`](./raw/gitleaks.json) | `37517e5f3dc66819...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy config)** | `PASS` | 통과 303건 · CRITICAL 0 / HIGH 0 / MEDIUM 0 / LOW 0 | [`raw/trivy-config.json`](./raw/trivy-config.json) | `1f4c00722daa89ad...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | valid=True (오류 0건, 경고 0건) | [`raw/terraform-validate.json`](./raw/terraform-validate.json) | `4cd9eddc4d07c5af...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | 3/3 차트 통과 (실패 0) | [`raw/helm-lint.json`](./raw/helm-lint.json) | `76ef0a55e431fff5...` |
| **오프라인 $10 실부담 비용 가드레일 (check_cost_guardrails.py)** | `PASS` | exit 0 ($10 실부담 가드레일 통과) | [`raw/cost-guardrails.json`](./raw/cost-guardrails.json) | `af079bdf1f64a33a...` |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | 워크플로 오류 0건 | [`raw/actionlint.json`](./raw/actionlint.json) | `37517e5f3dc66819...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | exit 0 (엄격 모드 위반 0건) | [`raw/source-header.json`](./raw/source-header.json) | `0765c95806b10add...` |

## 2. 백엔드 JUnit XML 테스트 스위트별 실측 (`69`개 스위트)

| 테스트 스위트 | 통과/전체 | 소요 | 원시 XML 파일 | `SHA-256` (앞 16자리) |
| :--- | :---: | ---: | :--- | :--- |
| `AccountingPeriodAndExternalReconIntegrationTest` | `1/1` | `15.527s` | [`raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest.xml) | `cce0a207e09990d4...` |
| `AcquisitionAttributionIntegrationTest` | `1/1` | `5.205s` | [`raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AcquisitionAttributionIntegrationTest.xml) | `6d95fbaf2a8a368f...` |
| `AdminConsoleAndSecretRotationIntegrationTest` | `2/2` | `1.285s` | [`raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest.xml) | `be5766dca3089ae4...` |
| `ArchitectureBoundaryTest` | `43/43` | `4.025s` | [`raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml`](./raw/junit/TEST-com.settlebook.api.ArchitectureBoundaryTest.xml) | `46a84fc98f636ce8...` |
| `ComplianceHardeningIntegrationTest` | `3/3` | `4.089s` | [`raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ComplianceHardeningIntegrationTest.xml) | `a90b160a45f661f9...` |
| `ConcurrencyAndReconciliationExperimentTest` | `7/7` | `10.027s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyAndReconciliationExperimentTest.xml) | `c79455de6183a412...` |
| `ConcurrencyLabIntegrationTest` | `1/1` | `5.697s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyLabIntegrationTest.xml) | `500e831eadef3b19...` |
| `ConcurrencyStressIntegrationTest` | `13/13` | `6.447s` | [`raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ConcurrencyStressIntegrationTest.xml) | `11f07afad225c54f...` |
| `DailyBatchVoucherAndYogiyoIntegrationTest` | `2/2` | `5.398s` | [`raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest.xml) | `0b9b38fe873b397d...` |
| `DomainModelInvariantTest` | `9/9` | `0.017s` | [`raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml`](./raw/junit/TEST-com.settlebook.api.DomainModelInvariantTest.xml) | `849780077e62737d...` |
| ` AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `7/7` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$AuthResponseDecisionTable.xml) | `c63d608353398010...` |
| ` Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)` | `1/1` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$DefensiveCopyImmutability.xml) | `7ad7a55d37d9f961...` |
| ` IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)` | `17/17` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$IngestionOutcomeDecisionTable.xml) | `dcc4e0ea4de24ca0...` |
| ` KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)` | `8/8` | `0.06s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$KeysetLedgerPageDecisionTable.xml) | `f84201b0126b11e4...` |
| ` Ledger & DailySettlement Boundary-Value and Balance Guards` | `19/19` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LedgerAndDailySettlementBoundaries.xml) | `bd85670013b76bcf...` |
| ` LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)` | `10/10` | `0.004s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LoginRequestBoundaryValueAnalysis.xml) | `60006231755eaa77...` |
| ` Lombok Builder, With, Security Redaction, and UtilityClass Guards` | `4/4` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$LombokBuilderSecurityAndUtilityGuards.xml) | `25114e93caebc691...` |
| ` Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)` | `115/115` | `0.173s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$NullSafetyAcrossAll26Dtos.xml) | `9ff19e94f931fa83...` |
| `0 <-> Java Record 1:1 Schema Mapping` | `1/1` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OpenApiOneToOneSchemaMapping.xml) | `263854ba8e7b2c28...` |
| ` Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards` | `23/23` | `0.024s` | [`raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml`](./raw/junit/TEST-com.settlebook.api.DtoContractGuardTest$OperationalDtoBoundaries.xml) | `c9f3fa1b82f90e5b...` |
| `ExperimentLabIntegrationTest` | `3/3` | `7.335s` | [`raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ExperimentLabIntegrationTest.xml) | `4d7408d6ba33ed95...` |
| ` 리포트·대사 기간 상한, 대사 오버플로 및 ErpClientProperties 설정 보정` | `4/4` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$ReportReconciliationAndConfigGuards.xml) | `8067da057027571c...` |
| ` 정산 규칙 계정과목 무결성 (32자 길이·중복·시스템 예약 코드 차단)` | `2/2` | `0.516s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$SettlementRuleAccountGuards.xml) | `47c04034f9e1e15f...` |
| ` 웹훅 정규화·수집 경계 (64비트 정수 절삭, 극단 시각, 길이, 빈 본문)` | `4/4` | `0.113s` | [`raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml`](./raw/junit/TEST-com.settlebook.api.FailurePointSafeguardTest$WebhookIngestionSafeguards.xml) | `93af34c3afd49bfd...` |
| `FeatureFlagServiceTest` | `2/2` | `0.05s` | [`raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml`](./raw/junit/TEST-com.settlebook.api.FeatureFlagServiceTest.xml) | `90c171268aa19c7e...` |
| `M1FoundationIntegrationTest` | `3/3` | `5.964s` | [`raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M1FoundationIntegrationTest.xml) | `245531c71d81aa88...` |
| `M2SecurityAndRulesIntegrationTest` | `3/3` | `0.822s` | [`raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M2SecurityAndRulesIntegrationTest.xml) | `ecab5864fd374f58...` |
| `M3EndToEndPipelineIntegrationTest` | `2/2` | `7.61s` | [`raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3EndToEndPipelineIntegrationTest.xml) | `4dc3cd9491d57b35...` |
| `M3HardeningAndEdgeCaseTest` | `3/3` | `7.033s` | [`raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.M3HardeningAndEdgeCaseTest.xml) | `c7972d189cb160bf...` |
| `M3PubSubEmulatorIntegrationTest` | `1/1` | `11.607s` | [`raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.M3PubSubEmulatorIntegrationTest.xml) | `aa68baf1d0bbce63...` |
| `M4ReconciliationAndQueryOptimizationTest` | `3/3` | `10.898s` | [`raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml`](./raw/junit/TEST-com.settlebook.api.M4ReconciliationAndQueryOptimizationTest.xml) | `38512c0ff7eb42d0...` |
| `ModularMonolithDomainEventTest` | `2/2` | `6.035s` | [`raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml`](./raw/junit/TEST-com.settlebook.api.ModularMonolithDomainEventTest.xml) | `ac2a04fba881a024...` |
| `OpenApiContractSnapshotTest` | `2/2` | `0.849s` | [`raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenApiContractSnapshotTest.xml) | `79005760d432b4de...` |
| `OpenFeatureOopTest` | `6/6` | `0.069s` | [`raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml`](./raw/junit/TEST-com.settlebook.api.OpenFeatureOopTest.xml) | `d553f5ecee628632...` |
| `OrderSearchPartialRefundAndCsvIntegrationTest` | `1/1` | `5.443s` | [`raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest.xml) | `a77c65bc3a0bc309...` |
| `P0AndP1HardeningIntegrationTest` | `6/6` | `6.413s` | [`raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.P0AndP1HardeningIntegrationTest.xml) | `ecebe8602dee2465...` |
| `ProductionResilienceIntegrationTest` | `10/10` | `5.845s` | [`raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.ProductionResilienceIntegrationTest.xml) | `6e74dcf3d2d4b5fc...` |
| `SafeguardLiveVerificationIntegrationTest` | `3/3` | `5.345s` | [`raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.SafeguardLiveVerificationIntegrationTest.xml) | `e54f4bbda0b5963e...` |
| `ServerlessInlineOutboxListenerTest` | `3/3` | `0.137s` | [`raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml`](./raw/junit/TEST-com.settlebook.api.ServerlessInlineOutboxListenerTest.xml) | `8f3e1774b3ee4b01...` |
| `SettlebookApiApplicationTests` | `1/1` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml`](./raw/junit/TEST-com.settlebook.api.SettlebookApiApplicationTests.xml) | `b011005a4d1a8faa...` |
| `SettlementIntegrityRegressionTest` | `4/4` | `4.968s` | [`raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml`](./raw/junit/TEST-com.settlebook.api.SettlementIntegrityRegressionTest.xml) | `4e437eb4c79e8dfd...` |
| `Slice1And2ConcurrencyStressIntegrationTest` | `2/2` | `4.853s` | [`raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest.xml) | `f9eb7b219f39efa5...` |
| `TenantUiProfileIntegrationTest` | `1/1` | `0.562s` | [`raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.TenantUiProfileIntegrationTest.xml) | `d05b984a76fea886...` |
| `UxAnalyticsIntegrationTest` | `3/3` | `1.777s` | [`raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.UxAnalyticsIntegrationTest.xml) | `32713c53b16b468b...` |
| `WebMvcSliceTest` | `4/4` | `0.43s` | [`raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml`](./raw/junit/TEST-com.settlebook.api.WebMvcSliceTest.xml) | `e10c76512feab9ec...` |
| `AccountingPeriodDualApprovalTest` | `1/1` | `0.549s` | [`raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml`](./raw/junit/TEST-com.settlebook.api.accounting.AccountingPeriodDualApprovalTest.xml) | `a18c59c564002afd...` |
| `AdminSecretMaskerPropertyTest` | `13/13` | `0.052s` | [`raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.admin.AdminSecretMaskerPropertyTest.xml) | `44235451185f420a...` |
| `AbExperimentStatisticsTest` | `4/4` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml`](./raw/junit/TEST-com.settlebook.api.analytics.AbExperimentStatisticsTest.xml) | `2a1838275a46f041...` |
| `SecurityAuditAnomalyAnalyzerTest` | `3/3` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml`](./raw/junit/TEST-com.settlebook.api.audit.SecurityAuditAnomalyAnalyzerTest.xml) | `eec592eea00beae7...` |
| `GlobalExceptionHandlerTest` | `2/2` | `0.001s` | [`raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml`](./raw/junit/TEST-com.settlebook.api.config.GlobalExceptionHandlerTest.xml) | `58273594e1c4f153...` |
| `ExperimentGrpcIntegrationTest` | `1/1` | `5.186s` | [`raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml`](./raw/junit/TEST-com.settlebook.api.experiment.ExperimentGrpcIntegrationTest.xml) | `ef7b15ac2c954ff4...` |
| `YogiyoSimNormalizerPropertyAndUnitTest` | `12/12` | `0.019s` | [`raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.ingestion.YogiyoSimNormalizerPropertyAndUnitTest.xml) | `d24fd254567e4217...` |
| `MaintenanceRetentionWorkerTest` | `3/3` | `0.332s` | [`raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml`](./raw/junit/TEST-com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest.xml) | `56ec75a1a4df889a...` |
| `PartialRefundCalculatorTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml`](./raw/junit/TEST-com.settlebook.api.order.PartialRefundCalculatorTest.xml) | `1449a6583f291f27...` |
| `OutboxAndSubscriberSafeguardTest` | `7/7` | `0.394s` | [`raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.OutboxAndSubscriberSafeguardTest.xml) | `c2de16dcae8e3c5a...` |
| `PubSubVoucherSubscriberTest` | `2/2` | `0.007s` | [`raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml`](./raw/junit/TEST-com.settlebook.api.outbox.PubSubVoucherSubscriberTest.xml) | `c6c6eb43084c8346...` |
| `CsvExportFormatterPropertyTest` | `11/11` | `0.011s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.CsvExportFormatterPropertyTest.xml) | `74f6ca3756ec9c79...` |
| `ExternalReconciliationEvaluatorUnitTest` | `4/4` | `0.002s` | [`raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml`](./raw/junit/TEST-com.settlebook.api.reconciliation.ExternalReconciliationEvaluatorUnitTest.xml) | `2ea3aff23d5b03b8...` |
| `JwtKeyConfigTest` | `2/2` | `0.262s` | [`raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml`](./raw/junit/TEST-com.settlebook.api.security.JwtKeyConfigTest.xml) | `d9f9a735a72ca460...` |
| `RateLimitFilterTest` | `3/3` | `0.008s` | [`raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml`](./raw/junit/TEST-com.settlebook.api.security.RateLimitFilterTest.xml) | `17c412cd5ae72e35...` |
| `TotpAuthenticatorTest` | `19/19` | `0.014s` | [`raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml`](./raw/junit/TEST-com.settlebook.api.security.TotpAuthenticatorTest.xml) | `4619f17c1e0c105b...` |
| `WebhookSecretCipherTest` | `2/2` | `0.015s` | [`raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml`](./raw/junit/TEST-com.settlebook.api.security.WebhookSecretCipherTest.xml) | `45bf059e304256e8...` |
| `SettlementCalculationEngineEdgeCaseTest` | `8/8` | `0.006s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineEdgeCaseTest.xml) | `c596dab4cf8430e7...` |
| `SettlementCalculationEngineTest` | `3/3` | `0.003s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementCalculationEngineTest.xml) | `81b3fedc0b47cc5c...` |
| `SettlementPropertyBasedTest` | `5/5` | `0.117s` | [`raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml`](./raw/junit/TEST-com.settlebook.api.settlement.engine.SettlementPropertyBasedTest.xml) | `8f4129f69ec8a5b7...` |
| `VoucherDispatchSafeguardTest` | `4/4` | `0.212s` | [`raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml`](./raw/junit/TEST-com.settlebook.api.voucher.VoucherDispatchSafeguardTest.xml) | `2dcbb414911a9934...` |
| `AccountingErpSimulatorTests` | `7/7` | `2.301s` | [`raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml`](./raw/junit/TEST-com.settlebook.simulator.AccountingErpSimulatorTests.xml) | `7fda48b242119a82...` |
| `ExternalSimulatorApplicationTests` | `1/1` | `0.251s` | [`raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml`](./raw/junit/TEST-com.settlebook.simulator.ExternalSimulatorApplicationTests.xml) | `c20e43e674ee7ec5...` |
| `ChaosControlStateTest` | `8/8` | `0.034s` | [`raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml`](./raw/junit/TEST-com.settlebook.simulator.chaos.ChaosControlStateTest.xml) | `84a69150ffb02a54...` |
