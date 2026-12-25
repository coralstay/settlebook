// ---
// title: frontend/src/features/reconciliation/model/context-guide.ts
// description: '2단계 3자 차액 대사·회계 기간 마감 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] reconciliation 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(RECONCILIATION_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/reconciliation/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const RECONCILIATION_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "reconciliation-three-way-guide",
  badge: "1계층 스냅샷 대사 · 2계층 외부 원천 차집합 · 회계 기간 마감 · 수동 보정",
  title: "왜 2단계 3자 차액 대사와 회계 기간 마감이 함께 필요한가?",
  lead: "주문 수집, 복식부기 원장 기장, 외부 회계 전표 전송은 네트워크와 비동기 워커를 거쳐 분리 실행됩니다. 내부 합계 대조(1계층)만으로는 웹훅 침묵 유실이나 외부 회계 서버의 사후 삭제를 잡지 못하고, 대사가 끝난 뒤 마감 잠금을 걸지 않으면 확정된 과거 영업일이 뒤늦게 바뀔 수 있습니다.",
  contextTitle: "먼저 이해하는 전체 흐름 (1계층 내부 스냅샷 → 2계층 외부 원천 → 기간 마감)",
  contextBody:
    "1계층 대사는 단일 PostgreSQL REPEATABLE READ 스냅샷과 비차단 자문 잠금(pg_try_advisory_xact_lock) 아래 주문·원장·전표 합계를 일치 검증합니다. 2계층 대사는 데이터베이스 트랜잭션 밖에서 외부 회계 원천을 직접 조회해 키 단위 양방향 차집합으로 침묵 유실·고아 전표·상쇄 불일치를 잡아 영속 기록하며, 확인이 끝난 영업일은 회계 기간 마감으로 잠급니다.",
  withoutTitle: "단일 합계 대조만 쓰거나 마감 잠금이 없을 때 생기는 사각지대",
  withoutBody:
    "총액 합계만 비교하면 +22,000원 누락과 -22,000원 중복이 서로 상쇄되어 차액 0원으로 잘못 통과할 수 있고, 외부 회계 서버에서 전표가 삭제되어도 내부 상태만 보면 알아채지 못합니다. 또한 활성 전송 중인 정상 전표를 5분 유예 없이 즉시 불일치로 울리면 거짓 경보가 반복되고, 마감 잠금이 없으면 과거 결산 숫자가 사후 변경됩니다.",
  flowHeading: "처음부터 따라가는 3자 차액 대사 · 외부 정본 검증 · 기간 마감 흐름",
  steps: [
    {
      stepLabel: "1단계 · 1계층 대사",
      title: "REPEATABLE READ 스냅샷 및 5분 유예 판정",
      detail:
        "동일 스냅샷에서 배달 플랫폼 순액, 불변 복식부기 원장 순액, 회계 전표 전송 합계를 대조합니다. 최근 5분 이내 전송 대기 중인 전표만 남은 차액은 PIPELINE_IN_FLIGHT로 분류해 거짓 경보를 억제합니다.",
    },
    {
      stepLabel: "2단계 · 2계층 대사",
      title: "외부 원천 키 양방향 차집합 영속 감사",
      detail:
        "트랜잭션 밖에서 외부 회계 전표 목록을 직접 조회한 뒤 외부 플랫폼 주문 키·내부 원장 키·외부 회계 키를 1:1 차집합 비교해 침묵 유실, 수동 삭제, 고아 전표, 상쇄 오차를 검출하고 감사 이력에 영속 저장합니다.",
    },
    {
      stepLabel: "3단계 · 수동 보정",
      title: "개방 영업일 한정 불변 ADJUSTMENT 전표 발행",
      detail:
        "대사 과정에서 확인된 예외 정산 차액은 원분개를 수정하지 않고 개방된 영업일에 사유를 명시한 수동 보정 전표(ADJUSTMENT)로 기장합니다. 기본 정책은 1인 운영자 즉시 승인이며 다인 조직에서는 플래그로 2인 승인으로 전환할 수 있습니다.",
    },
    {
      stepLabel: "4단계 · 기간 마감",
      title: "마감 기준일 잠금 및 사유 기록 해제 감사",
      detail:
        "정산이 확정된 영업일까지 회계 기간을 마감 잠금하면 해당 기준일 이하 영업일의 부분 환불·수동 보정 기장을 차단합니다. 부득이한 재오픈도 추가 전용 감사 테이블에 사유와 행위자를 남깁니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "1계층 스냅샷 대사와 5분 유예 (PIPELINE_IN_FLIGHT)",
      scope: "REPEATABLE READ · 거짓 경보 억제",
      summary:
        "트랜잭션 중간 쓰기에 흔들리지 않는 단일 스냅샷으로 3자 합계를 대조하되, 방금 접수되어 정상 전송 대기(5분 이내) 중인 전표는 운영 경보 대상에서 제외합니다.",
    },
    {
      term: "2계층 외부 정본 차집합 (External Ground-Truth Diff)",
      scope: "키 단위 양방향 대조 · 영속 감사",
      summary:
        "금액 합계가 아니라 주문·전표 고유 키 집합을 외부 원천과 직접 대조해 총액 상쇄(+/-), 웹훅 침묵 유실, 외부 회계 수동 삭제를 누락 없이 적발합니다.",
    },
    {
      term: "회계 기간 마감 잠금 (Period Close Lock)",
      scope: "추가 전용 감사 원장 · 사후 변조 차단",
      summary:
        "결산이 끝난 영업일까지 쓰기 경계를 잠그고 마감·해제 이력을 삭제 불가 테이블에 누적해 확정된 재무 수치가 뒤늦게 바뀌는 사고를 막습니다.",
    },
  ],
};
