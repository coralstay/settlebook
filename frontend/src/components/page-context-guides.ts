// ---
// title: frontend/src/components/page-context-guides.ts
// description: '회계 전표(회로 차단기), 외부 시뮬레이터(장애 주입), 운영 관리(비밀키 회전) 화면 상단의 단계별 맥락·흐름·용어 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 운영자가 회계 전표·외부 시뮬레이터·운영 관리 화면을 처음 열었을 때 제어 버튼과 지표만 나열되어 있으면
//   회로 차단기·장애 주입·비밀키 회전이 정산 파이프라인의 어느 경계에서 왜 필요한지 맥락을 파악하기 어렵다.
// [동작] 백엔드 실설정(application.yaml 회로 차단기 임계치, WebhookSignatureVerificationFilter 5분 창,
//   AdminService 자문 잠금 비밀키 교체)에 근거한 3개 화면용 정적 안내 카탈로그를 순수 상수로 제공한다.
// [확인] src/app/vouchers/page.test.tsx, src/app/simulator/page.test.tsx, src/app/admin/page.test.tsx로 검증한다.
// [한계] 백엔드 설정 값이 운영 환경 변수로 재정의된 경우 실제 런타임 임계치는 다를 수 있으며, 여기서는 기본 설정값을 기준으로 설명한다.

export interface ContextFlowStep {
  stepLabel: string;
  title: string;
  detail: string;
}

export interface ContextGlossaryItem {
  term: string;
  scope: string;
  summary: string;
}

export interface PageContextGuideSpec {
  testId: string;
  badge: string;
  title: string;
  lead: string;
  contextTitle: string;
  contextBody: string;
  withoutTitle: string;
  withoutBody: string;
  flowHeading: string;
  steps: readonly ContextFlowStep[];
  glossaryHeading: string;
  glossary: readonly ContextGlossaryItem[];
}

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

export const ADMIN_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "admin-secret-rotation-guide",
  badge: "테넌트 운영 통제 · 역할 분리 · 웹훅 HMAC-SHA256 비밀키 회전",
  title: "왜 운영 관리와 웹훅 비밀키 회전이 필요한가?",
  lead: "정산 시스템은 계산 규칙만으로 안전하게 유지되지 않습니다. 매장 마스터 상태, 사용자 역할 분리, 만료 데이터·파티션 정비, 그리고 로그인 세션 없이 들어오는 외부 배달 웹훅을 인증하는 비밀키의 주기적 회전까지 감사 가능한 콘솔 경계 안에서 관리해야 위조 정산과 운영 사고를 막을 수 있습니다.",
  contextTitle: "왜 외부 웹훅에 별도의 HMAC-SHA256 비밀키가 필요한가",
  contextBody:
    "운영자가 로그인하는 웹 콘솔은 JSON 웹 토큰(JWT)으로 신원을 확인하지만, 배달 플랫폼 서버가 주문 완료를 알리는 웹훅 경로(/webhooks/{platform}/**)는 사람 로그인이 없습니다. 그래서 플랫폼과 Settlebook만 공유하는 비밀키로 타임스탬프와 요청 본문 원문에 HMAC-SHA256 서명을 만들어 검증하고, 5분 허용 창 밖의 재전송 공격과 서명 불일치 위조 요청을 필터 단계에서 401로 차단합니다.",
  withoutTitle: "비밀키를 회전하지 않거나 상시 평문 조회를 허용하면 생기는 위험",
  withoutBody:
    "하나의 비밀키를 무기한 고정해 두면 협력사 담당자 변경, 설정 파일 공유, 실수로 남은 로그 등으로 키가 노출되었을 때 공격자가 가짜 주문 웹훅을 정상 서명으로 통과시킬 수 있습니다. 또한 목록 조회 API가 평문 키를 계속 내려주면 콘솔 화면 탈취나 스크린샷 한 장만으로 서명 권한 전체가 유출됩니다.",
  flowHeading: "처음부터 따라가는 운영 통제 및 비밀키 회전 흐름",
  steps: [
    {
      stepLabel: "1단계 · 권한 분리",
      title: "매장 마스터 · 최소 권한 역할 통제",
      detail:
        "매장 코드·영업 상태(ACTIVE/INACTIVE)와 사용자 역할(테넌트 관리자 TENANT_ADMIN, 읽기 조회자 FINANCE_VIEWER)을 분리해 관리합니다. 최후 1명의 활성 관리자는 계정 잠김 방지를 위해 비활성화할 수 없습니다.",
    },
    {
      stepLabel: "2단계 · 원자 교체",
      title: "자문 잠금 아래 기존 키 만료 및 새 키 발급",
      detail:
        "웹훅 HMAC 비밀키 탭에서 플랫폼별 회전을 누르면 테넌트·플랫폼 단위 트랜잭션 자문 잠금(webhook-secret-rotate) 안에서 기존 활성 키를 즉시 ROTATED로 무효화하고 새 256비트 비밀키를 ACTIVE로 저장합니다.",
    },
    {
      stepLabel: "3단계 · 1회 노출",
      title: "발급 직후 1회 한정 원문 표시 · 평상시 마스킹",
      detail:
        "새 비밀키 원문은 회전 응답에서 단 한 번만 화면에 표시됩니다. 화면을 닫거나 새로고침한 뒤에는 목록 조회 API가 항상 마스킹된 값(예: abcd****ef01)만 반환해 불필요한 평문 재노출을 막습니다.",
    },
    {
      stepLabel: "4단계 · 반영 · 정비",
      title: "플랫폼 키 동기화 및 보존·파티션 점검",
      detail:
        "복사한 새 키를 배달 플랫폼 설정에 즉시 반영하면 유출 의심 구 키로 서명된 요청은 곧바로 401로 차단됩니다. 운영·보존 점검 탭에서는 만료 리프레시 토큰과 완료 아웃박스를 정리하고 향후 월별 파티션 누락 여부까지 함께 점검합니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "해시 기반 메시지 인증 코드 (HMAC-SHA256)",
      scope: "웹훅 위변조 방지 · 5분 허용 창",
      summary:
        "공유 비밀키와 요청 원문(타임스탬프 + 본문 바이트)을 해시 함수로 결합해 서명을 검증하는 방식입니다. 본문이 1바이트만 달라지거나 키가 틀리면 즉시 401로 거절됩니다.",
    },
    {
      term: "비밀키 회전 (Secret Rotation)",
      scope: "유출 피해 차단 · 256비트 교체",
      summary:
        "장기 고정 키의 노출 위험을 줄이기 위해 기존 키를 폐기하고 새 비밀키로 교체하는 절차입니다. 회전 즉시 구 키 서명은 무효화되고 새 키 서명만 통과합니다.",
    },
    {
      term: "역할 기반 접근 제어 (Role-Based Access Control)",
      scope: "최소 권한 원칙 · 감사 경계",
      summary:
        "읽기 전용 감사 계정(FINANCE_VIEWER)과 변경 권한 계정(TENANT_ADMIN)을 분리해 조회 계정이 매장·사용자·비밀키·보존 정리를 변경하지 못하게 차단합니다.",
    },
  ],
};
