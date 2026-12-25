// ---
// title: frontend/src/components/common/snapshot-refresh-control.test.tsx
// description: '정산 화면 공통 수동 조회 스냅샷 기준 시각 표시·3초 쿨다운 연타 방지·새로고침 버튼 컴포넌트 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 화면 6종이 공유하는 스냅샷 기준 시각(Asia/Seoul) 표기와 3초 쿨다운 연타 차단·로딩 중 비활성화 계약이
//   회귀 없이 유지되는지 검증한다.
// [동작] null 시각(조회 대기), ISO 시각(Asia/Seoul 포맷), 로딩 중 비활성화, 클릭 후 3초 쿨다운 차단 및 해제 후 재호출을 단언한다.
// [확인] npm --prefix frontend run test -- src/components/common/snapshot-refresh-control.test.tsx
// [한계] 실제 백엔드 재요청 횟수 검증은 각 화면 페이지 테스트와 Playwright E2E가 수행한다.

import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SnapshotRefreshControl } from "./snapshot-refresh-control";

describe("SnapshotRefreshControl", () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders manual snapshot badge, standby label when null, and enforces 3-second refresh cooldown", () => {
    vi.useFakeTimers();
    const onRefresh = vi.fn();
    const { rerender } = render(
      <SnapshotRefreshControl lastFetchedAt={null} loading={false} onRefresh={onRefresh} />
    );

    expect(screen.getByTestId("snapshot-manual-badge").textContent).toBe("수동 조회 스냅샷");
    expect(screen.getByTestId("snapshot-fetched-at").textContent).toBe("조회 대기");

    rerender(
      <SnapshotRefreshControl
        lastFetchedAt="2026-12-25T03:04:05Z"
        loading={false}
        onRefresh={onRefresh}
        trackId="dashboard-refresh"
        buttonVariant="primary"
      />
    );

    expect(screen.getByTestId("snapshot-fetched-at").textContent).toBe("2026-12-25 12:04:05");
    const button = screen.getByRole<HTMLButtonElement>("button", { name: "새로고침" });
    expect(button.disabled).toBe(false);

    fireEvent.click(button);
    expect(onRefresh).toHaveBeenCalledTimes(1);
    expect(button.disabled).toBe(true);
    expect(button.textContent).toContain("3s");

    // Rapid duplicate click during cooldown is ignored
    fireEvent.click(button);
    expect(onRefresh).toHaveBeenCalledTimes(1);

    // Advance 3 seconds -> cooldown expires and refresh is enabled again
    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(button.textContent).toContain("2s");
    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(button.textContent).toContain("1s");
    act(() => {
      vi.advanceTimersByTime(1_000);
    });

    expect(button.disabled).toBe(false);
    expect(button.textContent).toBe("새로고침");
    fireEvent.click(button);
    expect(onRefresh).toHaveBeenCalledTimes(2);
  });

  it("disables refresh button while loading", () => {
    const onRefresh = vi.fn();
    render(
      <SnapshotRefreshControl
        lastFetchedAt="2026-12-25T03:04:05Z"
        loading={true}
        onRefresh={onRefresh}
      />
    );

    const button = screen.getByRole<HTMLButtonElement>("button", { name: "새로고침" });
    expect(button.disabled).toBe(true);
    expect(button.getAttribute("aria-busy")).toBe("true");
    fireEvent.click(button);
    expect(onRefresh).not.toHaveBeenCalled();
  });

  it("restarts the full 3-second cooldown after a slow async request finishes loading", () => {
    vi.useFakeTimers();
    const onRefresh = vi.fn();
    const { rerender } = render(
      <SnapshotRefreshControl
        lastFetchedAt="2026-12-25T03:04:05Z"
        loading={false}
        onRefresh={onRefresh}
      />
    );

    const button = screen.getByRole<HTMLButtonElement>("button", { name: "새로고침" });
    fireEvent.click(button);
    expect(onRefresh).toHaveBeenCalledTimes(1);

    // Parent enters loading state for 4 seconds (> 3s cooldown)
    rerender(
      <SnapshotRefreshControl
        lastFetchedAt="2026-12-25T03:04:05Z"
        loading={true}
        onRefresh={onRefresh}
      />
    );
    act(() => {
      vi.advanceTimersByTime(4_000);
    });
    expect(button.disabled).toBe(true);

    // Parent finishes loading -> full 3-second post-completion cooldown applies
    rerender(
      <SnapshotRefreshControl
        lastFetchedAt="2026-12-25T03:04:09Z"
        loading={false}
        onRefresh={onRefresh}
      />
    );
    expect(button.disabled).toBe(true);
    expect(button.textContent).toContain("3s");

    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(button.textContent).toContain("2s");
    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(button.textContent).toContain("1s");
    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(button.disabled).toBe(false);
    expect(button.textContent).toBe("새로고침");
  });
});
