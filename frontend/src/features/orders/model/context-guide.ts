// ---
// title: frontend/src/features/orders/model/context-guide.ts
// description: '주문 1:1 추적·멱등 부분 환불 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] orders 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(ORDERS_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/orders/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const ORDERS_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "orders-partial-refund-guide",
  badge: "주문-원장-전표 1:1 추적 · 멱등 부분 환불 · 회계 기간 마감 보호",
  title: "왜 주문 1:1 추적과 멱등 부분 환불 절차가 필요한가?",
  lead: "고객 민원이나 메뉴 누락으로 주문 일부만 환불할 때, 원래 주문 금액을 직접 깎아 버리면 배달 플랫폼 결제 내역·복식부기 원장·외부 회계 전표가 서로 달라집니다. Settlebook은 개별 주문에서 연결된 원장과 전표를 1:1로 확인한 뒤, 마감되지 않은 영업일에만 별도의 ADJUSTMENT 분개로 부분 환불을 멱등 기록합니다.",
  contextTitle: "먼저 이해하는 전체 흐름 (1:1 드릴다운과 추가 기장 방식)",
  contextBody:
    "배달 플랫폼 웹훅으로 수집된 정규화 주문은 복식부기 원장과 회계 전표에 1:1로 연결됩니다. 부분 환불을 실행하면 원주문 행을 지우거나 금액을 덮어쓰지 않고, 비관적 행 잠금 아래 잔여 환불 가능액과 마감 기준일을 검증한 뒤 매출에누리(4090)·부가가치세 안분 분개와 전표·아웃박스를 한 트랜잭션에 추가합니다.",
  withoutTitle: "잠금·마감 검증·멱등 키 없이 부분 환불을 처리하면 생기는 사고",
  withoutBody:
    "네트워크 재시도나 더블 클릭이 멱등 키 없이 들어오면 같은 주문이 두 번 환불되어 순결제액을 초과하는 과다 환불이 발생합니다. 또한 이미 회계 마감된 영업일에 과거 분개를 끼워 넣으면 신고가 끝난 일별 정산과 3자 대사 합계가 사후에 뒤틀립니다.",
  flowHeading: "처음부터 따라가는 주문 추적 · 부분 환불 처리 흐름",
  steps: [
    {
      stepLabel: "1단계 · 다중 검색",
      title: "기간·매장·플랫폼·상태·주문번호 필터링",
      detail:
        "최대 366일 구간에서 매장·플랫폼·상태(COMPLETED, PARTIALLY_CANCELLED, CANCELLED)와 외부 주문번호로 검색합니다. 단일 검색 결과는 응답 보호를 위해 최대 200건 상한을 따릅니다.",
    },
    {
      stepLabel: "2단계 · 1:1 대조",
      title: "주문-원장-회계 전표 연결 명세 확인",
      detail:
        "목록에서 주문 행을 클릭하면 해당 주문에 기장된 원분개·역분개·부분 환불 원장과 외부 회계 전표 상태, 이미 환불된 누적액과 잔여 환불 가능액을 한 화면에서 확인합니다.",
    },
    {
      stepLabel: "3단계 · 경계 검증",
      title: "행 잠금 · 마감 기간 차단 · 한도·부가세 계산",
      detail:
        "부분 환불 요청 시 서버는 대상 주문을 비관적 잠금(FOR UPDATE)으로 직렬화하고, 환불 기장 영업일이 회계 마감 기준일 이하이면 즉시 차단(409)합니다. 잔여 환불 가능액 이내인지 검증한 뒤 표준 과세율 10%(1/11) 기준으로 부가가치세를 안분합니다.",
    },
    {
      stepLabel: "4단계 · 멱등 기장",
      title: "멱등 키 중복 보호와 ADJUSTMENT 원자 저장",
      detail:
        "같은 멱등 키로 요청이 반복되면 새 분개를 만들지 않고 기존 환불 결과를 그대로 반환합니다. 신규 환불은 주문 상태를 PARTIALLY_CANCELLED로 갱신하고 ADJUSTMENT 분개·전표·아웃박스를 함께 저장합니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "주문-원장-전표 1:1 추적 (Drill-Down)",
      scope: "단일 주문 감사 · 연결 조회",
      summary:
        "외부 배달 주문 1건이 내부에서 어떤 복식부기 분개와 어떤 외부 회계 전표로 이어졌는지 끊김 없이 추적하는 상세 조회 구조입니다.",
    },
    {
      term: "부분 환불 멱등 키 (Idempotency Key)",
      scope: "중복 환불 차단 · PREF 접두어",
      summary:
        "환불 요청마다 고유 키를 부여해 클릭 중복이나 재전송이 발생해도 동일 요청을 1회만 기장하고 기존 결과를 돌려주는 안전 장치입니다.",
    },
    {
      term: "매출에누리 및 부가가치세 안분 (4090 · 1/11)",
      scope: "ADJUSTMENT 분개 · 마감 준수",
      summary:
        "원래 매출 분개를 지우지 않고 매출에누리(4090)와 부가가치세(환불액의 1/11)를 별도 보정 분개로 추가해 원장 불변성과 세무 근거를 유지합니다.",
    },
  ],
};
