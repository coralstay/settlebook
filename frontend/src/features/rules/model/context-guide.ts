// ---
// title: frontend/src/features/rules/model/context-guide.ts
// description: '불변 정산 규칙 버전·정수 만분율 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] rules 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(RULES_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/rules/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const RULES_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "rules-versioning-guide",
  badge: "불변 JSONB 버전 스냅샷 · 정수 만분율 · 발효 전 분개 미리보기",
  title: "왜 정산 규칙을 불변 버전과 정수 만분율로 관리해야 하는가?",
  lead: "프랜차이즈 수수료율·쿠폰 분담비·로열티 구간은 계약 갱신 때마다 바뀝니다. 기존 규칙을 제자리에서 덮어쓰면 어제 주문의 취소 역분개나 과거 감사 재계산 시 당시 계약과 다른 금액이 산출됩니다. Settlebook은 규칙 변경마다 새 불변 버전을 누적하고, 모든 비율을 정수 만분율(10,000 bps = 100%)로 계산해 부동소수점 오차를 없앱니다.",
  contextTitle: "먼저 이해하는 전체 흐름 (불변 버전 누적과 시점 해석)",
  contextBody:
    "신규 규칙을 저장하면 서버는 테넌트 단위 자문 잠금(tenant-rule-version) 안에서 다음 버전 번호를 채번하고, 규칙 명세 전체를 JSONB 스냅샷으로 새로 추가합니다. 주문 정산 엔진은 주문 시각(orderedAt) 기준으로 해당 시점에 유효한 최신 버전을 찾아 계산하며, 발효 전 우측 시뮬레이터로 실제 차변·대변 분개를 먼저 검증할 수 있습니다.",
  withoutTitle: "규칙 덮어쓰기와 부동소수점 실수 연산을 쓰면 생기는 문제",
  withoutBody:
    "규칙 테이블의 기존 행을 직접 수정하면 변경 이전에 체결된 주문이 나중에 취소될 때 바뀐 수수료율로 역분개되어 원장 잔액이 0원으로 닫히지 않습니다. 또한 double·float 비율 계산은 원 단위 반올림 오차를 만들어 차변과 대변 1원 불일치를 유발합니다.",
  flowHeading: "처음부터 따라가는 정산 규칙 버전 관리 · 미리보기 흐름",
  steps: [
    {
      stepLabel: "1단계 · 정책 선언",
      title: "영업일 마감·수수료·쿠폰·로열티·반올림 정의",
      detail:
        "영업일 컷오프 시각(0~12시), 플랫폼별 수수료 만분율, 본사·점포·플랫폼 쿠폰 분담 합계 10,000 bps, 로열티 방식(정액율·누진 구간·건당 정액), 반올림 방식과 전표 묶음(건별·일별 합산)을 선언합니다.",
    },
    {
      stepLabel: "2단계 · 사전 검증",
      title: "복식부기 분개 미리보기 시뮬레이션",
      detail:
        "우측 미리보기 시뮬레이터에 샘플 주문 금액·배달비·쿠폰을 넣어 저장 전후 규칙으로 계산될 과세 공급가액, 부가가치세, 수수료, 로열티, 순정산액과 차변·대변 분개 라인을 먼저 검증합니다.",
    },
    {
      stepLabel: "3단계 · 버전 발효",
      title: "자문 잠금 채번 및 불변 JSONB 버전 추가",
      detail:
        "신규 버전을 저장하면 기존 버전을 수정하지 않고 다음 버전 스냅샷을 발효 시각(effectiveFrom)과 함께 추가합니다. 모든 과거 버전은 감사·재계산 근거로 보존됩니다.",
    },
    {
      stepLabel: "4단계 · 시점 적용",
      title: "주문 시각 기준 유효 규칙 자동 해석",
      detail:
        "정산 파이프라인은 주문 발생 시각에 발효 중인 규칙 버전을 자동 조회해 원장 분개에 버전 번호를 함께 기록하므로, 이후 규칙이 바뀌어도 과거 주문과 역분개 정합성이 유지됩니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "만분율 정수 (Basis Points · 10,000 bps = 100%)",
      scope: "부동소수점 오차 제거",
      summary:
        "소수점 비율(예: 6.8%)을 부동소수점 대신 정수 680 bps로 저장·계산해 금액 반올림 오차와 차변·대변 1원 불일치를 원천 차단하는 표현 단위입니다.",
    },
    {
      term: "불변 규칙 스냅샷 (Immutable Rule Snapshot)",
      scope: "JSONB 버전 누적 · 감사 추적",
      summary:
        "규칙을 수정할 때 기존 행을 덮어쓰지 않고 발효 시각과 함께 새 버전을 추가해 과거 시점 주문의 계산 근거를 언제든 동일하게 재현하는 방식입니다.",
    },
    {
      term: "로열티 산정 방식 및 부가가치세 쿠폰 처리",
      scope: "정액율 · 누진 구간 · 매출에누리",
      summary:
        "정액율(FLAT_RATE)·월 누적 매출 누진제(TIERED_PROGRESSIVE)·건당 정액(FIXED_PER_ORDER)과 쿠폰의 매출에누리 차감 또는 판촉비 계상 정책을 코드 수정 없이 조합합니다.",
    },
  ],
};
