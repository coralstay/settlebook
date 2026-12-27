// ---
// title: frontend/src/app/orders/page.test.tsx
// description: '주문 검색·필터·1:1 드릴다운·부분 환불·검증 오류·읽기 전용 권한 잠금 Vitest 회귀 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-27'
// ---
// [왜] 주문 목록 검색 필터, 행 클릭 시 1:1 상세 원장·전표 조회, 부분 환불 실행·입력 검증·오류 처리·읽기 전용 잠금이
//   API 계약과 정확히 연동되는지 자동 검증해야 한다.
// [동작] apiClient·useAuth를 모의하고 OrdersPage를 렌더링해 필터 검색·상세 클릭·부분 환불·중복 멱등·검증 오류·API 실패·권한 차단을 단언한다.
// [확인] cd frontend && npx vitest run src/app/orders
// [한계] 실제 DB 잠금·부가세 안분·마감 기간 409 차단은 백엔드 OrderSearchPartialRefundAndCsvIntegrationTest가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/features/auth";
import { makeOrderDetail, makeOrderSummary, makePartialRefundResult, makeStore } from "@/test/builders";
import { authValue } from "@/test/fixtures";
import OrdersPage from "./page";

const api = vi.hoisted(() => ({
  listStores: vi.fn<typeof apiClient.listStores>(),
  listOrders: vi.fn<typeof apiClient.listOrders>(),
  getOrderDetail: vi.fn<typeof apiClient.getOrderDetail>(),
  createPartialRefund: vi.fn<typeof apiClient.createPartialRefund>(),
}));

vi.mock("@/features/auth", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

describe("OrdersPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.listStores.mockResolvedValue([makeStore()]);
    api.listOrders.mockResolvedValue([
      makeOrderSummary(),
      makeOrderSummary({ id: "00000000-0000-4000-8000-000000000802", externalOrderId: "BM-ORD-1002", orderStatus: "PARTIALLY_CANCELLED" }),
      makeOrderSummary({ id: "00000000-0000-4000-8000-000000000803", externalOrderId: "BM-ORD-1003", orderStatus: "CANCELLED" }),
    ]);
    api.getOrderDetail.mockResolvedValue(makeOrderDetail());
    api.createPartialRefund.mockResolvedValue(makePartialRefundResult());
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders the first-principles order drill-down and idempotent partial refund context guide", async () => {
    render(<OrdersPage />);
    await screen.findByText("BM-ORD-1001");
    const guide = screen.getByTestId("orders-partial-refund-guide");
    expect(guide.textContent).toContain("왜 주문 1:1 추적과 멱등 부분 환불 절차가 필요한가?");
    expect(guide.textContent).toContain("FOR UPDATE");
    expect(guide.textContent).toContain("4090");
    expect(guide.textContent).toContain("Idempotency Key");
  });

  it("loads orders, drills down into linked ledgers and vouchers, and submits partial refund", async () => {
    render(<OrdersPage />);
    const orderRow = await screen.findByText("BM-ORD-1001");
    fireEvent.click(orderRow);

    expect(await screen.findByText(/주문 1:1 추적 상세/)).toBeTruthy();
    expect(screen.getByText("ERP-0801")).toBeTruthy();

    // Missing reason validation
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("사유"));

    // Invalid non-positive and fractional amount validation
    fireEvent.change(screen.getByLabelText("환불 금액 (KRW)"), { target: { value: "0" } });
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("1원 이상"));

    fireEvent.change(screen.getByLabelText("환불 금액 (KRW)"), { target: { value: "0.5" } });
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("정수"));

    // Valid partial refund submission
    fireEvent.change(screen.getByLabelText("환불 금액 (KRW)"), { target: { value: "11000" } });
    fireEvent.change(screen.getByLabelText("환불 사유 (필수)"), { target: { value: "음료 누락 환불" } });
    fireEvent.change(screen.getByLabelText("환불 기장 영업일"), { target: { value: "2026-12-15" } });
    fireEvent.change(screen.getByLabelText("멱등 키"), { target: { value: "pref-test-1" } });
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));

    await waitFor(() => expect(api.createPartialRefund).toHaveBeenCalledTimes(1));
    expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("부분 환불"));

    // Duplicate idempotent partial refund response
    api.createPartialRefund.mockResolvedValueOnce(makePartialRefundResult({ duplicateIgnored: true }));
    fireEvent.change(screen.getByLabelText("환불 사유 (필수)"), { target: { value: "재시도" } });
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("동일 멱등 키")));
  });

  it("applies all search filters, rejects inverted dates, and renders empty state", async () => {
    render(<OrdersPage />);
    await screen.findByText("BM-ORD-1001");

    fireEvent.change(screen.getByLabelText("매장"), { target: { value: makeStore().id } });
    fireEvent.change(screen.getByLabelText("플랫폼"), { target: { value: "BAEMIN_SIM" } });
    fireEvent.change(screen.getByLabelText("주문 상태"), { target: { value: "COMPLETED" } });
    fireEvent.change(screen.getByLabelText("외부 주문번호 검색"), { target: { value: "1001" } });

    api.listOrders.mockResolvedValueOnce([]);
    fireEvent.click(screen.getByRole("button", { name: /주문 검색/ }));
    expect(await screen.findByText(/조건에 해당하는 배달 주문이 없습니다/)).toBeTruthy();

    // Inverted dates rejected
    fireEvent.change(screen.getByLabelText("시작 영업일"), { target: { value: "2026-12-20" } });
    fireEvent.change(screen.getByLabelText("종료 영업일"), { target: { value: "2026-12-10" } });
    fireEvent.click(screen.getByRole("button", { name: /주문 검색/ }));
    expect(auth.notify).toHaveBeenCalledWith("error", expect.stringContaining("시작 영업일"));
  });

  it("surfaces API errors on search, detail fetch, and refund execution", async () => {
    render(<OrdersPage />);
    await screen.findByText("BM-ORD-1001");

    api.listOrders.mockRejectedValueOnce(new Error("search boom"));
    fireEvent.click(screen.getByRole("button", { name: /주문 검색/ }));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "search boom"));

    api.getOrderDetail.mockRejectedValueOnce(new Error("detail boom"));
    fireEvent.click(screen.getByText("BM-ORD-1001"));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "detail boom"));

    api.getOrderDetail.mockResolvedValueOnce(makeOrderDetail());
    fireEvent.click(screen.getByText("BM-ORD-1001"));
    await screen.findByText(/주문 1:1 추적 상세/);

    api.createPartialRefund.mockRejectedValueOnce(new Error("closed period 409"));
    fireEvent.change(screen.getByLabelText("환불 사유 (필수)"), { target: { value: "마감 차단 테스트" } });
    fireEvent.click(screen.getByRole("button", { name: /부분 환불 실행/ }));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "closed period 409"));
  });

  it("disables partial refund button for read-only finance viewers", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<OrdersPage />);
    fireEvent.click(await screen.findByText("BM-ORD-1001"));
    const refundBtn = await screen.findByRole<HTMLButtonElement>("button", { name: /부분 환불 실행/ });
    expect(refundBtn.disabled).toBe(true);
  });

  it("ignores stale out-of-order detail responses when operator rapidly switches from Order A to Order B", async () => {
    const deferredOrderA: { resolve?: (detail: ReturnType<typeof makeOrderDetail>) => void } = {};
    const baseVoucher = makeOrderDetail().vouchers[0];
    if (!baseVoucher) {
      throw new Error("Expected default voucher fixture");
    }
    const orderADetail = makeOrderDetail({
      order: makeOrderSummary({ id: "00000000-0000-4000-8000-000000000801", externalOrderId: "BM-ORD-1001" }),
      vouchers: [{ ...baseVoucher, externalVoucherNo: "ERP-STALE-A" }],
    });
    const orderBDetail = makeOrderDetail({
      order: makeOrderSummary({ id: "00000000-0000-4000-8000-000000000802", externalOrderId: "BM-ORD-1002" }),
      vouchers: [{ ...baseVoucher, externalVoucherNo: "ERP-FRESH-B" }],
    });

    api.getOrderDetail
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            deferredOrderA.resolve = resolve;
          })
      )
      .mockResolvedValueOnce(orderBDetail);

    render(<OrdersPage />);
    const rowA = await screen.findByText("BM-ORD-1001");
    const rowB = await screen.findByText("BM-ORD-1002");

    fireEvent.click(rowA);
    fireEvent.click(rowB);

    expect(await screen.findByText("ERP-FRESH-B")).toBeTruthy();

    deferredOrderA.resolve?.(orderADetail);
    await waitFor(() => {
      expect(screen.getByText("ERP-FRESH-B")).toBeTruthy();
      expect(screen.queryByText("ERP-STALE-A")).toBeNull();
    });
  });
});
