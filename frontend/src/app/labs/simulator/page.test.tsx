// ---
// title: frontend/src/app/labs/simulator/page.test.tsx
// description: '외부 시뮬레이터 화면의 응답 로그 최신순·8건 상한·같은 밀리초 연속 발송 키 충돌·권한 분기 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-23'
// ---
// [왜] 응답 로그는 가장 최근 발송이 맨 위에 와야 하고 8건까지만 남아야 하며, 로그 키가 시각에 묶여 있으면 같은
//   밀리초에 연달아 발송될 때 React 키가 겹쳐 로그가 사라지거나 순서가 꼬인다.
// [동작] 준비: apiClient·useAuth 모의, Date를 한 시점에 고정(같은 밀리초 재현) → 실행: 시나리오 버튼 연속 클릭 →
//   단언: 로그 제목 순서(최신 우선), 9회 발송 후 로그 8건, 콘솔 경고 없음(setup.ts), 읽기 전용이면 버튼 비활성화.
// [확인] cd frontend && npx vitest run src/app/labs/simulator
// [한계] 장애 주입(카오스) 제어 버튼과 커스텀 발송기 입력 검증은 이 파일에서 다루지 않는다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import type { DispatchResult } from "@/api/types";
import { useAuth } from "@/components/auth-provider";
import { authValue } from "@/test/fixtures";
import SimulatorPage from "./page";

const api = vi.hoisted(() => ({
  getChaosState: vi.fn<typeof apiClient.getChaosState>(),
  setChaosState: vi.fn<typeof apiClient.setChaosState>(),
  dispatchSimulatedWebhook: vi.fn<typeof apiClient.dispatchSimulatedWebhook>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

const DISPATCHED: DispatchResult = {
  platformCode: "BAEMIN_SIM",
  endpoint: "/webhooks/baemin",
  dispatchedCount: 1,
  statusCodes: [202],
  responses: ['{"accepted":true}'],
};

const BAEMIN_LOG = "배민 정상 주문 완료 (중첩 camelCase)";
const COUPANG_LOG = "쿠팡이츠 정상 주문 완료 (평면 snake_case)";

function logTitles(): string[] {
  return screen.getAllByText(/정상 주문 완료/).map((el) => el.textContent);
}

async function clickAndWait(name: RegExp, expectedCalls: number): Promise<void> {
  fireEvent.click(screen.getByRole("button", { name }));
  await waitFor(() => expect(api.dispatchSimulatedWebhook).toHaveBeenCalledTimes(expectedCalls));
  await waitFor(() => expect(screen.getByRole<HTMLButtonElement>("button", { name }).disabled).toBe(false));
}

describe("SimulatorPage response log", () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    vi.mocked(useAuth).mockReturnValue(authValue());
    api.getChaosState.mockResolvedValue({ erpFailureMode: "NONE", remainingFailures: 0, latencyMs: 0 });
    api.dispatchSimulatedWebhook.mockResolvedValue(DISPATCHED);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders the first-principles external simulator and chaos injection guide", async () => {
    render(<SimulatorPage />);
    await waitFor(() => expect(api.getChaosState).toHaveBeenCalled());
    const guide = screen.getByTestId("simulator-chaos-guide");
    expect(guide.textContent).toContain("왜 외부 시뮬레이터와 장애 주입 화면이 함께 필요한가?");
    expect(guide.textContent).toContain("HMAC-SHA256");
    expect(guide.textContent).toContain("Chaos Injection");
  });

  it("puts the most recent dispatch on top", async () => {
    render(<SimulatorPage />);
    await clickAndWait(/배민 정상 주문 발송/, 1);
    await clickAndWait(/쿠팡이츠 주문 발송/, 2);
    expect(logTitles()).toEqual([COUPANG_LOG, BAEMIN_LOG]);
  });

  it("keeps only the eight latest entries even when dispatches share one millisecond", async () => {
    render(<SimulatorPage />);
    for (let i = 1; i <= 9; i += 1) {
      await clickAndWait(/배민 정상 주문 발송/, i);
    }
    expect(screen.getByText("실시간 웹훅 발송 응답 로그 (8)")).toBeTruthy();
    expect(logTitles()).toHaveLength(8);
  });

  it("disables scenario buttons for read-only viewers", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<SimulatorPage />);
    await waitFor(() => expect(api.getChaosState).toHaveBeenCalled());
    const button = screen.getByRole<HTMLButtonElement>("button", { name: /배민 정상 주문 발송/ });
    expect(button.disabled).toBe(true);
    fireEvent.click(button);
    expect(api.dispatchSimulatedWebhook).not.toHaveBeenCalled();
  });

  it("dispatches YOGIYO_SIM envelope webhook preset with yogiyo secret", async () => {
    api.dispatchSimulatedWebhook.mockResolvedValueOnce({
      ...DISPATCHED,
      platformCode: "YOGIYO_SIM",
      endpoint: "/webhooks/yogiyo_sim/events",
    });
    render(<SimulatorPage />);
    await clickAndWait(/요기요 주문 발송/, 1);
    expect(api.dispatchSimulatedWebhook).toHaveBeenCalledWith(
      expect.objectContaining({
        platformCode: "YOGIYO_SIM",
        webhookSecret: "dev-yogiyo-hmac-secret",
      }),
      "access-token"
    );
    expect(screen.getByText(/요기요 정상 주문 완료/)).toBeTruthy();
  });
});
