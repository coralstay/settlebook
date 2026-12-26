// ---
// title: settlebook-api/caching/domain/CacheKeyPolicy
// description: '다중 테넌트 격리·스키마 버전(v1)을 강제하는 Fail-Closed L4 캐시 키 및 CDN Cache-Tag 생성기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] 다중 테넌트 캐시에서 tenantId가 누락되거나 카나리 롤아웃 중 직렬화 포맷이 충돌하면 교차 테넌트 누출이나
//   역직렬화 장애가 발생하므로, 모든 캐시 키 생성 경로를 단일 Fail-Closed 함수로 강제해야 한다.
// [동작] sb:v1:{namespace}:{tenantId}:{entityKey} 형식의 캐시 키와 안전한 CDN Cache-Tag 식별자를 검증·생성한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 직렬화 페이로드 구조가 호환 불가능하게 바뀔 때는 SCHEMA_VERSION을 v2로 상향해야 한다.

package com.settlebook.api.caching.domain;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Pure key builder enforcing tenant isolation and schema versioning across L4a/L4b caches and CDN tags.
 */
public final class CacheKeyPolicy {

	public static final String SCHEMA_VERSION = "v1";
	private static final int MAX_ENTITY_KEY_LENGTH = 160;
	private static final Pattern ALLOWED_KEY_SEGMENT = Pattern.compile("^[A-Za-z0-9._:@/-]+$");
	private static final Pattern ALLOWED_CDN_TAG_SEGMENT = Pattern.compile("^[a-z0-9_-]+$");

	private CacheKeyPolicy() {
	}

	public static String buildTenantScopedKey(CacheNamespace namespace, UUID tenantId, String entityKey) {
		if (namespace == null) {
			throw new IllegalArgumentException("Cache namespace must not be null");
		}
		if (tenantId == null) {
			throw new IllegalArgumentException("Tenant ID is required for L4 cache isolation (fail-closed)");
		}
		String normalizedEntityKey = validateEntityKey(entityKey);
		return "sb:" + SCHEMA_VERSION + ":" + namespace.namespaceKey() + ":" + tenantId + ":" + normalizedEntityKey;
	}

	public static String toClusterSlotHashTaggedKey(String tenantScopedKey, UUID tenantId) {
		String tenantSegment = ":" + tenantId + ":";
		return tenantScopedKey.contains(tenantSegment)
			? tenantScopedKey.replace(tenantSegment, ":{" + tenantId + "}:")
			: tenantScopedKey;
	}

	public static String buildTenantNamespaceWildcardKey(CacheNamespace namespace, UUID tenantId) {
		if (namespace == null) {
			throw new IllegalArgumentException("Cache namespace must not be null");
		}
		if (tenantId == null) {
			throw new IllegalArgumentException("Tenant ID is required for L4 cache isolation (fail-closed)");
		}
		return "sb:" + SCHEMA_VERSION + ":" + namespace.namespaceKey() + ":" + tenantId + ":*";
	}

	public static String buildTenantPortalCdnTag(String tenantCode) {
		if (tenantCode == null || tenantCode.isBlank()) {
			throw new IllegalArgumentException("tenantCode must not be blank for CDN Cache-Tag");
		}
		String normalizedCode = tenantCode.trim().toLowerCase(Locale.ROOT).replace('_', '-');
		if (!ALLOWED_CDN_TAG_SEGMENT.matcher(normalizedCode).matches()) {
			throw new IllegalArgumentException("Invalid CDN Cache-Tag tenantCode segment");
		}
		return "tenant-portal-" + normalizedCode;
	}

	public static boolean isValidEntityKey(String entityKey) {
		if (entityKey == null || entityKey.isBlank()) {
			return false;
		}
		String trimmedKey = entityKey.trim();
		return trimmedKey.length() <= MAX_ENTITY_KEY_LENGTH && ALLOWED_KEY_SEGMENT.matcher(trimmedKey).matches();
	}

	private static String validateEntityKey(String entityKey) {
		if (entityKey == null || entityKey.isBlank()) {
			throw new IllegalArgumentException("Cache entityKey must not be blank");
		}
		String trimmedKey = entityKey.trim();
		if (trimmedKey.length() > MAX_ENTITY_KEY_LENGTH || !ALLOWED_KEY_SEGMENT.matcher(trimmedKey).matches()) {
			throw new IllegalArgumentException("Cache entityKey contains disallowed characters or exceeds max length");
		}
		return trimmedKey;
	}
}
