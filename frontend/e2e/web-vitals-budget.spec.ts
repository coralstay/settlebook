// ---
// title: frontend/e2e/web-vitals-budget.spec.ts
// description: '전략 14 프론트엔드 렌더링·CLS·LCP·정적 JS 청크 전송 예산 및 대시보드 차트 지연 분할 검증 Playwright 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-02'
// ---
// [왜] 전략 14(프론트엔드 렌더링·번들 분할·웹 바이탈)의 회귀를 막기 위해 실제 프로덕션 standalone 빌드에서
//   초기 레이아웃 이동(CLS), 최대 콘텐츠 렌더링(LCP), 정적 청크 오류 0건, 차트 지연 로딩을 자동 게이트로 검증한다.
// [동작] Chromium에서 / 와 /login 경로를 로드하며 PerformanceObserver로 CLS·LCP를 계측하고,
//   /_next/static 응답 상태와 대시보드 KPI·Recharts 지연 마운트 완료 상태를 단언한다.
// [확인] cd frontend && npm run test:e2e -- e2e/web-vitals-budget.spec.ts
// [한계] 공유 CI 러너 CPU 편차를 감안해 LCP 상한은 4,000ms로 두고, 정밀 번들 크기 상한은 scripts/ci/check_frontend_bundle_budget.py가 강제한다.

import { expect, test } from "./support/test";

const MAX_CLS_BUDGET = 0.1;
const MAX_LCP_BUDGET_MS = 4_000;

interface MeasuredWebVitals {
  readonly cls: number;
  readonly lcpMs: number;
}

async function installWebVitalsObserver(page: import("@playwright/test").Page): Promise<void> {
  await page.addInitScript(() => {
    const metrics = { cls: 0, lcpMs: 0 };
    (window as unknown as Record<string, unknown>).__settlebookVitals = metrics;

    if (typeof PerformanceObserver === "undefined") {
      return;
    }
    try {
      const clsObserver = new PerformanceObserver((list) => {
        for (const entry of list.getEntries() as { value?: number; hadRecentInput?: boolean }[]) {
          if (!entry.hadRecentInput && typeof entry.value === "number") {
            metrics.cls += entry.value;
          }
        }
      });
      clsObserver.observe({ type: "layout-shift", buffered: true });
    } catch {
      // Unsupported observer entry type in browser
    }
    try {
      const lcpObserver = new PerformanceObserver((list) => {
        const entries = list.getEntries();
        const latest = entries[entries.length - 1];
        if (latest) {
          metrics.lcpMs = latest.startTime;
        }
      });
      lcpObserver.observe({ type: "largest-contentful-paint", buffered: true });
    } catch {
      // Unsupported observer entry type in browser
    }
  });
}

async function readMeasuredWebVitals(page: import("@playwright/test").Page): Promise<MeasuredWebVitals> {
  return page.evaluate(() => {
    const metrics = (window as unknown as { __settlebookVitals?: MeasuredWebVitals }).__settlebookVitals;
    return metrics ?? { cls: 0, lcpMs: 0 };
  });
}

test("dashboard route satisfies CLS/LCP budgets and loads dynamic chart cleanly", async ({ page }) => {
  const failedStaticAssets: string[] = [];
  page.on("response", (response) => {
    if (response.url().includes("/_next/static/") && response.status() >= 400) {
      failedStaticAssets.push(`${String(response.status())} ${response.url()}`);
    }
  });

  await installWebVitalsObserver(page);
  await page.goto("/");

  await expect(page.getByText("당월 배달 총매출")).toBeVisible();
  await expect(page.locator(".recharts-wrapper")).toBeVisible();

  const vitals = await readMeasuredWebVitals(page);
  expect(failedStaticAssets).toEqual([]);
  expect(vitals.cls).toBeLessThanOrEqual(MAX_CLS_BUDGET);
  expect(vitals.lcpMs).toBeLessThanOrEqual(MAX_LCP_BUDGET_MS);
});

test("login route satisfies CLS/LCP budgets without static chunk errors", async ({ page, backend }) => {
  backend.session = null;
  const failedStaticAssets: string[] = [];
  page.on("response", (response) => {
    if (response.url().includes("/_next/static/") && response.status() >= 400) {
      failedStaticAssets.push(`${String(response.status())} ${response.url()}`);
    }
  });

  await installWebVitalsObserver(page);
  await page.goto("/login");

  await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();

  const vitals = await readMeasuredWebVitals(page);
  expect(failedStaticAssets).toEqual([]);
  expect(vitals.cls).toBeLessThanOrEqual(MAX_CLS_BUDGET);
  expect(vitals.lcpMs).toBeLessThanOrEqual(MAX_LCP_BUDGET_MS);
});
