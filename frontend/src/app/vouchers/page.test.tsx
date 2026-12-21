// ---
// title: frontend/src/app/vouchers/page.test.tsx
// description: '회계 전표 화면의 상태 필터 순서·필터별 조회 인자·표 열/행 순서·재전송 버튼 권한 분기 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-21'
// ---
// [왜] 필터 칩 순서와 선택 상태가 조회 인자와 어긋나거나, 전송 완료 전표에 재전송 버튼이 보이거나, 읽기 전용 사용자가
//   재전송을 누를 수 있으면 회계 전표가 중복 전송될 수 있다.
// [동작] 준비: apiClient·useAuth 모의 → 실행: VouchersPage render, 필터 클릭, 재전송 클릭 → 단언: 필터 라벨 순서와
//   aria-pressed, listVouchers 상태 인자, 머리글·행 순서, SENT 행은 완료 표시, 오류 문구 우선 표시, 권한별 버튼 상태.
// [확인] cd frontend && npx vitest run src/app/vouchers
// [한계] 회로 차단기 카드의 색상 분기는 클래스 이름이라 검증하지 않는다.

import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { authValue, bodyRows, firstCellTexts, headerTexts, makeCircuitBreaker, makeVoucher } from "@/test/fixtures";
import VouchersPage from "./page";

const api = vi.hoisted(() => ({
  listVouchers: vi.fn<typeof apiClient.listVouchers>(),
  circuitBreakerStatus: vi.fn<typeof apiClient.circuitBreakerStatus>(),
  replayVoucher: vi.fn<typeof apiClient.replayVoucher>(),
  replayFailedVouchers: vi.fn<typeof apiClient.replayFailedVouchers>(),
  generateDailyBatchVouchers: vi.fn<typeof apiClient.generateDailyBatchVouchers>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

const listVouchers = api.listVouchers;

const FILTER_LABELS = ["전체", "전송 완료 (SENT)", "대기 (PENDING)", "실패 (FAILED)", "격리 보관 (DEAD_LETTER)"];

const VOUCHERS = [
  makeVoucher({ id: "v-failed", businessDate: "2026-12-14", status: "FAILED", externalVoucherNo: null, sentAt: null, lastError: "HTTP 503 from ERP", attemptCount: 3 }),
  makeVoucher({ id: "v-sent", businessDate: "2026-12-13", status: "SENT" }),
  makeVoucher({ id: "v-dead", businessDate: "2026-12-12", status: "DEAD_LETTER", externalVoucherNo: null, sentAt: null }),
];

function voucherTable(): HTMLElement {
  return screen.getByRole("table");
}

function createDeferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolver: ((value: T) => void) | undefined;
  const promise = new Promise<T>((res) => {
    resolver = res;
  });
  return {
    promise,
    resolve: (value: T) => {
      resolver?.(value);
    },
  };
}

describe("VouchersPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    listVouchers.mockResolvedValue(VOUCHERS);
    api.circuitBreakerStatus.mockResolvedValue(makeCircuitBreaker());
  });

  it("renders the first-principles circuit breaker context guide before telemetry and filters", async () => {
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");
    const guide = screen.getByTestId("vouchers-circuit-breaker-guide");
    expect(guide.textContent).toContain("왜 회계 전표 전송에 회로 차단기가 필요한가?");
    expect(guide.textContent).toContain("sliding-window-size 4");
    expect(guide.textContent).toContain("attemptCount");
    expect(guide.textContent).toContain("Idempotency Key");
  });

  it("renders status filters in order with only the active one pressed, and queries by the chosen status", async () => {
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");
    const filters = FILTER_LABELS.map((label) => screen.getByRole("button", { name: label }));
    expect(filters.map((b) => b.getAttribute("aria-pressed"))).toEqual(["true", "false", "false", "false", "false"]);
    const order = filters.map((b, i) => (i === 0 ? 0 : (filters[i - 1]?.compareDocumentPosition(b) ?? 0) & Node.DOCUMENT_POSITION_FOLLOWING));
    expect(order.slice(1).every(Boolean)).toBe(true);
    expect(listVouchers).toHaveBeenLastCalledWith("access-token", undefined, expect.any(AbortSignal));

    fireEvent.click(screen.getByRole("button", { name: "실패 (FAILED)" }));
    await waitFor(() => expect(listVouchers).toHaveBeenLastCalledWith("access-token", "FAILED", expect.any(AbortSignal)));
    expect(screen.getByRole("button", { name: "실패 (FAILED)" }).getAttribute("aria-pressed")).toBe("true");
    expect(screen.getByRole("button", { name: "전체" }).getAttribute("aria-pressed")).toBe("false");

    fireEvent.click(screen.getByRole("button", { name: "전체" }));
    await waitFor(() => expect(listVouchers).toHaveBeenLastCalledWith("access-token", undefined, expect.any(AbortSignal)));
  });

  it("keeps the column order and API row order, and shows errors before send time", async () => {
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");
    expect(headerTexts(voucherTable())).toEqual([
      "영업일",
      "상태",
      "유형",
      "전표 금액",
      "외부 회계 전표 번호",
      "멱등 키",
      "시도",
      "전송 시각 / 오류",
      "조치",
    ]);
    expect(firstCellTexts(voucherTable())).toEqual(["2026-12-14", "2026-12-13", "2026-12-12"]);
    expect(screen.getByText("3건")).toBeTruthy();

    const [failedRow, sentRow, deadRow] = bodyRows(voucherTable());
    if (!failedRow || !sentRow || !deadRow) throw new Error("voucher rows not rendered");
    expect(within(failedRow).getByText("-")).toBeTruthy();
    expect(within(failedRow).getByRole("button", { name: "재전송" })).toBeTruthy();
    expect(within(sentRow).queryByRole("button", { name: "재전송" })).toBeNull();
    expect(within(sentRow).getByText("완료")).toBeTruthy();
    expect(within(sentRow).getByText("ERP-0001")).toBeTruthy();
    expect(within(deadRow).getByRole("button", { name: "재전송" })).toBeTruthy();
  });

  it("replays one voucher by id and reloads the list", async () => {
    api.replayVoucher.mockResolvedValue({});
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");
    const callsBefore = listVouchers.mock.calls.length;
    const [failedRow] = bodyRows(voucherTable());
    if (!failedRow) throw new Error("voucher rows not rendered");
    fireEvent.click(within(failedRow).getByRole("button", { name: "재전송" }));
    await waitFor(() => expect(api.replayVoucher).toHaveBeenCalledWith("access-token", "v-failed"));
    await waitFor(() => expect(listVouchers.mock.calls.length).toBe(callsBefore + 1));
    expect(auth.notify).toHaveBeenCalledWith("success", "단건 회계 전표 재전송 요청을 완료했습니다.");
  });

  it("disables replay for read-only viewers", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");
    const replayButtons = within(voucherTable()).getAllByRole("button", { name: "재전송" });
    expect(replayButtons.map((b) => (b as HTMLButtonElement).disabled)).toEqual([true, true]);
    const [firstReplay] = replayButtons;
    if (!firstReplay) throw new Error("replay button not rendered");
    fireEvent.click(firstReplay);
    expect(api.replayVoucher).not.toHaveBeenCalled();
  });

  it("generates daily store batch vouchers for the chosen business date", async () => {
    api.generateDailyBatchVouchers.mockResolvedValue({
      businessDate: "2026-12-15",
      batchesCreated: 2,
      entriesConsolidated: 5,
      createdVoucherIds: ["00000000-0000-4000-8000-000000000901", "00000000-0000-4000-8000-000000000902"],
    });
    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");

    fireEvent.change(screen.getByLabelText("일별 합산 기준 영업일"), { target: { value: "2026-12-15" } });
    fireEvent.click(screen.getByRole("button", { name: /일별 합산 전표 생성/ }));

    await waitFor(() => expect(api.generateDailyBatchVouchers).toHaveBeenCalledWith("access-token", "2026-12-15"));
    expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("2건"));
  });

  it("renders a full-width empty row when no voucher matches", async () => {
    listVouchers.mockResolvedValue([]);
    render(<VouchersPage />);
    const cell = await screen.findByText("표시할 회계 전표가 없습니다.");
    expect(cell.getAttribute("colspan")).toBe("9");
  });

  it("ignores stale responses when filter switches before an earlier request resolves", async () => {
    const slowAll = createDeferred<typeof VOUCHERS>();
    const failedOnly = VOUCHERS.slice(0, 1);
    listVouchers
      .mockImplementationOnce(() => slowAll.promise)
      .mockResolvedValueOnce(failedOnly);

    render(<VouchersPage />);
    await waitFor(() => expect(listVouchers).toHaveBeenCalledTimes(1));

    // Switch filter before the initial ALL response resolves
    fireEvent.click(screen.getByRole("button", { name: "실패 (FAILED)" }));
    await screen.findByText("HTTP 503 from ERP");
    expect(screen.getByText("1건")).toBeTruthy();

    // Now the stale ALL response resolves late -> MUST NOT overwrite FAILED rows
    slowAll.resolve(VOUCHERS);
    await waitFor(() => expect(screen.getByText("1건")).toBeTruthy());
    expect(screen.queryByText("ERP-0001")).toBeNull();
  });

  it("mutually locks single and batch replay buttons while a replay request is in flight", async () => {
    const batch = createDeferred<unknown[]>();
    api.replayFailedVouchers.mockImplementationOnce(() => batch.promise);

    render(<VouchersPage />);
    await screen.findByText("HTTP 503 from ERP");

    fireEvent.click(screen.getByRole("button", { name: "실패·보관 일괄 재전송" }));
    const rowButtons = within(voucherTable()).getAllByRole("button", { name: "재전송" });
    expect(rowButtons.every((b) => (b as HTMLButtonElement).disabled)).toBe(true);

    batch.resolve([{}]);
    await waitFor(() => {
      const unlocked = within(voucherTable()).getAllByRole("button", { name: "재전송" });
      expect(unlocked.every((b) => !(b as HTMLButtonElement).disabled)).toBe(true);
    });
  });
});
