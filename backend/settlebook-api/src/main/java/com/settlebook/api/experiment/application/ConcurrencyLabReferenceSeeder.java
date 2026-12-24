// ---
// title: settlebook-api/experiment/application/ConcurrencyLabReferenceSeeder
// description: '동시성 제어 4축 실험실(EXP1·EXP2·EXP3) 초기 기동 시 적재하는 기준 참조 비교 스냅샷 목록'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ConcurrencyLabService 내부에 초기 참조 비교 스냅샷 3종(약 90줄)이 인라인되어 파일 길이와 책임을 비대화했다.
// [동작] EXP1·EXP2·EXP3 COMPARE_ALL 초기 참조 스냅샷을 ConcurrencyLabHistoryStore에 적재할 불변 시드 레코드로 제공한다.
// [확인] ConcurrencyLabIntegrationTest(초기 이력 3건 확인) 및 checkstyleMain으로 검증한다.
// [한계] 실제 DB 실행 전 기준 참조 데이터이며, 라이브 실행 결과는 시퀀스 4 이상으로 상단에 추가된다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.FourAxisScoreView;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Static seed snapshots loaded into ConcurrencyLabHistoryStore at startup before live executions occur.
 */
final class ConcurrencyLabReferenceSeeder {

	private static final Instant SEED_BASE_TIME = Instant.parse("2026-12-17T09:00:00Z");

	private ConcurrencyLabReferenceSeeder() {
	}

	static List<SeedRunSpec> initialSeedRuns() {
		return List.of(
			new SeedRunSpec("EXP1", "COMPARE_ALL", SEED_BASE_TIME, 420L, exp1SeedVariants()),
			new SeedRunSpec("EXP2", "COMPARE_ALL", SEED_BASE_TIME.plusSeconds(10), 480L, exp2SeedVariants()),
			new SeedRunSpec("EXP3", "COMPARE_ALL", SEED_BASE_TIME.plusSeconds(20), 210L, exp3SeedVariants())
		);
	}

	private static List<ConcurrencyLabVariantResultView> exp1SeedVariants() {
		return List.of(
			new ConcurrencyLabVariantResultView(
				"EXP1", "A", "A안 · 무잠금 (READ COMMITTED)", "명시적 행 잠금 없음", "단순성 · 처리량 우선", 45L,
				new FourAxisScoreView(false, 1, "쓰기 스큐 발생: 1,600원 vs 기대 3,400원 (오차 -1,800원)", 155L, "155건/초 (무잠금 병렬)", 18L, 35L, "주문 p95 35ms · 외래 키 p95 8ms", "HIGH", "행 잠금 0개 · 정산 일관성 실격"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "1600", "writeSkewDiffKrw", "-1800"),
				List.of("기준 참조 스냅샷: 무잠금 시 동시 주문 4건이 모두 2% 구간으로 계산되어 쓰기 스큐가 발생합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP1", "B", "B안 · stores FOR UPDATE (중복 선차단 없음)", "SELECT ... FROM stores FOR UPDATE", "일관성 · 단순성 우선", 240L,
				new FourAxisScoreView(true, 0, "오류 0건 · 누진 로열티 3,400원 정확 일치", 42L, "42건/초 · 외래 키 비차단 0/3", 120L, 210L, "외래 키 삽입 p95 145ms (FOR KEY SHARE 충돌)", "MEDIUM", "단일 FOR UPDATE 경로 · 외래 키·중복 대기 대가"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "3400", "fkPassedWhileLocked", "0/3"),
				List.of("기준 참조 스냅샷: FOR UPDATE는 정합성을 지키지만 자식 외래 키 FOR KEY SHARE까지 차단합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP1", "C", "C안 · 중복 선차단 + stores FOR NO KEY UPDATE (현행)", "ON CONFLICT 선제거 → 누진제만 FOR NO KEY UPDATE", "일관성 + 처리량 · 지연 균형", 165L,
				new FourAxisScoreView(true, 0, "오류 0건 · 누진 로열티 3,400원 정확 일치", 61L, "61건/초 · 외래 키 비차단 3/3", 55L, 125L, "외래 키 삽입 p95 6ms (비충돌) · 중복 p95 9ms", "LOW", "중복 선차단 + 규칙 분기 필요 · 누진 직렬화 잔존"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "3400", "fkPassedWhileLocked", "3/3"),
				List.of("기준 참조 스냅샷: FOR NO KEY UPDATE는 정합성을 지키면서 외래 키 삽입을 막지 않습니다.")
			)
		);
	}

	private static List<ConcurrencyLabVariantResultView> exp2SeedVariants() {
		return List.of(
			new ConcurrencyLabVariantResultView(
				"EXP2", "A", "A안 · 병합·선조회 없음 (외부 멱등 키만 의존)", "애플리케이션 락 없음", "단순성 우선", 95L,
				new FourAxisScoreView(false, 5, "외부 중복 POST 6회 증폭 · 단일 전표 차단기 오개방 위험", 63L, "외부 쓰기 6배 증폭", 62L, 84L, "병렬 전송 p95 84ms", "HIGH", "병합·선조회 0줄 · 외부 장애 시 차단기 오개방"),
				Map.of("erpPostCalls", "6", "amplificationFactor", "6x", "dbLockHoldMs", "0"),
				List.of("기준 참조 스냅샷: 동일 전표 동시 전송이 6배 그대로 외부로 증폭됩니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP2", "B", "B안 · 트랜잭션 안 외부 HTTP 호출 (안티패턴 대조)", "FOR UPDATE 쥔 채 외부 HTTP 실행", "일관성 · 단순성 우선 (풀 고갈 위험)", 260L,
				new FourAxisScoreView(true, 0, "외부 POST 1회 · 단 DB 락·커넥션을 네트워크 내내 점유", 23L, "6스레드 전부 HikariCP 물고 행 락 대기", 130L, 240L, "DB 행 락 점유 65ms · p95 240ms", "MEDIUM", "단일 트랜잭션 · 외부 타임아웃 시 HikariCP 고갈"),
				Map.of("erpPostCalls", "1", "dbLockHoldMs", "65", "hikariWaitersHoldingConnections", "6"),
				List.of("기준 참조 스냅샷: 외부 네트워크 지연만큼 DB 행 락과 HikariCP 커넥션이 묶입니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP2", "C", "C안 · DB-IO 분리 + Single-Flight + 재시도 전 선조회 (현행)", "1단계 조회 → 트랜잭션 밖 Single-Flight·선조회 → 3단계 FOR UPDATE", "일관성 + 처리량 · 지연 균형", 125L,
				new FourAxisScoreView(true, 0, "동시 POST 1회 · 504 선조회 복구(POST 1, GET 1) · 차단기 CLOSED", 48L, "외부 HTTP 중 DB 커넥션 점유 0개", 58L, 64L, "단일 비행 병합 p95 64ms · DB 락 점유 < 5ms", "LOW", "3단계 분리 + 단일 JVM 메모리 경계 인지 필요"),
				Map.of("erpPostCalls", "1", "retry504GetProbes", "1", "circuitBreakerState", "CLOSED"),
				List.of("기준 참조 스냅샷: 외부 호출 중 DB 락을 쥐지 않고 동시 요청을 1회 POST로 합칩니다.")
			)
		);
	}

	private static List<ConcurrencyLabVariantResultView> exp3SeedVariants() {
		return List.of(
			new ConcurrencyLabVariantResultView(
				"EXP3", "A", "A안 · READ COMMITTED 무잠금 (단순 합계 대사)", "READ COMMITTED 문장별 스냅샷", "단순성 · 처리량 우선", 35L,
				new FourAxisScoreView(false, 5, "찢어진 읽기(-22,000원) · 진행 중 오탐 · 외부 사각지대 0/3", 28L, "잠금·스냅샷 격리 없음", 35L, 35L, "단순 합계 조회 35ms", "HIGH", "기본 격리 수준 · 3자 대사 정합성 붕괴"),
				Map.of("tornReadDiscrepancyKrw", "-22000", "externalBlindspotRecall", "0/3"),
				List.of("기준 참조 스냅샷: 주문 합계와 원장 합계 사이 커밋이 끼어들어 찢어진 읽기가 발생합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP3", "B", "B안 · REPEATABLE READ + 자문 락 + 5분 유예 (1계층 내부 대사)", "REPEATABLE READ + pg_try_advisory_xact_lock + PIPELINE_IN_FLIGHT", "내부 스냅샷 일관성 · 지연 균형", 55L,
				new FourAxisScoreView(false, 3, "내부 찢어진 읽기 0건 · 거짓 경보 0건 · 외부 사각지대 0/3 미탐지", 18L, "쓰기 비차단 · 중복 대사 409 거절", 55L, 55L, "내부 스냅샷 대사 55ms", "MEDIUM", "스냅샷 고정 시점 + 자문 락 + 5분 유예 관리"),
				Map.of("tornReads", "0", "duplicateRecon409", "1", "externalBlindspotRecall", "0/3 (1계층 한계)"),
				List.of("기준 참조 스냅샷: 내부 정합은 완벽하지만 외부 유실·삭제·상쇄는 보이지 않습니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP3", "C", "C안 · 1+2계층 외부 원천 키 차집합 대사 (현행)", "REPEATABLE READ + 자문 락 → 트랜잭션 밖 외부 GET → 키 양방향 차집합", "전역 3자 일관성 우선", 120L,
				new FourAxisScoreView(true, 0, "1계층 MATCHED 사각지대를 넘어 2계층 키 차집합으로 3/3 (100%) 탐지", 8L, "배치·온디맨드 분리 실행", 120L, 120L, "스냅샷 + 외부 ERP GET 왕복 120ms", "LOW", "2단계 커밋 대신 외부 조회 + 키 차집합 대사 유지"),
				Map.of("tier1InternalStatus", "MATCHED", "tier2Status", "MISMATCHED", "externalBlindspotRecall", "3/3"),
				List.of("기준 참조 스냅샷: 침묵 유실·외부 삭제/고아·합계 0원 상쇄 3대 사각지대를 모두 탐지합니다.")
			)
		);
	}

	record SeedRunSpec(
		String experimentId,
		String variant,
		Instant executedAt,
		long totalDurationMs,
		List<ConcurrencyLabVariantResultView> results
	) {
	}
}
