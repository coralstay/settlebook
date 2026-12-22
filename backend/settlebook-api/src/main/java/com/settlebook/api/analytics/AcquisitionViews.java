// ---
// title: settlebook-api/analytics/AcquisitionViews
// description: '공개 테넌트 진입 포털·유입 경로 매개변수(UTM) 수집·익명->로그인 유입 퍼널 집계 불변 DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 비인증 공개 테넌트 진입 페이지(/tenants/[tenantCode])와 유입 채널별 로그인 전환 퍼널 리포트가
//   OpenAPI 3.1 단일 계약으로 엄격히 검증된 불변 요청·응답 레코드를 교환해야 한다.
// [동작] PublicTenantPortalView, RecordPublicAcquisitionRequest/Response, AcquisitionChannelRowView,
//   AcquisitionFunnelSummaryView 5종 레코드와 ContractGuards 길이·허용값 가드절을 정의한다.
// [확인] DtoContractGuardTest, OpenApiContractSnapshotTest 및 AcquisitionAttributionIntegrationTest로 검증한다.
// [한계] 공개 API 응답에는 내부 테넌트 UUID·이메일·비밀키 등 민감 식별자를 절대 포함하지 않는다.

package com.settlebook.api.analytics;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

public final class AcquisitionViews {

	public static final Set<String> ALLOWED_ACCENT_TOKENS = Set.of("indigo", "emerald", "sky", "amber", "rose");
	private static final Pattern SAFE_TENANT_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$");
	private static final Pattern SAFE_VISITOR_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{4,64}$");

	private AcquisitionViews() {
	}

	public record PublicTenantPortalView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String brandAccentToken,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingHeadline,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String landingSubheadline,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active
	) {
		public PublicTenantPortalView {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireMaxLength(tenantCode, 64, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requireMaxLength(tenantName, 200, "tenantName");
			ContractGuards.requireAllowed(brandAccentToken, ALLOWED_ACCENT_TOKENS, "brandAccentToken");
			ContractGuards.requireNonBlank(landingHeadline, "landingHeadline");
			ContractGuards.requireNonBlank(landingSubheadline, "landingSubheadline");
		}
	}

	public record RecordPublicAcquisitionRequest(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String anonymousVisitorId,
		@Nullable @Schema(nullable = true) String landingRoute,
		@Nullable @Schema(nullable = true) String utmSource,
		@Nullable @Schema(nullable = true) String utmMedium,
		@Nullable @Schema(nullable = true) String utmCampaign,
		@Nullable @Schema(nullable = true) String utmContent,
		@Nullable @Schema(nullable = true) String utmTerm,
		@Nullable @Schema(nullable = true) String referrerHost,
		@Nullable @Schema(nullable = true) String viewportBucket
	) {
		public RecordPublicAcquisitionRequest {
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			String trimmedTenantCode = tenantCode.trim();
			if (!SAFE_TENANT_CODE_PATTERN.matcher(trimmedTenantCode).matches()) {
				throw new IllegalArgumentException("tenantCode must match ^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$");
			}
			ContractGuards.requireNonBlank(anonymousVisitorId, "anonymousVisitorId");
			String trimmedVisitorId = anonymousVisitorId.trim();
			if (!SAFE_VISITOR_ID_PATTERN.matcher(trimmedVisitorId).matches()) {
				throw new IllegalArgumentException("anonymousVisitorId must match ^[A-Za-z0-9._-]{4,64}$");
			}
			if (landingRoute != null && landingRoute.length() > 160) {
				throw new IllegalArgumentException("landingRoute length must be <= 160");
			}
			if (utmSource != null && utmSource.length() > 64) {
				throw new IllegalArgumentException("utmSource length must be <= 64");
			}
			if (utmMedium != null && utmMedium.length() > 64) {
				throw new IllegalArgumentException("utmMedium length must be <= 64");
			}
			if (utmCampaign != null && utmCampaign.length() > 96) {
				throw new IllegalArgumentException("utmCampaign length must be <= 96");
			}
			if (utmContent != null && utmContent.length() > 96) {
				throw new IllegalArgumentException("utmContent length must be <= 96");
			}
			if (utmTerm != null && utmTerm.length() > 96) {
				throw new IllegalArgumentException("utmTerm length must be <= 96");
			}
			if (referrerHost != null && referrerHost.length() > 120) {
				throw new IllegalArgumentException("referrerHost length must be <= 120");
			}
			if (viewportBucket != null && !viewportBucket.isBlank()) {
				ContractGuards.requireAllowed(viewportBucket, UxAnalyticsViews.ALLOWED_VIEWPORTS, "viewportBucket");
			}
		}
	}

	public record RecordPublicAcquisitionResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean accepted,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String anonymousVisitorId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String normalizedSource,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String normalizedMedium
	) {
		public RecordPublicAcquisitionResponse {
			ContractGuards.requireNonBlank(anonymousVisitorId, "anonymousVisitorId");
			ContractGuards.requireNonBlank(normalizedSource, "normalizedSource");
			ContractGuards.requireNonBlank(normalizedMedium, "normalizedMedium");
		}
	}

	public record AcquisitionChannelRowView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String utmSource,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String utmMedium,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String utmCampaign,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String referrerHost,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long uniqueVisitors,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalTouches,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long convertedUsers,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double loginConversionRatePct
	) {
		public AcquisitionChannelRowView {
			ContractGuards.requireNonBlank(utmSource, "utmSource");
			ContractGuards.requireNonBlank(utmMedium, "utmMedium");
			ContractGuards.requireNonBlank(utmCampaign, "utmCampaign");
			ContractGuards.requireNonBlank(referrerHost, "referrerHost");
			ContractGuards.requireNonNegative(uniqueVisitors, "uniqueVisitors");
			ContractGuards.requireNonNegative(totalTouches, "totalTouches");
			ContractGuards.requireNonNegative(convertedUsers, "convertedUsers");
		}
	}

	public record AcquisitionFunnelSummaryView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int windowDays,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalTouches,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long uniqueVisitors,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long stitchedUsers,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double overallLoginConversionRatePct,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant generatedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AcquisitionChannelRowView> channels
	) {
		public AcquisitionFunnelSummaryView {
			ContractGuards.requirePositive(windowDays, "windowDays");
			ContractGuards.requireNonNegative(totalTouches, "totalTouches");
			ContractGuards.requireNonNegative(uniqueVisitors, "uniqueVisitors");
			ContractGuards.requireNonNegative(stitchedUsers, "stitchedUsers");
			ContractGuards.requireBusinessTimestampWindow(generatedAt, "generatedAt");
			channels = ContractGuards.immutableList(channels, "channels");
		}
	}
}
