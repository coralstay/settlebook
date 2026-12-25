// ---
// title: frontend/src/app/labs/caching/page.test.tsx
// description: '캐싱 전략·계층도 실험실(/labs/caching)의 텔레메트리 로드, 6계층 계층도, 벤치마크 실행 및 금융 API 근거 검증 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] /labs/caching 페이지가 실시간 텔레메트리를 불러와 PostgreSQL 버퍼 히트율·4개 네임스페이스를 표시하고,
//   스탬피드 단일 비행 벤치마크 버튼 클릭 시 백엔드 API를 호출해 실측 판정을 렌더링하는지 검증해야 한다.
// [동작] apiClient.getCachingTelemetry와 apiClient.runCachingBenchmark를 스파이로 모의해 화면과 상호작용을 단언한다.
// [확인] npm --prefix frontend run test -- src/app/labs/caching/page.test.tsx
// [한계] 실제 PostgreSQL·Valkey 컨테이너 통신은 백엔드 CachingStrategyIntegrationTest와 실스택 검증이 담당한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import { useAuth } from "@/features/auth";
import { makeCacheBenchmarkResult, makeCachingTelemetry, TENANT_ID } from "@/test/builders";
import { authValue } from "@/test/fixtures";
import CachingLabPage from "./page";

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));

describe("CachingLabPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.mocked(useAuth).mockReturnValue(authValue());
  });

  it("loads live caching telemetry, renders 6-layer diagram and executes stampede benchmark", async () => {
    vi.spyOn(apiClient, "getCachingTelemetry").mockResolvedValue(makeCachingTelemetry());
    const runSpy = vi
      .spyOn(apiClient, "runCachingBenchmark")
      .mockResolvedValue(makeCacheBenchmarkResult());

    render(<CachingLabPage />);

    expect(await screen.findByTestId("pg-buffer-hit-ratio")).toBeTruthy();
    expect(screen.getAllByTestId("control-metric-card")).toHaveLength(3);
    expect(screen.getByTestId("control-plane-3-metrics").textContent).toContain("cache_fallthrough_ratio");
    expect(screen.getByTestId("control-plane-3-metrics").textContent).toContain("db_saturation");
    expect(screen.getByTestId("control-plane-3-metrics").textContent).toContain("shed_rate");
    expect(screen.getByTestId("control-plane-3-metrics").textContent).toContain("9.52%");
    expect(screen.getByTestId("pg-buffer-hit-ratio").textContent).toContain("99.40%");
    expect(screen.getByText(/End-to-End 6계층 캐싱 계층도/)).toBeTruthy();
    expect(screen.getByText(/Stripe \(2026-12-24 직접 실측\)/)).toBeTruthy();
    expect(screen.getByText(/설계 ↔ 구현 10항목 자동 · 실스택 검증 매트릭스/)).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /20스레드 스탬피드 단일 비행 실측/ }));

    await waitFor(() => {
      expect(runSpy).toHaveBeenCalledWith("access-token", {
        scenario: "STAMPEDE_SINGLE_FLIGHT",
        concurrency: 20,
        tenantId: TENANT_ID,
      });
    });
    expect(await screen.findByTestId("caching-benchmark-results")).toBeTruthy();
    expect(screen.getByText(/PASS \(<= 2,000 ms\)/)).toBeTruthy();
  });
});
