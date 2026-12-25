// ---
// title: frontend/src/components/common/snapshot-refresh-control.test.tsx
// description: '정산 화면 공통 수동 조회 스냅샷 기준 시각 표시 및 새로고침 버튼 컴포넌트 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 화면 6종이 공유하는 스냅샷 기준 시각(Asia/Seoul) 표기와 새로고침 버튼 비활성화/클릭 계약이
//   회귀 없이 유지되는지 검증한다.
// [동작] null 시각(조회 대기), ISO 시각(Asia/Seoul 포맷), 로딩 중 비활성화, 클릭 시 onRefresh 호출을 단언한다.
// [확인] npm --prefix frontend run test -- src/components/common/snapshot-refresh-control.test.tsx
// [한계] 실제 백엔드 재요청 횟수 검증은 각 화면 페이지 테스트와 Playwright E2E가 수행한다.

import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { SnapshotRefreshControl } from "./snapshot-refresh-control";

describe("SnapshotRefreshControl", () => {
  it("renders manual snapshot badge, standby label when null, and formatted KST time when loaded", () => {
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
    fireEvent.click(button);
    expect(onRefresh).not.toHaveBeenCalled();
  });
});
