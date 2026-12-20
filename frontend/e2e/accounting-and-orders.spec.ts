// ---
// title: frontend/e2e/accounting-and-orders.spec.ts
// description: '슬라이스 1·2 신규 업무 흐름(2계층 외부 정본 대사, 회계 기간 마감·수동 보정, 주문 1:1 드릴다운·부분 환불, CSV 다운로드) Playwright 종단 간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] Vitest 컴포넌트 단위 테스트만으로는 실제 Chromium 브라우저의 탭 전환·폼 입력·다운로드 이벤트·OpenAPI 계약 검증을
//   대체할 수 없으므로 슬라이스 1·2 핵심 화면을 프로덕션 standalone 빌드 위에서 종단 간 검증한다.
// [동작] MockBackend(OpenAPI 3.1 요청·응답 실시간 검증)와 함께 /reconciliation 2계층·마감 탭, /orders 검색·드릴다운·부분 환불,
//   /ledgers 일별 정산·원장 CSV 다운로드를 실제 브라우저로 실행하고 계약 위반 0건을 단언한다.
// [확인] cd frontend && npx playwright test e2e/accounting-and-orders.spec.ts
// [한계] 실제 PostgreSQL 18 락 경합과 DB 불변 트리거는 백엔드 통합·동시성 스트레스 테스트가 검증한다.

import { expect, test } from "./support/test";

test("runs Tier-2 external ground-truth reconciliation and accounting period close/adjustment/reopen tabs", async ({
  page,
  backend,
}) => {
  await page.goto("/reconciliation");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("3자 차액 대사");

  // Tab 2: Tier-2 External Ground-Truth Reconciliation
  await page.getByRole("button", { name: /2계층 외부 정본 대사/ }).click();
  await expect(page.getByText(/2계층 외부 차집합 영속 감사 이력/)).toBeVisible();
  await page.getByRole("button", { name: /2계층 외부 정본 대사 실행/ }).click();
  await expect(page.getByText(/방금 실행한 2계층 대사 결과/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/reconciliations/verify-external")).toHaveLength(1);

  // Tab 3: Accounting Period Close, Solo Manual Adjustment, and Reopen
  await page.getByRole("button", { name: /회계 기간 마감 · 수동 보정/ }).click();
  await expect(page.getByText(/승인 정책: SOLO_SELF_APPROVED/)).toBeVisible();

  await page.getByLabel("마감 사유 (필수)").fill("12월 중순 정산 마감 확정");
  await page.getByRole("button", { name: /회계 기간 마감 잠금/ }).click();
  await expect(page.getByText(/회계 기간 마감이 확정되었습니다/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/accounting/periods/close")).toHaveLength(1);

  await page.getByLabel(/보정 사유/).fill("프로모션 수수료 정정 보정");
  await page.getByRole("button", { name: /수동 보정 전표 발행/ }).click();
  await expect(page.getByText(/수동 보정 전표\(ADJUSTMENT\)가 기장되었습니다/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/accounting/adjustments")).toHaveLength(1);

  await page.getByLabel(/해제 사유/).fill("재검토를 위한 임시 해제");
  await page.getByRole("button", { name: /마감 잠금 전체 해제/ }).click();
  await expect(page.getByText(/회계 기간 잠금이 전체 해제되었습니다/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/accounting/periods/reopen")).toHaveLength(1);
});

test("searches orders, drills down 1:1 into ledgers and vouchers, submits partial refund, and downloads CSV exports", async ({
  page,
  backend,
}) => {
  await page.goto("/orders");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("주문 검색 · 부분 환불");
  await expect(page.getByText("BM-ORD-1001")).toBeVisible();

  // Click order row to open 1:1 drill-down
  await page.getByText("BM-ORD-1001").click();
  await expect(page.getByText(/주문 1:1 추적 상세/)).toBeVisible();
  await expect(page.getByText("ERP-0801")).toBeVisible();

  // Submit partial refund
  await page.getByLabel("환불 금액 (KRW)").fill("11000");
  await page.getByLabel("환불 사유 (필수)").fill("사이드 메뉴 누락 환불");
  await page.getByRole("button", { name: /부분 환불 실행/ }).click();
  await expect(page.getByText(/부분 환불 11,000원 처리 완료/)).toBeVisible();

  // Navigate to /ledgers and verify both CSV export downloads fire cleanly
  await page.goto("/ledgers");
  const dailyDownloadPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: /일별 정산 CSV/ }).click();
  const dailyDownload = await dailyDownloadPromise;
  expect(dailyDownload.suggestedFilename()).toContain("daily-settlements_");

  const ledgerDownloadPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: /복식부기 원장 CSV/ }).click();
  const ledgerDownload = await ledgerDownloadPromise;
  expect(ledgerDownload.suggestedFilename()).toContain("ledgers_");

  expect(backend.requestsTo("GET", "/api/v1/reports/daily-settlements/export.csv")).toHaveLength(1);
  expect(backend.requestsTo("GET", "/api/v1/reports/ledgers/export.csv")).toHaveLength(1);
});
