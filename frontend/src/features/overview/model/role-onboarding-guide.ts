// ---
// title: frontend/src/features/overview/model/role-onboarding-guide.ts
// description: '인증 역할(SUPER_ADMIN·TENANT_ADMIN·FINANCE_VIEWER)과 기능 플래그에 따른 대시보드 온보딩 단계 계산 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-31'
// updated_date: '2027-01-01'
// ---
// [왜] 역할별로 허용되는 업무 화면과 쓰기 경계가 다르므로 로그인 직후 대시보드에서 현재 역할의 4단계 온보딩 동선과 권한 범위를 즉시 안내한다.
// [동작] 역할별 정적 온보딩 프로파일에서 현재 기능 플래그(hasFeature)로 허용된 단계만 필터링해 읽기 전용 안내 모델을 반환한다.
// [확인] src/features/overview/model/role-onboarding-guide.test.tsx 및 src/app/page.test.tsx로 검증한다.
// [한계] 실제 API 인가는 백엔드 Spring Security와 PostgreSQL Row Level Security가 강제하며 본 모델은 UI 동선 안내만 담당한다.

import type { AuthSession, SettlebookFeatureKey } from "@/api/types";

export interface RoleOnboardingStep {
  readonly orderLabel: string;
  readonly title: string;
  readonly detail: string;
  readonly href: string;
  readonly requiredFeature: SettlebookFeatureKey | null;
}

export interface RoleOnboardingGuide {
  readonly roleCode: AuthSession["role"];
  readonly roleLabel: string;
  readonly boundarySummary: string;
  readonly sliceReference: string;
  readonly steps: readonly RoleOnboardingStep[];
}

const ROLE_ONBOARDING_PROFILES: Record<AuthSession["role"], RoleOnboardingGuide> = {
  SUPER_ADMIN: {
    roleCode: "SUPER_ADMIN",
    roleLabel: "플랫폼 총괄 관리자 (SUPER_ADMIN)",
    boundarySummary: "전체 가맹 본사 테넌트 프로비저닝·운영·실험실 쓰기 권한 (Row Level Security 총괄 범위)",
    sliceReference: "P1 권한 격리 · R1 보안 파이프라인",
    steps: [
      {
        orderLabel: "1단계",
        title: "가맹 본사 테넌트 · 점포 관리",
        detail: "신규 테넌트 프로비저닝과 점포 활성 상태를 점검합니다.",
        href: "/tenants",
        requiredFeature: null,
      },
      {
        orderLabel: "2단계",
        title: "정산 규칙 · 수수료 스튜디오",
        detail: "배달 플랫폼 수수료·로열티 규칙을 선언형으로 수정합니다.",
        href: "/rules",
        requiredFeature: "rule_studio",
      },
      {
        orderLabel: "3단계",
        title: "3자 차액 대사 · 불일치 점검",
        detail: "외부 정산 파일과 내부 복식 원장의 차액 사유를 검증합니다.",
        href: "/reconciliation",
        requiredFeature: "reconciliation_audit",
      },
      {
        orderLabel: "4단계",
        title: "계정 보안 · 활성 세션 관리",
        detail: "일회용 비밀번호(TOTP) 인증과 다중 기기 세션을 점검합니다.",
        href: "/settings/security",
        requiredFeature: null,
      },
    ],
  },
  TENANT_ADMIN: {
    roleCode: "TENANT_ADMIN",
    roleLabel: "가맹 본사 관리자 (TENANT_ADMIN)",
    boundarySummary: "소속 테넌트 내 정산 규칙·대사·전표·시뮬레이션 쓰기 권한 (타 테넌트 데이터 격리)",
    sliceReference: "B1 웹훅 수집 · B2 원장 · B3 대사",
    steps: [
      {
        orderLabel: "1단계",
        title: "불변 복식 원장 탐색",
        detail: "차변·대변 균형과 키셋 페이지네이션 원장을 확인합니다.",
        href: "/ledgers",
        requiredFeature: "ledger_explorer",
      },
      {
        orderLabel: "2단계",
        title: "정산 규칙 버전 관리",
        detail: "점포·플랫폼별 수수료율과 부가세 기준을 조정합니다.",
        href: "/rules",
        requiredFeature: "rule_studio",
      },
      {
        orderLabel: "3단계",
        title: "3자 차액 대사 실행",
        detail: "주문·정산·입금 3자 대사 상태와 불일치 건을 검증합니다.",
        href: "/reconciliation",
        requiredFeature: "reconciliation_audit",
      },
      {
        orderLabel: "4단계",
        title: "전표 Outbox · 재시도 점검",
        detail: "회로 차단기 상태와 실패 전표의 수동 재시도를 제어합니다.",
        href: "/vouchers",
        requiredFeature: "voucher_dispatch",
      },
    ],
  },
  FINANCE_VIEWER: {
    roleCode: "FINANCE_VIEWER",
    roleLabel: "재무 감사 조회자 (FINANCE_VIEWER)",
    boundarySummary: "소속 테넌트 원장·대사·전표·리포트 읽기 전용 권한 (규칙·전표·테넌트 변경 차단)",
    sliceReference: "B2 원장 · B3 대사 · B5 통계 리포트",
    steps: [
      {
        orderLabel: "1단계",
        title: "불변 복식 원장 열람",
        detail: "당월 매출·수수료·순정산 분개 기록과 CSV를 조회합니다.",
        href: "/ledgers",
        requiredFeature: "ledger_explorer",
      },
      {
        orderLabel: "2단계",
        title: "3자 대사 이력 확인",
        detail: "영업일별 대사 결과와 잔여 차액 원인을 읽기 전용으로 점검합니다.",
        href: "/reconciliation",
        requiredFeature: "reconciliation_audit",
      },
      {
        orderLabel: "3단계",
        title: "전표 전송 상태 확인",
        detail: "외부 회계 시스템 전송 완료 여부와 배치 이력을 확인합니다.",
        href: "/vouchers",
        requiredFeature: "voucher_dispatch",
      },
      {
        orderLabel: "4단계",
        title: "개인 계정 보안 설정",
        detail: "비밀번호 변경 이력과 활성 로그인 기기 세션을 확인합니다.",
        href: "/settings/security",
        requiredFeature: null,
      },
    ],
  },
};

export function resolveRoleOnboardingGuide(
  role: AuthSession["role"] | null,
  hasFeature: (feature: SettlebookFeatureKey) => boolean
): RoleOnboardingGuide {
  const effectiveRole: AuthSession["role"] = role ?? "FINANCE_VIEWER";
  const profile = ROLE_ONBOARDING_PROFILES[effectiveRole];
  const visibleSteps = profile.steps.filter(
    (step) => step.requiredFeature === null || hasFeature(step.requiredFeature)
  );
  return {
    ...profile,
    steps: visibleSteps,
  };
}
