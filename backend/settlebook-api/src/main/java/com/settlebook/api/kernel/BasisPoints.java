// ---
// title: settlebook-api/kernel/BasisPoints
// description: '수수료율·로열티율·쿠폰 분담률을 0~10,000 만분율 범위로 강제하는 불변 값 객체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 비율을 원시 int나 부동소수점으로 다루면 100% 초과 비율이나 반올림 오차가 도메인 로직에 스며들 수 있다.
// [동작] 생성자에서 0 이상 10,000 이하(0.00%~100.00%) 불변식을 강제하고 덧셈·상수(ZERO, FULL)를 제공한다.
// [확인] DomainModelInvariantTest, ArchitectureBoundaryTest(kernel 무외부의존·무부동소수점 규칙)로 검증했다.
// [한계] 100%(10,000 bps)를 초과하는 할증률이나 음수 할인율은 표현하지 않는다.

package com.settlebook.api.kernel;

/**
 * Immutable basis-point rate (1 bps = 0.01%, 10,000 bps = 100.00%).
 */
public record BasisPoints(int value) {

	public static final int SCALE = 10_000;
	public static final BasisPoints ZERO = new BasisPoints(0);
	public static final BasisPoints FULL = new BasisPoints(SCALE);

	public BasisPoints {
		if (value < 0 || value > SCALE) {
			throw new IllegalArgumentException("BasisPoints must be between 0 and 10000: " + value);
		}
	}

	public static BasisPoints of(int value) {
		if (value == 0) {
			return ZERO;
		}
		if (value == SCALE) {
			return FULL;
		}
		return new BasisPoints(value);
	}

	public boolean isZero() {
		return value == 0;
	}
}
