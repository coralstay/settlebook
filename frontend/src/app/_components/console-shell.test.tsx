// ---
// title: frontend/src/app/_components/console-shell.test.tsx
// description: '운영 콘솔 셸의 사이드바 메뉴 순서·권한별 숨김·현재 화면 표시·세션 분기 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 사이드바는 업무 흐름(대시보드 → 원장 → 규칙 → 대사 → 전표 → 시뮬레이터) 순서로 그려져야 하고, 권한이 없는
//   메뉴를 숨겨도 남은 메뉴의 순서가 바뀌면 안 되며, 머리글 제목은 현재 경로와 일치해야 한다.
// [동작] 준비: useAuth·usePathname 모의 → 실행: ConsoleShell render → 단언: 메뉴 라벨 순서, 기능 플래그로 숨긴 뒤
//   남은 순서, aria-current 대상, h1 제목, 읽기 전용 배지, 개발 미리보기 배지, 세션 확인 중·로그인 화면 분기.
// [확인] cd frontend && npx vitest run src/app/_components/console-shell.test.tsx
// [한계] 모바일 서랍 열림 애니메이션과 실제 Next.js 라우팅 이동은 검증하지 않는다.

import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import type { SettlebookFeatureKey } from "@/api/types";
import { useAuth } from "@/features/auth";
import { authValue, makeAnalyticsTenantScope, makeSession } from "@/test/fixtures";
import { ConsoleShell } from "@/app/_components/console-shell";

const pathname = vi.hoisted(() => ({ current: "/" }));

vi.mock("next/navigation", () => ({ usePathname: () => pathname.current }));
vi.mock("@/features/auth/components/auth-provider", () => ({ useAuth: vi.fn() }));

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

function menuLabels(): string[] {
  const nav = screen.getAllByRole("navigation")[0];
  if (!nav) throw new Error("navigation not rendered");
  return within(nav)
    .getAllByRole("link")
    .map((link) => link.querySelector("p")?.textContent ?? "");
}

describe("ConsoleShell", () => {
  beforeEach(() => {
    pathname.current = "/";
    vi.mocked(useAuth).mockReturnValue(authValue());
  });

  it("renders only core product menus on product routes with a workspace switcher to labs", () => {
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(menuLabels()).toEqual(PRODUCT_MENUS);
    expect(screen.getByText("정산 서비스 기능")).toBeTruthy();
    expect(screen.queryByText("엔지니어링 실험실")).toBeNull();
    expect(screen.getByTestId("workspace-switch-product").getAttribute("href")).toBe("/");
    expect(screen.getByTestId("workspace-switch-labs").getAttribute("href")).toBe("/labs");
    expect(screen.getByTestId("workspace-group-badge").textContent).toBe("정산 기능");
    expect(screen.getByText("본문")).toBeTruthy();
  });

  it("renders only engineering lab menus and switches header badge on /labs/* routes", () => {
    pathname.current = "/labs/ux-analytics";
    render(<ConsoleShell>실험 본문</ConsoleShell>);
    expect(menuLabels()).toEqual(LAB_MENUS);
    expect(screen.getByText("엔지니어링 실험실")).toBeTruthy();
    expect(screen.queryByText("정산 서비스 기능")).toBeNull();
    expect(screen.getByTestId("workspace-group-badge").textContent).toBe("실험실");
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("UX 태깅 · A/B 리포트 실험실");
  });

  it("keeps the remaining order when features hide menus in each separated workspace", () => {
    const hidden = new Set<SettlebookFeatureKey>(["rule_studio", "chaos_simulator"]);
    vi.mocked(useAuth).mockReturnValue(authValue({ hasFeature: (f) => !hidden.has(f) }));
    const { unmount } = render(<ConsoleShell>본문</ConsoleShell>);
    expect(menuLabels()).toEqual([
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
    expect(menuLabels()).toEqual([
      "실험실 맵 · 기능↔장애 매트릭스",
      "동시성 · 락 · 균형 실험실",
      "UX 태깅 · A/B 리포트 실험실",
      "캐싱 전략 · 계층도 실험실",
    ]);
  });

  it("marks only the current route and titles the header with it", () => {
    pathname.current = "/reconciliation";
    render(<ConsoleShell>본문</ConsoleShell>);
    const nav = screen.getAllByRole("navigation")[0];
    if (!nav) throw new Error("navigation not rendered");
    const current = within(nav).getAllByRole("link").filter((link) => link.getAttribute("aria-current") === "page");
    expect(current.map((link) => link.getAttribute("href"))).toEqual(["/reconciliation"]);
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("3자 차액 대사");
  });

  it("falls back to the dashboard title on unknown routes", () => {
    pathname.current = "/unknown";
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("통합 대시보드");
  });

  it("labels read-only viewers and shows the dev preview badge outside production", () => {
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
    expect(screen.getByText("읽기 전용")).toBeTruthy();
    expect(screen.getByTestId("dev-preview-badge").textContent).toBe("DEV PREVIEW (dev)");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("settlebook-api-00008-dev");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("A/B:treatment");
  });

  it("hides the dev preview badge in production", () => {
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
    expect(screen.queryByTestId("dev-preview-badge")).toBeNull();
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("settlebook-api-00008-prod");
    expect(screen.getByTestId("runtime-revision-badge").textContent).toContain("A/B:control");
    expect(screen.getByText("운영 쓰기 권한")).toBeTruthy();
  });

  it("omits runtime revision badge safely if an older API revision omits the revision field", () => {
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
    expect(screen.queryByTestId("runtime-revision-badge")).toBeNull();
  });

  it("keeps the toast stack on the login screen so logout notices stay visible", () => {
    const dismissToast = vi.fn();
    vi.mocked(useAuth).mockReturnValue(
      authValue({ session: null, dismissToast, toasts: [{ id: 7, kind: "info", message: "안전하게 로그아웃되었습니다." }] })
    );
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(within(screen.getByRole("status")).getByText("안전하게 로그아웃되었습니다.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "알림 닫기" }));
    expect(dismissToast).toHaveBeenCalledWith(7);
  });

  it("renders SUPER_ADMIN tenant switcher dropdown and switches active tenant scope", async () => {
    const setActiveTenantIdSpy = vi.fn();
    vi.spyOn(apiClient, "listAnalyticsTenants").mockResolvedValue([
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
  });

  it("renders public tenant landing routes directly without forcing login", () => {
    pathname.current = "/tenants/chicken-king";
    vi.mocked(useAuth).mockReturnValue(authValue({ session: null, hydrating: false }));
    render(<ConsoleShell>공개 테넌트 포털 본문</ConsoleShell>);
    expect(screen.getByText("공개 테넌트 포털 본문")).toBeTruthy();
    expect(screen.queryByRole("navigation")).toBeNull();
    expect(screen.queryByLabelText("이메일")).toBeNull();
  });

  it("shows the session check screen while hydrating and the login screen without a session", () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ hydrating: true }));
    const { unmount } = render(<ConsoleShell>본문</ConsoleShell>);
    expect(screen.getByText("세션을 확인하는 중...")).toBeTruthy();
    expect(screen.queryByText("본문")).toBeNull();
    unmount();

    vi.mocked(useAuth).mockReturnValue(authValue({ session: null }));
    render(<ConsoleShell>본문</ConsoleShell>);
    expect(screen.queryByText("본문")).toBeNull();
    expect(screen.queryByRole("navigation")).toBeNull();
    expect(screen.getByLabelText("이메일")).toBeTruthy();
  });
});
