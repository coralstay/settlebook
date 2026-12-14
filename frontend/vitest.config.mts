// ---
// title: frontend/vitest.config.ts
// description: 'Next.js 16 프런트엔드 단위·컴포넌트 테스트용 Vitest + jsdom 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 프런트엔드 클라이언트·포맷터·컴포넌트의 회귀 버그를 Next.js 빌드 전 1초 내로 자동 차단해야 한다.
// [동작] @vitejs/plugin-react, jsdom 환경, @ 경로 별칭을 설정해 src/**/*.test.{ts,tsx} 스위트를 실행한다.
// [확인] npm --prefix frontend test 및 GitHub Actions frontend-verify 워크플로로 검증한다.
// [한계] 브라우저 레이아웃·실제 네트워크 프록시 검증은 별도 라이브 종단간 스크립트에서 수행한다.

import path from "node:path";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    globals: true,
    include: ["src/**/*.test.{ts,tsx}"],
  },
  resolve: {
    alias: {
      "@": path.resolve(import.meta.dirname, "src"),
    },
  },
});
