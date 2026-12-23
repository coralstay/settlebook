// ---
// title: frontend/src/app/ledgers/page.test.tsx
// description: '원장 화면의 표 열 순서·행 순서·차변/대변 T-계정 분리·키셋 커서 앞뒤 이동·기간 역전 차단 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-23'
// ---
// [왜] 원장 화면은 키셋 커서 스택으로 앞뒤 페이지를 오가므로 커서가 한 칸이라도 어긋나면 같은 페이지를 다시 보거나
//   페이지를 건너뛰고, T-계정은 차변·대변 라인이 섞여 와도 각 칸에 라인 번호 순서대로 그려져야 한다.
// [동작] 준비: apiClient·useAuth 모의, Date만 2026-12-15(KST)로 고정 → 실행: LedgersPage render, 행 펼침, 다음·이전
//   클릭, 날짜 변경 → 단언: 머리글·행 순서, 차변/대변 칸의 계정 순서, 호출된 커서 인자 순서, 페이지 번호, 실패 시
//   페이지 유지, 시작일이 종료일보다 늦으면 조회하지 않음.
// [확인] cd frontend && npx vitest run src/app/ledgers
// [한계] 실제 서버 키셋 정렬(영업일·ID 내림차순)은 백엔드 SettlementReportRepository 테스트가 보장한다.

import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  authValue,
  firstCellTexts,
  headerTexts,
  makeDaily,
  makeEntry,
  makeLine,
  makePage,
} from "@/test/fixtures";
import LedgersPage from "./page";

const api = vi.hoisted(() => ({
  listDailySettlements: vi.fn<typeof apiClient.listDailySettlements>(),
  listLedgersKeyset: vi.fn<typeof apiClient.listLedgersKeyset>(),
  downloadDailySettlementsCsv: vi.fn<typeof apiClient.downloadDailySettlementsCsv>(),
  downloadLedgersCsv: vi.fn<typeof apiClient.downloadLedgersCsv>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

const listDaily = api.listDailySettlements;
const listLedgers = api.listLedgersKeyset;

function cursorArgs(): [string | null | undefined, string | null | undefined][] {
  return listLedgers.mock.calls.map((call) => [call[1].cursorDate, call[1].cursorId]);
}

function ledgerTable(): HTMLElement {
  const table = screen.getAllByRole("table")[1];
  if (!table) throw new Error("ledger table not rendered");
  return table;
}

describe("LedgersPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-15T03:00:00+09:00"));
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    listDaily.mockResolvedValue([
      makeDaily({ id: "d1", businessDate: "2026-12-14", storeName: "강남점" }),
      makeDaily({ id: "d2", businessDate: "2026-12-14", storeName: "홍대점", platformCode: "COUPANG_EATS_SIM" }),
      makeDaily({ id: "d3", businessDate: "2026-12-13", storeName: "강남점" }),
    ]);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("renders the first-principles double-entry ledger and keyset context guide", async () => {
    listLedgers.mockResolvedValue(makePage([makeEntry({ id: "e1", businessDate: "2026-12-14" })]));
    render(<LedgersPage />);
    await screen.findByText("홍대점");
    const guide = screen.getByTestId("ledgers-double-entry-guide");
    expect(guide.textContent).toContain("왜 불변 복식부기 원장과 키셋 커서 탐색이 필요한가?");
    expect(guide.textContent).toContain("RANGE 파티션");
    expect(guide.textContent).toContain("Keyset Pagination");
    expect(guide.textContent).toContain("UTF-8 BOM");
  });

  it("renders both tables with fixed column order and API row order", async () => {
    listLedgers.mockResolvedValue(
      makePage([makeEntry({ id: "e2", businessDate: "2026-12-14" }), makeEntry({ id: "e1", businessDate: "2026-12-02" })])
    );
    render(<LedgersPage />);
    await screen.findByText("홍대점");

    const [dailyTable] = screen.getAllByRole("table");
    if (!dailyTable) throw new Error("daily table not rendered");
    expect(headerTexts(dailyTable)).toEqual([
      "영업일",
      "점포",
      "플랫폼",
      "주문/취소",
      "총매출",
      "중개수수료",
      "로열티",
      "본사/점포쿠폰",
      "부가세",
      "순정산액",
    ]);
    expect(firstCellTexts(dailyTable)).toEqual(["2026-12-14", "2026-12-14", "2026-12-13"]);
    expect(headerTexts(ledgerTable())).toEqual(["", "영업일", "분개 유형", "규칙", "차변 합계", "대변 합계", "균형", "적요 · 기입 시각"]);
    expect(within(ledgerTable()).getAllByText(/^2026-12-\d\d$/).map((el) => el.textContent)).toEqual(["2026-12-14", "2026-12-02"]);
    expect(listLedgers).toHaveBeenCalledWith(
      "access-token",
      { from: "2026-12-01", to: "2026-12-15", cursorDate: null, cursorId: null, limit: 15 },
      expect.any(AbortSignal)
    );
  });

  it("splits interleaved lines into debit and credit columns in line-number order", async () => {
    listLedgers.mockResolvedValue(
      makePage([
        makeEntry({
          id: "e1",
          totalDebitKrw: 30_000,
          totalCreditKrw: 30_000,
          lines: [
            makeLine({ lineNo: 1, entrySide: "DEBIT", accountCode: "1081", amountKrw: 20_000 }),
            makeLine({ lineNo: 2, entrySide: "CREDIT", accountCode: "4010", amountKrw: 25_000 }),
            makeLine({ lineNo: 3, entrySide: "DEBIT", accountCode: "8310", amountKrw: 10_000 }),
            makeLine({ lineNo: 4, entrySide: "CREDIT", accountCode: "2550", amountKrw: 5_000 }),
          ],
        }),
      ])
    );
    render(<LedgersPage />);
    const row = (await screen.findByText("BALANCED")).closest("tr");
    if (!row) throw new Error("ledger row not rendered");
    expect(row.getAttribute("aria-expanded")).toBe("false");
    fireEvent.click(row);
    expect(row.getAttribute("aria-expanded")).toBe("true");

    const debitColumn = screen.getByText("차변 (DEBIT)").closest("div.rounded-xl");
    const creditColumn = screen.getByText("대변 (CREDIT)").closest("div.rounded-xl");
    if (!(debitColumn instanceof HTMLElement) || !(creditColumn instanceof HTMLElement)) throw new Error("T-account not rendered");
    expect(debitColumn.compareDocumentPosition(creditColumn) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(within(debitColumn).getAllByText(/^\d{4}$/).map((el) => el.textContent)).toEqual(["1081", "8310"]);
    expect(within(creditColumn).getAllByText(/^\d{4}$/).map((el) => el.textContent)).toEqual(["4010", "2550"]);

    fireEvent.keyDown(row, { key: "Enter" });
    expect(screen.queryByText("차변 (DEBIT)")).toBeNull();
  });

  it("flags entries whose debit and credit totals differ", async () => {
    listLedgers.mockResolvedValue(makePage([makeEntry({ totalDebitKrw: 10_000, totalCreditKrw: 9_999 })]));
    render(<LedgersPage />);
    expect(await screen.findByText("UNBALANCED")).toBeTruthy();
  });

  it("walks keyset cursors forward and back without skipping or repeating pages", async () => {
    listLedgers
      .mockResolvedValueOnce(makePage([makeEntry({ id: "p1" , description: "page-1"})], { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: "c1" }))
      .mockResolvedValueOnce(makePage([makeEntry({ id: "p2", description: "page-2" })], { hasNext: true, nextCursorDate: "2026-12-05", nextCursorId: "c2" }))
      .mockResolvedValueOnce(makePage([makeEntry({ id: "p3", description: "page-3" })]))
      .mockResolvedValueOnce(makePage([makeEntry({ id: "p2", description: "page-2" })], { hasNext: true, nextCursorDate: "2026-12-05", nextCursorId: "c2" }))
      .mockResolvedValueOnce(makePage([makeEntry({ id: "p1", description: "page-1" })], { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: "c1" }));
    render(<LedgersPage />);
    await screen.findByText("page-1");
    const prev = screen.getByRole("button", { name: "이전" });
    const next = screen.getByRole("button", { name: "다음 커서" });
    expect((prev as HTMLButtonElement).disabled).toBe(true);

    fireEvent.click(next);
    await screen.findByText("page-2");
    expect(screen.getByText("페이지 2")).toBeTruthy();

    fireEvent.click(next);
    await screen.findByText("page-3");
    expect(screen.getByText("페이지 3")).toBeTruthy();
    expect((next as HTMLButtonElement).disabled).toBe(true);

    fireEvent.click(prev);
    await screen.findByText("page-2");
    expect(screen.getByText("페이지 2")).toBeTruthy();

    fireEvent.click(prev);
    await screen.findByText("page-1");
    expect(screen.getByText("페이지 1")).toBeTruthy();
    await waitFor(() => expect((prev as HTMLButtonElement).disabled).toBe(true));

    expect(cursorArgs()).toEqual([
      [null, null],
      ["2026-12-10", "c1"],
      ["2026-12-05", "c2"],
      ["2026-12-10", "c1"],
      [null, null],
    ]);
  });

  it("stays on the current page and reports the error when the next page fails", async () => {
    listLedgers
      .mockResolvedValueOnce(makePage([makeEntry({ description: "page-1" })], { hasNext: true, nextCursorDate: "2026-12-10", nextCursorId: "c1" }))
      .mockRejectedValueOnce(new Error("HTTP 503"));
    render(<LedgersPage />);
    await screen.findByText("page-1");
    fireEvent.click(screen.getByRole("button", { name: "다음 커서" }));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "HTTP 503"));
    expect(screen.getByText("페이지 1")).toBeTruthy();
    expect(screen.getByText("page-1")).toBeTruthy();
  });

  it("does not query an inverted date range and explains why on search", async () => {
    listLedgers.mockResolvedValue(makePage([]));
    render(<LedgersPage />);
    await screen.findByText("조회된 복식부기 원장이 없습니다.");
    const callsBefore = listLedgers.mock.calls.length;

    fireEvent.change(screen.getByLabelText("시작 영업일"), { target: { value: "2026-12-20" } });
    fireEvent.click(screen.getByRole("button", { name: "기간 조회" }));

    expect(auth.notify).toHaveBeenCalledWith("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
    expect(listLedgers.mock.calls.length).toBe(callsBefore);
    expect(listDaily.mock.calls.length).toBe(callsBefore);
  });

  it("downloads daily settlements and ledger CSV files and reports download errors", async () => {
    listLedgers.mockResolvedValue(makePage([makeEntry()]));
    api.downloadDailySettlementsCsv.mockResolvedValue("\uFEFFbusinessDate\r\n2026-12-14\r\n");
    api.downloadLedgersCsv.mockRejectedValueOnce(new Error("CSV failed"));
    const createUrl = vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:ledger-csv");
    const revokeUrl = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => undefined);

    render(<LedgersPage />);
    await screen.findByText("홍대점");

    fireEvent.click(screen.getByRole("button", { name: /일별 정산 CSV/ }));
    await waitFor(() =>
      expect(api.downloadDailySettlementsCsv).toHaveBeenCalledWith("access-token", "2026-12-01", "2026-12-15")
    );
    expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("daily-settlements_"));

    fireEvent.click(screen.getByRole("button", { name: /복식부기 원장 CSV/ }));
    await waitFor(() => expect(auth.notify).toHaveBeenCalledWith("error", "CSV failed"));

    createUrl.mockRestore();
    revokeUrl.mockRestore();
    clickSpy.mockRestore();
  });
});
