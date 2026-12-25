// ---
// title: settlebook-api/test/DtoContractGuardTest
// description: 'Code Complete·Khorikov 단위 테스트·ISO/IEC/IEEE 29119-4(완전 결정표·3값 경계값·동등 분할·방어적 복사) 기반 26개 DTO 계약 1:1 매핑 및 가드절 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 단일 거대 테스트에 여러 DTO 검증을 몰아넣으면 Assertion Roulette(Gerard Meszaros)이 생기고, 경계 한쪽만 검증하면
//   off-by-one 결함과 복합 조건 조합 누락이 숨어든다. OpenAPI 계약 26개 스키마와 자바 DTO의 1:1 매핑·null 가드·
//   완전 결정표·3값 경계값·방어적 불변 복사를 행위별 @Nested·@ParameterizedTest(Arrange-Act-Assert)로 빈틈없이 검증한다.
// [동작] 준비: contracts/openapi/settlebook-v1.openapi.json과 26개 자바 record 신선한 픽스처 →
//   실행: ① OpenAPI 26개 스키마 1:1 필드·@Nullable·required 매핑, ② 26개 전체 DTO 비널 필드 null 주입 차단,
//   ③ LoginRequest 3값 경계값(min-1·min·max·max+1), ④ AuthResponse 6행·KeysetLedgerPage 8행·IngestionOutcome 12행 완전 결정표,
//   ⑤ DailySettlement·Ledger·Voucher·CircuitBreaker·RuleSnapshot 경계값·열거 분할, ⑥ 6종 컬렉션 방어적 복사 검증 →
//   단언: 누락·오매핑 0건, 모든 위반은 IllegalArgumentException으로 차단, 모든 유효 경계는 정상 생성.
// [확인] ./gradlew :settlebook-api:test --tests DtoContractGuardTest (스프링 컨텍스트 없이 1초 내 실행).
// [한계] 런타임 JSON 직렬화 및 실서버 /v3/api-docs 일치 여부는 OpenApiContractSnapshotTest와 WebMvcSliceTest가 담당한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.accounting.api.AccountingController;
import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.admin.api.AdminController;
import com.settlebook.api.admin.application.AdminViews;
import com.settlebook.api.analytics.application.AcquisitionViews;
import com.settlebook.api.analytics.application.UxAnalyticsViews;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.experiment.application.CachingLabViews;
import com.settlebook.api.experiment.application.ConcurrencyLabViews;
import com.settlebook.api.experiment.application.ExperimentViews;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.order.api.OrderController;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.api.ReconciliationController;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.security.api.AuthController;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.api.SettlementApiModels;
import com.settlebook.api.settlement.api.TenantRuleController;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.domain.TenantContext;
import com.settlebook.api.voucher.api.VoucherController;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class DtoContractGuardTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
	private static final LocalDate DAY = LocalDate.of(2026, 12, 17);
	private static final Instant NOW = Instant.parse("2026-12-17T00:00:00Z");
	private static final OffsetDateTime NOW_OFFSET = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);

	private static final Map<String, Class<? extends Record>> CONTRACT_TO_DTO = Map.ofEntries(
		Map.entry("AbStatisticalComparisonView", UxAnalyticsViews.AbStatisticalComparisonView.class),
		Map.entry("AbVariantMetricsView", UxAnalyticsViews.AbVariantMetricsView.class),
		Map.entry("AccountCodeMapping", SettlementRuleSpec.AccountCodeMapping.class),
		Map.entry("AccountSecurityProfileView", AuthService.AccountSecurityProfileView.class),
		Map.entry("AccountingPeriodEventView", AccountingPeriodService.AccountingPeriodEventView.class),
		Map.entry("AccountingPeriodStatusView", AccountingPeriodService.AccountingPeriodStatusView.class),
		Map.entry("AcquisitionChannelRowView", AcquisitionViews.AcquisitionChannelRowView.class),
		Map.entry("AcquisitionFunnelSummaryView", AcquisitionViews.AcquisitionFunnelSummaryView.class),
		Map.entry("ActiveSessionView", AuthService.ActiveSessionView.class),
		Map.entry("AdminStoreView", AdminViews.AdminStoreView.class),
		Map.entry("AdminUserView", AdminViews.AdminUserView.class),
		Map.entry("AnalyticsTenantScopeView", UxAnalyticsViews.AnalyticsTenantScopeView.class),
		Map.entry("ArchitecturalLimitView", ExperimentViews.ArchitecturalLimitView.class),
		Map.entry("AuthResponse", AuthController.AuthResponse.class),
		Map.entry("CacheBenchmarkResultView", CachingLabViews.CacheBenchmarkResultView.class),
		Map.entry("CachingTelemetryView", CachingLabViews.CachingTelemetryView.class),
		Map.entry("CapabilitiesView", FeatureFlagService.CapabilitiesView.class),
		Map.entry("CdnPurgeView", CachingLabViews.CdnPurgeView.class),
		Map.entry("ChangePasswordRequest", AuthController.ChangePasswordRequest.class),
		Map.entry("CircuitBreakerStatus", VoucherDispatchService.CircuitBreakerStatus.class),
		Map.entry("CloseAccountingPeriodRequest", AccountingController.CloseAccountingPeriodRequest.class),
		Map.entry("ConcurrencyLabHistoryPageView", ConcurrencyLabViews.ConcurrencyLabHistoryPageView.class),
		Map.entry("ConcurrencyLabRunRecordView", ConcurrencyLabViews.ConcurrencyLabRunRecordView.class),
		Map.entry("ConcurrencyLabVariantResultView", ConcurrencyLabViews.ConcurrencyLabVariantResultView.class),
		Map.entry("ControlPlaneMetricsView", CachingLabViews.ControlPlaneMetricsView.class),
		Map.entry("DatabaseBufferStatsView", CachingLabViews.DatabaseBufferStatsView.class),
		Map.entry("InvalidationSignalView", CachingLabViews.InvalidationSignalView.class),
		Map.entry("NamespaceStatsView", CachingLabViews.NamespaceStatsView.class),
		Map.entry("CouponPolicy", SettlementRuleSpec.CouponPolicy.class),
		Map.entry("CreateManualAdjustmentRequest", AccountingController.CreateManualAdjustmentRequest.class),
		Map.entry("CreatePartialRefundRequest", OrderController.CreatePartialRefundRequest.class),
		Map.entry("CreateRuleVersionRequest", TenantRuleController.CreateRuleVersionRequest.class),
		Map.entry("CreateStoreRequest", AdminController.CreateStoreRequest.class),
		Map.entry("CreateTenantExperimentRequest", UxAnalyticsViews.CreateTenantExperimentRequest.class),
		Map.entry("CreateUserRequest", AdminController.CreateUserRequest.class),
		Map.entry("DailyBatchGenerationResult", VoucherDispatchService.DailyBatchGenerationResult.class),
		Map.entry("DailySettlementView", SettlementReportService.DailySettlementView.class),
		Map.entry("DisableTotpRequest", AuthController.DisableTotpRequest.class),
		Map.entry("DispatchOutcome", VoucherDispatchService.DispatchOutcome.class),
		Map.entry("ExperimentExecutionView", ExperimentViews.ExperimentExecutionView.class),
		Map.entry("ExperimentLifecycleRequest", UxAnalyticsViews.ExperimentLifecycleRequest.class),
		Map.entry("ExperimentReportView", ExperimentViews.ExperimentReportView.class),
		Map.entry("ExperimentScenarioReportView", ExperimentViews.ExperimentScenarioReportView.class),
		Map.entry("ExternalGroundTruthReport", ExternalReconciliationEvaluator.ExternalGroundTruthReport.class),
		Map.entry("ExternalPlatformOrderItem", ExternalReconciliationEvaluator.ExternalPlatformOrderItem.class),
		Map.entry("ExternalReconciliationDiffView", ReconciliationService.ExternalReconciliationDiffView.class),
		Map.entry("FourAxisScoreView", ConcurrencyLabViews.FourAxisScoreView.class),
		Map.entry("GenerateDailyBatchRequest", VoucherController.GenerateDailyBatchRequest.class),
		Map.entry("IngestUxTelemetryRequest", UxAnalyticsViews.IngestUxTelemetryRequest.class),
		Map.entry("IngestUxTelemetryResponse", UxAnalyticsViews.IngestUxTelemetryResponse.class),
		Map.entry("IngestionOutcome", DeliveryEventIngestionService.IngestionOutcome.class),
		Map.entry("KeysetLedgerPage", SettlementReportService.KeysetLedgerPage.class),
		Map.entry("LedgerDraft", SettlementCalculationResult.LedgerDraft.class),
		Map.entry("LedgerEntryView", SettlementReportService.LedgerEntryView.class),
		Map.entry("LedgerLineDraft", SettlementCalculationResult.LedgerLineDraft.class),
		Map.entry("LedgerLineView", SettlementReportService.LedgerLineView.class),
		Map.entry("LoginRequest", AuthController.LoginRequest.class),
		Map.entry("LogoutAllSessionsResponse", AuthController.LogoutAllSessionsResponse.class),
		Map.entry("ManualAdjustmentResultView", AccountingPeriodService.ManualAdjustmentResultView.class),
		Map.entry("MetricComparisonView", ExperimentViews.MetricComparisonView.class),
		Map.entry("OffboardTenantRequest", AdminController.OffboardTenantRequest.class),
		Map.entry("OnboardTenantRequest", AdminController.OnboardTenantRequest.class),
		Map.entry("OnboardTenantResponse", AdminViews.OnboardTenantResponse.class),
		Map.entry("OpsStatusView", AdminViews.OpsStatusView.class),
		Map.entry("OrderDetailView", OrderService.OrderDetailView.class),
		Map.entry("OrderLedgerLineView", OrderService.OrderLedgerLineView.class),
		Map.entry("OrderLedgerView", OrderService.OrderLedgerView.class),
		Map.entry("OrderSummaryView", OrderService.OrderSummaryView.class),
		Map.entry("OrderVoucherView", OrderService.OrderVoucherView.class),
		Map.entry("PartialRefundResultView", OrderService.PartialRefundResultView.class),
		Map.entry("PreviewSettlementRequest", TenantRuleController.PreviewSettlementRequest.class),
		Map.entry("ProvisionedWebhookSecretView", AdminViews.ProvisionedWebhookSecretView.class),
		Map.entry("PublicTenantPortalView", AcquisitionViews.PublicTenantPortalView.class),
		Map.entry("ReconciliationRunView", ReconciliationService.ReconciliationRunView.class),
		Map.entry("RecordAuditInspectionRequest", AdminController.RecordAuditInspectionRequest.class),
		Map.entry("RecordPublicAcquisitionRequest", AcquisitionViews.RecordPublicAcquisitionRequest.class),
		Map.entry("RecordPublicAcquisitionResponse", AcquisitionViews.RecordPublicAcquisitionResponse.class),
		Map.entry("ReopenAccountingPeriodRequest", AccountingController.ReopenAccountingPeriodRequest.class),
		Map.entry("ReproducibleCommandView", ExperimentViews.ReproducibleCommandView.class),
		Map.entry("RetentionPurgeSummary", MaintenanceRetentionWorker.RetentionPurgeSummary.class),
		Map.entry("RotateWebhookSecretRequest", AdminController.RotateWebhookSecretRequest.class),
		Map.entry("RotateWebhookSecretResponse", AdminViews.RotateWebhookSecretResponse.class),
		Map.entry("RouteEngagementView", UxAnalyticsViews.RouteEngagementView.class),
		Map.entry("RoyaltyPolicy", SettlementRuleSpec.RoyaltyPolicy.class),
		Map.entry("RoyaltyTier", SettlementRuleSpec.RoyaltyTier.class),
		Map.entry("RuleSnapshot", TenantRuleService.RuleSnapshot.class),
		Map.entry("RunCacheBenchmarkRequest", CachingLabViews.RunCacheBenchmarkRequest.class),
		Map.entry("RunConcurrencyLabRequest", ConcurrencyLabViews.RunConcurrencyLabRequest.class),
		Map.entry("RunExperimentRequest", ExperimentViews.RunExperimentRequest.class),
		Map.entry("RunReconciliationRequest", ReconciliationController.RunReconciliationRequest.class),
		Map.entry("ScenarioExecutionResultView", ExperimentViews.ScenarioExecutionResultView.class),
		Map.entry("SecurityAuditAnomalyView", SecurityAuditService.SecurityAuditAnomalyView.class),
		Map.entry("SecurityAuditLogView", SecurityAuditService.SecurityAuditLogView.class),
		Map.entry("SecurityAuditSummaryView", SecurityAuditService.SecurityAuditSummaryView.class),
		Map.entry("SettlementCalculationResult", SettlementCalculationResult.class),
		Map.entry("SettlementOrderInput", SettlementOrderInput.class),
		Map.entry("SettlementRuleSpec", SettlementRuleSpec.class),
		Map.entry("StatutoryRetentionPolicyView", AdminViews.StatutoryRetentionPolicyView.class),
		Map.entry("StoreView", SettlementReportService.StoreView.class),
		Map.entry("TenantAbExperimentView", UxAnalyticsViews.TenantAbExperimentView.class),
		Map.entry("TenantComplianceExportView", AdminViews.TenantComplianceExportView.class),
		Map.entry("TenantExperimentReportEntryView", UxAnalyticsViews.TenantExperimentReportEntryView.class),
		Map.entry("TenantExportCountsView", AdminViews.TenantExportCountsView.class),
		Map.entry("TenantExportRuleSummaryView", AdminViews.TenantExportRuleSummaryView.class),
		Map.entry("TenantOffboardingReceiptView", AdminViews.TenantOffboardingReceiptView.class),
		Map.entry("TenantUiProfileView", AdminViews.TenantUiProfileView.class),
		Map.entry("TenantUsageMeterView", AdminViews.TenantUsageMeterView.class),
		Map.entry("TenantUxReportBundleView", UxAnalyticsViews.TenantUxReportBundleView.class),
		Map.entry("TotpActivationView", AuthService.TotpActivationView.class),
		Map.entry("TotpSetupView", AuthService.TotpSetupView.class),
		Map.entry("TrackedElementSummaryView", UxAnalyticsViews.TrackedElementSummaryView.class),
		Map.entry("ExperimentRolloutControlView", UxAnalyticsViews.ExperimentRolloutControlView.class),
		Map.entry("UpdateExperimentRolloutRequest", UxAnalyticsViews.UpdateExperimentRolloutRequest.class),
		Map.entry("UpdateStoreRequest", AdminController.UpdateStoreRequest.class),
		Map.entry("UpdateTenantExperimentRequest", UxAnalyticsViews.UpdateTenantExperimentRequest.class),
		Map.entry("UpdateTenantUiProfileRequest", AdminController.UpdateTenantUiProfileRequest.class),
		Map.entry("UpdateUserRequest", AdminController.UpdateUserRequest.class),
		Map.entry("UxAbReportView", UxAnalyticsViews.UxAbReportView.class),
		Map.entry("UxTelemetryEventInput", UxAnalyticsViews.UxTelemetryEventInput.class),
		Map.entry("VerifyExternalReconciliationRequest", ReconciliationController.VerifyExternalReconciliationRequest.class),
		Map.entry("VerifyTotpRequest", AuthController.VerifyTotpRequest.class),
		Map.entry("VoucherView", VoucherDispatchService.VoucherView.class),
		Map.entry("WebhookSecretSummaryView", AdminViews.WebhookSecretSummaryView.class)
	);

	private static final Set<String> REQUEST_ONLY_SCHEMAS = Set.of(
		"CloseAccountingPeriodRequest",
		"CreateManualAdjustmentRequest",
		"CreatePartialRefundRequest",
		"CreateRuleVersionRequest",
		"CreateStoreRequest",
		"CreateTenantExperimentRequest",
		"CreateUserRequest",
		"DisableTotpRequest",
		"ExperimentLifecycleRequest",
		"GenerateDailyBatchRequest",
		"IngestUxTelemetryRequest",
		"LoginRequest",
		"OffboardTenantRequest",
		"OnboardTenantRequest",
		"PreviewSettlementRequest",
		"RecordAuditInspectionRequest",
		"RecordPublicAcquisitionRequest",
		"ReopenAccountingPeriodRequest",
		"RotateWebhookSecretRequest",
		"RunCacheBenchmarkRequest",
		"RunReconciliationRequest",
		"UpdateExperimentRolloutRequest",
		"UpdateStoreRequest",
		"UpdateTenantExperimentRequest",
		"UpdateTenantUiProfileRequest",
		"UpdateUserRequest",
		"UxTelemetryEventInput",
		"VerifyExternalReconciliationRequest"
	);

	static Stream<String> allContractSchemaNames() {
		return CONTRACT_TO_DTO.keySet().stream().sorted();
	}

	@Nested
	@DisplayName("1. OpenAPI 3.1.0 <-> Java Record 1:1 Schema Mapping")
	class OpenApiOneToOneSchemaMapping {

		@Test
		void everyOpenApiSchemaMapsOneToOneWithJavaRecordFieldsRequiredAndNullability() throws Exception {
			// Arrange
			JsonNode schemas = MAPPER.readTree(Files.readString(resolveContractPath()))
				.path("components").path("schemas");
			Set<String> contractSchemaNames = new TreeSet<>(schemas.propertyNames());

			// Act & Assert: 1:1 schema name set
			assertThat(CONTRACT_TO_DTO.keySet())
				.as("Every OpenAPI schema must map 1:1 to a Java record DTO")
				.containsExactlyInAnyOrderElementsOf(contractSchemaNames);

			for (Map.Entry<String, Class<? extends Record>> entry : CONTRACT_TO_DTO.entrySet()) {
				String schemaName = entry.getKey();
				Class<? extends Record> recordClass = entry.getValue();
				JsonNode schemaNode = schemas.get(schemaName);
				JsonNode properties = schemaNode.path("properties");
				Set<String> required = new TreeSet<>();
				schemaNode.path("required").forEach(n -> required.add(n.asString()));

				RecordComponent[] components = recordClass.getRecordComponents();
				Set<String> javaFields = new TreeSet<>();
				for (RecordComponent c : components) {
					javaFields.add(c.getName());
				}
				Set<String> contractFields = new TreeSet<>(properties.propertyNames());

				assertThat(javaFields)
					.as("1:1 field names for schema " + schemaName)
					.isEqualTo(contractFields);

				boolean isRequestWithOptionalFields = REQUEST_ONLY_SCHEMAS.contains(schemaName);
				for (RecordComponent component : components) {
					String field = component.getName();
					JsonNode prop = properties.get(field);
					boolean javaNullable = isNullable(component);
					boolean contractAllowsNull = allowsNull(prop);

					if (javaNullable) {
						if (isRequestWithOptionalFields) {
							assertThat(required)
								.as(schemaName + "." + field + " is @Nullable on request DTO so it must be optional in OpenAPI")
								.doesNotContain(field);
						} else {
							assertThat(required)
								.as(schemaName + "." + field + " is a response property so its key must be required in OpenAPI")
								.contains(field);
							assertThat(contractAllowsNull)
								.as(schemaName + "." + field + " is @Nullable so OpenAPI type must include null")
								.isTrue();
						}
					} else {
						assertThat(required)
							.as(schemaName + "." + field + " is non-null so it must be required in OpenAPI")
							.contains(field);
						assertThat(contractAllowsNull)
							.as(schemaName + "." + field + " is non-null so OpenAPI must NOT allow null")
							.isFalse();
					}
				}
			}
		}
	}

	@Nested
	@DisplayName("2. Null-Safety Guard Coverage Across All 26 DTOs (Code Complete Bad-Data Class)")
	class NullSafetyAcrossAll26Dtos {

		@ParameterizedTest(name = "{0} rejects null on every non-null component")
		@MethodSource("com.settlebook.api.DtoContractGuardTest#allContractSchemaNames")
		void everyNonNullComponentRejectsNullAtConstruction(String schemaName) throws Exception {
			// Arrange
			Class<? extends Record> recordClass = CONTRACT_TO_DTO.get(schemaName);
			RecordComponent[] components = recordClass.getRecordComponents();
			Class<?>[] paramTypes = Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new);
			Constructor<? extends Record> ctor = recordClass.getDeclaredConstructor(paramTypes);
			Object[] baseline = validArgumentsBySchema().get(schemaName);

			// Act & Assert: baseline valid object constructs cleanly
			assertThat(ctor.newInstance(baseline)).as(schemaName + " baseline valid construction").isNotNull();

			for (int i = 0; i < components.length; i++) {
				RecordComponent component = components[i];
				if (component.getType().isPrimitive() || isNullable(component)) {
					continue;
				}
				// RoyaltyPolicy.tiers normalizes null -> List.of() for backward-compatible JSON requests
				if (schemaName.equals("RoyaltyPolicy") && component.getName().equals("tiers")) {
					continue;
				}
				Object[] mutated = baseline.clone();
				mutated[i] = null;
				assertThatThrownBy(() -> ctor.newInstance(mutated))
					.as(schemaName + "." + component.getName() + " must reject null with IllegalArgumentException")
					.hasCauseInstanceOf(IllegalArgumentException.class);
			}
		}
	}

	@Nested
	@DisplayName("3. LoginRequest 3-Value Boundary-Value Analysis (ISO/IEC/IEEE 29119-4)")
	class LoginRequestBoundaryValueAnalysis {

		@ParameterizedTest(name = "email length={0} -> valid={1}")
		@CsvSource({
			"0, false",
			"1, true",
			"253, true",
			"254, true",
			"255, false"
		})
		void enforcesEmailLengthBoundaries(int length, boolean expectedValid) {
			// Arrange
			String email = length == 0 ? "   " : "a".repeat(length);

			// Act & Assert
			if (expectedValid) {
				var req = new AuthController.LoginRequest(email, "pw");
				assertThat(req.email()).hasSize(length);
			} else {
				assertThatThrownBy(() -> new AuthController.LoginRequest(email, "pw"))
					.as("email length " + length + " must be rejected")
					.isInstanceOf(IllegalArgumentException.class);
			}
		}

		@ParameterizedTest(name = "password length={0} -> valid={1}")
		@CsvSource({
			"0, false",
			"1, true",
			"127, true",
			"128, true",
			"129, false"
		})
		void enforcesPasswordLengthBoundaries(int length, boolean expectedValid) {
			// Arrange
			String password = length == 0 ? "   " : "p".repeat(length);

			// Act & Assert
			if (expectedValid) {
				var req = new AuthController.LoginRequest("a@b.c", password);
				assertThat(req.password()).hasSize(length);
			} else {
				assertThatThrownBy(() -> new AuthController.LoginRequest("a@b.c", password))
					.as("password length " + length + " must be rejected")
					.isInstanceOf(IllegalArgumentException.class);
			}
		}
	}

	@Nested
	@DisplayName("4. AuthResponse Complete 6-Row Decision Table (ISO/IEC/IEEE 29119-4)")
	class AuthResponseDecisionTable {

		@ParameterizedTest(name = "role={0}, hasTenantId={1} -> valid={2}")
		@CsvSource({
			"TENANT_ADMIN, true, true",
			"TENANT_ADMIN, false, false",
			"FINANCE_VIEWER, true, true",
			"FINANCE_VIEWER, false, false",
			"SUPER_ADMIN, false, true",
			"SUPER_ADMIN, true, false"
		})
		void enforcesRoleAndTenantIdDecisionTable(String role, boolean hasTenantId, boolean expectedValid) {
			// Arrange
			UUID tenantId = hasTenantId ? ID : null;

			// Act & Assert
			if (expectedValid) {
				var resp = new AuthController.AuthResponse("tok", "Bearer", NOW, ID, tenantId, "a@b.c", role);
				assertThat(resp.role()).isEqualTo(role);
				assertThat(resp.tenantId()).isEqualTo(tenantId);
			} else {
				assertThatThrownBy(() -> new AuthController.AuthResponse("tok", "Bearer", NOW, ID, tenantId, "a@b.c", role))
					.as("AuthResponse(role=" + role + ", hasTenantId=" + hasTenantId + ") must be rejected")
					.isInstanceOf(IllegalArgumentException.class);
			}
		}

		@Test
		void rejectsInvalidTokenTypeAndUnknownRole() {
			// Act & Assert
			assertThatThrownBy(() -> new AuthController.AuthResponse("tok", "Basic", NOW, ID, ID, "a@b.c", "TENANT_ADMIN"))
				.as("Non-Bearer tokenType must be rejected")
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new AuthController.AuthResponse("tok", "Bearer", NOW, ID, ID, "a@b.c", "HACKER"))
				.as("Undeclared role must be rejected")
				.isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Nested
	@DisplayName("5. KeysetLedgerPage Complete 8-Row Boolean Decision Table (ISO/IEC/IEEE 29119-4)")
	class KeysetLedgerPageDecisionTable {

		@ParameterizedTest(name = "hasNext={0}, hasDate={1}, hasId={2} -> valid={3}")
		@CsvSource({
			"true, true, true, true",
			"true, true, false, false",
			"true, false, true, false",
			"true, false, false, false",
			"false, true, true, false",
			"false, true, false, false",
			"false, false, true, false",
			"false, false, false, true"
		})
		void enforcesAll8CombinationsOfHasNextAndKeysetCursor(
			boolean hasNext,
			boolean hasDate,
			boolean hasId,
			boolean expectedValid
		) {
			// Arrange
			LocalDate cursorDate = hasDate ? DAY : null;
			UUID cursorId = hasId ? ID : null;

			// Act & Assert
			if (expectedValid) {
				var page = new SettlementReportService.KeysetLedgerPage(List.of(), hasNext, cursorDate, cursorId);
				assertThat(page.hasNext()).isEqualTo(hasNext);
			} else {
				assertThatThrownBy(() -> new SettlementReportService.KeysetLedgerPage(List.of(), hasNext, cursorDate, cursorId))
					.as("Invalid KeysetLedgerPage combination (" + hasNext + "," + hasDate + "," + hasId + ")")
					.isInstanceOf(IllegalArgumentException.class);
			}
		}
	}

	@Nested
	@DisplayName("6. IngestionOutcome Complete 12-Row Decision Table (ISO/IEC/IEEE 29119-4)")
	class IngestionOutcomeDecisionTable {

		@ParameterizedTest(name = "status={0}, hasLedgerId={1}, hasVoucherId={2} -> valid={3}")
		@CsvSource({
			"PROCESSED, true, true, true",
			"PROCESSED, true, false, false",
			"PROCESSED, false, true, false",
			"PROCESSED, false, false, false",
			"REVERSED, true, true, true",
			"REVERSED, true, false, false",
			"REVERSED, false, true, false",
			"REVERSED, false, false, false",
			"DUPLICATE_IGNORED, false, false, true",
			"DUPLICATE_IGNORED, true, false, false",
			"DUPLICATE_IGNORED, false, true, false",
			"DUPLICATE_IGNORED, true, true, false",
			"BATCH_DEFERRED, true, false, true",
			"BATCH_DEFERRED, true, true, false",
			"BATCH_DEFERRED, false, false, false",
			"BATCH_DEFERRED, false, true, false"
		})
		void enforcesAll12CombinationsOfStatusAndArtifacts(
			String status,
			boolean hasLedgerId,
			boolean hasVoucherId,
			boolean expectedValid
		) {
			// Arrange
			UUID ledgerId = hasLedgerId ? ID : null;
			UUID voucherId = hasVoucherId ? ID : null;

			// Act & Assert
			if (expectedValid) {
				var outcome = new DeliveryEventIngestionService.IngestionOutcome(
					status, ID, "BAEMIN_SIM", "evt-1", DAY, ledgerId, voucherId
				);
				assertThat(outcome.status()).isEqualTo(status);
			} else {
				assertThatThrownBy(() -> new DeliveryEventIngestionService.IngestionOutcome(
					status, ID, "BAEMIN_SIM", "evt-1", DAY, ledgerId, voucherId
				))
					.as("Invalid IngestionOutcome combination (" + status + "," + hasLedgerId + "," + hasVoucherId + ")")
					.isInstanceOf(IllegalArgumentException.class);
			}
		}

		@Test
		void rejectsUndeclaredIngestionStatus() {
			assertThatThrownBy(() -> new DeliveryEventIngestionService.IngestionOutcome(
				"UNKNOWN", ID, "BAEMIN_SIM", "evt-1", DAY, ID, ID
			)).isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Nested
	@DisplayName("7. Ledger & DailySettlement Boundary-Value and Balance Guards")
	class LedgerAndDailySettlementBoundaries {

		@ParameterizedTest(name = "orderCount={0}, cancelledCount={1} -> valid={2}")
		@CsvSource({
			"-1, 0, false",
			"0, -1, false",
			"0, 0, true",
			"1, 0, true",
			"0, 1, true"
		})
		void enforcesDailySettlementNonNegativeCountsAndAllowsSignedReversalNetDay(
			int orderCount,
			int cancelledCount,
			boolean expectedValid
		) {
			// Act & Assert
			if (expectedValid) {
				var view = new SettlementReportService.DailySettlementView(
					ID, ID, "CK-1", "강남", DAY, "BAEMIN_SIM",
					orderCount, cancelledCount, -10_000, -680, -300, -3_000, 0, 0, -909, -9_020
				);
				assertThat(view.netSettlementKrw()).isEqualTo(-9_020L);
			} else {
				assertThatThrownBy(() -> new SettlementReportService.DailySettlementView(
					ID, ID, "CK-1", "강남", DAY, "BAEMIN_SIM",
					orderCount, cancelledCount, 0, 0, 0, 0, 0, 0, 0, 0
				)).isInstanceOf(IllegalArgumentException.class);
			}
		}

		@ParameterizedTest(name = "lineNo={0}, amountKrw={1}, side={2} -> valid={3}")
		@CsvSource({
			"-1, 1, DEBIT, false",
			"0, 1, DEBIT, false",
			"1, -1, DEBIT, false",
			"1, 0, DEBIT, false",
			"1, 1, LEFT, false",
			"1, 1, DEBIT, true",
			"2, 1, CREDIT, true"
		})
		void enforcesLedgerLineViewBoundariesAndSidePartition(
			short lineNo,
			long amountKrw,
			String entrySide,
			boolean expectedValid
		) {
			// Act & Assert
			if (expectedValid) {
				var line = new SettlementReportService.LedgerLineView(lineNo, entrySide, "1080", "미수금", amountKrw, null);
				assertThat(line.amountKrw()).isEqualTo(amountKrw);
			} else {
				assertThatThrownBy(() -> new SettlementReportService.LedgerLineView(
					lineNo, entrySide, "1080", "미수금", amountKrw, null
				)).isInstanceOf(IllegalArgumentException.class);
			}
		}

		@ParameterizedTest(name = "ruleVersion={0}, entryType={1}, debit={2}, credit={3} -> valid={4}")
		@CsvSource({
			"0, ORIGINAL, 1000, 1000, false",
			"-1, ORIGINAL, 1000, 1000, false",
			"1, UNKNOWN, 1000, 1000, false",
			"1, ORIGINAL, 1000, 999, false",
			"1, ORIGINAL, 1000, 1000, true",
			"1, REVERSAL, 1000, 1000, true",
			"1, ADJUSTMENT, 1000, 1000, true"
		})
		void enforcesLedgerEntryViewVersionTypeAndDoubleEntryBalance(
			int ruleVersion,
			String entryType,
			long debit,
			long credit,
			boolean expectedValid
		) {
			// Arrange
			var line = new SettlementReportService.LedgerLineView((short) 1, "DEBIT", "1080", "미수금", 1000L, null);

			// Act & Assert
			if (expectedValid) {
				var entry = new SettlementReportService.LedgerEntryView(
					ID, ID, DAY, ruleVersion, entryType, null, debit, credit, "desc", NOW_OFFSET, List.of(line)
				);
				assertThat(entry.totalDebitKrw()).isEqualTo(entry.totalCreditKrw());
			} else {
				assertThatThrownBy(() -> new SettlementReportService.LedgerEntryView(
					ID, ID, DAY, ruleVersion, entryType, null, debit, credit, "desc", NOW_OFFSET, List.of(line)
				)).isInstanceOf(IllegalArgumentException.class);
			}
		}
	}

	@Nested
	@DisplayName("8. Store, Voucher, Reconciliation, CircuitBreaker, and RuleSnapshot Guards")
	class OperationalDtoBoundaries {

		@Test
		void enforcesStoreViewCapabilitiesAndReconciliationPartitions() {
			assertThatThrownBy(() -> new SettlementReportService.StoreView(ID, "CK-1", "강남", "111", "DELETED"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new SettlementReportService.StoreView(ID, " ", "강남", "111", "ACTIVE"))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new FeatureFlagService.CapabilitiesView("prod", "  ", "TENANT_ADMIN", Map.of(), List.of(), "local", Map.of()))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new FeatureFlagService.CapabilitiesView("prod", null, "TENANT_ADMIN", Map.of(), List.of(" "), "local", Map.of()))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new FeatureFlagService.CapabilitiesView("prod", null, "TENANT_ADMIN", Map.of(), List.of(), " ", Map.of()))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new FeatureFlagService.CapabilitiesView("prod", null, "TENANT_ADMIN", Map.of(), List.of(), "local", Map.of("dashboard_insight_layout", " ")))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new ReconciliationService.ReconciliationRunView(ID, DAY, "PARTIAL", 0, 0, 0, 0, Map.of(), NOW_OFFSET))
				.isInstanceOf(IllegalArgumentException.class);
		}

		@ParameterizedTest(name = "VoucherView(status={0}, entryType={1}, attempts={2}, amount={3}) -> valid={4}")
		@CsvSource({
			"SENT, ORIGINAL, 0, 0, true",
			"PENDING, REVERSAL, 1, 100, true",
			"FAILED, ADJUSTMENT, 2, 100, true",
			"DEAD_LETTER, ORIGINAL, 5, 100, true",
			"QUEUED, ORIGINAL, 0, 0, false",
			"SENT, INVALID, 0, 0, false",
			"SENT, ORIGINAL, -1, 0, false",
			"SENT, ORIGINAL, 0, -1, false"
		})
		void enforcesVoucherViewPartitionsAndLowerBounds(
			String status,
			String entryType,
			int attempts,
			long amountKrw,
			boolean expectedValid
		) {
			// Act & Assert
			if (expectedValid) {
				var voucher = new VoucherDispatchService.VoucherView(
					ID, DAY, ID, "k", "ERP", status, null, attempts, null, null, entryType, amountKrw
				);
				assertThat(voucher.status()).isEqualTo(status);
			} else {
				assertThatThrownBy(() -> new VoucherDispatchService.VoucherView(
					ID, DAY, ID, "k", "ERP", status, null, attempts, null, null, entryType, amountKrw
				)).isInstanceOf(IllegalArgumentException.class);
			}
		}

		@Test
		void enforcesDispatchOutcomeAndVoucherBlankGuards() {
			assertThatThrownBy(() -> new VoucherDispatchService.DispatchOutcome(ID, "QUEUED", null, null))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new VoucherDispatchService.VoucherView(
				ID, DAY, ID, " ", "ERP", "SENT", "E1", 0, null, NOW_OFFSET, "ORIGINAL", 0
			)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> new VoucherDispatchService.VoucherView(
				ID, DAY, ID, "k", " ", "SENT", "E1", 0, null, NOW_OFFSET, "ORIGINAL", 0
			)).isInstanceOf(IllegalArgumentException.class);
		}

		@ParameterizedTest(name = "non-finite failureRate={0} rejected")
		@ValueSource(floats = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY})
		void rejectsNonFiniteCircuitBreakerFailureRates(float badRate) {
			assertThatThrownBy(() -> new VoucherDispatchService.CircuitBreakerStatus("erp", "CLOSED", badRate, 0, 0, 0L))
				.isInstanceOf(IllegalArgumentException.class);
		}

		@ParameterizedTest(name = "CircuitBreaker(state={0}, failed={1}, success={2}, blocked={3}) -> valid={4}")
		@CsvSource({
			"CLOSED, 0, 0, 0, true",
			"OPEN, 4, 0, 2, true",
			"HALF_OPEN, 0, 1, 0, true",
			"BROKEN, 0, 0, 0, false",
			"CLOSED, -1, 0, 0, false",
			"CLOSED, 0, -1, 0, false",
			"CLOSED, 0, 0, -1, false"
		})
		void enforcesCircuitBreakerStateAndCounterBoundaries(
			String state,
			int failedCalls,
			int successfulCalls,
			long notPermittedCalls,
			boolean expectedValid
		) {
			if (expectedValid) {
				var cb = new VoucherDispatchService.CircuitBreakerStatus("erp", state, 0f, failedCalls, successfulCalls, notPermittedCalls);
				assertThat(cb.state()).isEqualTo(state);
			} else {
				assertThatThrownBy(() -> new VoucherDispatchService.CircuitBreakerStatus(
					"erp", state, 0f, failedCalls, successfulCalls, notPermittedCalls
				)).isInstanceOf(IllegalArgumentException.class);
			}
		}

		@ParameterizedTest(name = "RuleSnapshot version={0} -> valid={1}")
		@CsvSource({
			"-1, false",
			"0, false",
			"1, true"
		})
		void enforcesRuleSnapshotPositiveVersionBoundary(int version, boolean expectedValid) {
			if (expectedValid) {
				assertThat(new TenantRuleService.RuleSnapshot(ID, ID, version, NOW, validRuleSpec()).version()).isEqualTo(version);
			} else {
				assertThatThrownBy(() -> new TenantRuleService.RuleSnapshot(ID, ID, version, NOW, validRuleSpec()))
					.isInstanceOf(IllegalArgumentException.class);
			}
		}
	}

	@Nested
	@DisplayName("9. Defensive Copy & Collection Immutability (Code Complete Data-Flow Integrity)")
	class DefensiveCopyImmutability {

		@Test
		void mutatingCallerCollectionsAfterConstructionNeverCorruptsDtoState() {
			// Arrange
			var mutableFeatures = new HashMap<String, Boolean>();
			mutableFeatures.put("dashboard_overview", true);
			var mutableHidden = new ArrayList<>(List.of("dev_beta_analytics"));
			var mutableDetails = new HashMap<String, Object>();
			mutableDetails.put("pendingVoucherCount", 0);
			var lineView = new SettlementReportService.LedgerLineView((short) 1, "DEBIT", "1080", "미수금", 1000L, null);
			var mutableLines = new ArrayList<>(List.of(lineView));
			var entryView = new SettlementReportService.LedgerEntryView(
				ID, ID, DAY, 1, "ORIGINAL", null, 1000L, 1000L, "desc", NOW_OFFSET, mutableLines
			);
			var mutableItems = new ArrayList<>(List.of(entryView));

			var mutableExperiments = new HashMap<String, String>();
			mutableExperiments.put("dashboard_insight_layout", "treatment");
			// Act: construct DTOs then mutate all caller-owned collections
			var caps = new FeatureFlagService.CapabilitiesView("prod", null, "SUPER_ADMIN", mutableFeatures, mutableHidden, "settlebook-api-00008-ab1", mutableExperiments);
			var recon = new ReconciliationService.ReconciliationRunView(ID, DAY, "MATCHED", 0, 0, 0, 0, mutableDetails, NOW_OFFSET);
			var page = new SettlementReportService.KeysetLedgerPage(mutableItems, false, null, null);

			mutableFeatures.put("dashboard_overview", false);
			mutableHidden.clear();
			mutableExperiments.put("dashboard_insight_layout", "control");
			mutableDetails.put("pendingVoucherCount", 99);
			mutableLines.clear();
			mutableItems.clear();

			// Assert: every DTO retains its immutable snapshot
			assertThat(caps.features()).containsEntry("dashboard_overview", true);
			assertThat(caps.releaseFlags()).containsExactly("dev_beta_analytics");
			assertThat(caps.revision()).isEqualTo("settlebook-api-00008-ab1");
			assertThat(caps.experiments()).containsEntry("dashboard_insight_layout", "treatment");
			assertThat(recon.details()).containsEntry("pendingVoucherCount", 0);
			assertThat(entryView.lines()).hasSize(1);
			assertThat(page.items()).hasSize(1);
		}
	}

	@Nested
	@DisplayName("10. Lombok Builder, With, Security Redaction, and UtilityClass Guards")
	class LombokBuilderSecurityAndUtilityGuards {

		@Test
		void redactsSensitiveCredentialsAndSecretsFromToStringOutputs() {
			// Arrange
			var login = new AuthController.LoginRequest("admin@settlebook.dev", "UltraSecretPass!99");
			var authResponse = new AuthController.AuthResponse(
				"eyJ-super-secret-jwt", "Bearer", NOW, ID, ID, "admin@settlebook.dev", "TENANT_ADMIN"
			);
			var authTokens = new AuthService.AuthTokens(
				"eyJ-access-secret", NOW, "opaque-refresh-secret", NOW, ID, ID, "admin@settlebook.dev", "TENANT_ADMIN"
			);
			var userEntity = new UserEntity(ID, ID, "admin@settlebook.dev", "$2a$10$secretBcryptHash", "TENANT_ADMIN", true, NOW, NOW);
			var refreshEntity = new RefreshTokenEntity(ID, ID, ID, ID, "deadbeef-refresh-sha256-hash", NOW, NOW);
			var webhookSecret = new TenantWebhookSecretEntity(ID, ID, "BAEMIN_SIM", "hmac-super-secret-key", true, NOW);
			var createUserReq = new AdminController.CreateUserRequest(ID, "new@settlebook.dev", "SecretAdminPass99", "TENANT_ADMIN");
			var rotateResp = new AdminViews.RotateWebhookSecretResponse(ID, "BAEMIN_SIM", "abcd****ef01", "abcd-raw-secret-never-log-ef01", true, NOW_OFFSET);
			var changePwReq = new AuthController.ChangePasswordRequest("OldSecret!1", "NewSecret!2");
			var disableTotpReq = new AuthController.DisableTotpRequest("CurPass!1", "123456", "ABCD-EFGH");
			var totpSetup = new AuthService.TotpSetupView("JBSWY3DPEHPK3PXP", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP", "Settlebook", "admin@settlebook.dev");
			var totpActivation = new AuthService.TotpActivationView(true, NOW_OFFSET, List.of("ABCD-EFGH"));

			// Act & Assert: no raw secret ever appears in toString()
			assertThat(login.toString())
				.doesNotContain("UltraSecretPass!99")
				.contains("[REDACTED]");
			assertThat(authResponse.toString())
				.doesNotContain("eyJ-super-secret-jwt")
				.contains("[REDACTED]");
			assertThat(authTokens.toString())
				.doesNotContain("eyJ-access-secret")
				.doesNotContain("opaque-refresh-secret")
				.contains("[REDACTED]");
			assertThat(userEntity.toString())
				.doesNotContain("$2a$10$secretBcryptHash")
				.contains("admin@settlebook.dev");
			assertThat(refreshEntity.toString())
				.doesNotContain("deadbeef-refresh-sha256-hash")
				.contains(ID.toString());
			assertThat(webhookSecret.toString())
				.doesNotContain("hmac-super-secret-key")
				.contains("BAEMIN_SIM");
			assertThat(createUserReq.toString())
				.doesNotContain("SecretAdminPass99")
				.contains("[REDACTED]");
			assertThat(rotateResp.toString())
				.doesNotContain("abcd-raw-secret-never-log-ef01")
				.contains("[REDACTED]");
			assertThat(changePwReq.toString())
				.doesNotContain("OldSecret!1")
				.doesNotContain("NewSecret!2")
				.contains("[REDACTED]");
			assertThat(disableTotpReq.toString())
				.doesNotContain("CurPass!1")
				.doesNotContain("123456")
				.doesNotContain("ABCD-EFGH")
				.contains("[REDACTED]");
			assertThat(totpSetup.toString())
				.doesNotContain("JBSWY3DPEHPK3PXP")
				.contains("[REDACTED]");
			assertThat(totpActivation.toString())
				.doesNotContain("ABCD-EFGH")
				.contains("[REDACTED");
		}

		@Test
		void buildersAndWithersPreserveImmutabilityAndNeverBypassCompactConstructorGuards() {
			// Arrange
			SettlementOrderInput baseOrder = SettlementOrderInput.builder()
				.platformCode("BAEMIN_SIM")
				.externalOrderId("ORD-100")
				.orderedAt(NOW)
				.grossAmountKrw(32_000L)
				.deliveryFeeKrw(3_000L)
				.platformCouponKrw(1_000L)
				.hqCouponKrw(0L)
				.storeCouponKrw(0L)
				.sharedPromoCouponKrw(0L)
				.vatExemptKrw(0L)
				.monthToDateSalesKrw(0L)
				.build();

			// Act: valid toBuilder and with mutations
			SettlementOrderInput biggerOrder = baseOrder.toBuilder().grossAmountKrw(50_000L).build();
			SettlementOrderInput exemptOrder = baseOrder.withVatExemptKrw(5_000L);
			SettlementRuleSpec floorRule = validRuleSpec().toBuilder()
				.roundingMode(SettlementRuleSpec.RoundingMode.FLOOR_KRW)
				.build()
				.withBusinessDayCutoffHour(12);
			SettlementRuleSpec.AccountCodeMapping customAccounts = SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
				.withPlatformReceivable("1089");
			SettlementReportService.DailySettlementView daily = SettlementReportService.DailySettlementView.builder()
				.id(ID).storeId(ID).storeCode("CK-1").storeName("강남점").businessDate(DAY).platformCode("BAEMIN_SIM")
				.orderCount(10).cancelledCount(1).grossSalesKrw(100_000L).platformFeeKrw(6_800L)
				.royaltyFeeKrw(3_000L).deliveryFeeKrw(3_000L).couponHqKrw(0L).couponStoreKrw(0L)
				.vatAmountKrw(9_091L).netSettlementKrw(80_000L)
				.build();
			VoucherDispatchService.VoucherView voucher = VoucherDispatchService.VoucherView.builder()
				.id(ID).businessDate(DAY).ledgerEntryId(ID).idempotencyKey("idem-1").erpProvider("ERP_SIM")
				.status("PENDING").attemptCount(0).entryType("ORIGINAL").totalAmountKrw(10_000L)
				.build();
			NormalizedDeliveryCommand cmd = NormalizedDeliveryCommand.builder()
				.platformCode("BAEMIN_SIM").externalEventId("evt-1")
				.eventType(NormalizedDeliveryCommand.EventType.ORDER_COMPLETED)
				.storeCode("CK-1").externalOrderId("ORD-1").orderedAt(NOW)
				.grossAmountKrw(32_000L).deliveryFeeKrw(3_000L).build();

			// Assert: valid outputs & original unchanged
			assertThat(baseOrder.grossAmountKrw()).isEqualTo(32_000L);
			assertThat(biggerOrder.grossAmountKrw()).isEqualTo(50_000L);
			assertThat(exemptOrder.vatExemptKrw()).isEqualTo(5_000L);
			assertThat(floorRule.businessDayCutoffHour()).isEqualTo(12);
			assertThat(floorRule.roundingMode()).isEqualTo(SettlementRuleSpec.RoundingMode.FLOOR_KRW);
			assertThat(customAccounts.platformReceivable()).isEqualTo("1089");
			assertThat(daily.withOrderCount(20).orderCount()).isEqualTo(20);
			assertThat(voucher.withStatus("SENT").status()).isEqualTo("SENT");
			assertThat(cmd.withGrossAmountKrw(40_000L).grossAmountKrw()).isEqualTo(40_000L);

			// Assert: invalid values via builder / with are still blocked by compact-constructor guards
			assertThatThrownBy(() -> baseOrder.withVatExemptKrw(99_999L)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> baseOrder.toBuilder().grossAmountKrw(0L).build()).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> floorRule.withBusinessDayCutoffHour(13)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> customAccounts.withPlatformReceivable(" ")).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> daily.withOrderCount(-1)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> voucher.withStatus("INVALID")).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> NormalizedDeliveryCommand.builder()
				.platformCode(null).externalEventId("evt-1")
				.eventType(NormalizedDeliveryCommand.EventType.ORDER_COMPLETED)
				.storeCode("CK-1").externalOrderId("ORD-1").orderedAt(NOW).build())
				.isInstanceOf(IllegalArgumentException.class);
		}

		@ParameterizedTest(name = "{0} enforces final utility class and blocks reflection instantiation")
		@ValueSource(classes = {WebhookHmacSigner.class, TenantContext.class})
		void utilityClassesAreFinalAndBlockReflectionInstantiation(Class<?> utilityClass) throws Exception {
			// Arrange
			Constructor<?> ctor = utilityClass.getDeclaredConstructor();

			// Act & Assert
			assertThat(Modifier.isFinal(utilityClass.getModifiers())).isTrue();
			assertThat(Modifier.isPrivate(ctor.getModifiers())).isTrue();
			ctor.setAccessible(true);
			assertThatThrownBy(ctor::newInstance)
				.as(utilityClass.getSimpleName() + " must throw UnsupportedOperationException on reflective instantiation")
				.hasCauseInstanceOf(UnsupportedOperationException.class);
		}
	}

	private static Map<String, Object[]> validArgumentsBySchema() {
		SettlementRuleSpec.AccountCodeMapping accounts = SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();
		SettlementRuleSpec.CouponPolicy couponPolicy = new SettlementRuleSpec.CouponPolicy(
			5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY
		);
		SettlementRuleSpec.RoyaltyPolicy royaltyPolicy = new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0
		);
		SettlementRuleSpec ruleSpec = validRuleSpec();
		SettlementOrderInput orderInput = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-1", NOW, 32_000L, 3_000L, 1_000L, 0L, 0L, 0L, 0L, 0L
		);
		SettlementCalculationResult.LedgerLineDraft lineDraft1 = new SettlementCalculationResult.LedgerLineDraft(
			(short) 1, EntrySide.DEBIT, "1080", "미수금", 10_000L, null
		);
		SettlementCalculationResult.LedgerLineDraft lineDraft2 = new SettlementCalculationResult.LedgerLineDraft(
			(short) 2, EntrySide.CREDIT, "4010", "매출", 10_000L, "memo"
		);
		SettlementCalculationResult.LedgerDraft ledgerDraft = new SettlementCalculationResult.LedgerDraft(
			DAY, EntryType.ORIGINAL, 10_000L, 10_000L, "분개", List.of(lineDraft1, lineDraft2)
		);
		SettlementReportService.LedgerLineView lineView = new SettlementReportService.LedgerLineView(
			(short) 1, "DEBIT", "1080", "미수금", 10_000L, null
		);
		SettlementReportService.LedgerEntryView entryView = new SettlementReportService.LedgerEntryView(
			ID, ID, DAY, 1, "ORIGINAL", null, 10_000L, 10_000L, "분개", NOW_OFFSET, List.of(lineView)
		);

		ReconciliationService.ReconciliationRunView reconView = new ReconciliationService.ReconciliationRunView(
			ID, DAY, "MATCHED", 100_000L, 100_000L, 100_000L, 0L, Map.of("pendingVoucherCount", 0), NOW_OFFSET
		);
		ExternalReconciliationEvaluator.ExternalPlatformOrderItem extOrderItem =
			new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-1", 22_000L);
		ExperimentViews.MetricComparisonView metricView =
			new ExperimentViews.MetricComparisonView("erpPostCallsOnSuccess", "외부 POST 호출 수", "8", "1", "-7", true);
		ExperimentViews.ExperimentScenarioReportView scenarioReportView =
			new ExperimentViews.ExperimentScenarioReportView("C2", "CONCURRENCY", "단일 전표 증폭", "문제", "수정", "기대", "make experiment SCENARIO=C2", List.of(metricView));
		ExperimentViews.ArchitecturalLimitView limitView =
			new ExperimentViews.ArchitecturalLimitView("L1", "메모리 경계", "Single-Flight", "한계", "완화");
		ExperimentViews.ReproducibleCommandView cmdView =
			new ExperimentViews.ReproducibleCommandView("CMD_ALL", "전체 실행", "make experiment", "설명");
		ExperimentViews.ScenarioExecutionResultView execResultView =
			new ExperimentViews.ScenarioExecutionResultView("C2", "CONCURRENCY", "단일 전표 증폭", true, 120L, "통과", "make experiment SCENARIO=C2", Map.of("erpPostCallsOnSuccess", 1), List.of("POST 1회"));
		ConcurrencyLabViews.FourAxisScoreView fourAxisScore = new ConcurrencyLabViews.FourAxisScoreView(
			true, 0, "오류 0건", 61L, "61건/초", 55L, 125L, "p95 125ms", "LOW", "규칙 분기 필요"
		);
		ConcurrencyLabViews.ConcurrencyLabVariantResultView concurrencyVariantResult = new ConcurrencyLabViews.ConcurrencyLabVariantResultView(
			"EXP1", "C", "C안", "FOR NO KEY UPDATE", "균형", 165L, fourAxisScore, Map.of("royalty", "3400"), List.of("통과")
		);
		ConcurrencyLabViews.ConcurrencyLabRunRecordView concurrencyRunRecord = new ConcurrencyLabViews.ConcurrencyLabRunRecordView(
			1L, "concurrencylab-exp1-c-1", "EXP1", "C", NOW, 165L, List.of(concurrencyVariantResult)
		);

		AccountingPeriodService.AccountingPeriodEventView periodEventView =
			new AccountingPeriodService.AccountingPeriodEventView(
				ID, "CLOSED", DAY, null, "월말 마감 확정", "admin@settlebook.dev", "SOLO_SELF_APPROVED", NOW_OFFSET
			);
		OrderService.OrderSummaryView orderSummary = new OrderService.OrderSummaryView(
			ID, ID, "CK-1", "강남점", DAY, "BAEMIN_SIM", "ORD-1", "COMPLETED", NOW_OFFSET,
			32_000L, 3_000L, 1_000L, 0L, 0L, 0L, 35_000L
		);
		OrderService.OrderLedgerLineView orderLedgerLine = new OrderService.OrderLedgerLineView(
			(short) 1, "DEBIT", "1080", "미수금", 10_000L, null
		);
		OrderService.OrderLedgerView orderLedger = new OrderService.OrderLedgerView(
			ID, DAY, 1, "ORIGINAL", null, 10_000L, 10_000L, "분개", NOW_OFFSET, List.of(orderLedgerLine)
		);
		OrderService.OrderVoucherView orderVoucher = new OrderService.OrderVoucherView(
			ID, DAY, ID, "idem-1", "ERP_SIM", "SENT", "ERP-1", 1, null, NOW_OFFSET, "ORIGINAL", 10_000L
		);
		SecurityAuditService.SecurityAuditLogView auditLogView = new SecurityAuditService.SecurityAuditLogView(
			ID, ID, "a***@settlebook.dev", "TENANT_ADMIN", "ACCESS_CONTROL", "USER_CREATED",
			"USER", ID.toString(), "SUCCESS", "127.0.0.1", "role=FINANCE_VIEWER", NOW_OFFSET
		);
		SecurityAuditService.SecurityAuditAnomalyView anomalyView = new SecurityAuditService.SecurityAuditAnomalyView(
			"ACCOUNT_LOCKOUT_TRIGGERED", "HIGH", "ALL", 1L, "Account lockout detected"
		);
		AdminViews.TenantExportCountsView exportCounts = new AdminViews.TenantExportCountsView(
			2L, 2L, 1L, 10L, 10L, 10L, 1L, 1L, 5L
		);
		AdminViews.StatutoryRetentionPolicyView retentionPolicy = new AdminViews.StatutoryRetentionPolicyView(
			"COMMERCIAL_ACCOUNTING_BOOKS", "상법 제33조", 10, "PostgreSQL immutable trigger"
		);
		AdminViews.AdminStoreView adminStoreView = new AdminViews.AdminStoreView(
			ID, "CK-1", "강남점", "111-11-11111", "ACTIVE", NOW_OFFSET, NOW_OFFSET
		);
		AdminViews.AdminUserView adminUserView = new AdminViews.AdminUserView(
			ID, "admin@settlebook.dev", "TENANT_ADMIN", true, 0, false, null, false, NOW_OFFSET, NOW_OFFSET, NOW_OFFSET
		);
		AdminViews.TenantExportRuleSummaryView exportRuleSummary = new AdminViews.TenantExportRuleSummaryView(
			ID, 1, NOW_OFFSET, "admin@settlebook.dev", NOW_OFFSET
		);
		AdminViews.ProvisionedWebhookSecretView provisionedSecret = new AdminViews.ProvisionedWebhookSecretView(
			"BAEMIN_SIM", "abcd****ef01", "abcd0000ef01"
		);
		UxAnalyticsViews.UxTelemetryEventInput uxEventInput = new UxAnalyticsViews.UxTelemetryEventInput(
			"sess-1", "/", "PAGE_VIEW", null, null, null, null, null, null, null, "DESKTOP", null
		);
		AcquisitionViews.AcquisitionChannelRowView sampleAcquisitionChannel =
			new AcquisitionViews.AcquisitionChannelRowView("blog", "organic", "launch", "velog.io", 20L, 28L, 8L, 40.0);
		UxAnalyticsViews.AbVariantMetricsView abVariantView = new UxAnalyticsViews.AbVariantMetricsView(
			"control", 20L, 20L, 18L, 40L, 12L, 4L, 4L, 20.0, 90.0, 75.0, 50.0, 25.0, 0L, 0.0, 950L, 65L, 40L
		);
		UxAnalyticsViews.AbStatisticalComparisonView abComparisonView = new UxAnalyticsViews.AbStatisticalComparisonView(
			"control", "treatment", 20.0, 45.0, 25.0, 125.0, 1.71, 0.087, -2.5, 52.5, false, 20,
			50, 0.0, 1.0, false, "NO_SIGNIFICANT_DIFFERENCE"
		);
		UxAnalyticsViews.TrackedElementSummaryView trackedElementView = new UxAnalyticsViews.TrackedElementSummaryView(
			"ab-recon-cta", "ab-insight-banner", 10L, 0L, 4L
		);
		UxAnalyticsViews.RouteEngagementView routeEngagementView = new UxAnalyticsViews.RouteEngagementView(
			"/", 40L, 20L, 50.0, 12L, 0L
		);
		UxAnalyticsViews.UxAbReportView uxAbReportView = new UxAnalyticsViews.UxAbReportView(
			"dashboard_insight_layout", 14, 100L, 20L, NOW,
			List.of(abVariantView), abComparisonView, List.of(trackedElementView), List.of(routeEngagementView)
		);
		UxAnalyticsViews.ExperimentRolloutControlView rolloutControlView = new UxAnalyticsViews.ExperimentRolloutControlView(
			"dashboard_insight_layout", 50, "RUNNING", "DEFAULT_CONFIG", "baseline", "admin@settlebook.dev", NOW, 0L
		);
		UxAnalyticsViews.TenantAbExperimentView tenantExperimentView = new UxAnalyticsViews.TenantAbExperimentView(
			ID, ID, "refund_cta_test", "환불 CTA 개선", "하단 고정 카드가 환불 완료 전환을 높인다",
			"/orders", "order-refund-submit", "control", "treatment", 50, "RUNNING", "TENANT_CUSTOM",
			DAY, Map.of("ctaLabel", "기존 환불"), Map.of("ctaLabel", "빠른 환불"),
			"admin@settlebook.dev", "admin@settlebook.dev", NOW, NOW, 0L
		);
		UxAnalyticsViews.TenantExperimentReportEntryView tenantExperimentReportEntryView =
			new UxAnalyticsViews.TenantExperimentReportEntryView(tenantExperimentView, rolloutControlView, uxAbReportView);

		Map<String, Object[]> args = new LinkedHashMap<>();
		args.put("AbStatisticalComparisonView", new Object[]{"control", "treatment", 20.0, 45.0, 25.0, 125.0, 1.71, 0.087, -2.5, 52.5, false, 20, 50, 0.0, 1.0, false, "NO_SIGNIFICANT_DIFFERENCE"});
		args.put("AbVariantMetricsView", new Object[]{"control", 20L, 20L, 18L, 40L, 12L, 4L, 4L, 20.0, 90.0, 75.0, 50.0, 25.0, 0L, 0.0, 950L, 65L, 40L});
		args.put("AccountCodeMapping", new Object[]{"1080", "4010", "4020", "2550", "2510", "8310", "8320", "2520", "8331", "8332"});
		args.put("AccountSecurityProfileView", new Object[]{ID, ID, "admin@settlebook.dev", "TENANT_ADMIN", false, null, NOW_OFFSET, 10L, false, 1});
		args.put("AccountingPeriodEventView", new Object[]{ID, "CLOSED", DAY, null, "월말 마감 확정", "admin@settlebook.dev", "SOLO_SELF_APPROVED", NOW_OFFSET});
		args.put("AccountingPeriodStatusView", new Object[]{DAY, true, "SOLO_SELF_APPROVED", List.of(periodEventView)});
		args.put("AcquisitionChannelRowView", new Object[]{"blog", "organic", "launch", "velog.io", 20L, 28L, 8L, 40.0});
		args.put("AcquisitionFunnelSummaryView", new Object[]{14, 28L, 20L, 8L, 40.0, NOW, List.of(sampleAcquisitionChannel)});
		args.put("ActiveSessionView", new Object[]{ID, NOW_OFFSET, NOW_OFFSET, "127.0.0.1", "Mozilla/5.0", true});
		args.put("AdminStoreView", new Object[]{ID, "CK-1", "강남점", "111-11-11111", "ACTIVE", NOW_OFFSET, NOW_OFFSET});
		args.put("AdminUserView", new Object[]{ID, "admin@settlebook.dev", "TENANT_ADMIN", true, 0, false, null, false, NOW_OFFSET, NOW_OFFSET, NOW_OFFSET});
		args.put("AnalyticsTenantScopeView", new Object[]{ID, "CHICKEN_KING", "치킨킹", "ACTIVE"});
		args.put("ArchitecturalLimitView", new Object[]{"L1", "메모리 경계", "Single-Flight", "한계", "완화"});
		args.put("AuthResponse", new Object[]{"token", "Bearer", NOW, ID, ID, "admin@settlebook.dev", "TENANT_ADMIN"});
		args.put("CapabilitiesView", new Object[]{"prod", ID.toString(), "TENANT_ADMIN", Map.of("dashboard_overview", true), List.of("dev_beta_analytics"), "settlebook-api-00008-ab1", Map.of("dashboard_insight_layout", "treatment")});
		args.put("ChangePasswordRequest", new Object[]{"OldPass!2026", "NewPass!2027"});
		args.put("CircuitBreakerStatus", new Object[]{"erp", "CLOSED", 0.0f, 0, 5, 0L});
		args.put("CloseAccountingPeriodRequest", new Object[]{null, DAY, "월말 마감 확정"});
		args.put("ConcurrencyLabHistoryPageView", new Object[]{List.of(concurrencyRunRecord), true, 1L, 3});
		args.put("ConcurrencyLabRunRecordView", new Object[]{1L, "concurrencylab-exp1-c-1", "EXP1", "C", NOW, 165L, List.of(concurrencyVariantResult)});
		args.put("ConcurrencyLabVariantResultView", new Object[]{"EXP1", "C", "C안", "FOR NO KEY UPDATE", "균형", 165L, fourAxisScore, Map.of("royalty", "3400"), List.of("통과")});
		args.put("CouponPolicy", new Object[]{5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY});
		args.put("CreateManualAdjustmentRequest", new Object[]{null, ID, DAY, "1080", "미수금", "4010", "매출", 15_000L, "정산 차액 수동 보정", "adj-20261217-01", null});
		args.put("CreatePartialRefundRequest", new Object[]{null, DAY, 5_000L, "메뉴 일부 품절 환불", "pref-20261217-01"});
		args.put("CreateRuleVersionRequest", new Object[]{null, NOW, SettlementApiModels.SettlementRuleSpecDto.fromDomain(ruleSpec)});
		args.put("CreateStoreRequest", new Object[]{null, "CK-SEONGSU", "성수직영점", "123-45-67890"});
		args.put("CreateTenantExperimentRequest", new Object[]{"refund_cta_test", "환불 CTA 개선", "하단 고정 카드가 환불 완료 전환을 높인다", "/orders", "order-refund-submit", "control", "treatment", 50, DAY, Map.of("ctaLabel", "기존 환불"), Map.of("ctaLabel", "빠른 환불")});
		args.put("CreateUserRequest", new Object[]{null, "ops@settlebook.dev", "InitPass2026", "FINANCE_VIEWER"});
		args.put("DailyBatchGenerationResult", new Object[]{DAY, 1, 2, List.of(ID)});
		args.put("DailySettlementView", new Object[]{ID, ID, "CK-1", "강남점", DAY, "BAEMIN_SIM", 10, 1, 100_000L, 6_800L, 3_000L, 3_000L, 0L, 0L, 9_091L, 80_000L});
		args.put("DisableTotpRequest", new Object[]{"CurPass!2026", "123456", null});
		args.put("DispatchOutcome", new Object[]{ID, "SENT", "ERP-1", null});
		args.put("ExperimentExecutionView", new Object[]{"ALL", NOW, 250L, true, List.of(execResultView)});
		args.put("ExperimentLifecycleRequest", new Object[]{50, "실험 재개"});
		args.put("ExperimentReportView", new Object[]{"2026-12-17", List.of(scenarioReportView), List.of(limitView), List.of(cmdView)});
		args.put("ExperimentScenarioReportView", new Object[]{"C2", "CONCURRENCY", "단일 전표 증폭", "문제", "수정", "기대", "make experiment SCENARIO=C2", List.of(metricView)});
		args.put("ExternalGroundTruthReport", new Object[]{DAY, "MATCHED", false, List.of("MATCHED"), reconView, 1, 1, 1, 1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()});
		args.put("ExternalPlatformOrderItem", new Object[]{"BAEMIN_SIM", "ORD-1", 22_000L});
		args.put("ExternalReconciliationDiffView", new Object[]{ID, DAY, "MATCHED", false, List.of("MATCHED"), ID, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, Map.of("truncated", false), "admin@settlebook.dev", NOW_OFFSET});
		args.put("FourAxisScoreView", new Object[]{true, 0, "오류 0건", 61L, "61건/초", 55L, 125L, "p95 125ms", "LOW", "규칙 분기 필요"});
		args.put("GenerateDailyBatchRequest", new Object[]{null, DAY});
		args.put("IngestUxTelemetryRequest", new Object[]{List.of(uxEventInput)});
		args.put("IngestUxTelemetryResponse", new Object[]{1, "dashboard_insight_layout", "control"});
		args.put("IngestionOutcome", new Object[]{"PROCESSED", ID, "BAEMIN_SIM", "evt-1", DAY, ID, ID});
		args.put("KeysetLedgerPage", new Object[]{List.of(entryView), true, DAY, ID});
		args.put("LedgerDraft", new Object[]{DAY, EntryType.ORIGINAL, 10_000L, 10_000L, "분개", List.of(lineDraft1, lineDraft2)});
		args.put("LedgerEntryView", new Object[]{ID, ID, DAY, 1, "ORIGINAL", null, 10_000L, 10_000L, "분개", NOW_OFFSET, List.of(lineView)});
		args.put("LedgerLineDraft", new Object[]{(short) 1, EntrySide.DEBIT, "1080", "미수금", 10_000L, null});
		args.put("LedgerLineView", new Object[]{(short) 1, "DEBIT", "1080", "미수금", 10_000L, null});
		args.put("LoginRequest", new Object[]{"admin@settlebook.dev", "Settlebook!2026", null, null});
		args.put("LogoutAllSessionsResponse", new Object[]{2});
		args.put("ManualAdjustmentResultView", new Object[]{ID, ID, ID, DAY, 15_000L, "SOLO_SELF_APPROVED", false, "[ADJUSTMENT|SOLO_SELF_APPROVED|admin@settlebook.dev] 보정", NOW_OFFSET});
		args.put("MetricComparisonView", new Object[]{"erpPostCallsOnSuccess", "외부 POST 호출 수", "8", "1", "-7", true});
		args.put("OffboardTenantRequest", new Object[]{null, "OFFBOARD-CHICKEN_KING", true, "계약 종료"});
		args.put("OnboardTenantRequest", new Object[]{"NEW_BRAND", "신규 브랜드 본사", "owner@newbrand.co.kr", "StrongPass!2026", "NB-001", "신규 1호점", "123-45-67890"});
		args.put("OnboardTenantResponse", new Object[]{ID, "NEW_BRAND", "신규 브랜드 본사", "ACTIVE", ID, "owner@newbrand.co.kr", ID, 1, "asia-northeast3", List.of(provisionedSecret), NOW_OFFSET});
		args.put("OpsStatusView", new Object[]{"settlebook-api-00012-abc", 2L, 2L, 3L, 0L, 0L, 0L, 0L, 0L, DAY, NOW_OFFSET});
		args.put("OrderDetailView", new Object[]{orderSummary, 5_000L, 30_000L, List.of(orderLedger), List.of(orderVoucher)});
		args.put("OrderLedgerLineView", new Object[]{(short) 1, "DEBIT", "1080", "미수금", 10_000L, null});
		args.put("OrderLedgerView", new Object[]{ID, DAY, 1, "ORIGINAL", null, 10_000L, 10_000L, "분개", NOW_OFFSET, List.of(orderLedgerLine)});
		args.put("OrderSummaryView", new Object[]{ID, ID, "CK-1", "강남점", DAY, "BAEMIN_SIM", "ORD-1", "COMPLETED", NOW_OFFSET, 32_000L, 3_000L, 1_000L, 0L, 0L, 0L, 35_000L});
		args.put("OrderVoucherView", new Object[]{ID, DAY, ID, "idem-1", "ERP_SIM", "SENT", "ERP-1", 1, null, NOW_OFFSET, "ORIGINAL", 10_000L});
		args.put("PartialRefundResultView", new Object[]{ID, ID, ID, DAY, 5_000L, 30_000L, "PARTIALLY_CANCELLED", false, "[PARTIAL_REFUND|ORD-1|admin@settlebook.dev] 환불", NOW_OFFSET});
		args.put("PreviewSettlementRequest", new Object[]{null, null, null, SettlementApiModels.SettlementOrderInputDto.fromDomain(orderInput)});
		args.put("ProvisionedWebhookSecretView", new Object[]{"BAEMIN_SIM", "abcd****ef01", "abcd0000ef01"});
		args.put("PublicTenantPortalView", new Object[]{"CHICKEN_KING", "치킨킹", "indigo", "치킨킹 정산 포털", "설명", true});
		args.put("ReconciliationRunView", new Object[]{ID, DAY, "MATCHED", 100_000L, 100_000L, 100_000L, 0L, Map.of("pendingVoucherCount", 0), NOW_OFFSET});
		args.put("RecordAuditInspectionRequest", new Object[]{null, "2026-12", "월간 접속기록 이상 없음 확인"});
		args.put("RecordPublicAcquisitionRequest", new Object[]{"CHICKEN_KING", "vis-1234", "/tenants/chicken-king", "blog", "organic", "launch", "cta-top", null, "velog.io", "DESKTOP"});
		args.put("RecordPublicAcquisitionResponse", new Object[]{true, "vis-1234", "blog", "organic"});
		args.put("ReopenAccountingPeriodRequest", new Object[]{null, null, "오류 수정 위해 임시 해제", null});
		args.put("ReproducibleCommandView", new Object[]{"CMD_ALL", "전체 실행", "make experiment", "설명"});
		args.put("RetentionPurgeSummary", new Object[]{5, 12, 8, List.of(), List.of(), NOW});
		args.put("RotateWebhookSecretRequest", new Object[]{null, "BAEMIN_SIM"});
		args.put("RotateWebhookSecretResponse", new Object[]{ID, "BAEMIN_SIM", "abcd****ef01", "abcd0000ef01", true, NOW_OFFSET});
		args.put("RouteEngagementView", new Object[]{"/", 40L, 20L, 50.0, 12L, 0L});
		args.put("RoyaltyPolicy", new Object[]{SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0});
		args.put("RoyaltyTier", new Object[]{10_000_000L, 250});
		args.put("RuleSnapshot", new Object[]{ID, ID, 1, NOW, ruleSpec});
		args.put("RunCacheBenchmarkRequest", new Object[]{CachingLabViews.SCENARIO_STAMPEDE, 20, null});
		args.put("RunConcurrencyLabRequest", new Object[]{"EXP1", "COMPARE_ALL"});
		CachingLabViews.NamespaceStatsView sampleNamespaceStats = new CachingLabViews.NamespaceStatsView(
			"rule_version_snapshot", 2L, 10L, 1L, 90.9d, 90.9d, 11L, 90.0d, 0L, 0L, 0L, 1L, 19L, 300L, 2_000L,
			true, "LOW_VOLUME", "최근 5분 요청 11건(최소 50건 미만) — 오경보 억제"
		);
		CachingLabViews.InvalidationSignalView sampleInvalidation = new CachingLabViews.InvalidationSignalView(
			"v1", "rule_version_snapshot", "sb:v1:rule_version_snapshot:" + ID + ":versions-top100",
			1L, "api-1", "after-commit", 0, NOW_OFFSET
		);
		CachingLabViews.CdnPurgeView sampleCdnPurge = new CachingLabViews.CdnPurgeView(
			List.of("tenant-portal-chicken-king"), "tenant_ui_profile_updated", "tier0-audit-recorder", 0, NOW_OFFSET
		);
		CachingLabViews.DatabaseBufferStatsView sampleBufferStats = new CachingLabViews.DatabaseBufferStatsView(
			10_000L, 50L, 99.5d, 4
		);
		CachingLabViews.ControlPlaneMetricsView sampleControlPlane = new CachingLabViews.ControlPlaneMetricsView(
			"SINGLE_TIER_LOCAL_CAFFEINE", 8.5d, 4L, 47L, 16.0d, 25, 0.0d, 0L, 1_200L, 65_536L, 33_554_432L, 524_288
		);
		args.put("NamespaceStatsView", new Object[]{
			"rule_version_snapshot", 2L, 10L, 1L, 90.9d, 90.9d, 11L, 90.0d, 0L, 0L, 0L, 1L, 19L, 300L, 2_000L,
			true, "LOW_VOLUME", "최근 5분 요청 11건(최소 50건 미만) — 오경보 억제"
		});
		args.put("InvalidationSignalView", new Object[]{"v1", "rule_version_snapshot", "sb:v1:rule_version_snapshot:" + ID + ":versions-top100", 1L, "api-1", "after-commit", 0, NOW_OFFSET});
		args.put("CdnPurgeView", new Object[]{List.of("tenant-portal-chicken-king"), "tenant_ui_profile_updated", "tier0-audit-recorder", 0, NOW_OFFSET});
		args.put("DatabaseBufferStatsView", new Object[]{10_000L, 50L, 99.5d, 4});
		args.put("ControlPlaneMetricsView", new Object[]{
			"SINGLE_TIER_LOCAL_CAFFEINE", 8.5d, 4L, 47L, 16.0d, 25, 0.0d, 0L, 1_200L, 65_536L, 33_554_432L, 524_288
		});
		args.put("CachingTelemetryView", new Object[]{"api-1", "none", false, true, 1_000L, "L4a 0.1~2ms", 2_000L, 1L, 1L, 4L, sampleControlPlane, List.of(sampleNamespaceStats), List.of(sampleInvalidation), List.of(sampleCdnPurge), sampleBufferStats, NOW_OFFSET});
		args.put("CacheBenchmarkResultView", new Object[]{CachingLabViews.SCENARIO_STAMPEDE, 20, 20, 1, 19, 0, 1, 0, 0, 0.4d, 2.1d, 4.9d, 6.2d, true, "PASS", NOW_OFFSET});
		args.put("RunExperimentRequest", new Object[]{"ALL"});
		args.put("RunReconciliationRequest", new Object[]{null, DAY});
		args.put("ScenarioExecutionResultView", new Object[]{"C2", "CONCURRENCY", "단일 전표 증폭", true, 120L, "통과", "make experiment SCENARIO=C2", Map.of("erpPostCallsOnSuccess", 1), List.of("POST 1회")});
		args.put("SecurityAuditAnomalyView", new Object[]{"ACCOUNT_LOCKOUT_TRIGGERED", "HIGH", "ALL", 1L, "Account lockout detected"});
		args.put("SecurityAuditLogView", new Object[]{ID, ID, "a***@settlebook.dev", "TENANT_ADMIN", "ACCESS_CONTROL", "USER_CREATED", "USER", ID.toString(), "SUCCESS", "127.0.0.1", "role=FINANCE_VIEWER", NOW_OFFSET});
		args.put("SecurityAuditSummaryView", new Object[]{DAY, DAY, 10L, 2L, 1L, 0L, 0L, 1L, 2L, 0L, NOW_OFFSET, List.of(anomalyView)});
		args.put("SettlementCalculationResult", new Object[]{DAY, 1, 32_000L, 3_000L, 1_000L, 0L, 0L, 26_364L, 2_636L, 0L, 2_176L, 960L, 31_000L, 27_864L, ledgerDraft});
		args.put("SettlementOrderInput", new Object[]{"BAEMIN_SIM", "ORD-1", NOW, 32_000L, 3_000L, 1_000L, 0L, 0L, 0L, 0L, 0L});
		args.put("SettlementRuleSpec", new Object[]{4, Map.of("BAEMIN_SIM", 680), false, couponPolicy, royaltyPolicy, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, accounts});
		args.put("StatutoryRetentionPolicyView", new Object[]{"COMMERCIAL_ACCOUNTING_BOOKS", "상법 제33조", 10, "PostgreSQL immutable trigger"});
		args.put("StoreView", new Object[]{ID, "CK-1", "강남점", "111-11-11111", "ACTIVE"});
		args.put("TenantAbExperimentView", new Object[]{ID, ID, "refund_cta_test", "환불 CTA 개선", "하단 고정 카드가 환불 완료 전환을 높인다", "/orders", "order-refund-submit", "control", "treatment", 50, "RUNNING", "TENANT_CUSTOM", DAY, Map.of("ctaLabel", "기존 환불"), Map.of("ctaLabel", "빠른 환불"), "admin@settlebook.dev", "admin@settlebook.dev", NOW, NOW, 0L});
		args.put("TenantComplianceExportView", new Object[]{"1.0", NOW_OFFSET, "asia-northeast3", ID, "CHICKEN_KING", "치킨킹", "ACTIVE", exportCounts, List.of(retentionPolicy), List.of(adminStoreView), List.of(adminUserView), List.of(exportRuleSummary), List.of(auditLogView)});
		args.put("TenantExperimentReportEntryView", new Object[]{tenantExperimentView, rolloutControlView, uxAbReportView});
		args.put("TenantExportCountsView", new Object[]{2L, 2L, 1L, 10L, 10L, 10L, 1L, 1L, 5L});
		args.put("TenantExportRuleSummaryView", new Object[]{ID, 1, NOW_OFFSET, "admin@settlebook.dev", NOW_OFFSET});
		args.put("TenantOffboardingReceiptView", new Object[]{ID, "CHICKEN_KING", "ARCHIVED", NOW_OFFSET, 2, true, 1, 1, List.of(retentionPolicy)});
		args.put("TenantUiProfileView", new Object[]{ID, "CHICKEN_KING", "치킨킹", "emerald", "치킨킹 정산 포털", "설명", "/", Map.of("dashboard_overview", true), "TENANT_DB_PROFILE", "admin@settlebook.dev", NOW, 1L});
		args.put("TenantUsageMeterView", new Object[]{ID, "CHICKEN_KING", "2026-12", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "asia-northeast3", 2L, 2L, 10L, 1L, 11L, 10L, 1L, 0L, 5L, 20L, 300_000L, NOW_OFFSET});
		args.put("TenantUxReportBundleView", new Object[]{ID, "CHICKEN_KING", "치킨킹", 14, NOW, List.of(tenantExperimentReportEntryView)});
		args.put("TotpActivationView", new Object[]{true, NOW_OFFSET, List.of("ABCD-EFGH")});
		args.put("TotpSetupView", new Object[]{"JBSWY3DPEHPK3PXP", "otpauth://totp/Settlebook:a@b.c?secret=JBSWY3DPEHPK3PXP", "Settlebook", "a@b.c"});
		args.put("TrackedElementSummaryView", new Object[]{"ab-recon-cta", "ab-insight-banner", 10L, 0L, 4L});
		args.put("ExperimentRolloutControlView", new Object[]{"dashboard_insight_layout", 50, "RUNNING", "DEFAULT_CONFIG", "baseline", "admin@settlebook.dev", NOW, 0L});
		args.put("UpdateExperimentRolloutRequest", new Object[]{"SET_ROLLOUT", 50, "canary-50"});
		args.put("UpdateTenantExperimentRequest", new Object[]{"환불 CTA 개선 v2", "가설 수정", "/orders", "order-refund-submit", DAY, Map.of("ctaLabel", "기존 환불"), Map.of("ctaLabel", "즉시 환불")});
		args.put("UpdateTenantUiProfileRequest", new Object[]{null, "치킨킹", "emerald", "치킨킹 정산 포털", "설명", "/", Map.of("dashboard_overview", true)});
		args.put("UpdateStoreRequest", new Object[]{null, "성수직영점", "123-45-67890", "ACTIVE"});
		args.put("UpdateUserRequest", new Object[]{null, "FINANCE_VIEWER", true});
		args.put("UxAbReportView", new Object[]{"dashboard_insight_layout", 14, 100L, 20L, NOW, List.of(abVariantView), abComparisonView, List.of(trackedElementView), List.of(routeEngagementView)});
		args.put("UxTelemetryEventInput", new Object[]{"sess-1", "/", "PAGE_VIEW", null, null, null, null, null, null, null, "DESKTOP", null});
		args.put("VerifyExternalReconciliationRequest", new Object[]{null, DAY, List.of(extOrderItem), null});
		args.put("VerifyTotpRequest", new Object[]{"123456"});
		args.put("VoucherView", new Object[]{ID, DAY, ID, "idem-1", "ERP_SIM", "SENT", "ERP-1", 1, null, NOW_OFFSET, "ORIGINAL", 10_000L});
		args.put("WebhookSecretSummaryView", new Object[]{ID, "BAEMIN_SIM", "dev-****cret", true, NOW_OFFSET, null});
		return args;
	}

	private static SettlementRuleSpec validRuleSpec() {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static boolean isNullable(RecordComponent component) {
		return component.isAnnotationPresent(Nullable.class)
			|| component.getAnnotatedType().isAnnotationPresent(Nullable.class);
	}

	private static boolean allowsNull(JsonNode propertySchema) {
		JsonNode typeNode = propertySchema.get("type");
		if (typeNode != null && typeNode.isArray()) {
			for (JsonNode item : typeNode) {
				if ("null".equals(item.asString())) {
					return true;
				}
			}
		}
		JsonNode anyOf = propertySchema.get("anyOf");
		if (anyOf != null && anyOf.isArray()) {
			for (JsonNode item : anyOf) {
				if ("null".equals(item.path("type").asString())) {
					return true;
				}
			}
		}
		return false;
	}

	private static Path resolveContractPath() {
		Path fromSubmodule = Path.of("../..", "contracts/openapi/settlebook-v1.openapi.json").normalize();
		if (Files.exists(fromSubmodule)) {
			return fromSubmodule;
		}
		Path fromBackend = Path.of("..", "contracts/openapi/settlebook-v1.openapi.json").normalize();
		if (Files.exists(fromBackend)) {
			return fromBackend;
		}
		return Path.of("contracts/openapi/settlebook-v1.openapi.json").normalize();
	}
}
