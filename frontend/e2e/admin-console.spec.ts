// ---
// title: frontend/e2e/admin-console.spec.ts
// description: '운영 관리 콘솔(/admin) 5개 탭(매장·사용자·웹훅 비밀키·운영 보존·보안 감사/규제 준수) Playwright 종단 간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] /admin 5탭 운영 흐름과 PIPA 제8조 월간 접속기록 점검이 실제 Chromium 브라우저와 OpenAPI 3.1 계약 검증 아래에서
//   위반 0건으로 동작하는지 고정한다.
// [동작] /admin에서 매장 생성, 사용자 생성, BAEMIN_SIM 웹훅 비밀키 로테이션(1회 평문 노출), 운영 상태 및 보존 정리,
//   보안 감사 요약 확인과 월간 점검 서명 기록을 순회한다.
// [확인] cd frontend && npx playwright test e2e/admin-console.spec.ts
// [한계] 실제 DB 최후 관리자 경합과 HMAC 서명 전환은 백엔드 AdminConsoleAndSecretRotationIntegrationTest가 검증한다.

import { expect, test } from "./support/test";

test("walks all five admin console tabs with zero OpenAPI contract violations", async ({ page, backend }) => {
  await page.goto("/admin");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("운영 관리 · 비밀키 회전");

  // 1. Stores tab: create store
  await page.getByLabel("매장 코드").fill("CK-SEONGSU");
  await page.getByLabel("매장명").fill("성수직영점");
  await page.getByLabel("사업자등록번호").fill("123-45-67890");
  await page.getByRole("button", { name: "매장 등록" }).click();
  await expect(page.getByRole("cell", { name: "성수직영점" })).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/admin/stores")).toHaveLength(1);

  // 2. Users tab: create user
  await page.getByRole("tab", { name: "사용자 · 권한" }).click();
  await page.getByLabel("사용자 이메일").fill("auditor@settlebook.dev");
  await page.getByLabel("초기 비밀번호").fill("AuditPass2026");
  await page.getByRole("button", { name: "사용자 생성" }).click();
  await expect(page.getByRole("cell", { name: "auditor@settlebook.dev" })).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/admin/users")).toHaveLength(1);

  // 3. Webhook secrets tab: rotate secret and verify 1-time secret panel
  await page.getByRole("tab", { name: "웹훅 HMAC 비밀키" }).click();
  await page.getByRole("button", { name: "BAEMIN_SIM 비밀키 즉시 회전" }).click();
  await expect(page.getByText(/1회성 새 웹훅 비밀키/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/admin/webhook-secrets/rotate")).toHaveLength(1);

  // 4. Ops status & retention purge tab
  await page.getByRole("tab", { name: "운영 · 보존 점검" }).click();
  await expect(page.getByText("활성 리비전", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "보존 정리 · 파티션 점검 실행" }).click();
  await expect(page.getByText(/보존 정리 완료/).first()).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/admin/maintenance/retention")).toHaveLength(1);

  // 5. Security audit & compliance tab
  await page.getByRole("tab", { name: "보안 감사 · 규제 준수" }).click();
  await expect(page.getByText("ACCOUNT_LOCKOUT_TRIGGERED")).toBeVisible();
  await page.getByLabel("점검 대상 월").fill("2026-12");
  await page.getByLabel("점검 소견").fill("월간 이상행위 검토 완료");
  await page.getByRole("button", { name: "월간 점검 완료 서명 기록" }).click();
  await expect(page.getByText(/월간 접속기록 점검 증적/).first()).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/admin/audit-logs/inspections")).toHaveLength(1);
});
