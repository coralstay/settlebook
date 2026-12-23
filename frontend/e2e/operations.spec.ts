// ---
// title: frontend/e2e/operations.spec.ts
// description: '실제 Chromium에서 전표 필터·단건 재전송, 규칙 신규 버전 발효, 3자 대사 실행, 시뮬레이터 발송·장애 주입, 읽기 전용 잠금 종단간 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-23'
// ---
// [왜] 운영자가 실제로 누르는 쓰기 동작(재전송·규칙 발효·대사 실행·웹훅 발송·장애 주입)이 올바른 요청을 보내고, 결과가
//   다음 조회에 반영되어 화면 순서(최신 항목이 맨 위)가 바뀌는지, 읽기 전용 사용자는 막히는지 브라우저에서 확인한다.
// [동작] 준비: MockBackend(상태 있는 응답, 역할 조정) → 실행: 각 화면의 버튼·필터 클릭 → 단언: 요청 경로·쿼리·본문,
//   반영 후 표·목록 순서, aria-pressed, 알림 문구, 읽기 전용 시 비활성화와 요청 없음.
// [확인] cd frontend && npm run test:e2e -- e2e/operations.spec.ts
// [한계] 일괄 재전송 확인 대화상자·회로 차단기 상태 전이 같은 백엔드 비동기 동작은 모의 응답 범위에서만 다룬다.

import { makeSession } from "../src/test/builders";
import { ACCESS_TOKEN, IDS } from "./support/mock-backend";
import { expect, test } from "./support/test";

test("filters vouchers by status and replays a failed voucher", async ({ page, backend }) => {
  await page.goto("/vouchers");
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(3);

  const failedFilter = page.getByRole("button", { name: "실패 (FAILED)" });
  await failedFilter.click();
  await expect(failedFilter).toHaveAttribute("aria-pressed", "true");
  await expect(table.getByRole("row")).toHaveCount(2);
  expect(backend.requestsTo("GET", "/api/v1/vouchers").at(-1)?.query).toEqual({ status: "FAILED" });

  await page.getByRole("button", { name: "전체" }).click();
  const failedRow = table.getByRole("row", { name: /HTTP 503 from ERP/ });
  await failedRow.getByRole("button", { name: "재전송" }).click();
  await expect(page.getByText("단건 회계 전표 재전송 요청을 완료했습니다.")).toBeVisible();
  expect(backend.requestsTo("POST", `/api/v1/vouchers/${IDS.voucherFailed}/replay`)).toHaveLength(1);
  await expect(table.getByRole("row", { name: /ERP-REPLAYED/ }).getByText("완료")).toBeVisible();
});

test("creates a rule version effective now and moves ACTIVE to the top", async ({ page, backend }) => {
  await page.goto("/rules");
  await expect(page.getByText(/^v\d+$/)).toHaveText(["v2", "v1"]);

  await page.getByRole("button", { name: "신규 버전" }).click();
  await page.getByRole("button", { name: "버전 저장 및 발효" }).click();

  await expect(page.getByText("신규 정산 규칙 v3이(가) 즉시 발효되었습니다.")).toBeVisible();
  await expect(page.getByText(/^v\d+$/)).toHaveText(["v3", "v2", "v1"]);
  await expect(page.getByText("ACTIVE", { exact: true })).toHaveCount(1);
  const created = backend.requestsTo("POST", "/api/v1/rules")[0]?.body as { effectiveFrom: string; ruleSpec: { businessDayCutoffHour: number } };
  expect(created.effectiveFrom).toBe("2026-12-15T03:00:00.000Z");
  expect(created.ruleSpec.businessDayCutoffHour).toBe(5);
});

test("runs a 3-way reconciliation and shows the new run first", async ({ page, backend }) => {
  await page.goto("/reconciliation");
  await expect(page.getByText("최근 대사 검증 결과 (2026-12-14)")).toBeVisible();

  await page.getByRole("button", { name: /3자 차액 대사 실행/ }).click();
  await expect(page.getByText("2026-12-15 3자 대사 결과: MATCHED (차액 0원)")).toBeVisible();
  await expect(page.getByText("최근 대사 검증 결과 (2026-12-15)")).toBeVisible();
  const firstCells = page.getByRole("table").locator("tbody tr td:first-child");
  await expect(firstCells).toHaveText(["2026-12-15", "2026-12-14", "2026-12-13"]);
  expect(backend.requestsTo("POST", "/api/v1/reconciliations/run")[0]?.body).toEqual({ businessDate: "2026-12-15" });
});

test("dispatches simulator webhooks newest-first and switches ERP chaos mode", async ({ page, backend }) => {
  await page.goto("/labs/simulator");
  await page.getByRole("button", { name: /배민 정상 주문 발송/ }).click();
  await expect(page.getByText("실시간 웹훅 발송 응답 로그 (1)")).toBeVisible();
  await page.getByRole("button", { name: /3회 중복 웹훅/ }).click();
  await expect(page.getByText("실시간 웹훅 발송 응답 로그 (2)")).toBeVisible();
  await expect(page.getByText(/^(배민 정상 주문 완료 \(중첩 camelCase\)|3회 중복 웹훅 멱등성 테스트)$/)).toHaveText([
    "3회 중복 웹훅 멱등성 테스트",
    "배민 정상 주문 완료 (중첩 camelCase)",
  ]);
  const dispatches = backend.requestsTo("POST", "/sim/delivery/dispatch").map((r) => (r.body as { duplicateCount: number }).duplicateCount);
  expect(dispatches).toEqual([1, 3]);

  await page.getByRole("button", { name: "HTTP 503 장애" }).click();
  await expect(page.getByText("외부 회계 ERP 시뮬레이터 모드: HTTP_503")).toBeVisible();
  expect(backend.requestsTo("PUT", "/sim/chaos")[0]?.body).toEqual({ erpFailureMode: "HTTP_503", failNextCount: -1, latencyMs: 0 });
});

test("locks every write action for a read-only viewer", async ({ page, backend }) => {
  backend.session = makeSession({ accessToken: ACCESS_TOKEN, role: "FINANCE_VIEWER", email: "viewer@settlebook.dev", expiresAt: "2026-12-15T03:15:00Z" });

  await page.goto("/vouchers");
  await expect(page.getByRole("button", { name: "재전송" }).first()).toBeDisabled();
  await page.goto("/rules");
  await expect(page.getByRole("button", { name: "신규 버전" })).toBeDisabled();
  await page.goto("/reconciliation");
  await expect(page.getByRole("button", { name: /3자 차액 대사 실행/ })).toBeDisabled();
  await page.goto("/labs/simulator");
  await expect(page.getByRole("button", { name: /배민 정상 주문 발송/ })).toBeDisabled();
  await expect(page.getByRole("button", { name: "HTTP 503 장애" })).toBeDisabled();

  const writes = backend.exchanges.map((e) => e.request).filter((r) => r.method !== "GET" && !r.path.startsWith("/api/v1/auth/"));
  expect(writes).toEqual([]);
});
