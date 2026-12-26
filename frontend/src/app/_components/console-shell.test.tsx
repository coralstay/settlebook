// ---
// title: frontend/src/app/_components/console-shell.test.tsx
// description: '운영 콘솔 셸의 동적 크롬 로드·사이드바 메뉴 순서·권한별 숨김·전용 /login 및 공개 포털 우회 회귀 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 사이드바는 업무 흐름 순서로 그려져야 하고, 권한이 없는 메뉴를 숨겨도 남은 메뉴 순서가 유지되어야 하며,
//   전용 /login·공개 /tenants/* 경로와 미인증 상태에서는 동적 인증 크롬을 마운트하지 않아야 한다.
// [동작] 준비: useAuth·usePathname 모의 → 실행: ConsoleShell render → 단언: 동적 크롬 마운트 후 메뉴 순서,
//   기능 플래그 숨김, aria-current, 역할/환경 배지, /login·/tenants/* 우회, hydrating·미인증 분기.
// [확인] cd frontend && npx vitest run src/app/_components/console-shell.test.tsx
// [한계] 모바일 서랍 열림 애니메이션과 실제 Next.js 라우팅 이동은 Playwright E2E가 검증한다.

import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { useAuth, useAuthToasts } from "@/features/auth";
import { authToastsValue, authValue, makeAnalyticsTenantScope, makeSession } from "@/test/fixtures";
import { ConsoleShell } from "@/app/_components/console-shell";

const pathname = vi.hoisted(() => ({ current: "/" }));

vi.mock("next/navigation", () => ({ usePathname: () => pathname.current }));
vi.mock("@/features/auth/components/auth-provider", () => ({
  useAuth: vi.fn(),
  useAuthToasts: vi.fn(),
}));

const PRODUCT_MENUS = [
  "통합 대시보드",
  "일별 정산 · 복식부기 원장",
  "주문 검색 · 부분 환불",
  "정산 규칙 · 시뮬레이터",
  "3자 차액 대사",
  "회계 전표 · 회로 차단기",
  "운영 관리 · 비밀키 회전",
];

const LAB_MENUS = [
  "실험실 맵 · 기능↔장애 매트릭스",
  "동시성 · 락 · 균형 실험실",
  "웹훅 · 카오스 장애 실험실",
  "UX 태깅 · A/B 리포트 실험실",
  "캐싱 전략 · 계층도 실험실",
];

async function findMenuLabels(): Promise<string[]> {
  const navList = await screen.findAllByRole("navigation");
  const nav = navList[0];
  if (!nav) throw new Error("navigation not rendered");
  return within(nav)
    .getAllByRole("link")
    .map((link) => link.querySelector("p")?.textContent ?? "");
}

describe("ConsoleShell", () => {
  beforeEach(() => {
    pathname.current = "/";
    vi.mocked(useAuth).mockReturnValue(authValue());
    vi.mocked(useAuthToasts).mockReturnValue(authToastsValue());
  });

  it("renders only core product menus on product routes with a workspace switcher to labs", async () => {
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(await findMenuLabels()).toEqual(PRODUCT_MENUS);
    expect(screen.getByText("정산 서비스 기능")).toBeTruthy();
    expect(screen.queryByText("엔지니어링 실험실")).toBeNull();
    expect(screen.getByTestId("workspace-switch-product").getAttribute("href")).toBe("/");
    expect(screen.getByTestId("workspace-switch-labs").getAttribute("href")).toBe("/labs");
    expect(screen.getByTestId("workspace-group-badge").textContent).toBe("정산 기능");
    expect(screen.getByText("본문")).toBeTruthy();
  });

  it("renders only engineering lab menus and switches header badge on /labs/* routes", async () => {
    pathname.current = "/labs/ux-analytics";
    render(<ConsoleShell>실험 본문</ConsoleShell>);
    expect(await findMenuLabels()).toEqual(LAB_MENUS);
    expect(screen.getByText("엔지니어링 실험실")).toBeTruthy();
    expect(screen.queryByText("정산 서비스 기능")).toBeNull();
    expect(screen.getByTestId("workspace-group-badge").textContent).toBe("실험실");
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("UX 태깅 · A/B 리포트 실험실");
  });

  it("keeps the remaining order when features hide menus in each separated workspace", async () => {
    const hidden = new Set<SettlebookFeatureKey>(["rule_studio", "chaos_simulator"]);
    vi.mocked(useAuth).mockReturnValue(authValue({ hasFeature: (feature) => !hidden.has(feature) }));
    const { unmount } = render(<ConsoleShell>본문</ConsoleShell>);
    expect(await findMenuLabels()).toEqual([
      "통합 대시보드",
      "일별 정산 · 복식부기 원장",
      "주문 검색 · 부분 환불",
      "3자 차액 대사",
      "회계 전표 · 회로 차단기",
      "운영 관리 · 비밀키 회전",
    ]);
    unmount();

    pathname.current = "/labs";
    render(<ConsoleShell>실험 본문</ConsoleShell>);
    expect(await findMenuLabels()).toEqual([
      "실험실 맵 · 기능↔장애 매트릭스",
      "동시성 · 락 · 균형 실험실",
      "UX 태깅 · A/B 리포트 실험실",
      "캐싱 전략 · 계층도 실험실",
    ]);
  });

  it("marks only the current route and titles the header with it", async () => {
    pathname.current = "/reconciliation";
    render(<ConsoleShell>본문</ConsoleShell>);
    const navList = await screen.findAllByRole("navigation");
    const nav = navList[0];
    if (!nav) throw new Error("navigation not rendered");
    const current = within(nav)
      .getAllByRole("link")
      .filter((link) => link.getAttribute("aria-current") === "page");
    expect(current.map((link) => link.getAttribute("href"))).toEqual(["/reconciliation"]);
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("3자 차액 대사");
  });

  it("falls back to the dashboard title on unknown routes", async () => {
    pathname.current = "/unknown";
    render(<ConsoleShell>본문</ConsoleShell>);
    expect((await screen.findByRole("heading", { level: 1 })).textContent).toBe("통합 대시보드");
  });

  it("labels read-only viewers and shows the dev preview badge outside production", async () => {
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        session: makeSession({ role: "FINANCE_VIEWER" }),
        canWrite: false,
        capabilities: {
          environment: "dev",
          tenantId: "tenant-1",
          role: "FINANCE_VIEWER",
          features: {},
          releaseFlags: [],
          revision: "settlebook-api-00008-dev",
          experiments: { dashboard_insight_layout: "treatment" },
        },
        experimentVariant: () => "treatment",
      })
    );
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(await screen.findByText("읽기 전용")).toBeTruthy();
    expect(screen.getByTestId("dev-preview-badge").textContent).toBe("DEV PREVIEW (dev)");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("settlebook-api-00008-dev");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("A/B:treatment");
  });

  it("hides the dev preview badge in production", async () => {
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        capabilities: {
          environment: "prod",
          tenantId: "tenant-1",
          role: "TENANT_ADMIN",
          features: {},
          releaseFlags: [],
          revision: "settlebook-api-00008-prod",
          experiments: { dashboard_insight_layout: "control" },
        },
      })
    );
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(await screen.findByText("운영 쓰기 권한")).toBeTruthy();
    expect(screen.queryByTestId("dev-preview-badge")).toBeNull();
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("settlebook-api-00008-prod");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("A/B:control");
  });

  it("omits runtime revision badge safely if an older API revision omits the revision field", async () => {
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        capabilities: {
          environment: "prod",
          tenantId: "tenant-1",
          role: "TENANT_ADMIN",
          features: {},
          releaseFlags: [],
          revision: "",
          experiments: {},
        },
      })
    );
    render(<ConsoleShell>본문</ConsoleShell>);
    await screen.findByRole("heading", { level: 1 });
    expect(screen.queryByTestId("runtime-revision-badge")).toBeNull();
  });

  it("keeps the toast stack on the login screen so logout notices stay visible", async () => {
    const dismissToast = vi.fn();
    vi.mocked(useAuth).mockReturnValue(authValue({ session: null }));
    vi.mocked(useAuthToasts).mockReturnValue(
      authToastsValue({
        dismissToast,
        toasts: [{ id: 7, kind: "info", message: "안전하게 로그아웃되었습니다." }],
      })
    );
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(within(screen.getByRole("status")).getByText("안전하게 로그아웃되었습니다.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "알림 닫기" }));
    expect(dismissToast).toHaveBeenCalledWith(7);
    expect(await screen.findByLabelText("이메일")).toBeTruthy();
  });

  it("renders SUPER_ADMIN tenant switcher dropdown and switches active tenant scope", async () => {
    const setActiveTenantIdSpy = vi.fn();
    const listTenantsSpy = vi.spyOn(apiClient, "listAnalyticsTenants").mockResolvedValue([
      makeAnalyticsTenantScope({ tenantId: "tenant-alpha", tenantCode: "ALPHA_HQ", tenantName: "알파 본사" }),
      makeAnalyticsTenantScope({ tenantId: "tenant-beta", tenantCode: "BETA_HQ", tenantName: "베타 본사" }),
    ]);
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        session: makeSession({ role: "SUPER_ADMIN", tenantId: null }),
        activeTenantId: "tenant-alpha",
        setActiveTenantId: setActiveTenantIdSpy,
      })
    );

    render(<ConsoleShell>슈퍼관리자 본문</ConsoleShell>);

    const switcherSelect = await screen.findByLabelText("활성 테넌트 전환");
    fireEvent.change(switcherSelect, { target: { value: "tenant-beta" } });
    await waitFor(() => {
      expect(setActiveTenantIdSpy).toHaveBeenCalledWith("tenant-beta");
    });
    expect(listTenantsSpy).toHaveBeenCalledTimes(1);
  });

  it("renders public tenant landing routes and dedicated /login route without authenticated console chrome", () => {
    pathname.current = "/tenants/chicken-king";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: null, hydrating: false }));
    const { unmount } = render(<ConsoleShell>공개 테넌트 포털 본문</ConsoleShell>);
    expect(screen.getByText("공개 테넌트 포털 본문")).toBeTruthy();
    expect(screen.queryByRole("navigation")).toBeNull();
    expect(screen.queryByLabelText("이메일")).toBeNull();
    unmount();

    pathname.current = "/login";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: null, hydrating: false }));
    render(<ConsoleShell>전용 로그인 페이지 본문</ConsoleShell>);
    expect(screen.getByText("전용 로그인 페이지 본문")).toBeTruthy();
    expect(screen.queryByRole("navigation")).toBeNull();
  });

  it("shows the session check screen while hydrating and the login screen without a session", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ hydrating: true }));
    const { unmount } = render(<ConsoleShell>본문</ConsoleShell>);
    expect(screen.getByText("세션을 확인하는 중...")).toBeTruthy();
    expect(screen.queryByText("본문")).toBeNull();
    unmount();

    vi.mocked(useAuth).mockReturnValue(authValue({ session: null }));
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(screen.queryByText("본문")).toBeNull();
    expect(screen.queryByRole("navigation")).toBeNull();
    expect(await screen.findByLabelText("이메일")).toBeTruthy();
  });
});
