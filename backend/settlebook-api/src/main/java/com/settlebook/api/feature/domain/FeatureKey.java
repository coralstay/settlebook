// ---
// title: settlebook-api/feature/domain/FeatureKey
// description: '환경별 임시 출시 플래그와 테넌트·역할별 영구 기능 권한을 정의하는 단일 정본 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 프론트엔드 화면 조립과 백엔드 엔드포인트 가드가 문자열 오타 없이 동일한 기능 키와
//   Pete Hodgson 4종 수명 분류(ENTITLEMENT / RELEASE / EXPERIMENT / OPS_KILL_SWITCH)를 공유해야 한다.
// [동작] 각 기능의 외부 키 문자열, 수명 분류, 운영(prod)·개발(dev) 기본값을 불변 열거형으로 선언하고
//   키 문자열 역조회(fromKey)와 단기 플래그 만료 의무 판정(requiresExpiration)을 제공한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 신규 기능 추가 시 이 열거형과 FeatureFlagDefinition 기본 카탈로그, 프론트엔드 types.ts에 동일 키를 등록해야 한다.

package com.settlebook.api.feature.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum FeatureKey {
	DASHBOARD_OVERVIEW("dashboard_overview", Category.ENTITLEMENT, true, true),
	LEDGER_EXPLORER("ledger_explorer", Category.ENTITLEMENT, true, true),
	RULE_STUDIO("rule_studio", Category.ENTITLEMENT, true, true),
	RECONCILIATION_AUDIT("reconciliation_audit", Category.ENTITLEMENT, true, true),
	VOUCHER_DISPATCH("voucher_dispatch", Category.ENTITLEMENT, true, true),
	CHAOS_SIMULATOR("chaos_simulator", Category.ENTITLEMENT, true, true),
	DEV_BETA_ANALYTICS("dev_beta_analytics", Category.RELEASE, false, true);

	public enum Category {
		ENTITLEMENT,
		RELEASE,
		EXPERIMENT,
		OPS_KILL_SWITCH;

		public boolean requiresExpiration() {
			return this == RELEASE || this == EXPERIMENT;
		}
	}

	private final String key;
	private final Category category;
	private final boolean defaultProd;
	private final boolean defaultDev;

	FeatureKey(String key, Category category, boolean defaultProd, boolean defaultDev) {
		this.key = key;
		this.category = category;
		this.defaultProd = defaultProd;
		this.defaultDev = defaultDev;
	}

	public String key() {
		return key;
	}

	public Category category() {
		return category;
	}

	public boolean defaultProd() {
		return defaultProd;
	}

	public boolean defaultDev() {
		return defaultDev;
	}

	public static Optional<FeatureKey> fromKey(String rawKey) {
		if (rawKey == null || rawKey.isBlank()) {
			return Optional.empty();
		}
		String normalized = rawKey.trim().toLowerCase(Locale.ROOT);
		return Arrays.stream(values())
			.filter(item -> item.key.equals(normalized))
			.findFirst();
	}
}
