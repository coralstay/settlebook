// ---
// title: settlebook-api/experiment/application/ExperimentReportStaticCatalog
// description: '실험 리포트의 5대 구조적 한계(L1~L5)와 4개 재현 명령어 정적 메타데이터를 보관하는 카탈로그 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ExperimentReportCatalog.loadReport 메서드 안에 긴 한국어 서술 메타데이터 리스트가 인라인되어 있어
//   메서드 길이 상한(65줄)을 초과하고 JSON 파싱 로직과 정적 설명 데이터가 뒤섞여 있었다.
// [동작] 불변 ArchitecturalLimitView 목록과 ReproducibleCommandView 목록을 정적 상수로 제공한다.
// [확인] ExperimentLabIntegrationTest 및 make experiment-report-check로 검증한다.
// [한계] 정적 설명 문구이므로 실험 명령어·한계 항목 추가 시 이 파일과 문서 리포트를 함께 갱신해야 한다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ExperimentViews.ArchitecturalLimitView;
import com.settlebook.api.experiment.application.ExperimentViews.ReproducibleCommandView;
import java.util.List;

/**
 * Static catalog entries for architectural limits and reproducible CLI commands displayed in the experiment report.
 */
final class ExperimentReportStaticCatalog {

	static final List<ArchitecturalLimitView> ARCHITECTURAL_LIMITS = List.of(
		new ArchitecturalLimitView(
			"L1",
			"단일 자바 가상 머신 프로세스 메모리 경계",
			"전표 전송 단일 비행 병합 (Single-Flight)",
			"VoucherDispatchService의 메모리 맵은 동일 인스턴스 내부 동시 스레드만 1회 호출로 합칩니다. Cloud Run 인스턴스가 2대 이상으로 수평 확장되면 서로 다른 인스턴스 간 동시 실행은 메모리로 막지 못합니다.",
			"다중 인스턴스 경합은 데이터베이스 행 수준 잠금(FOR UPDATE)과 외부 전사적 자원 관리 시스템의 멱등성 키(idempotencyKey)에 위임해 중복 기표를 차단합니다."
		),
		new ArchitecturalLimitView(
			"L2",
			"상태 의존 계산의 본질적 직렬화 비용",
			"누진 로열티 (TIERED_PROGRESSIVE) 월 누적 정산",
			"직전 누적 매출액에 따라 다음 주문의 로열티율이 결정되는 구조는 수학적으로 순차 의존성이 있어 병렬 처리할 수 없습니다. 동일 테넌트·동일 월 신규 주문이 폭주하면 잠금 대기열 자체는 남습니다.",
			"중복 웹훅을 잠금 획득 전에 선차단하고 정액제(FLAT_RATE)는 무잠금 경로로 분리해 불필요한 행 잠금 경합만 제거합니다."
		),
		new ArchitecturalLimitView(
			"L3",
			"네트워크 분할과 두 장군 문제 (Two Generals' Problem)",
			"재시도 전 선조회 (Read-Before-Retry)",
			"외부 커밋 후 504 시간 초과 뒤 재시도 시 선조회(GET)로 중복 POST를 실무적으로 크게 줄이지만, GET 응답 직후와 POST 전송 사이의 시간차 또는 네트워크 단절 경합을 이론적으로 0으로 만들 수는 없습니다.",
			"선조회로 대부분을 복구하되 최후 방어선은 외부 시스템 멱등성 키와 사후 2계층 외부 원천 대사에 둡니다."
		),
		new ArchitecturalLimitView(
			"L4",
			"독립 시스템 간 2단계 커밋 불가",
			"배달 플랫폼 · Settlebook · 외부 회계 3자 대사",
			"서로 다른 조직이 운영하는 세 독립 저장소를 실시간 분산 트랜잭션으로 묶을 수 없으므로, 침묵 웹훅 유실·외부 수동 삭제·시점 복구 고아 전표의 발생 자체를 사전에 100% 막을 수는 없습니다.",
			"불변 복식부기 원장과 멱등성 키로 내부 훼손을 차단하고, 2계층 외부 원천 키 단위 차집합 대사로 누락·초과·고아를 빠짐없이 드러내 복구 시간을 최소화합니다."
		),
		new ArchitecturalLimitView(
			"L5",
			"소표본 지연 노이즈와 인프로세스 관찰자 효과 (방법론적 경계)",
			"웹 실험실 · 단위/통합 하네스 실측 범위",
			"C1(신규 4건)·C3(스냅샷 8건)의 p50/p95 밀리초 수치는 워밍업 없는 소표본이라 실행 환경에 따라 크게 흔들리며, 서버 프로세스 내부 실행은 커넥션 풀·전역 회로 차단기를 공유합니다.",
			"웹 실험실은 결정론적 불변식(호출 증폭 8→1, 차단기 CLOSED, 찢어진 읽기 0, 거짓 경보 3→0, 외부 탐지 3/3)을 1급 판정으로 두고 운영(prod)에서는 기본 비활성화하며, 통계적 지연 벤치마크는 별도 외부 부하 생성기(워밍업+다회 반복+Prometheus) 백로그 과제로 분리합니다."
		)
	);

	static final List<ReproducibleCommandView> REPRODUCIBLE_COMMANDS = List.of(
		new ReproducibleCommandView(
			"CMD_ALL",
			"전체 7개 실험 재현 실행",
			"make experiment",
			"실제 PostgreSQL 18(Testcontainers)과 모의 외부 회계 서버로 C1~C3, R1~R4 전체를 재실행하고 JSON 스냅샷과 표를 출력합니다."
		),
		new ReproducibleCommandView(
			"CMD_SINGLE",
			"단일 시나리오 선택 실행",
			"make experiment SCENARIO=C2",
			"SCENARIO에 C1, C2, C3, R1, R2, R3, R4 중 하나를 지정해 원하는 실험 1건만 단독 재현합니다."
		),
		new ReproducibleCommandView(
			"CMD_COMPARE",
			"기준선(Before) 대비 개선 후(After) 비교표 출력",
			"make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json",
			"저장된 두 JSON 스냅샷을 평탄화해 수치 증감과 상태 전이(OPEN -> CLOSED 등)를 표로 비교합니다."
		),
		new ReproducibleCommandView(
			"CMD_SYNC",
			"리포트·백엔드 정본 JSON 무결성 검증",
			"make experiment-report-check",
			"docs/reports/experiments/*.json, 백엔드 리소스 JSON, 마크다운 리포트가 1:1 일치하는지 검증합니다."
		)
	);

	private ExperimentReportStaticCatalog() {
	}
}
