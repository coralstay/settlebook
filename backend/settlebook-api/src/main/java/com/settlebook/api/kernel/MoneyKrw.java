// ---
// title: settlebook-api/kernel/MoneyKrw
// description: '부동소수점 없이 원화 정수 금액의 불변 연산과 부호 불변식을 캡슐화하는 값 객체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 원시 long을 화폐 금액으로 직접 다루면 만분율(bps)·건수·원화가 혼용되거나 음수·오버플로 금액이 검증 없이 전파될 위험이 있다.
// [동작] 정수 원 단위 amountKrw를 감싸는 불변 레코드로 plus·minus·negate·abs·min·max를 Math.addExact/subtractExact 기반으로 제공한다.
// [확인] DomainModelInvariantTest, SettlementCalculationEngineTest, ArchitectureBoundaryTest(kernel 무외부의존·무부동소수점 규칙)로 검증했다.
// [한계] 한국 원화(KRW) 단일 통화 정수 전용이며 외화 소수 자릿수나 환율 변환은 범위 밖이다.

package com.settlebook.api.kernel;

/**
 * Immutable KRW integer value object eliminating primitive obsession for monetary amounts.
 */
public record MoneyKrw(long amountKrw) implements Comparable<MoneyKrw> {

	public static final MoneyKrw ZERO = new MoneyKrw(0L);

	public static MoneyKrw of(long amountKrw) {
		return amountKrw == 0L ? ZERO : new MoneyKrw(amountKrw);
	}

	public static MoneyKrw nonNegative(long amountKrw, String fieldName) {
		if (amountKrw < 0L) {
			throw new IllegalArgumentException(fieldName + " must be non-negative: " + amountKrw);
		}
		return of(amountKrw);
	}

	public static MoneyKrw positive(long amountKrw, String fieldName) {
		if (amountKrw <= 0L) {
			throw new IllegalArgumentException(fieldName + " must be positive: " + amountKrw);
		}
		return new MoneyKrw(amountKrw);
	}

	public MoneyKrw plus(MoneyKrw other) {
		return of(Math.addExact(this.amountKrw, other.amountKrw));
	}

	public MoneyKrw minus(MoneyKrw other) {
		return of(Math.subtractExact(this.amountKrw, other.amountKrw));
	}

	public MoneyKrw negate() {
		return of(Math.negateExact(this.amountKrw));
	}

	public MoneyKrw abs() {
		return amountKrw < 0L ? negate() : this;
	}

	public MoneyKrw min(MoneyKrw other) {
		return this.amountKrw <= other.amountKrw ? this : other;
	}

	public MoneyKrw max(MoneyKrw other) {
		return this.amountKrw >= other.amountKrw ? this : other;
	}

	public boolean isZero() {
		return amountKrw == 0L;
	}

	public boolean isPositive() {
		return amountKrw > 0L;
	}

	public boolean isNegative() {
		return amountKrw < 0L;
	}

	@Override
	public int compareTo(MoneyKrw other) {
		return Long.compare(this.amountKrw, other.amountKrw);
	}
}
