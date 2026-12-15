// ---
// title: frontend/e2e/ledgers.spec.ts
// description: '실제 Chromium에서 원장 화면 키셋 커서 앞뒤 이동 요청·T-계정 펼침(마우스·키보드)·기간 역전 차단 종단간 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 커서 페이지 이동은 화면이 보낸 쿼리(cursorDate·cursorId)가 맞아야 의미가 있고, 원장 행은 마우스와 키보드 모두로
//   펼쳐져야 하며(접근성), 시작일이 종료일보다 늦은 기간은 서버에 보내지 않아야 한다.
// [동작] 준비: MockBackend 2페이지 원장 → 실행: 다음·이전 클릭, 행 클릭·Enter, 날짜 입력 변경 → 단언: 요청 쿼리 순서,
//   페이지 번호·버튼 상태, 차변/대변 칸의 계정 순서와 좌우 배치, 기간 역전 시 요청 없음과 안내 문구.
// [확인] cd frontend && npm run test:e2e -- e2e/ledgers.spec.ts
// [한계] 서버의 실제 키셋 정렬은 백엔드 저장소 테스트가 담당한다.

import { IDS } from "./support/mock-backend";
import { expect, test } from "./support/test";

test("pages forward and back with the exact keyset cursors", async ({ page, backend }) => {
  await page.goto("/ledgers");
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  const prev = page.getByRole("button", { name: "이전" });
  const next = page.getByRole("button", { name: "다음 커서" });
  await expect(prev).toBeDisabled();

  await next.click();
  await expect(page.getByText("둘째 페이지 분개")).toBeVisible();
  await expect(page.getByText("페이지 2")).toBeVisible();
  await expect(next).toBeDisabled();

  await prev.click();
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  await expect(page.getByText("페이지 1")).toBeVisible();
  await expect(prev).toBeDisabled();

  const cursors = backend
    .requestsTo("GET", "/api/v1/reports/ledgers")
    .map((r) => [r.query.cursorDate ?? null, r.query.cursorId ?? null, r.query.limit]);
  expect(cursors).toEqual([
    [null, null, "15"],
    ["2026-12-10", IDS.entryCursor, "15"],
    [null, null, "15"],
  ]);
});

test("expands the T-account with mouse and keyboard, debit left and credit right", async ({ page }) => {
  await page.goto("/ledgers");
  const row = page.getByRole("row", { name: /첫 페이지 분개/ });
  await expect(row).toHaveAttribute("aria-expanded", "false");

  await row.click();
  await expect(row).toHaveAttribute("aria-expanded", "true");
  const debit = page.locator("div.rounded-xl", { has: page.getByText("차변 (DEBIT)") });
  const credit = page.locator("div.rounded-xl", { has: page.getByText("대변 (CREDIT)") });
  await expect(debit.getByText(/^\d{4}$/)).toHaveText(["1081", "8310"]);
  await expect(credit.getByText(/^\d{4}$/)).toHaveText(["4010", "2550"]);
  const [debitBox, creditBox] = await Promise.all([debit.boundingBox(), credit.boundingBox()]);
  expect(debitBox?.x ?? 0).toBeLessThan(creditBox?.x ?? 0);

  await row.focus();
  await page.keyboard.press("Enter");
  await expect(row).toHaveAttribute("aria-expanded", "false");
  await expect(page.getByText("차변 (DEBIT)")).toBeHidden();
  await page.keyboard.press("Space");
  await expect(row).toHaveAttribute("aria-expanded", "true");
});

test("never sends an inverted date range and explains why", async ({ page, backend }) => {
  await page.goto("/ledgers");
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  const before = backend.requestsTo("GET", "/api/v1/reports/ledgers").length;

  await page.getByLabel("시작 영업일").fill("2026-12-20");
  await page.getByRole("button", { name: "기간 조회" }).click();

  await expect(page.getByText("시작 영업일은 종료 영업일보다 늦을 수 없습니다.")).toBeVisible();
  expect(backend.requestsTo("GET", "/api/v1/reports/ledgers").length).toBe(before);
});
