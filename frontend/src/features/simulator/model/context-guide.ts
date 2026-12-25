// ---
// title: frontend/src/features/simulator/model/context-guide.ts
// description: '외부 시뮬레이터·장애 주입 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] simulator 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(SIMULATOR_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const SIMULATOR_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "simulator-chaos-guide",
  badge: "독립 검증 상대역 · 서명 웹훅 재현 · 카오스 엔지니어링(장애 주입)",
  title: "왜 외부 시뮬레이터와 장애 주입 화면이 함께 필요한가?",
  lead: "정산 시스템은 앞단의 배달 플랫폼(주문 이벤트 발신)과 뒷단의 외부 회계 시스템(전표 수신) 사이에 놓여 있습니다. 실제 외부 플랫폼에서는 임의로 중복 웹훅이나 서버 다운을 일으켜 볼 수 없으므로, 독립 시뮬레이터로 외부 트래픽과 장애를 통제된 환경에서 직접 재현해 정산 파이프라인의 내구성을 검증해야 합니다.",
  contextTitle: "왜 외부 시뮬레이터(external-simulator)가 필요한가",
  contextBody:
    "배달의민족(중첩 camelCase), 쿠팡이츠(평면 snake_case), 요기요(봉투형 meta/shop/order)는 주문 JSON 구조와 서명 헤더가 모두 다릅니다. 비공개 상용 가맹점 키 없이도 표준 HMAC-SHA256 서명을 붙여 서로 다른 플랫폼 전문, 동일 이벤트 중복 발송, 주문 취소 역분개를 재현하기 위해 독립 시뮬레이터 서비스를 둡니다.",
  withoutTitle: "왜 장애 주입(Chaos Injection)이 반드시 필요한가",
  withoutBody:
    "외부 회계 시스템이 항상 200 OK로 응답하는 평상시 경로만 시험하면, 실제 장애가 터졌을 때 내부 주문 수집까지 함께 멈추는지 알 수 없습니다. 여기서 외부 회계 서버에 의도적으로 HTTP 503(서비스 불가)이나 HTTP 429(요청 한도 초과) 장애를 주입해 보아야 장애 격리·회로 차단기·재전송 복구가 설계대로 동작하는지 실증할 수 있습니다.",
  flowHeading: "처음부터 따라가는 웹훅 발송 · 장애 주입 · 복구 검증 흐름",
  steps: [
    {
      stepLabel: "1단계 · 서명 발송",
      title: "플랫폼별 서명 웹훅 · 중복 · 취소 재현",
      detail:
        "아래 프리셋이나 커스텀 발송기로 타임스탬프와 HMAC-SHA256 서명이 붙은 웹훅을 보냅니다. 3회 중복 발송 시 1건만 정산되고 2건은 멱등 키로 무시되며, 취소 이벤트는 원장을 지우지 않고 반대 부호 역분개(REVERSAL)를 추가합니다.",
    },
    {
      stepLabel: "2단계 · 장애 주입",
      title: "외부 회계 시뮬레이터 503 · 429 전환",
      detail:
        "우측 장애 주입 패널에서 외부 회계 시뮬레이터가 HTTP 503 또는 HTTP 429를 돌려주도록 바꿉니다. 장애는 외부 회계 수신 서버 쪽에만 주입되므로 내부 웹훅 수집과 원장 데이터베이스는 분리된 상태를 유지합니다.",
    },
    {
      stepLabel: "3단계 · 격리 확인",
      title: "내부 원장 정상 기입 + 전표만 실패 격리",
      detail:
        "장애를 켠 상태로 주문을 연속 발송하면 주문 수집과 복식부기 원장 기입은 중단 없이 성공합니다. 반면 외부 전표 전송만 실패로 격리되고 실패율이 임계치(4건 중 50%)를 넘으면 회계 전표 화면의 회로 차단기가 열립니다.",
    },
    {
      stepLabel: "4단계 · 복구 마감",
      title: "정상 복구 → 일괄 재전송 → 3자 대사 일치",
      detail:
        "장애 주입을 정상 복구로 되돌린 뒤 회계 전표 화면에서 실패 전표를 일괄 재전송하고, 3자 차액 대사 화면을 실행해 배달 주문·복식부기 원장·외부 회계 전표가 다시 차액 0원(MATCHED)으로 일치하는지 확인합니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "외부 시뮬레이터 (External Simulator)",
      scope: "독립 컨테이너 · 양방향 상대역",
      summary:
        "상용 배달 플랫폼과 외부 회계 전사적 자원 관리 시스템을 대신해 서명 웹훅을 발송하고 전표 수신 응답·지연·오류 모드를 제어하는 검증 서버입니다.",
    },
    {
      term: "장애 주입 (Chaos Injection)",
      scope: "회복 탄력성 실증 · 503 / 429",
      summary:
        "실제 운영 장애를 기다리지 않고 통제된 상태에서 의도적으로 외부 오류를 일으켜 장애 격리 경계와 복구 절차가 작동하는지 검증하는 기법입니다.",
    },
    {
      term: "멱등성과 역분개 (Idempotency & Reversal)",
      scope: "원장 불변식 · 감사 추적 보존",
      summary:
        "같은 eventId 웹훅이 여러 번 들어와도 1회만 기장하고, 주문 취소 시에도 기존 분개를 삭제하지 않고 반대 부호 상계 분개를 추가해 회계 이력을 보존합니다.",
    },
  ],
};
