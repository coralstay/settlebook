// ---
// title: frontend/e2e/batch-vouchers-and-yogiyo.spec.ts
// description: '슬라이스 3 일별 매장 합산 전표 생성(/vouchers), 요기요 웹훅 발송(/simulator), DAILY_STORE_BATCH·요기요 규칙 생성(/rules) Playwright 종단 간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 슬라이스 3의 일별 매장 합산 전표 생성과 3번째 배달 플랫폼 요기요(YOGIYO_SIM) 흐름이 실제 Chromium 브라우저와
//   OpenAPI 3.1 계약 검증 아래에서 0건 위반으로 동작하는지 구현 전 테스트 주도 개발(Red)로 먼저 고정한다.
// [동작] /vouchers에서 일별 합산 전표 생성, /simulator에서 요기요 주문 발송, /rules에서 DAILY_STORE_BATCH + 요기요 수수료 규칙 발효를 실행한다.
// [확인] cd frontend && npx playwright test e2e/batch-vouchers-and-yogiyo.spec.ts
// [한계] 실제 DB 합산·병렬 경합은 백엔드 DailyBatchVoucherAndYogiyoIntegrationTest가 검증한다.

import { expect, test } from "./support/test";

test("generates daily store batch vouchers, dispatches YOGIYO_SIM webhooks, and creates DAILY_STORE_BATCH rule", async ({
  page,
  backend,
}) => {
  // 1. /vouchers: generate daily store batch vouchers
  await page.goto("/vouchers");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("회계 전표 · 회로 차단기");
  await page.getByLabel("일별 합산 기준 영업일").fill("2026-12-14");
  await page.getByRole("button", { name: /일별 합산 전표 생성/ }).click();
  await expect(page.getByText(/일별 합산 전표 1건 생성/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/vouchers/generate-daily-batch")).toHaveLength(1);

  // 2. /labs/simulator: dispatch YOGIYO_SIM webhook preset
  await page.goto("/labs/simulator");
  await page.getByRole("button", { name: /요기요 주문 발송/ }).click();
  await expect(page.getByText("요기요 정상 주문 완료 (봉투형 meta/shop/order)", { exact: true })).toBeVisible();

  // 3. /rules: configure YOGIYO_SIM commission + DAILY_STORE_BATCH voucherGrouping and submit
  await page.goto("/rules");
  await page.getByRole("button", { name: "신규 버전" }).click();
  await page.getByLabel(/요기요/).fill("1250");
  await page.getByLabel(/전표 묶음 전략/).selectOption("DAILY_STORE_BATCH");
  await page.getByRole("button", { name: "버전 저장 및 발효" }).click();
  await expect(page.getByText("v3", { exact: true })).toBeVisible();
  const createdRuleReq = backend.requestsTo("POST", "/api/v1/rules")[0]?.body as {
    ruleSpec: { voucherGrouping: string; platformCommissionBps: Record<string, number> };
  };
  expect(createdRuleReq.ruleSpec.voucherGrouping).toBe("DAILY_STORE_BATCH");
  expect(createdRuleReq.ruleSpec.platformCommissionBps.YOGIYO_SIM).toBe(1250);
});
