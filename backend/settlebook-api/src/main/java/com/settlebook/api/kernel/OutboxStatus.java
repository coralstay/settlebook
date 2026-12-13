// ---
// title: settlebook-api/kernel/OutboxStatus
// description: '트랜잭션 아웃박스 메시지 발행 상태를 표현하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 아웃박스 발행 상태를 원시 문자열로 다루면 워커와 영속 어댑터 간 상태 불일치가 컴파일 시점에 드러나지 않는다.
// [동작] PENDING, PUBLISHED, DEAD_LETTER 열거값과 안전 파싱(fromCode)을 제공한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest로 검증했다.
// [한계] 데이터베이스 V1 outbox_events.status CHECK 제약의 3종 상태에 고정된다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Lifecycle states of a transactional outbox message.
 */
public enum OutboxStatus {
	PENDING,
	PUBLISHED,
	DEAD_LETTER;

	public static OutboxStatus fromCode(String code) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("OutboxStatus code must not be blank");
		}
		return OutboxStatus.valueOf(code.trim().toUpperCase(Locale.ROOT));
	}
}
