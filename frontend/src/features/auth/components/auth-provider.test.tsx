// ---
// title: frontend/src/features/auth/components/auth-provider.test.tsx
// description: '인증 컨텍스트의 세션 복원·권한 맵·로그인/로그아웃·토스트 순서와 상한·자동 닫힘·탭 간 동기화·선제 갱신 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-27'
// ---
// [왜] 모든 화면이 AuthProvider의 세션·권한·알림에 기대므로, 새로고침 시 세션 복원, 다른 탭 로그아웃 반영, 만료 전 갱신,
//   알림 표시 순서가 깨지면 콘솔 전체가 잘못된 권한으로 동작하거나 알림이 뒤섞인다.
// [동작] 준비: apiClient 모의, 가짜 BroadcastChannel 스텁, 필요 시 가짜 타이머 → 실행: AuthProvider 아래 상태 표시용
//   컴포넌트 render, 버튼 클릭, 채널 메시지 주입, 시간 진행 → 단언: 세션·hydrating·canWrite·hasFeature, 토스트 순서·4건 상한·
//   4.5초 자동 닫힘, LOGGED_OUT·SESSION_UPDATED 반영, 만료 90초 전 refresh 호출, 로그아웃 실패 시에도 세션 비움.
// [확인] cd frontend && npx vitest run src/features/auth/components/auth-provider.test.tsx
// [한계] 실제 브라우저 탭 사이 BroadcastChannel 전달과 navigator.locks 직렬화는 jsdom에서 재현하지 않는다.

import { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { ApiError, isDefinitiveAuthRejection } from "@/api/http-error";
import {
  broadcastAuthEvent,
  registerSessionSyncHandler,
  subscribeAuthBroadcast,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
} from "@/api/session-sync";
import { makeSession } from "@/test/fixtures";
import { AuthProvider, useAuth, useAuthToasts } from "@/features/auth/components/auth-provider";

const mockPathname = vi.hoisted(() => ({ current: "/" }));

vi.mock("next/navigation", () => ({
  usePathname: () => mockPathname.current,
}));

const api = vi.hoisted(() => ({
  refresh: vi.fn<typeof apiClient.refresh>(),
  login: vi.fn<typeof apiClient.login>(),
  logout: vi.fn<typeof apiClient.logout>(),
  getCapabilities: vi.fn<typeof apiClient.getCapabilities>(),
}));

vi.mock("@/api/client", () => ({
  apiClient: api,
  ApiError,
  broadcastAuthEvent,
  invalidateInFlightAuthOperations: vi.fn(),
  isDefinitiveAuthRejection,
  registerSessionSyncHandler,
  subscribeAuthBroadcast,
  syncKnownSession,
  syncScopedSuperAdminTenantId,
}));

class FakeChannel {
  static instances: FakeChannel[] = [];
  onmessage: ((ev: MessageEvent) => void) | null = null;
  constructor(readonly name: string) {
    FakeChannel.instances.push(this);
  }
  postMessage(): void {
    // 테스트는 onmessage를 직접 호출해 다른 탭의 메시지를 흉내 낸다.
  }
  close(): void {
    // 닫힘 자체는 단언하지 않는다.
  }
  emit(data: unknown): void {
    this.onmessage?.({ data } as MessageEvent);
  }
}

function ToastProbeList() {
  const { toasts, dismissToast } = useAuthToasts();
  return (
    <ul>
      {toasts.map((t) => (
        <li key={t.id}>
          <span>{`${t.kind}:${t.message}`}</span>
          <button type="button" onClick={() => dismissToast(t.id)}>
            닫기-{t.message}
          </button>
        </li>
      ))}
    </ul>
  );
}

function Probe({ onAuthRender }: { readonly onAuthRender?: () => void }) {
  const auth = useAuth();
  onAuthRender?.();
  return (
    <div>
      <p data-testid="state">
        {auth.hydrating ? "hydrating" : auth.session ? `${auth.session.email}|${auth.session.role}` : "anonymous"}
      </p>
      <p data-testid="can-write">{String(auth.canWrite)}</p>
      <p data-testid="beta">{String(auth.hasFeature("dev_beta_analytics"))}</p>
      <p data-testid="ledger">{String(auth.hasFeature("ledger_explorer"))}</p>
      <p data-testid="ab-variant">{auth.experimentVariant("dashboard_insight_layout")}</p>
      <ToastProbeList />
      <button type="button" onClick={() => void auth.login("viewer@settlebook.dev", "pw")}>
        login
      </button>
      <button type="button" onClick={() => void auth.logout()}>
        logout
      </button>
      {[1, 2, 3, 4, 5].map((n) => (
        <button key={n} type="button" onClick={() => auth.notify("info", `알림${n}`)}>
          notify-{n}
        </button>
      ))}
    </div>
  );
}

async function flush(): Promise<void> {
  await act(async () => {
    await Promise.resolve();
  });
}

function toastTexts(): string[] {
  return screen.queryAllByRole("listitem").map((li) => li.querySelector("span")?.textContent ?? "");
}

describe("AuthProvider", () => {
  beforeEach(() => {
    mockPathname.current = "/";
    FakeChannel.instances = [];
    vi.clearAllMocks();
    vi.stubGlobal("BroadcastChannel", FakeChannel);
    api.getCapabilities.mockResolvedValue({
      environment: "prod",
      tenantId: "tenant-1",
      role: "TENANT_ADMIN",
      features: { ledger_explorer: true, dev_beta_analytics: true },
      releaseFlags: [],
      revision: "settlebook-api-00008-ab1",
      experiments: { dashboard_insight_layout: "treatment" },
    });
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("restores the session from the refresh cookie and loads server capabilities", async () => {
    api.refresh.mockResolvedValue(makeSession({ expiresAt: "2099-01-01T00:00:00Z" }));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    expect(screen.getByTestId("state").textContent).toBe("hydrating");
    await screen.findByText("admin@settlebook.dev|TENANT_ADMIN");
    expect(screen.getByTestId("can-write").textContent).toBe("true");
    await waitFor(() => expect(api.getCapabilities).toHaveBeenCalledWith("access-token"));
    expect(await screen.findByText("true", { selector: "[data-testid=beta]" })).toBeTruthy();
  });

  it("skips mount refresh call on public /tenants/* portal routes", () => {
    mockPathname.current = "/tenants/chicken-king";
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    expect(screen.getByTestId("state").textContent).toBe("anonymous");
    expect(api.refresh).not.toHaveBeenCalled();
  });

  it("falls back to anonymous with default production features when refresh fails", async () => {
    api.refresh.mockRejectedValue(new Error("no cookie"));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await screen.findByText("anonymous");
    expect(screen.getByTestId("can-write").textContent).toBe("false");
    expect(screen.getByTestId("beta").textContent).toBe("false");
    expect(screen.getByTestId("ledger").textContent).toBe("true");
    expect(api.getCapabilities).not.toHaveBeenCalled();
  });

  it("logs in as a read-only viewer and announces it", async () => {
    api.refresh.mockRejectedValue(new Error("no cookie"));
    api.login.mockResolvedValue(makeSession({ email: "viewer@settlebook.dev", role: "FINANCE_VIEWER", expiresAt: "2099-01-01T00:00:00Z" }));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await screen.findByText("anonymous");
    fireEvent.click(screen.getByRole("button", { name: "login" }));
    await screen.findByText("viewer@settlebook.dev|FINANCE_VIEWER");
    await flush();
    expect(screen.getByTestId("can-write").textContent).toBe("false");
    expect(toastTexts()).toEqual(["success:viewer@settlebook.dev (FINANCE_VIEWER) 계정으로 로그인되었습니다."]);
  });

  it("clears the session on logout even when the server call fails, and says so", async () => {
    api.refresh.mockResolvedValue(makeSession({ expiresAt: "2099-01-01T00:00:00Z" }));
    api.logout.mockRejectedValue(new Error("network down"));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await screen.findByText("admin@settlebook.dev|TENANT_ADMIN");
    fireEvent.click(screen.getByRole("button", { name: "logout" }));
    await screen.findByText("anonymous");
    expect(toastTexts()).toEqual(["error:서버 세션 종료를 확인하지 못했습니다. 이 브라우저의 세션은 비웠습니다."]);
  });

  it("keeps the four newest toasts oldest-first without re-rendering useAuth consumers on toast churn", async () => {
    vi.useFakeTimers();
    api.refresh.mockRejectedValue(new Error("no cookie"));
    const authRenderSpy = vi.fn();
    render(
      <AuthProvider>
        <Probe onAuthRender={authRenderSpy} />
      </AuthProvider>
    );
    await flush();
    const rendersBeforeToasts = authRenderSpy.mock.calls.length;
    for (const n of [1, 2, 3, 4, 5]) {
      fireEvent.click(screen.getByRole("button", { name: `notify-${n}` }));
    }
    expect(toastTexts()).toEqual(["info:알림2", "info:알림3", "info:알림4", "info:알림5"]);
    expect(authRenderSpy.mock.calls.length).toBe(rendersBeforeToasts);

    fireEvent.click(screen.getByRole("button", { name: "닫기-알림3" }));
    expect(toastTexts()).toEqual(["info:알림2", "info:알림4", "info:알림5"]);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(4_499);
    });
    expect(toastTexts()).toHaveLength(3);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1);
    });
    expect(toastTexts()).toEqual([]);
  });

  it("follows other tabs: LOGGED_OUT clears the session and SESSION_UPDATED restores it", async () => {
    api.refresh.mockResolvedValue(makeSession({ expiresAt: "2099-01-01T00:00:00Z" }));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await screen.findByText("admin@settlebook.dev|TENANT_ADMIN");
    const channel = FakeChannel.instances[0];
    if (!channel) throw new Error("BroadcastChannel not opened");
    expect(channel.name).toBe("settlebook-auth");

    act(() => channel.emit({ type: "LOGGED_OUT" }));
    expect(screen.getByTestId("state").textContent).toBe("anonymous");

    act(() => channel.emit({ type: "SESSION_UPDATED", session: makeSession({ email: "other@settlebook.dev", expiresAt: "2099-01-01T00:00:00Z" }) }));
    await flush();
    expect(screen.getByTestId("state").textContent).toBe("other@settlebook.dev|TENANT_ADMIN");

    act(() => channel.emit(null));
    expect(screen.getByTestId("state").textContent).toBe("other@settlebook.dev|TENANT_ADMIN");
  });

  it("refreshes the access token inside the jittered 90-120s window and preserves session on transient 503", async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-15T00:00:00Z"));
    api.refresh
      .mockResolvedValueOnce(makeSession({ expiresAt: "2026-12-15T00:15:00Z" }))
      .mockRejectedValueOnce(new ApiError("Database busy", 503))
      .mockRejectedValueOnce(new ApiError("Session revoked", 401));
    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await flush();
    expect(api.refresh).toHaveBeenCalledTimes(1);

    // Must not fire before 120 seconds prior to expiry (13m)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(15 * 60_000 - 120_000 - 1);
    });
    expect(api.refresh).toHaveBeenCalledTimes(1);

    // Must fire within the [120s, 90s] pre-expiry jitter window; 503 keeps the user logged in
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_001);
    });
    expect(api.refresh).toHaveBeenCalledTimes(2);
    expect(screen.getByTestId("state").textContent).toBe("admin@settlebook.dev|TENANT_ADMIN");

    // Bounded transient retry runs 30s later; definitive 401 logs the user out
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_000);
    });
    expect(api.refresh).toHaveBeenCalledTimes(3);
    expect(screen.getByTestId("state").textContent).toBe("anonymous");
  });

  it("does not refetch capabilities on same-principal token rotation while resetting cleanly across account switches", async () => {
    api.refresh.mockResolvedValue(makeSession({ accessToken: "token-a", expiresAt: "2099-01-01T00:00:00Z" }));
    api.getCapabilities
      .mockResolvedValueOnce({
        environment: "prod",
        tenantId: "tenant-a",
        role: "TENANT_ADMIN",
        features: { ledger_explorer: true, dev_beta_analytics: true },
        releaseFlags: [],
        revision: "settlebook-api-00008-ab1",
        experiments: { dashboard_insight_layout: "treatment" },
      })
      .mockResolvedValueOnce({
        environment: "prod",
        tenantId: "tenant-b",
        role: "FINANCE_VIEWER",
        features: { ledger_explorer: true, dev_beta_analytics: false },
        releaseFlags: [],
      } as unknown as Awaited<ReturnType<typeof apiClient.getCapabilities>>);

    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    await screen.findByText("true", { selector: "[data-testid=beta]" });
    expect(screen.getByTestId("ab-variant").textContent).toBe("treatment");

    const channel = FakeChannel.instances[0];
    if (!channel) throw new Error("BroadcastChannel not opened");

    // Same user & role rotating access token should reuse cached capabilities without refetching
    act(() =>
      channel.emit({
        type: "SESSION_UPDATED",
        session: makeSession({ accessToken: "token-a-rotated", expiresAt: "2099-01-02T00:00:00Z" }),
      })
    );
    await flush();
    expect(api.getCapabilities).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("beta").textContent).toBe("true");

    act(() => channel.emit({ type: "LOGGED_OUT" }));
    expect(screen.getByTestId("beta").textContent).toBe("false");
    expect(screen.getByTestId("ab-variant").textContent).toBe("control");

    act(() =>
      channel.emit({
        type: "SESSION_UPDATED",
        session: makeSession({
          accessToken: "token-b",
          email: "viewer@settlebook.dev",
          role: "FINANCE_VIEWER",
          expiresAt: "2099-01-01T00:00:00Z",
        }),
      })
    );
    await waitFor(() => expect(api.getCapabilities).toHaveBeenCalledWith("token-b"));
    expect(screen.getByTestId("beta").textContent).toBe("false");
    expect(screen.getByTestId("ab-variant").textContent).toBe("control");
  });

  it("restores the session under React 19 StrictMode without deadlocking in hydrating state", async () => {
    api.refresh.mockResolvedValue(makeSession({ expiresAt: "2099-01-01T00:00:00Z" }));
    render(
      <StrictMode>
        <AuthProvider>
          <Probe />
        </AuthProvider>
      </StrictMode>
    );
    expect(screen.getByTestId("state").textContent).toBe("hydrating");
    await screen.findByText("admin@settlebook.dev|TENANT_ADMIN");
    expect(screen.getByTestId("can-write").textContent).toBe("true");
  });

  it("refuses to be used outside the provider", () => {
    function Orphan() {
      useAuth();
      return null;
    }
    expect(() => render(<Orphan />)).toThrow("useAuth must be used inside AuthProvider");
  });
});
