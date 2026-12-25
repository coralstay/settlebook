// ---
// title: frontend/src/features/vouchers/model/context-guide.ts
// description: '회계 전표 회로 차단기·재전송 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] vouchers 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(VOUCHERS_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/vouchers/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const VOUCHERS_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "vouchers-circuit-breaker-guide",
  badge: "외부 회계 연동 경계 · 장애 격리 · Resilience4j 회로 차단기",
  title: "왜 회계 전표 전송에 회로 차단기가 필요한가?",
  lead: "회계 전표는 배달 주문이 Settlebook 내부 데이터베이스에 불변 복식부기 원장으로 먼저 저장된 뒤, 외부 회계 전사적 자원 관리(Enterprise Resource Planning) 시스템으로 네트워크를 넘어 전달되는 구간에 있습니다. 외부 회계 서버는 우리가 통제할 수 없으므로, 외부 장애가 내부 정산 서버 전체로 번지지 않도록 차단 장치를 앞단에 두어야 합니다.",
  contextTitle: "먼저 이해하는 전체 흐름 (내부 저장과 외부 전송의 분리)",
  contextBody:
    "배달 주문이 들어오면 Settlebook은 내부 PostgreSQL에 복식부기 원장, 회계 전표(PENDING 상태), 트랜잭션 아웃박스를 하나의 로컬 트랜잭션으로 먼저 확정합니다. 그다음 비동기 워커가 데이터베이스 트랜잭션 밖에서 외부 회계 시스템에 HTTP로 전표를 보냅니다. 즉, 전표 전송은 내부 정산 저장과 완전히 분리된 외부 네트워크 구간입니다.",
  withoutTitle: "회로 차단기가 없다면 벌어지는 연쇄 장애",
  withoutBody:
    "외부 회계 시스템이 느려지거나 HTTP 503·429 오류를 계속 반환할 때 차단기 없이 모든 전표를 매번 호출하면, 호출마다 연결 제한 시간(3초)과 응답 제한 시간(5초)만큼 워커와 동시 호출 상한(벌크헤드 10개)이 줄줄이 대기 상태에 묶입니다. 결국 다른 정상 작업까지 밀리고, 막 복구되기 시작한 외부 회계 서버도 누적된 재시도 폭주로 다시 쓰러지는 연쇄 장애(Cascading Failure)가 발생합니다.",
  flowHeading: "처음부터 따라가는 회로 차단기 동작 흐름 (Settlebook 기본 설정 기준)",
  steps: [
    {
      stepLabel: "1단계 · 정상 전송",
      title: "CLOSED 상태에서 호출 감시 및 단일 비행 병합",
      detail:
        "최근 4건 호출 창(sliding-window-size 4)에서 실패율이 50% 미만이면 외부 회계 시스템으로 전표를 정상 전송합니다. 같은 전표에 대한 동시 전송 요청은 단일 비행 병합(Single-Flight)으로 1회 호출로 합쳐 중복 전송과 오차단을 막습니다.",
    },
    {
      stepLabel: "2단계 · 즉시 차단",
      title: "OPEN 전환(30초) 및 시도 횟수 보호",
      detail:
        "최근 4건 중 실패율이 50% 이상이면 차단기가 열려 30초 동안 외부 호출을 보내지 않고 즉시 차단합니다. 이 구간에서 유예된 전표는 시도 횟수(attemptCount)를 차감하지 않고 FAILED 상태로만 남겨 두어, 외부 장애만으로 정상 전표가 격리 보관(DEAD_LETTER)으로 밀려나지 않게 지킵니다.",
    },
    {
      stepLabel: "3단계 · 시험 복구",
      title: "HALF_OPEN 상태에서 시험 호출 2건 검증",
      detail:
        "30초 대기 시간이 끝나면 모든 전표를 한꺼번에 보내지 않고 시험 호출 2건만 먼저 외부 회계 서버로 통과시킵니다. 시험 호출이 정상 응답하면 다시 CLOSED 상태로 닫히고, 여전히 실패하면 다시 30초 차단으로 돌아갑니다.",
    },
    {
      stepLabel: "4단계 · 멱등 복구",
      title: "멱등 키 기반 단건·일괄 안전 재전송",
      detail:
        "외부 회계 서버가 정상화되면 운영자가 아래 버튼으로 실패·격리 보관 전표를 단건 또는 일괄 재전송합니다. 전표별 고유 멱등 키(Idempotency Key)와 재시도 전 선조회(Read-Before-Retry) 덕분에 이미 반영된 전표가 이중 기장되지 않고 안전하게 SENT 상태로 수렴합니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "회로 차단기 (Circuit Breaker)",
      scope: "Resilience4j · 외부 호출 앞단",
      summary:
        "외부 서버의 반복 실패를 감지하면 전기 두꺼비집처럼 일정 시간(30초) 호출을 스스로 끊어 내부 스레드와 외부 서버 회복 시간을 함께 지키는 장치입니다.",
    },
    {
      term: "벌크헤드 (Bulkhead · 동시 호출 10건)",
      scope: "자원 격리 · 대기 상한 2초",
      summary:
        "선박의 격벽처럼 외부 회계 호출에 허용하는 동시 실행 수를 최대 10건으로 제한해, 외부 지연이 서버 전체 메모리와 처리량을 잠식하지 못하게 막습니다.",
    },
    {
      term: "격리 보관 (DEAD_LETTER · 실제 실패 3회)",
      scope: "오류 전표 분리 · 수동 복구",
      summary:
        "회로 차단 유예가 아니라 실제 외부 전송 실패가 최대 3회 누적된 전표를 격리 보관으로 분류해 정상 전표 처리 흐름을 막지 않고 원인 확인 후 재전송하게 합니다.",
    },
  ],
};
