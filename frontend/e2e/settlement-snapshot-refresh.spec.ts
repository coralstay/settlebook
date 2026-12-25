// ---
// title: frontend/e2e/settlement-snapshot-refresh.spec.ts
// description: '정산 6개 화면의 수동 조회 스냅샷 기준 시각·명시적 새로고침 재요청 및 실시간 오해 문구 제거 Playwright 종단간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 정산·원장·주문·대사·전표·규칙 화면은 백그라운드 실시간 스트림이 아니라 조회 시점 스냅샷이므로,
//   모든 정산 6개 화면에서 조회 기준 시각(Asia/Seoul)과 명시적 새로고침 버튼이 실제 재조회를 수행하고
//   실시간 오해 문구가 사라졌는지 실제 Chromium에서 검증한다.
// [동작] 6개 정산 라우트(/, /orders, /ledgers, /reconciliation, /vouchers, /rules)를 순회하며
//   스냅샷 배지·YYYY-MM-DD HH:mm:ss 시각·새로고침 클릭 시 API 호출 증가를 단언한다.
// [확인] npm --prefix frontend run test:e2e -- e2e/settlement-snapshot-refresh.spec.ts
// [한계] 모의 백엔드 응답을 사용하며 실서버 지연 시간은 별도 부하 테스트가 검증한다.

import { expect, test } from "./support/test";

const KST_TIMESTAMP_PATTERN = /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/;

const SETTLEMENT_REFRESH_ROUTES = [
  { route: "/", endpoint: "/api/v1/reports/daily-settlements" },
  { route: "/orders", endpoint: "/api/v1/orders" },
  { route: "/ledgers", endpoint: "/api/v1/reports/ledgers" },
  { route: "/reconciliation", endpoint: "/api/v1/reconciliations" },
  { route: "/vouchers", endpoint: "/api/v1/vouchers" },
  { route: "/rules", endpoint: "/api/v1/rules" },
] as const;

test("shows KST snapshot timestamp and triggers explicit manual refresh across all 6 settlement screens", async ({
  page,
  backend,
}) => {
  for (const { route, endpoint } of SETTLEMENT_REFRESH_ROUTES) {
    await page.goto(route);

    await expect(page.getByTestId("snapshot-manual-badge")).toHaveText("수동 조회 스냅샷");
    await expect(page.getByTestId("snapshot-fetched-at")).toHaveText(KST_TIMESTAMP_PATTERN);

    const requestCountBefore = backend.requestsTo("GET", endpoint).length;
    expect(requestCountBefore).toBeGreaterThanOrEqual(1);

    await page.getByRole("button", { name: "새로고침" }).click();

    await expect
      .poll(() => backend.requestsTo("GET", endpoint).length)
      .toBeGreaterThan(requestCountBefore);
    await expect(page.getByTestId("snapshot-fetched-at")).toHaveText(KST_TIMESTAMP_PATTERN);
  }
});

test("replaces misleading realtime copy with snapshot-accurate descriptions on settlement screens", async ({
  page,
}) => {
  await page.goto("/ledgers");
  await expect(page.getByText(/조회 시점 기준으로 합산된 점포 단위 정산표/)).toBeVisible();
  await expect(page.getByText(/실시간 합산된/)).toHaveCount(0);

  await page.goto("/rules");
  await expect(page.getByRole("heading", { name: "정산 규칙 · 복식부기 분개 미리보기 시뮬레이터" })).toBeVisible();
  await expect(page.getByText("실시간 정산 · 복식부기 분개 시뮬레이터")).toHaveCount(0);
});

test("enforces 3-second cooldown on manual refresh button to prevent rapid L6 DB hammer clicks", async ({
  page,
  backend,
}) => {
  await page.goto("/orders");
  await expect(page.getByTestId("snapshot-fetched-at")).toHaveText(KST_TIMESTAMP_PATTERN);

  const countBefore = backend.requestsTo("GET", "/api/v1/orders").length;
  const refreshButton = page.getByRole("button", { name: "새로고침" });
  await refreshButton.click();

  await expect(refreshButton).toBeDisabled();
  await expect(refreshButton).toContainText(/\([123]s\)/);
  await expect.poll(() => backend.requestsTo("GET", "/api/v1/orders").length).toBe(countBefore + 1);
});
