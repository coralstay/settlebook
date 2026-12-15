// ---
// title: frontend/e2e/dashboard.spec.ts
// description: '실제 Chromium에서 대시보드 조회 기간·KPI 카드 순서·Recharts 막대/축/범례 그리기 순서·플랫폼 구성·새로고침 종단간 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 차트는 jsdom에서 크기가 0이라 그려지지 않으므로, 실제 브라우저에서 x축이 영업일 오름차순으로 그려지고 막대·범례가
//   정해진 계열 순서로 나오는지, KPI 카드가 읽는 순서대로 배치되는지 확인해야 한다.
// [동작] 준비: MockBackend 기본 데이터(영업일 내림차순 응답) → 실행: / 열기, 새로고침 클릭 → 단언: 조회 쿼리(당월 1일~오늘,
//   키셋 limit 6), KPI 카드 제목 순서와 값, x축 눈금·범례·막대 개수, 플랫폼 막대 순서, 새로고침 재조회.
// [확인] cd frontend && npm run test:e2e -- e2e/dashboard.spec.ts
// [한계] 막대 높이·색상의 픽셀 값은 운영체제별 렌더링 차이로 비교하지 않는다.

import { expect, test } from "./support/test";

test("queries month-to-date data and renders KPI cards in reading order", async ({ page, backend }) => {
  await page.goto("/");
  await expect(page.getByText("당월 누적 집계 (2026-12-01 ~ 2026-12-15) · 활성 점포 2개")).toBeVisible();

  const daily = backend.requestsTo("GET", "/api/v1/reports/daily-settlements")[0];
  expect(daily?.query).toEqual({ from: "2026-12-01", to: "2026-12-15" });
  const ledgers = backend.requestsTo("GET", "/api/v1/reports/ledgers")[0];
  expect(ledgers?.query).toEqual({ from: "2026-12-01", to: "2026-12-15", limit: "6" });

  const titles = page.getByText(/^(당월 배달 총매출|가맹점 순정산 예정액|최근 3자 차액 대사|회계 전표 회로 차단기)$/);
  await expect(titles).toHaveText(["당월 배달 총매출", "가맹점 순정산 예정액", "최근 3자 차액 대사", "회계 전표 회로 차단기"]);
  await expect(page.getByText("170,000원", { exact: true })).toBeVisible();
  await expect(page.getByText("MISMATCHED", { exact: true })).toBeVisible();
  await expect(page.getByText("CLOSED", { exact: true })).toBeVisible();
});

test("draws the sales chart with ascending dates, fixed series order and one bar per series per day", async ({ page }) => {
  await page.goto("/");
  const chart = page.locator(".recharts-wrapper");
  await expect(chart).toBeVisible();
  await expect(chart.locator(".recharts-xAxis-tick-labels .recharts-cartesian-axis-tick-value")).toHaveText(["12-03", "12-14"]);
  await expect(chart.locator(".recharts-legend-item-text")).toHaveText(["총매출", "순정산액", "수수료로열티"]);
  await expect(chart.locator(".recharts-bar-rectangle .recharts-rectangle")).toHaveCount(6);
  const barFills = await chart
    .locator(".recharts-bar")
    .evaluateAll((groups) => groups.map((g) => g.querySelector("path")?.getAttribute("fill")));
  const legendFills = await chart
    .locator(".recharts-legend-item .recharts-legend-icon")
    .evaluateAll((icons) => icons.map((icon) => icon.getAttribute("fill")));
  expect(barFills).toEqual(["#4f46e5", "#10b981", "#f59e0b"]);
  expect(legendFills).toEqual(barFills);
  const box = await chart.boundingBox();
  expect(box?.width ?? 0).toBeGreaterThan(300);
  expect(box?.height ?? 0).toBeGreaterThan(200);
});

test("orders platform shares by gross sales and lists stores in API order", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText(/^(BAEMIN_SIM|COUPANG_EATS_SIM)$/)).toHaveText(["BAEMIN_SIM", "COUPANG_EATS_SIM"]);
  await expect(page.getByText("140,000원 (82%)")).toBeVisible();
  await expect(page.getByText("30,000원 (18%)")).toBeVisible();
  await expect(page.getByText(/^(강남직영점|홍대가맹점)$/)).toHaveText(["강남직영점", "홍대가맹점"]);
});

test("refresh reloads all dashboard sources once more", async ({ page, backend }) => {
  await page.goto("/");
  const refresh = page.getByRole("button", { name: "새로고침" });
  await expect(refresh).toBeEnabled();
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  await refresh.click();
  await expect.poll(() => backend.requestsTo("GET", "/api/v1/reports/daily-settlements").length).toBe(2);
  await expect.poll(() => backend.requestsTo("GET", "/api/v1/vouchers/circuit-breaker").length).toBe(2);
  await expect(refresh).toBeEnabled();
});
