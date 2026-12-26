// ---
// title: settlebook-api/analytics/application/AcquisitionService
// description: '공개 테넌트 진입 포털 조회, 개인정보 차단 유입(UTM·Referrer) 기록, 익명->로그인 신원 연결 및 유입 퍼널 집계 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-26'
// ---
// [왜] 비인증 공개 방문자의 UTM·Referrer 유입과 로그인 시점 신원 연결(Identity Stitching)을 안전하게 정규화하고
//   테넌트 행 수준 보안(RLS) 안에서 격리 저장·집계해야 B2B·B2C 공용 유입 퍼널 분석이 가능하다.
// [동작] tenantCode로 활성 테넌트를 조회해 공개 포털 메타데이터를 반환하고, 공개 유입 요청의 이메일·제어문자·
//   쿼리스트링을 제거한 뒤 acquisition_touches에 저장한다. 로그인 도메인 이벤트 수신 시 자문 락 아래 멱등하게
//   visitor_identity_links를 기록하고, 유입 퍼널 조회 시 최초 유입 기준 전환율을 산출한다.
// [확인] AcquisitionAttributionIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 존재하지 않거나 비활성 테넌트 코드에 대한 공개 유입 POST는 테넌트 열거를 막기 위해 accepted=false로 흡수한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.analytics.infra.AcquisitionRepository;
import com.settlebook.api.analytics.infra.persistence.AcquisitionTouchEntity;
import com.settlebook.api.analytics.infra.persistence.VisitorIdentityLinkEntity;
import com.settlebook.api.feature.domain.TenantUiProfileLookup;
import com.settlebook.api.kernel.event.UserAuthenticatedEvent;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AcquisitionService {

	private static final Pattern SAFE_UTM_TOKEN_PATTERN = Pattern.compile("[^A-Za-z0-9._-]");
	private static final Pattern SAFE_HOST_PATTERN = Pattern.compile("^[a-z0-9](?:[a-z0-9.-]{0,118}[a-z0-9])?$");
	private static final Pattern IPV4_PATTERN = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");

	private final AcquisitionRepository acquisitionRepository;
	private final TenantDirectoryLookup tenantDirectoryLookup;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<TenantUiProfileLookup> tenantUiProfileLookupProvider;
	private final Clock clock;

	public AcquisitionViews.PublicTenantPortalView resolvePublicTenantPortal(String rawTenantCode) {
		String exactUpperCode = normalizeExactTenantCode(rawTenantCode);
		TenantDirectoryLookup.TenantSummary activeTenant = findActiveTenantByCodeFlexible(exactUpperCode)
			.orElseThrow(() -> new NoSuchElementException("Active tenant not found for code: " + exactUpperCode));
		TenantUiProfileLookup uiProfileLookup = tenantUiProfileLookupProvider.getIfAvailable(() -> TenantUiProfileLookup.NONE);
		Optional<TenantUiProfileLookup.TenantUiProfileSnapshot> configuredProfile =
			uiProfileLookup.findUiProfileForTenant(activeTenant.id());
		if (configuredProfile.isPresent()) {
			TenantUiProfileLookup.TenantUiProfileSnapshot profile = configuredProfile.get();
			return new AcquisitionViews.PublicTenantPortalView(
				activeTenant.code(),
				profile.displayName(),
				profile.brandAccentToken(),
				profile.landingHeadline(),
				profile.landingSubheadline(),
				true
			);
		}
		return new AcquisitionViews.PublicTenantPortalView(
			activeTenant.code(),
			activeTenant.name(),
			"indigo",
			activeTenant.name() + " 정산 · 운영 포털",
			"실시간 배달 정산, 복식부기 원장, 3자 대사 및 UX 실험 콘솔로 안전하게 진입합니다.",
			true
		);
	}

	public AcquisitionViews.RecordPublicAcquisitionResponse recordPublicAcquisition(
		AcquisitionViews.RecordPublicAcquisitionRequest acquisitionRequest
	) {
		String exactUpperCode = normalizeExactTenantCode(acquisitionRequest.tenantCode());
		String sanitizedVisitorId = acquisitionRequest.anonymousVisitorId().trim();
		String normalizedSource = sanitizeRequiredUtmToken(acquisitionRequest.utmSource(), "direct", 64);
		String normalizedMedium = sanitizeRequiredUtmToken(acquisitionRequest.utmMedium(), "none", 64);
		String normalizedCampaign = sanitizeOptionalUtmToken(acquisitionRequest.utmCampaign(), 96);
		String normalizedContent = sanitizeOptionalUtmToken(acquisitionRequest.utmContent(), 96);
		String normalizedTerm = sanitizeOptionalUtmToken(acquisitionRequest.utmTerm(), 96);
		String sanitizedReferrerHost = sanitizeReferrerHost(acquisitionRequest.referrerHost());
		Optional<TenantDirectoryLookup.TenantSummary> activeTenant = findActiveTenantByCodeFlexible(exactUpperCode);
		String resolvedCodeForRoute = activeTenant.map(TenantDirectoryLookup.TenantSummary::code).orElse(exactUpperCode);
		String sanitizedLandingRoute = UxAnalyticsService.sanitizeRoutePath(
			acquisitionRequest.landingRoute() == null || acquisitionRequest.landingRoute().isBlank()
				? "/tenants/" + resolvedCodeForRoute.toLowerCase(Locale.ROOT)
				: acquisitionRequest.landingRoute()
		);
		String viewportBucket = (acquisitionRequest.viewportBucket() == null || acquisitionRequest.viewportBucket().isBlank())
			? "DESKTOP"
			: acquisitionRequest.viewportBucket();

		if (activeTenant.isEmpty()) {
			return new AcquisitionViews.RecordPublicAcquisitionResponse(
				false,
				sanitizedVisitorId,
				normalizedSource,
				normalizedMedium
			);
		}

		UUID tenantId = activeTenant.get().id();
		Instant currentInstant = clock.instant();
		AcquisitionTouchEntity acquisitionTouch = new AcquisitionTouchEntity(
			UUID.randomUUID(),
			tenantId,
			sanitizedVisitorId,
			sanitizedLandingRoute,
			normalizedSource,
			normalizedMedium,
			normalizedCampaign,
			normalizedContent,
			normalizedTerm,
			sanitizedReferrerHost,
			viewportBucket,
			currentInstant
		);
		tenantTransactionExecutor.runAsTenant(tenantId, () -> acquisitionRepository.saveTouch(acquisitionTouch));

		return new AcquisitionViews.RecordPublicAcquisitionResponse(
			true,
			sanitizedVisitorId,
			normalizedSource,
			normalizedMedium
		);
	}

	public boolean stitchAuthenticatedVisitor(UserAuthenticatedEvent authenticatedEvent) {
		UUID tenantId = authenticatedEvent.tenantId();
		String anonymousVisitorId = authenticatedEvent.anonymousVisitorId();
		if (tenantId == null || anonymousVisitorId == null || anonymousVisitorId.isBlank()) {
			return false;
		}
		String trimmedVisitorId = anonymousVisitorId.trim();
		VisitorIdentityLinkEntity identityLink = new VisitorIdentityLinkEntity(
			UUID.randomUUID(),
			tenantId,
			trimmedVisitorId,
			authenticatedEvent.userId(),
			authenticatedEvent.sessionFamilyId(),
			authenticatedEvent.occurredAt()
		);
		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock(
				"visitor-link:" + tenantId + ":" + trimmedVisitorId + ":" + authenticatedEvent.userId()
			);
			return acquisitionRepository.saveIdentityLinkIfAbsent(identityLink);
		});
	}

	public AcquisitionViews.AcquisitionFunnelSummaryView generateAcquisitionSummary(
		UUID tenantId,
		int requestedWindowDays
	) {
		int clampedWindowDays = Math.max(
			UxAnalyticsService.MIN_WINDOW_DAYS,
			Math.min(requestedWindowDays, UxAnalyticsService.MAX_WINDOW_DAYS)
		);
		Instant currentInstant = clock.instant();
		OffsetDateTime fromInclusiveUtc = OffsetDateTime.ofInstant(
			currentInstant.minus(clampedWindowDays, ChronoUnit.DAYS),
			ZoneOffset.UTC
		);
		return tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> acquisitionRepository.fetchFunnelSummary(tenantId, clampedWindowDays, fromInclusiveUtc, currentInstant)
		);
	}

	private static String normalizeExactTenantCode(String rawTenantCode) {
		if (rawTenantCode == null || rawTenantCode.isBlank()) {
			throw new IllegalArgumentException("tenantCode must not be blank");
		}
		return rawTenantCode.trim().toUpperCase(Locale.ROOT);
	}

	private Optional<TenantDirectoryLookup.TenantSummary> findActiveTenantByCodeFlexible(String exactUpperCode) {
		Optional<TenantDirectoryLookup.TenantSummary> exactMatch = tenantDirectoryLookup.findActiveByCode(exactUpperCode);
		if (exactMatch.isPresent()) {
			return exactMatch;
		}
		if (exactUpperCode.indexOf('-') >= 0) {
			return tenantDirectoryLookup.findActiveByCode(exactUpperCode.replace('-', '_'));
		}
		if (exactUpperCode.indexOf('_') >= 0) {
			return tenantDirectoryLookup.findActiveByCode(exactUpperCode.replace('_', '-'));
		}
		return Optional.empty();
	}

	static String sanitizeRequiredUtmToken(@Nullable String rawToken, String fallbackValue, int maxLength) {
		String sanitizedOptional = sanitizeOptionalUtmToken(rawToken, maxLength);
		return sanitizedOptional != null ? sanitizedOptional : fallbackValue;
	}

	static @Nullable String sanitizeOptionalUtmToken(@Nullable String rawToken, int maxLength) {
		if (rawToken == null || rawToken.isBlank()) {
			return null;
		}
		String trimmed = rawToken.trim();
		if (trimmed.indexOf('@') >= 0) {
			return null;
		}
		String cleaned = SAFE_UTM_TOKEN_PATTERN.matcher(trimmed.toLowerCase(Locale.ROOT)).replaceAll("-");
		cleaned = cleaned.replaceAll("-{2,}", "-").replaceAll("^-|-$", "");
		if (cleaned.isEmpty()) {
			return null;
		}
		return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
	}

	static @Nullable String sanitizeReferrerHost(@Nullable String rawReferrerHost) {
		if (rawReferrerHost == null || rawReferrerHost.isBlank()) {
			return null;
		}
		String candidate = extractNormalizedHostCandidate(rawReferrerHost);
		if (isDisallowedReferrerHost(candidate)) {
			return null;
		}
		return candidate;
	}

	private static String extractNormalizedHostCandidate(String rawReferrerHost) {
		String candidate = rawReferrerHost.trim().toLowerCase(Locale.ROOT);
		int schemeIndex = candidate.indexOf("://");
		if (schemeIndex >= 0) {
			candidate = candidate.substring(schemeIndex + 3);
		}
		candidate = stripFromFirstDelimiter(candidate, '/');
		candidate = stripFromFirstDelimiter(candidate, '?');
		return stripFromFirstDelimiter(candidate, ':');
	}

	private static String stripFromFirstDelimiter(String value, char delimiter) {
		int index = value.indexOf(delimiter);
		return index >= 0 ? value.substring(0, index) : value;
	}

	private static boolean isDisallowedReferrerHost(String candidate) {
		return candidate.indexOf('@') >= 0
			|| "localhost".equals(candidate)
			|| IPV4_PATTERN.matcher(candidate).matches()
			|| !SAFE_HOST_PATTERN.matcher(candidate).matches();
	}
}
