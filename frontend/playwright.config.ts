// ---
// title: frontend/playwright.config.ts
// description: 'Next.js 프로덕션 빌드(next start)를 실제 Chromium으로 구동하는 Playwright 종단간 테스트 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] jsdom 기반 Vitest는 실제 렌더링·CSS 표시·Next.js 라우팅·보안 헤더·Recharts SVG·하이드레이션 오류를 보지 못하므로,
//   프로덕션 빌드를 실제 브라우저로 띄워 화면 흐름을 확인해야 한다.
// [동작] e2e/**/*.spec.ts를 작업자 2~3개로 Chromium 데스크톱·모바일(Pixel 7) 두 프로젝트로 실행하고, webServer로 운영 컨테이너(Dockerfile)와 같은
//   standalone server.js를 포트 3100에 띄운다(.next/static을 복사하는 것도 Dockerfile과 동일, 빌드는 test:e2e 스크립트·
//   지속적 통합이 먼저 수행). 실패 시 추적(trace)·스크린샷을 남기고(영상은 CPU 부담으로 끔), 재시도 없이 한 번 실패를 실패로 본다.
// [확인] npm --prefix frontend run test:e2e 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] 백엔드는 e2e/support/mock-backend.ts의 네트워크 모의로 대체하므로 백엔드 계약 어긋남은 OpenAPI 스냅샷 테스트가 맡는다.
//   픽셀 스냅숏 비교는 운영체제별 글꼴 차이로 흔들려 쓰지 않고, 접근성 트리(aria) 스냅숏으로 구조를 고정한다.

import { defineConfig, devices } from "@playwright/test";

const PORT = 3100;
const isCI = process.env.CI === "true";

export default defineConfig({
  testDir: "e2e",
  fullyParallel: true,
  forbidOnly: isCI,
  retries: 0,
  workers: isCI ? 2 : 3,
  reporter: isCI ? [["list"], ["html", { open: "never", outputFolder: "playwright-report" }]] : "list",
  timeout: 30_000,
  expect: { timeout: 5_000 },
  use: {
    baseURL: `http://127.0.0.1:${PORT}`,
    locale: "ko-KR",
    timezoneId: "Asia/Seoul",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [
    {
      name: "desktop-chromium",
      use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } },
      grepInvert: /@mobile/,
    },
    { name: "mobile-chromium", use: { ...devices["Pixel 7"] }, grep: /@mobile/ },
  ],
  webServer: {
    command:
      "rm -rf .next/standalone/.next/static && cp -R .next/static .next/standalone/.next/static && " +
      `PORT=${String(PORT)} HOSTNAME=127.0.0.1 node .next/standalone/server.js`,
    url: `http://127.0.0.1:${PORT}/healthz`,
    reuseExistingServer: !isCI,
    timeout: 60_000,
  },
});
