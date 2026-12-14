// ---
// title: frontend/vitest.config.ts
// description: 'Next.js 16 프런트엔드 단위·컴포넌트·화면 회귀 테스트용 Vitest + jsdom 설정(콘솔 경고 실패·커버리지 하한)'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-15'
// ---
// [왜] 프런트엔드 클라이언트·포맷터·컴포넌트·화면의 회귀(렌더링 순서·커서 이동·권한 분기)를 Next.js 빌드 전에
//   자동 차단하고, React 키 중복·act 경고처럼 조용히 지나가는 문제도 테스트 실패로 드러내야 한다.
// [동작] @vitejs/plugin-react, jsdom, @ 경로 별칭, src/test/setup.ts(console.error·warn 발생 시 실패)를 걸고
//   모의 함수·전역 스텁을 테스트마다 원복하며, v8 커버리지에 줄·문장·함수·분기 하한을 둔다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] 브라우저 레이아웃·Recharts SVG 그리기·실제 네트워크 프록시는 jsdom 범위 밖이라 검증하지 않는다.

import path from "node:path";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    globals: true,
    include: ["src/**/*.test.{ts,tsx}"],
    setupFiles: ["src/test/setup.ts"],
    restoreMocks: true,
    unstubGlobals: true,
    unstubEnvs: true,
    coverage: {
      provider: "v8",
      include: ["src/**/*.{ts,tsx}"],
      exclude: ["src/**/*.test.{ts,tsx}", "src/test/**"],
      reporter: ["text-summary", "json-summary"],
      thresholds: {
        lines: 80,
        statements: 78,
        functions: 68,
        branches: 67,
      },
    },
  },
  resolve: {
    alias: {
      "@": path.resolve(import.meta.dirname, "src"),
    },
  },
});
