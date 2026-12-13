// ---
// title: settlebook-api/kernel/EntrySide
// description: '복식부기 차변·대변 구분과 역분개 반전·부호화 행위를 캡슐화하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 차변·대변을 문자열 리터럴("DEBIT"/"CREDIT")로 비교하면 오타가 컴파일 단계에서 걸리지 않고 반전 규칙이 곳곳에 중복된다.
// [동작] DEBIT과 CREDIT 두 값에 flip() 반대편 반환, signed() 차변 양수·대변 음수 변환, fromCode() 안전 파싱을 제공한다.
// [확인] DomainModelInvariantTest, SettlementCalculationEngineTest, M2SecurityAndRulesIntegrationTest로 검증했다.
// [한계] 복식부기 표준 2면(DEBIT, CREDIT)만 표현하며 단식 메모 행은 지원하지 않는다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Double-entry bookkeeping side encapsulating debit/credit inversion and signed balance rules.
 */
public enum EntrySide {
	DEBIT {
		@Override
		public EntrySide flip() {
			return CREDIT;
		}

		@Override
		public MoneyKrw signed(MoneyKrw amount) {
			return amount;
		}
	},
	CREDIT {
		@Override
		public EntrySide flip() {
			return DEBIT;
		}

		@Override
		public MoneyKrw signed(MoneyKrw amount) {
			return amount.negate();
		}
	};

	public abstract EntrySide flip();

	public abstract MoneyKrw signed(MoneyKrw amount);

	public static EntrySide fromCode(String code) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("EntrySide code must not be blank");
		}
		return EntrySide.valueOf(code.trim().toUpperCase(Locale.ROOT));
	}
}
