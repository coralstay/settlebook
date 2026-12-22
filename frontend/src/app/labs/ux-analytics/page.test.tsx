// ---
// title: frontend/src/app/labs/ux-analytics/page.test.tsx
// description: 'UX 태깅 · OpenFeature A/B 리포트 실험실 페이지(/labs/ux-analytics)의 리포트 렌더링·샘플 전송·CSV 다운로드 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] UX 태깅 A/B 리포트 콘솔이 OpenFeature 변형 비교표·2표본 z-검정 판정·상위 요소 집계·샘플 버스트 전송·
//   CSV 다운로드를 오류 없이 수행하는지 컴포넌트 단위에서 보증해야 한다.
// [동작] apiClient와 useAuth를 모의해 리포트 초기 조회, 샘플 버스트 전송 클릭, CSV 다운로드 클릭을 검증한다.
// [확인] npm --prefix frontend run test -- src/app/labs/ux-analytics/page.test.tsx
// [한계] 실제 PostgreSQL RLS와 브라우저 PerformanceObserver는 백엔드 통합 테스트와 Playwright E2E가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  authValue,
  makeExperimentRolloutControl,
  makeIngestUxTelemetryResponse,
  makeUxAbReport,
} from "@/test/fixtures";
import UxAnalyticsLabPage from "./page";

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/lib/csv-download", () => ({ triggerCsvDownload: vi.fn() }));

describe("UxAnalyticsLabPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.mocked(useAuth).mockReturnValue(authValue());
  });

  it("renders backend OpenFeature A/B report, runtime rollout control, sends sample burst, and exports CSV", async () => {
    const getReportSpy = vi.spyOn(apiClient, "getUxAbReport").mockResolvedValue(makeUxAbReport());
    const getControlSpy = vi
      .spyOn(apiClient, "getExperimentControl")
      .mockResolvedValue(makeExperimentRolloutControl());
    const updateControlSpy = vi.spyOn(apiClient, "updateExperimentControl").mockResolvedValue(
      makeExperimentRolloutControl({
        rolloutPercentage: 100,
        status: "PROMOTED_TREATMENT",
        source: "TENANT_DB_OVERRIDE",
        version: 1,
      })
    );
    const ingestSpy = vi
      .spyOn(apiClient, "ingestUxEvents")
      .mockResolvedValue(makeIngestUxTelemetryResponse());
    const csvSpy = vi.spyOn(apiClient, "downloadUxAbReportCsv").mockResolvedValue("section,key\r\nVARIANT,control\r\n");

    render(<UxAnalyticsLabPage />);

    await waitFor(() => {
      expect(screen.getByText(/통계적 유의 승리/)).toBeTruthy();
      expect(screen.getByText(/런타임 OpenFeature A\/B 제어면/)).toBeTruthy();
    });
    expect(getReportSpy).toHaveBeenCalledTimes(1);
    expect(getControlSpy).toHaveBeenCalledTimes(1);
    expect(screen.getByText("ab-treatment-recon-cta")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Treatment 100% 승격/ }));
    await waitFor(() => {
      expect(updateControlSpy).toHaveBeenCalledWith(
        expect.any(String),
        "dashboard_insight_layout",
        expect.objectContaining({ action: "PROMOTE_TREATMENT", rolloutPercentage: 100 })
      );
    });

    fireEvent.click(screen.getByRole("button", { name: /샘플 A\/B 전환 태그 전송/ }));
    await waitFor(() => {
      expect(ingestSpy).toHaveBeenCalledTimes(1);
    });

    fireEvent.click(screen.getByRole("button", { name: /CSV 리포트/ }));
    await waitFor(() => {
      expect(csvSpy).toHaveBeenCalledTimes(1);
    });
  });
});
