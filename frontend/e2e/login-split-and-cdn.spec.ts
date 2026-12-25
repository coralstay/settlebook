// ---
// title: frontend/e2e/login-split-and-cdn.spec.ts
// description: '전용 /login 라우트 번들 격리(인증 후 콘솔·Recharts 청크 미다운로드)·?next= 안전 리다이렉트·오픈 리다이렉트 차단 Playwright 종단간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 3안(전용 /login 분리 + 인증 후 콘솔 동적 코드 분할 + 정적 CDN assetPrefix)이 실제 Next.js standalone
//   프로덕션 번들에서 미인증 로그인 시 대시보드·Recharts·운영 크롬 청크를 내려보내지 않고,
//   로그인 후 안전한 내부 경로로만 이동하는지 실제 Chromium 네트워크 응답으로 검증해야 한다.
// [동작] /login 접속 중 내려온 모든 /_next/static/chunks/*.js 본문을 검사해 인증 전용 콘솔/차트 코드 부재를 확인하고,
//   ?next=/orders 정상 이동·?next=https://evil.example.com 차단·기인증 자동 리다이렉트를 단언한다.
// [확인] npm --prefix frontend run test:e2e -- e2e/login-split-and-cdn.spec.ts
// [한계] 실제 Cloud CDN 엣지 POP 캐시 적중 여부는 GCS 배포 후 외부 네트워크 프로브로 확인한다.

import { expect, test } from "./support/test";

test("keeps authenticated console and chart chunks out of the /login download and redirects to safe ?next=", async ({
  page,
  backend,
}) => {
  backend.session = null;
  const loginChunkBodies: string[] = [];

  page.on("response", async (response) => {
    const responseUrl = response.url();
    if (responseUrl.includes("/_next/static/chunks/") && responseUrl.endsWith(".js") && response.status() === 200) {
      try {
        loginChunkBodies.push(await response.text());
      } catch {
        // Ignore cancelled responses after navigation
      }
    }
  });

  await page.goto("/login?next=/orders");
  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();
  await page.waitForLoadState("networkidle");

  const combinedLoginBundle = loginChunkBodies.join("\n");
  expect(combinedLoginBundle.length).toBeGreaterThan(0);
  // Authenticated console chrome, Recharts BarChart, and security modal must NOT be downloaded on /login
  expect(combinedLoginBundle).not.toContain("일별 배달 매출 · 순정산액 추이");
  expect(combinedLoginBundle).not.toContain("Recharts");
  expect(combinedLoginBundle).not.toContain("2차 인증(TOTP) 설정 및 다중 기기 세션 관리");
  expect(combinedLoginBundle).not.toContain("정산 서비스 기능");

  await page.getByLabel("이메일").fill("admin@settlebook.dev");
  await page.getByLabel("비밀번호").fill("Settlebook!2026");
  await page.getByRole("button", { name: "콘솔 입장" }).click();

  await expect(page).toHaveURL("/orders");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("주문 검색 · 부분 환불");
});

test("blocks external open-redirect payloads on /login and redirects already-authenticated users", async ({
  page,
  backend,
}) => {
  backend.session = null;
  await page.goto("/login?next=https://evil.example.com/phish");
  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();

  await page.getByLabel("이메일").fill("admin@settlebook.dev");
  await page.getByLabel("비밀번호").fill("Settlebook!2026");
  await page.getByRole("button", { name: "콘솔 입장" }).click();

  await expect(page).toHaveURL("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");

  // Visiting /login while already authenticated redirects directly to safe internal route
  await page.goto("/login?next=//evil.example.com");
  await expect(page).toHaveURL("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
});
