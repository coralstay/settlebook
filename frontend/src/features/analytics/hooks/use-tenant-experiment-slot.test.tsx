// ---
// title: frontend/src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx
// description: '다중 화면 실험 슬롯 훅(useTenantExperimentSlot)의 변형 해석·ASSIGNED 노출 1회 기록·전환 이벤트 전송 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 다중 화면 실험 슬롯 훅이 리렌더링 시 중복 노출 이벤트를 발생시키지 않고 올바른 experimentKey로
//   ASSIGNED 노출 및 전환 이벤트를 전송하는지 단위 테스트로 고정 검증해야 한다.
// [동작] useAuth와 useUxTelemetry를 모의해 슬롯 훅을 렌더링하고 ASSIGNED 1회 호출 및 전환 버튼 클릭 시
//   CTA_CONVERSION 전송을 단언한다.
// [확인] npm --prefix frontend run test -- src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx
// [한계] 실제 브라우저 IntersectionObserver 뷰포트 교차는 Playwright 환경에서 검증한다.

import { fireEvent, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { useUxTelemetryActions } from "@/features/analytics/components/ux-telemetry-provider";
import { useAuth } from "@/features/auth";
import { authValue, makeSession } from "@/test/fixtures";
import { useTenantExperimentSlot } from "@/features/analytics/hooks/use-tenant-experiment-slot";

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));
vi.mock("@/features/analytics/components/ux-telemetry-provider", () => ({ useUxTelemetryActions: vi.fn() }));

function SampleExperimentSlotComponent() {
  const { variant, observeVisibility, trackSlotConversion } = useTenantExperimentSlot(
    "orders_refund_guidance",
    "control"
  );
  return (
    <div ref={observeVisibility}>
      <span data-testid="slot-variant">{variant}</span>
      <button
        type="button"
        onClick={() => trackSlotConversion("order-refund-submit", "orders-refund-slot")}
      >
        환불 안내 확인
      </button>
    </div>
  );
}

describe("useTenantExperimentSlot", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("resolves assigned variant, records ASSIGNED exposure once, and tracks slot conversion", () => {
    const trackCustomEventSpy = vi.fn();
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        experimentVariant: (experimentKey, fallback = "control") =>
          experimentKey === "orders_refund_guidance" ? "treatment" : fallback,
      })
    );
    vi.mocked(useUxTelemetryActions).mockReturnValue({
      enabled: true,
      sessionId: "ux-slot-test-1",
      cohortId: "cohort-1",
      setEnabled: vi.fn(),
      trackCustomEvent: trackCustomEventSpy,
      flushNow: vi.fn(() => Promise.resolve(0)),
    });

    const { rerender } = render(<SampleExperimentSlotComponent />);
    rerender(<SampleExperimentSlotComponent />);

    expect(screen.getByTestId("slot-variant").textContent).toBe("treatment");
    expect(trackCustomEventSpy).toHaveBeenCalledTimes(1);
    expect(trackCustomEventSpy).toHaveBeenCalledWith({
      eventType: "EXPERIMENT_EXPOSURE",
      exposureStage: "ASSIGNED",
      experimentKey: "orders_refund_guidance",
    });

    fireEvent.click(screen.getByRole("button", { name: "환불 안내 확인" }));
    expect(trackCustomEventSpy).toHaveBeenCalledWith({
      eventType: "CTA_CONVERSION",
      trackId: "order-refund-submit",
      trackSection: "orders-refund-slot",
      elementRole: "button",
      experimentKey: "orders_refund_guidance",
    });
  });

  it("records ASSIGNED exposure for SUPER_ADMIN when an activeTenantId is selected", () => {
    const trackCustomEventSpy = vi.fn();
    vi.mocked(useAuth).mockReturnValue(
      authValue({
        session: makeSession({ role: "SUPER_ADMIN", tenantId: null }),
        activeTenantId: "tenant-super-scoped",
        experimentVariant: () => "treatment",
      })
    );
    vi.mocked(useUxTelemetryActions).mockReturnValue({
      enabled: true,
      sessionId: "ux-slot-super-1",
      cohortId: "cohort-super",
      setEnabled: vi.fn(),
      trackCustomEvent: trackCustomEventSpy,
      flushNow: vi.fn(() => Promise.resolve(0)),
    });

    render(<SampleExperimentSlotComponent />);
    expect(trackCustomEventSpy).toHaveBeenCalledTimes(1);
  });
});
