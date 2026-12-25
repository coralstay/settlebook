// ---
// title: frontend/src/features/admin/model/context-guide.ts
// description: '운영 관리·웹훅 HMAC 비밀키 회전 맥락 안내 데이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] admin 화면 상단의 맥락·흐름·핵심 용어 안내 데이터를 해당 기능 모듈의 model 세그먼트에 응집시킨다.
// [동작] PageContextGuideSpec 구현 상수(ADMIN_CONTEXT_GUIDE)를 순수 읽기 전용 데이터로 노출한다.
// [확인] src/app/admin/page.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 백엔드 기본 설정값을 기준으로 설명하며 운영 환경 변수로 재정의된 임계치는 다를 수 있다.

import type { PageContextGuideSpec } from "@/components/common/page-context-guide";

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
