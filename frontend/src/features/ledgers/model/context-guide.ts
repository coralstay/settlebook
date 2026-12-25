// ---
// title: frontend/src/features/ledgers/model/context-guide.ts
// description: '불변 복식부기 원장·키셋 커서 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] ledgers 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(LEDGERS_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/ledgers/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

export const LEDGERS_CONTEXT_GUIDE: PageContextGuideSpec = {
  testId: "ledgers-double-entry-guide",
  badge: "불변 복식부기 원장 · 월별 범위 파티션 · 키셋 커서 · 수식 안전 CSV",
  title: "왜 불변 복식부기 원장과 키셋 커서 탐색이 필요한가?",
  lead: "프랜차이즈 배달 정산에서 금액 한 줄만 덮어쓰는 단식 기록으로는 수수료·부가가치세·쿠폰·취소 이력의 출처를 회계 감사에 소명할 수 없습니다. Settlebook은 모든 정산 변동을 차변과 대변 합계가 일치하는 불변 복식부기 원장으로 추가 기록하고, 원장이 수십만 건 쌓여도 일정한 속도로 조회하도록 월별 파티션과 키셋 커서를 적용합니다.",
  contextTitle: "먼저 이해하는 전체 흐름 (불변 기입 · 파티션 프루닝 · 키셋 탐색)",
  contextBody:
    "주문 완료·취소·부분 환불이 발생하면 Settlebook은 점포별 일일 정산 집계와 함께 불변 복식부기 분개(차변 합계 == 대변 합계)를 월별 RANGE 파티션 테이블에 추가합니다. 조회 시에는 영업일 범위로 해당 월 파티션만 골라 읽고(파티션 프루닝), 이전 행의 (businessDate, id) 복합 키셋 커서로 다음 15건을 바로 탐색합니다.",
  withoutTitle: "단식 덮어쓰기와 OFFSET 페이지네이션을 쓰면 생기는 문제",
  withoutBody:
    "기존 행을 UPDATE·DELETE로 덮어쓰면 과거 정산 금액이 왜 바뀌었는지 감사 추적이 끊기고 3자 차액 대사도 어긋납니다. 또한 대용량 원장에서 OFFSET N 방식은 뒤 페이지로 갈수록 앞선 수만 행을 매번 읽고 버려 응답 지연이 커지며, CSV 내보내기 시 수식 시작 문자를 중화하지 않으면 스프레드시트 수식 주입 위험이 남습니다.",
  flowHeading: "처음부터 따라가는 일별 정산 · 복식부기 원장 감사 흐름",
  steps: [
    {
      stepLabel: "1단계 · 기간 범위",
      title: "영업일 구간과 월별 파티션 프루닝",
      detail:
        "최대 366일 범위 안에서 시작·종료 영업일을 지정하면 PostgreSQL 18이 해당 월별 RANGE 파티션만 선택 스캔하고 행 수준 보안으로 로그인 테넌트 원장만 격리 조회합니다.",
    },
    {
      stepLabel: "2단계 · 일별 집계",
      title: "점포·플랫폼별 당일 정산표 확인",
      detail:
        "상단 일별 정산 표에서 점포·플랫폼 단위로 합산된 주문·취소 건수, 총매출, 중개수수료, 로열티, 본사·점포 쿠폰, 부가가치세, 순정산액을 한눈에 대조합니다.",
    },
    {
      stepLabel: "3단계 · T-계정 검증",
      title: "원장 행 확장으로 차변·대변 균형 감사",
      detail:
        "하단 원장 행을 클릭하거나 Enter 키로 펼치면 차변과 대변 분개 라인을 좌우 T-계정으로 확인할 수 있습니다. 모든 정상 전표는 차변 합계와 대변 합계가 일치하며 취소는 원분개 삭제 없이 역분개로 기록됩니다.",
    },
    {
      stepLabel: "4단계 · 키셋 · CSV",
      title: "복합 키셋 이동과 수식 방어 CSV 추출",
      detail:
        "다음 커서·이전 버튼은 (businessDate, id) 복합 커서로 중복·누락 없이 원장을 탐색합니다. CSV 내보내기는 UTF-8 BOM과 수식 문자(=, +, -, @) 앞 작은따옴표 중화를 적용해 일별 정산과 원장(최대 2,000전표)을 안전하게 내려받습니다.",
    },
  ],
  glossaryHeading: "먼저 알고 보는 핵심 용어",
  glossary: [
    {
      term: "복식부기 균형 (DEBIT == CREDIT)",
      scope: "원장 불변식 · T-계정",
      summary:
        "모든 회계 사건을 차변(자산 증가·비용)과 대변(매출·부채 증가) 양쪽에 같은 합계로 기록해 누락이나 임의 수정을 구조적으로 검증하는 기장 방식입니다.",
    },
    {
      term: "키셋 커서 페이지네이션 (Keyset Pagination)",
      scope: "OFFSET 제거 · 일정 속도",
      summary:
        "몇 번째 행부터 건너뛰는 OFFSET 대신 직전 행의 (영업일, 식별자) 복합 키보다 작은 다음 행만 인덱스에서 바로 읽어 깊은 페이지에서도 조회 비용이 일정합니다.",
    },
    {
      term: "수식 안전 CSV (OWASP Formula Neutralization)",
      scope: "UTF-8 BOM · RFC 4180",
      summary:
        "엑셀 한글 깨짐을 막는 UTF-8 BOM을 포함하고 =, +, -, @ 등으로 시작하는 텍스트 셀 앞에 작은따옴표를 붙여 외부 입력 문자열이 스프레드시트 수식으로 실행되는 공격을 차단합니다.",
    },
  ],
};
