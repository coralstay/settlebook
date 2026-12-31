// ---
// title: frontend/src/features/overview/model/role-onboarding-guide.test.tsx
// description: '역할별 온보딩 단계 계산 모델과 대시보드 하단 온보딩 패널의 역할·기능 플래그 필터링 회귀 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-31'
// updated_date: '2027-01-01'
// ---
// [왜] 역할과 기능 플래그에 맞지 않는 링크가 대시보드 온보딩 패널에 노출되면 권한 오류나 비활성 기능 진입이 발생한다.
// [동작] SUPER_ADMIN·TENANT_ADMIN·FINANCE_VIEWER·null 역할과 기능 플래그 차단 조건으로 모델 및 컴포넌트 출력을 검증한다.
// [확인] cd frontend && npx vitest run src/features/overview/model/role-onboarding-guide.test.tsx
// [한계] 실제 라우팅 이동 후 백엔드 인가 응답은 Playwright E2E 및 백엔드 통합 테스트가 검증한다.

import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { SettlebookFeatureKey } from "@/api/types";
import { OverviewOnboardingPanel } from "@/features/overview/components/overview-onboarding-panel";
import { resolveRoleOnboardingGuide } from "@/features/overview/model/role-onboarding-guide";

const allowAllFeatures = (): boolean => true;

describe("resolveRoleOnboardingGuide", () => {
  it("returns tenant provisioning first for SUPER_ADMIN", () => {
    const guide = resolveRoleOnboardingGuide("SUPER_ADMIN", allowAllFeatures);
    expect(guide.roleCode).toBe("SUPER_ADMIN");
    expect(guide.steps.map((step) => step.href)).toEqual([
      "/tenants",
      "/rules",
      "/reconciliation",
      "/settings/security",
    ]);
  });

  it("returns operational ledger-to-voucher workflow for TENANT_ADMIN", () => {
    const guide = resolveRoleOnboardingGuide("TENANT_ADMIN", allowAllFeatures);
    expect(guide.roleCode).toBe("TENANT_ADMIN");
    expect(guide.steps.map((step) => step.href)).toEqual([
      "/ledgers",
      "/rules",
      "/reconciliation",
      "/vouchers",
    ]);
  });

  it("defaults null role to read-only FINANCE_VIEWER guide without admin-only routes", () => {
    const guide = resolveRoleOnboardingGuide(null, allowAllFeatures);
    expect(guide.roleCode).toBe("FINANCE_VIEWER");
    expect(guide.steps.map((step) => step.href)).toEqual([
      "/ledgers",
      "/reconciliation",
      "/vouchers",
      "/settings/security",
    ]);
  });

  it("omits steps whose required feature flag is disabled", () => {
    const hasFeature = (feature: SettlebookFeatureKey): boolean =>
      feature !== "reconciliation_audit" && feature !== "rule_studio";
    const guide = resolveRoleOnboardingGuide("TENANT_ADMIN", hasFeature);
    expect(guide.steps.map((step) => step.href)).toEqual(["/ledgers", "/vouchers"]);
  });
});

describe("OverviewOnboardingPanel", () => {
  it("renders role label, boundary summary, and feature-gated quick links", () => {
    const { container } = render(
      <OverviewOnboardingPanel
        role="TENANT_ADMIN"
        hasFeature={(feature) => feature !== "reconciliation_audit"}
      />
    );
    expect(screen.getByTestId("overview-role-onboarding-panel")).toBeTruthy();
    expect(screen.getByText("가맹 본사 관리자 (TENANT_ADMIN)")).toBeTruthy();
    expect(container.querySelector('a[href="/ledgers"]')).toBeTruthy();
    expect(container.querySelector('a[href="/reconciliation"]')).toBeNull();
  });
});
