// ---
// title: frontend/src/app/labs/ux-analytics/page.test.tsx
// description: 'UX 태깅 · OpenFeature A/B 리포트 실험실 페이지(/labs/ux-analytics)의 리포트 렌더링·샘플 전송·CSV 다운로드 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] UX 태깅 A/B 리포트 콘솔이 OpenFeature 변형 비교표·2표본 z-검정 판정·상위 요소 집계·샘플 버스트 전송·
//   CSV 다운로드를 오류 없이 수행하는지 컴포넌트 단위에서 보증해야 한다.
// [동작] apiClient와 useAuth를 모의해 리포트 초기 조회, 샘플 버스트 전송 클릭, CSV 다운로드 클릭을 검증한다.
// [확인] npm --prefix frontend run test -- src/app/labs/ux-analytics/page.test.tsx
// [한계] 실제 PostgreSQL RLS와 브라우저 PerformanceObserver는 백엔드 통합 테스트와 Playwright E2E가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import { useAuth } from "@/features/auth";
import {
  authValue,
  makeAcquisitionFunnelSummary,
  makeExperimentRolloutControl,
  makeIngestUxTelemetryResponse,
  makeSession,
  makeTenantAbExperiment,
  makeUxAbReport,
} from "@/test/fixtures";
import UxAnalyticsLabPage from "./page";

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));
vi.mock("@/lib/csv-download", () => ({ triggerCsvDownload: vi.fn() }));

describe("UxAnalyticsLabPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.mocked(useAuth).mockReturnValue(authValue());
  });

  it("renders backend OpenFeature A/B report, tenant experiment registry, runtime rollout control, sends sample burst, and exports CSV", async () => {
    const listExperimentsSpy = vi
      .spyOn(apiClient, "listTenantExperiments")
      .mockResolvedValue([makeTenantAbExperiment()]);
    const createExperimentSpy = vi.spyOn(apiClient, "createTenantExperiment").mockResolvedValue(
      makeTenantAbExperiment({
        experimentKey: "refund_cta_test",
        name: "부분 환불 하단 CTA 실험",
        hypothesis: "하단 고정 카드 노출 시 환불 전환율 상승",
        targetRoute: "/orders",
        controlVariant: "legacy_btn",
        treatmentVariant: "sticky_card",
        rolloutPercentage: 50,
        source: "TENANT_CUSTOM",
      })
    );
    const getReportSpy = vi.spyOn(apiClient, "getUxAbReport").mockResolvedValue(makeUxAbReport());
    const getControlSpy = vi
      .spyOn(apiClient, "getExperimentControl")
      .mockResolvedValue(makeExperimentRolloutControl());
    const getAcquisitionSummarySpy = vi
      .spyOn(apiClient, "getAcquisitionSummary")
      .mockResolvedValue(makeAcquisitionFunnelSummary());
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
      expect(screen.getByText(/테넌트별 A\/B 실험 설계 레지스트리/)).toBeTruthy();
      expect(screen.getByText(/런타임 OpenFeature A\/B 제어면/)).toBeTruthy();
      expect(screen.getByText(/유입 귀속 · 로그인 전환 퍼널/)).toBeTruthy();
      expect(screen.getByText(/최소 표본 크기 · 예상 실험 기간 계산기/)).toBeTruthy();
      expect(screen.getByTestId("srm-status-badge").textContent).toContain("배분 비율 정상");
    });
    expect(listExperimentsSpy).toHaveBeenCalledTimes(1);
    expect(getReportSpy).toHaveBeenCalledTimes(1);
    expect(getControlSpy).toHaveBeenCalledTimes(1);
    expect(getAcquisitionSummarySpy).toHaveBeenCalledTimes(1);
    expect(screen.getByText("velog.io")).toBeTruthy();
    expect(screen.getAllByText("ab-treatment-recon-cta").length).toBeGreaterThanOrEqual(2);

    fireEvent.click(screen.getByRole("button", { name: /새 A\/B 실험 설계 추가/ }));
    fireEvent.change(screen.getByPlaceholderText(/refund_cta_test/), {
      target: { value: "refund_cta_test" },
    });
    fireEvent.change(screen.getByPlaceholderText(/부분 환불 하단 고정 CTA 실험/), {
      target: { value: "부분 환불 하단 CTA 실험" },
    });
    fireEvent.change(screen.getByPlaceholderText(/부분 환불 CTA를 하단 고정 카드로/), {
      target: { value: "하단 고정 카드 노출 시 환불 전환율 상승" },
    });
    fireEvent.click(screen.getByRole("button", { name: /실험 설계 저장 및 즉시 활성화/ }));

    await waitFor(() => {
      expect(createExperimentSpy).toHaveBeenCalledWith(
        expect.any(String),
        expect.objectContaining({
          experimentKey: "refund_cta_test",
          name: "부분 환불 하단 CTA 실험",
        })
      );
    });

    const promoteButton = await screen.findByRole("button", { name: /Treatment 100% 승격/ });
    fireEvent.click(promoteButton);
    await waitFor(() => {
      expect(updateControlSpy).toHaveBeenCalledWith(
        expect.any(String),
        "refund_cta_test",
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

  it("loads analytics report and experiments with activeTenantId query param for SUPER_ADMIN", async () => {
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        session: makeSession({ role: "SUPER_ADMIN", tenantId: null }),
        activeTenantId: "tenant-super-target",
      })
    );
    const listExperimentsSpy = vi
      .spyOn(apiClient, "listTenantExperiments")
      .mockResolvedValue([makeTenantAbExperiment()]);
    const getReportSpy = vi.spyOn(apiClient, "getUxAbReport").mockResolvedValue(makeUxAbReport());
    const getControlSpy = vi
      .spyOn(apiClient, "getExperimentControl")
      .mockResolvedValue(makeExperimentRolloutControl());
    const getAcquisitionSpy = vi
      .spyOn(apiClient, "getAcquisitionSummary")
      .mockResolvedValue(makeAcquisitionFunnelSummary());

    render(<UxAnalyticsLabPage />);

    await waitFor(() => {
      expect(listExperimentsSpy).toHaveBeenCalledWith(
        expect.any(String),
        expect.any(AbortSignal),
        "tenant-super-target"
      );
      expect(getReportSpy).toHaveBeenCalledWith(
        expect.any(String),
        "dashboard_insight_layout",
        14,
        expect.any(AbortSignal),
        "tenant-super-target"
      );
      expect(getControlSpy).toHaveBeenCalledWith(
        expect.any(String),
        "dashboard_insight_layout",
        expect.any(AbortSignal),
        "tenant-super-target"
      );
      expect(getAcquisitionSpy).toHaveBeenCalledWith(
        expect.any(String),
        14,
        expect.any(AbortSignal),
        "tenant-super-target"
      );
    });
  });
});
