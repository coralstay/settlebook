// ---
// title: frontend/e2e/account-security.spec.ts
// description: '실제 Chromium 브라우저에서 MFA_REQUIRED 2단계 로그인 및 계정 보안 대화상자(비밀번호 변경·TOTP 등록/복구코드·다중 기기 세션 폐기)를 OpenAPI 계약 아래 검증하는 종단 간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 개인정보 안전성 확보조치 기준 제5~6조의 자가 비밀번호 변경·TOTP 2차 인증·다중 기기 세션 폐기 흐름이
//   실제 Chromium 렌더링과 OpenAPI 3.1 요청/응답 계약 검증 아래에서 위반 0건으로 동작하는지 고정한다.
// [동작] 1) MFA_REQUIRED 401 응답 시 6자리 TOTP 입력 단계로 전환해 로그인을 완료하고,
//   2) 사이드바 계정 보안 대화상자에서 비밀번호 변경·TOTP 등록/활성화(1회성 복구코드 노출)·타 기기 세션 폐기를 수행한다.
// [확인] cd frontend && npx playwright test e2e/account-security.spec.ts
// [한계] 실제 HMAC-SHA1 TOTP 시간창 검증과 리프레시 쿠키 해시 회전은 백엔드 ComplianceHardeningIntegrationTest가 담당한다.

import { expect, test } from "./support/test";

test("prompts for 6-digit TOTP on MFA_REQUIRED login and completes authentication cleanly", async ({
  page,
  backend,
}) => {
  backend.session = null;
  backend.requireMfaForNextLogin = true;

  await page.goto("/");
  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();
  await page.getByRole("button", { name: "콘솔 입장" }).click();

  const totpInput = page.getByLabel("TOTP 6자리 인증 코드");
  await expect(totpInput).toBeVisible();
  await totpInput.fill("123456");
  await page.getByRole("button", { name: "2차 인증 확인 후 입장" }).click();

  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  const logins = backend.requestsTo("POST", "/api/v1/auth/login");
  expect(logins).toHaveLength(2);
  expect(logins[1]?.body).toMatchObject({ totpCode: "123456" });
});

test("manages self-service password change, TOTP enrollment, and active session revocation in AccountSecurityModal", async ({
  page,
  backend,
}) => {
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");

  await page.getByRole("button", { name: "계정 보안" }).click();
  const dialog = page.getByRole("dialog", { name: "계정 보안 설정" });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByText("10.0.0.5 · Safari/Mobile")).toBeVisible();

  // 1. Self-service password change
  await dialog.getByLabel("현재 비밀번호").fill("Settlebook!2026");
  await dialog.getByLabel("새 비밀번호").fill("RotatedSec#2027");
  await dialog.getByRole("button", { name: "비밀번호 변경" }).click();
  expect(backend.requestsTo("POST", "/api/v1/auth/change-password")).toHaveLength(1);

  // 2. Begin TOTP setup -> confirm 6-digit code -> verify 1-time recovery backup codes appear
  await dialog.getByRole("button", { name: "TOTP 2차 인증 등록 시작" }).click();
  await expect(dialog.getByText("JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP")).toBeVisible();
  await dialog.getByLabel("인증 앱 6자리 코드 확인").fill("654321");
  await dialog.getByRole("button", { name: "2차 인증 활성화" }).click();
  await expect(dialog.getByText("ABCD-EFGH")).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/auth/mfa/totp/setup")).toHaveLength(1);
  expect(backend.requestsTo("POST", "/api/v1/auth/mfa/totp/verify")).toHaveLength(1);

  // 3. Revoke non-current mobile device session
  const revokeButtons = dialog.getByRole("button", { name: "세션 폐기" });
  await expect(revokeButtons).toHaveCount(2);
  await revokeButtons.nth(1).click();
  await expect(dialog.getByText("10.0.0.5 · Safari/Mobile")).toBeHidden();
  await expect(dialog.getByRole("button", { name: "세션 폐기" })).toHaveCount(1);
});
