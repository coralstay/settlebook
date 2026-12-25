// ---
// title: frontend/src/components/layout/nav-config.ts
// description: '정산 서비스 핵심 기능 메뉴와 엔지니어링 실험실 메뉴를 명시적으로 분리 정의하는 내비게이션 단일 정본'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 정산 업무 화면과 동시성·카오스·UX A/B 실험 화면이 하나의 평탄한 메뉴 목록에 섞여 있으면
//   사용자가 기능 경계와 실험 검증 목적을 직관적으로 구분하기 어렵다.
// [동작] CORE_PRODUCT_NAV_ITEMS(7개 정산 기능)와 ENGINEERING_LAB_NAV_ITEMS(4개 실험실)를 별도 그룹으로
//   정의하고, 현재 경로가 속한 워크스페이스(product vs labs)와 활성 항목을 해석하는 순수 헬퍼를 제공한다.
// [확인] src/app/_components/console-shell.test.tsx 및 e2e/auth-and-navigation.spec.ts로 검증한다.
// [한계] 신규 페이지 추가 시 본 파일과 frontend/src/lib/seo/site-config.ts를 함께 갱신해야 한다.

import {
  Activity,
  BookOpen,
  Compass,
  FileSpreadsheet,
  FlaskConical,
  Gauge,
  Layers,
  LayoutDashboard,
  Receipt,
  Scale,
  Settings,
  Sliders,
} from "lucide-react";
import type { SettlebookFeatureKey } from "@/api/types";

export type NavWorkspaceGroup = "product" | "labs";

export interface NavItem {
  readonly href: string;
  readonly label: string;
  readonly sub: string;
  readonly feature: SettlebookFeatureKey;
  readonly group: NavWorkspaceGroup;
  readonly trackId: string;
  readonly icon: typeof LayoutDashboard;
}

export const OVERVIEW_NAV: NavItem = {
  href: "/",
  label: "통합 대시보드",
  sub: "Overview",
  feature: "dashboard_overview",
  group: "product",
  trackId: "nav-overview",
  icon: LayoutDashboard,
};

export const CORE_PRODUCT_NAV_ITEMS: readonly NavItem[] = [
  OVERVIEW_NAV,
  {
    href: "/ledgers",
    label: "일별 정산 · 복식부기 원장",
    sub: "Ledgers & T-Account",
    feature: "ledger_explorer",
    group: "product",
    trackId: "nav-ledgers",
    icon: BookOpen,
  },
  {
    href: "/orders",
    label: "주문 검색 · 부분 환불",
    sub: "Orders & Refunds",
    feature: "ledger_explorer",
    group: "product",
    trackId: "nav-orders",
    icon: Receipt,
  },
  {
    href: "/rules",
    label: "정산 규칙 · 시뮬레이터",
    sub: "Versioned Rules",
    feature: "rule_studio",
    group: "product",
    trackId: "nav-rules",
    icon: Sliders,
  },
  {
    href: "/reconciliation",
    label: "3자 차액 대사",
    sub: "3-Way Audit",
    feature: "reconciliation_audit",
    group: "product",
    trackId: "nav-reconciliation",
    icon: Scale,
  },
  {
    href: "/vouchers",
    label: "회계 전표 · 회로 차단기",
    sub: "ERP Dispatch",
    feature: "voucher_dispatch",
    group: "product",
    trackId: "nav-vouchers",
    icon: FileSpreadsheet,
  },
  {
    href: "/admin",
    label: "운영 관리 · 비밀키 회전",
    sub: "Admin & Secrets",
    feature: "dashboard_overview",
    group: "product",
    trackId: "nav-admin",
    icon: Settings,
  },
];

export const ENGINEERING_LAB_NAV_ITEMS: readonly NavItem[] = [
  {
    href: "/labs",
    label: "실험실 맵 · 기능↔장애 매트릭스",
    sub: "Feature-to-Lab Map",
    feature: "dashboard_overview",
    group: "labs",
    trackId: "nav-labs-hub",
    icon: Compass,
  },
  {
    href: "/labs/concurrency",
    label: "동시성 · 락 · 균형 실험실",
    sub: "Concurrency & Locks",
    feature: "reconciliation_audit",
    group: "labs",
    trackId: "nav-concurrency-lab",
    icon: Gauge,
  },
  {
    href: "/labs/simulator",
    label: "웹훅 · 카오스 장애 실험실",
    sub: "Webhooks & Chaos",
    feature: "chaos_simulator",
    group: "labs",
    trackId: "nav-simulator",
    icon: FlaskConical,
  },
  {
    href: "/labs/ux-analytics",
    label: "UX 태깅 · A/B 리포트 실험실",
    sub: "UX & OpenFeature A/B",
    feature: "dashboard_overview",
    group: "labs",
    trackId: "nav-ux-analytics",
    icon: Activity,
  },
  {
    href: "/labs/caching",
    label: "캐싱 전략 · 계층도 실험실",
    sub: "6-Layer Caching & Pull",
    feature: "dashboard_overview",
    group: "labs",
    trackId: "nav-caching-lab",
    icon: Layers,
  },
];

export const ALL_NAV_ITEMS: readonly NavItem[] = [
  ...CORE_PRODUCT_NAV_ITEMS,
  ...ENGINEERING_LAB_NAV_ITEMS,
];

export function resolveWorkspaceGroup(pathname: string): NavWorkspaceGroup {
  return pathname === "/labs" || pathname.startsWith("/labs/") ? "labs" : "product";
}

export function resolveCurrentNav(pathname: string, visibleItems: readonly NavItem[]): NavItem {
  return (
    visibleItems.find((item) => item.href === pathname) ??
    ALL_NAV_ITEMS.find((item) => item.href === pathname) ??
    OVERVIEW_NAV
  );
}
