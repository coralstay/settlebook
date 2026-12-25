// ---
// title: frontend/e2e/labs-ux-and-seo.spec.ts
// description: '분리된 엔지니어링 실험실 허브(/labs), 퍼스트파티 UX 태깅→OpenFeature A/B 리포트(/labs/ux-analytics), SEO·GEO 엔드포인트(robots·sitemap·llms·JSON-LD) 종단간 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 정산 기능과 분리된 실험실 허브, 실제 브라우저 클릭·페이지뷰 UX 태깅 전송, OpenFeature A/B 통계 리포트,
//   그리고 robots.txt·sitemap.xml·llms.txt·llms-full.txt·manifest.webmanifest·JSON-LD 응답은 실제 Next.js 서버와 Chromium에서 검증해야 한다.
// [동작] ① /labs 허브의 기능↔장애 매트릭스 확인 및 /labs/ux-analytics 이동, ② 샘플 A/B 태그 전송 및 OpenAPI 계약 검증,
//   ③ /robots.txt·/sitemap.xml·/llms.txt·/llms-full.txt·/manifest.webmanifest HTTP 200 및 HTML JSON-LD 단언.
// [확인] npm --prefix frontend run test:e2e -- e2e/labs-ux-and-seo.spec.ts
// [한계] 백엔드 통계 연산은 모의 백엔드 응답과 별도로 백엔드 UxAnalyticsIntegrationTest가 검증한다.

import { expect, test } from "./support/test";

test("navigates separated labs hub and verifies first-party UX tagging with OpenFeature A/B report", async ({
  page,
  backend,
}) => {
  await page.goto("/labs");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("실험실 맵 · 기능↔장애 매트릭스");
  await expect(page.getByTestId("workspace-group-badge")).toHaveText("실험실");
  await expect(page.getByText(/주문 수집 · 부분 환불 · 누진 로열티/)).toBeVisible();
  await expect(page.getByText(/복식부기 원장 · 3자 대사 · 회계 마감/)).toBeVisible();

  await page.getByRole("navigation").getByRole("link", { name: /^UX 태깅 · A\/B 리포트 실험실/ }).click();
  await expect(page).toHaveURL("/labs/ux-analytics");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("UX 태깅 · A/B 리포트 실험실");
  await expect(page.getByText(/OpenFeature A\/B 변형 비교/)).toBeVisible();

  await page.getByRole("button", { name: /샘플 A\/B 전환 태그 전송/ }).click();
  await expect(page.getByText(/샘플 클릭·스크롤·전환 3건을 기록/)).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/analytics/events").length).toBeGreaterThanOrEqual(1);
  expect(backend.requestsTo("GET", "/api/v1/analytics/reports/ab-summary").length).toBeGreaterThanOrEqual(1);

  await expect(page.getByText(/테넌트별 A\/B 실험 설계 레지스트리/)).toBeVisible();
  await expect(page.getByText(/런타임 OpenFeature A\/B 제어면/)).toBeVisible();
  await page.getByRole("button", { name: /Treatment 100% 승격/ }).click();
  await expect(page.getByText(/Treatment 100% 승격 완료/)).toBeVisible();
  expect(
    backend.requestsTo("PUT", "/api/v1/analytics/experiments/dashboard_insight_layout/control").length
  ).toBe(1);

  await page.getByRole("button", { name: /새 A\/B 실험 설계 추가/ }).click();
  await page.getByPlaceholder(/refund_cta_test/).fill("refund_cta_test");
  await page.getByPlaceholder(/부분 환불 하단 고정 CTA 실험/).fill("주문 환불 CTA 하단 카드");
  await page
    .getByPlaceholder(/부분 환불 CTA를 하단 고정 카드로/)
    .fill("하단 고정 카드 배치 시 환불 완료 전환율이 증가한다");
  await page.getByRole("button", { name: /실험 설계 저장 및 즉시 활성화/ }).click();
  await expect(page.getByRole("tab", { name: /refund_cta_test/ })).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/analytics/experiments").length).toBe(1);

  await page.getByRole("button", { name: /가설 · 메타 수정/ }).click();
  await page.getByRole("button", { name: /실험 수정 저장/ }).click();
  expect(backend.requestsTo("PATCH", "/api/v1/analytics/experiments/refund_cta_test").length).toBe(1);

  await page.getByRole("button", { name: /실험 보관 \(중단\)/ }).click();
  expect(backend.requestsTo("POST", "/api/v1/analytics/experiments/refund_cta_test/archive").length).toBe(1);
  await page.getByRole("button", { name: /실험 복구 \(50% 재개\)/ }).click();
  expect(backend.requestsTo("POST", "/api/v1/analytics/experiments/refund_cta_test/restore").length).toBe(1);

  await expect(page.getByTestId("srm-status-badge")).toContainText("배분 비율 정상");
  await expect(page.getByText(/최소 표본 크기 · 예상 실험 기간 계산기/)).toBeVisible();
  await expect(page.getByText(/유입 귀속 · 로그인 전환 퍼널/)).toBeVisible();
  expect(backend.requestsTo("GET", "/api/v1/analytics/reports/acquisition-summary").length).toBeGreaterThanOrEqual(1);
});

test("captures public tenant portal UTM acquisition and stitches visitor identity on login", async ({
  page,
  backend,
}) => {
  backend.session = null;

  await page.goto("/tenants/chicken-king?utm_source=blog&utm_medium=organic&utm_campaign=launch_2026");
  await expect(page.getByRole("heading", { level: 1 })).toContainText("치킨킹 프랜차이즈 본사");
  await expect(page.getByText(/source=blog/)).toBeVisible();
  await expect(page.getByText(/campaign=launch_2026/)).toBeVisible();

  await expect.poll(() => backend.recordedAcquisitions.length).toBe(1);
  const capturedTouch = backend.recordedAcquisitions[0];
  expect(capturedTouch?.tenantCode).toBe("CHICKEN_KING");
  expect(capturedTouch?.utmSource).toBe("blog");
  expect(capturedTouch?.utmMedium).toBe("organic");
  expect(capturedTouch?.utmCampaign).toBe("launch_2026");
  expect(capturedTouch?.anonymousVisitorId).toMatch(/^vis-/);

  await page.getByRole("link", { name: /콘솔 로그인으로 이동/ }).click();
  await page.getByLabel("이메일").fill("admin@settlebook.dev");
  await page.getByLabel("비밀번호").fill("Admin!2026#Safe");
  await page.getByRole("button", { name: "콘솔 입장" }).click();

  await expect(page.getByRole("heading", { level: 1 })).toHaveText("통합 대시보드");
  expect(backend.lastLoginVisitorId).toBe(capturedTouch?.anonymousVisitorId);
});

test("configures tenant UI profile and renders multi-screen A/B experiment slot on /orders", async ({
  page,
  backend,
}) => {
  backend.experiments = {
    ...backend.experiments,
    orders_refund_guidance: "treatment",
  };

  await page.goto("/orders");
  await expect(page.getByTestId("orders-refund-ab-slot")).toBeVisible();
  await expect(page.getByText(/부분 환불 안전 체크리스트/)).toBeVisible();

  await page.goto("/admin");
  await page.getByRole("tab", { name: /브랜드 · 메뉴 설정/ }).click();
  await expect(page.getByText(/테넌트 브랜드 · 공개 포털 · 메뉴 권한 설정/)).toBeVisible();
  await page.getByRole("button", { name: "Emerald" }).click();
  await page.getByRole("button", { name: /브랜드 · 메뉴 설정 저장/ }).click();

  await expect(page.getByText(/테넌트 UI 프로필\(emerald/)).toBeVisible();
  expect(backend.requestsTo("PUT", "/api/v1/admin/ui-profile").length).toBe(1);
});

test("serves SEO and GEO endpoints (robots.txt, sitemap.xml, llms.txt, llms-full.txt, manifest, JSON-LD)", async ({
  page,
  request,
}) => {
  const robotsResp = await request.get("/robots.txt");
  expect(robotsResp.status()).toBe(200);
  const robotsText = await robotsResp.text();
  expect(robotsText).toContain("Sitemap:");
  expect(robotsText).toContain("Disallow: /api/");

  const sitemapResp = await request.get("/sitemap.xml");
  expect(sitemapResp.status()).toBe(200);
  const sitemapText = await sitemapResp.text();
  expect(sitemapText).toContain("/labs");
  expect(sitemapText).toContain("/labs/concurrency");
  expect(sitemapText).toContain("/labs/simulator");
  expect(sitemapText).toContain("/labs/ux-analytics");
  expect(sitemapText).toContain("/labs/caching");
  expect(sitemapText).toContain("/llms.txt");

  const llmsResp = await request.get("/llms.txt");
  expect(llmsResp.status()).toBe(200);
  expect(llmsResp.headers()["cdn-cache-control"]).toContain("max-age=300");
  expect(llmsResp.headers()["cache-tag"]).toContain("public-seo");
  expect(await llmsResp.text()).toContain("# Settlebook");

  const llmsFullResp = await request.get("/llms-full.txt");
  expect(llmsFullResp.status()).toBe(200);
  expect(llmsFullResp.headers()["cdn-cache-control"]).toContain("max-age=300");
  expect(llmsFullResp.headers()["cache-tag"]).toContain("public-geo");
  expect(await llmsFullResp.text()).toContain("Full Technical Reference");

  const manifestResp = await request.get("/manifest.webmanifest");
  expect(manifestResp.status()).toBe(200);
  expect(await manifestResp.text()).toContain("Settlebook");

  await page.goto("/");
  const jsonLdScript = page.locator('script[type="application/ld+json"]');
  await expect(jsonLdScript).toHaveCount(1);
  const jsonLdText = await jsonLdScript.textContent();
  expect(jsonLdText).toContain("SoftwareApplication");
  expect(jsonLdText).toContain("FAQPage");
});

test("renders 6-layer caching strategy lab and executes live stampede benchmark", async ({
  page,
  backend,
}) => {
  await page.goto("/labs/caching");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("캐싱 전략 · 계층도 실험실");
  await expect(page.getByTestId("control-metric-card")).toHaveCount(3);
  await expect(page.getByTestId("pg-buffer-hit-ratio")).toContainText("99.40%");
  await expect(page.getByText(/End-to-End 6계층 캐싱 계층도/)).toBeVisible();
  await expect(page.getByText(/Stripe \(2026-12-24 직접 실측\)/)).toBeVisible();
  expect(backend.requestsTo("GET", "/api/v1/labs/caching/telemetry").length).toBeGreaterThanOrEqual(1);

  await page.getByRole("button", { name: /20스레드 스탬피드 단일 비행 실측/ }).click();
  await expect(page.getByTestId("caching-benchmark-results")).toBeVisible();
  await expect(page.getByTestId("caching-benchmark-results")).toContainText("PASS (<= 2,000 ms)");

  await page.getByRole("button", { name: /Key-Only 무효화\(0B\) -> Pull 실측/ }).click();
  await expect(page.getByTestId("caching-benchmark-results")).toContainText("KEY_ONLY_PULL_CYCLE");
  expect(backend.requestsTo("POST", "/api/v1/labs/caching/benchmark").length).toBe(2);
});
