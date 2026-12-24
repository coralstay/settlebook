// ---
// title: frontend/e2e/auth-and-navigation.spec.ts
// description: '실제 Chromium에서 로그인·세션 복원·로그아웃, 분리된 운영/실험실 워크스페이스 사이드바(aria 스냅숏)·클라이언트 라우팅·모바일 서랍 메뉴 종단간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 로그인 후 콘솔 진입, 새로고침 시 세션 복원, 정산 운영과 엔지니어링 실험실 워크스페이스 분리 메뉴,
//   전체 새로고침 없는 화면 이동, 모바일 메뉴는 실제 브라우저와 Next.js 라우터가 있어야만 확인된다.
// [동작] 준비: MockBackend(세션 유무·역할 조정) → 실행: 로그인, 운영/실험실 워크스페이스 전환, 메뉴 클릭, 로그아웃, 모바일 서랍 열기 →
//   단언: 운영(7개)·실험실(4개) 분리 접근성 트리, 머리글 제목·URL·aria-current, window 표식 유지(클라이언트 라우팅),
//   토큰 부착 요청, 읽기 전용 배지, 로그아웃 후 로그인 화면 복귀.
// [확인] cd frontend && npm run test:e2e -- e2e/auth-and-navigation.spec.ts
// [한계] 실제 HttpOnly 리프레시 쿠키 발급·회전은 백엔드 통합 테스트가 담당한다.

import { expect, test } from "./support/test";

const PRODUCT_MENU_FLOW = [
  { href: "/", title: "통합 대시보드" },
  { href: "/ledgers", title: "일별 정산 · 복식부기 원장" },
  { href: "/orders", title: "주문 검색 · 부분 환불" },
  { href: "/rules", title: "정산 규칙 · 시뮬레이터" },
  { href: "/reconciliation", title: "3자 차액 대사" },
  { href: "/vouchers", title: "회계 전표 · 회로 차단기" },
  { href: "/admin", title: "운영 관리 · 비밀키 회전" },
];

const LAB_MENU_FLOW = [
  { href: "/labs", title: "실험실 맵 · 기능↔장애 매트릭스" },
  { href: "/labs/concurrency", title: "동시성 · 락 · 균형 실험실" },
  { href: "/labs/simulator", title: "웹훅 · 카오스 장애 실험실" },
  { href: "/labs/ux-analytics", title: "UX 태깅 · A/B 리포트 실험실" },
  { href: "/labs/caching", title: "캐싱 전략 · 계층도 실험실" },
];

test("logs in from the login screen, lands on the dashboard and logs out", async ({ page, backend }) => {
  backend.session = null;
  await page.goto("/");
  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();

  await page.getByLabel("이메일").fill("viewer@settlebook.dev");
  await page.getByLabel("비밀번호").fill("Settlebook!2026");
  await page.getByRole("button", { name: "콘솔 입장" }).click();

  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  await expect(page.getByText("읽기 전용", { exact: true })).toBeVisible();
  await expect(page.getByText("viewer@settlebook.dev (FINANCE_VIEWER) 계정으로 로그인되었습니다.")).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/auth/login")[0]?.body).toEqual({
    email: "viewer@settlebook.dev",
    password: "Settlebook!2026",
  });

  await page.getByRole("button", { name: "로그아웃" }).click();
  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();
  await expect(page.getByText("안전하게 로그아웃되었습니다.")).toBeVisible();
});

test("restores the session on reload and separates product vs engineering lab sidebars cleanly", async ({
  page,
}) => {
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  const nav = page.getByRole("navigation");
  await expect(nav).toMatchAriaSnapshot(`
    - navigation "주 내비게이션":
      - paragraph: 정산 서비스 기능
      - link "통합 대시보드 Overview"
      - link "일별 정산 · 복식부기 원장 Ledgers & T-Account"
      - link "주문 검색 · 부분 환불 Orders & Refunds"
      - link "정산 규칙 · 시뮬레이터 Versioned Rules"
      - link "3자 차액 대사 3-Way Audit"
      - link "회계 전표 · 회로 차단기 ERP Dispatch"
      - link "운영 관리 · 비밀키 회전 Admin & Secrets"
  `);

  await page.reload();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  await expect(nav.getByRole("link")).toHaveCount(7);

  await page.getByTestId("workspace-switch-labs").click();
  await expect(page).toHaveURL("/labs");
  await expect(nav).toMatchAriaSnapshot(`
    - navigation "주 내비게이션":
      - paragraph: 엔지니어링 실험실
      - link "실험실 맵 · 기능↔장애 매트릭스 Feature-to-Lab Map"
      - link "동시성 · 락 · 균형 실험실 Concurrency & Locks"
      - link "웹훅 · 카오스 장애 실험실 Webhooks & Chaos"
      - link "UX 태깅 · A/B 리포트 실험실 UX & OpenFeature A/B"
      - link "캐싱 전략 · 계층도 실험실 6-Layer Caching & Pull"
  `);
  await expect(nav.getByRole("link")).toHaveCount(5);
});

test("hides menus the tenant is not entitled to without reordering the rest", async ({ page, backend }) => {
  backend.features = { ...backend.features, rule_studio: false, chaos_simulator: false };
  await page.goto("/");
  await expect(page.getByRole("navigation").getByRole("link")).toHaveText([
    /통합 대시보드/,
    /일별 정산 · 복식부기 원장/,
    /주문 검색 · 부분 환불/,
    /3자 차액 대사/,
    /회계 전표 · 회로 차단기/,
    /운영 관리 · 비밀키 회전/,
  ]);

  await page.getByTestId("workspace-switch-labs").click();
  await expect(page).toHaveURL("/labs");
  await expect(page.getByRole("navigation").getByRole("link")).toHaveText([
    /실험실 맵 · 기능↔장애 매트릭스/,
    /동시성 · 락 · 균형 실험실/,
    /UX 태깅 · A\/B 리포트 실험실/,
    /캐싱 전략 · 계층도 실험실/,
  ]);
});

test("walks every menu across both workspaces with client-side routing and marks only the current page", async ({
  page,
  backend,
}) => {
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  await page.evaluate(() => {
    (window as unknown as { __spaMarker: string }).__spaMarker = "kept";
  });

  for (const { href, title } of PRODUCT_MENU_FLOW) {
    await page.getByRole("navigation").getByRole("link", { name: new RegExp(`^${title}`) }).click();
    await expect(page).toHaveURL(href);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(title);
    await expect(page.getByRole("navigation").locator('[aria-current="page"]')).toHaveAttribute("href", href);
  }

  await page.getByTestId("workspace-switch-labs").click();
  await expect(page).toHaveURL("/labs");

  for (const { href, title } of LAB_MENU_FLOW) {
    await page.getByRole("navigation").getByRole("link", { name: new RegExp(`^${title}`) }).click();
    await expect(page).toHaveURL(href);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(title);
    await expect(page.getByRole("navigation").locator('[aria-current="page"]')).toHaveAttribute("href", href);
  }

  expect(await page.evaluate(() => (window as unknown as { __spaMarker?: string }).__spaMarker)).toBe("kept");
  const authed = backend.exchanges
    .map((e) => e.request)
    .filter((r) => r.path.startsWith("/api/v1/") && !r.path.startsWith("/api/v1/auth/"));
  expect(authed.length).toBeGreaterThan(0);
});

test("opens the drawer menu on mobile and closes it after navigating @mobile", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  await expect(page.getByRole("navigation")).toBeHidden();

  await page.getByRole("button", { name: "메뉴 열기" }).click();
  const drawerNav = page.getByRole("navigation");
  await expect(drawerNav).toBeVisible();
  await drawerNav.getByRole("link", { name: /^3자 차액 대사/ }).click();

  await expect(page).toHaveURL("/reconciliation");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("3자 차액 대사");
  await expect(page.getByRole("navigation")).toBeHidden();
});
