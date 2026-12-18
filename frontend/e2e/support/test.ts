// ---
// title: frontend/e2e/support/test.ts
// description: 'Playwright 공용 test 확장: 모의 백엔드 설치·브라우저 시각 고정·콘솔 오류/페이지 예외/미처리 API 0건 강제'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 브라우저 테스트가 화면만 맞고 콘솔에 하이드레이션 오류·CSP 위반·처리되지 않은 예외가 쌓이거나, 모의하지 않은 API를
//   불러도 통과하면 실제 회귀를 놓친다. Vitest의 src/test/setup.ts와 같은 기준을 실제 브라우저에도 건다.
// [동작] backend 고정물이 MockBackend를 page에 설치하고 브라우저 Date를 2026-12-15 12:00(KST)로 고정한다. 테스트가 끝나면
//   요청·응답 교환 기록(api-exchanges.json)을 보고서에 첨부하고 미모의 호출과 OpenAPI 계약 위반이 0건인지 단언한다. 자동 고정물이
//   console error·warning과 pageerror를 모으고 테스트 끝에 비어 있는지 단언한다. 모의 API가
//   일부러 돌려준 4xx·5xx로 브라우저가 찍는 "Failed to load resource"만 예외로 둔다.
// [확인] e2e/**/*.spec.ts 전체 실행에서 이 단언이 통과하고, 일부러 console.error를 찍는 페이지가 실패하는 것으로 확인한다.
// [한계] 타이머는 실제 시간으로 흐른다(setFixedTime은 Date만 고정). 브라우저 확장·네트워크 지연 상황은 다루지 않는다.

import { writeFile } from "node:fs/promises";
import { test as base, expect } from "@playwright/test";
import { MockBackend } from "./mock-backend";

export const FIXED_NOW = new Date("2026-12-15T12:00:00+09:00");

interface Fixtures {
  backend: MockBackend;
  browserProblems: string[];
}

export const test = base.extend<Fixtures>({
  browserProblems: [
    async ({ page }, provide) => {
      const problems: string[] = [];
      page.on("console", (msg) => {
        if (msg.type() !== "error" && msg.type() !== "warning") return;
        const fromMockedApi = /\/(api|sim)\//.test(msg.location().url);
        if (fromMockedApi && msg.text().startsWith("Failed to load resource")) return;
        problems.push(`console.${msg.type()}: ${msg.text()} (${msg.location().url})`);
      });
      page.on("pageerror", (error) => problems.push(`pageerror: ${error.message}`));
      await provide(problems);
      expect(problems, "브라우저 콘솔 오류·경고·예외가 없어야 한다").toEqual([]);
    },
    { auto: true },
  ],
  backend: [
    async ({ page }, provide, testInfo) => {
      const backend = new MockBackend();
      await backend.install(page);
      await page.clock.setFixedTime(FIXED_NOW);
      await provide(backend);
      const exchangesPath = testInfo.outputPath("api-exchanges.json");
      await writeFile(exchangesPath, JSON.stringify(backend.exchanges, null, 2), "utf-8");
      await testInfo.attach("api-exchanges.json", { path: exchangesPath, contentType: "application/json" });
      expect(backend.unhandled, "모의하지 않은 API 호출이 없어야 한다").toEqual([]);
      expect(backend.violations, "모든 /api 요청·응답이 OpenAPI 계약과 필드 단위로 맞아야 한다").toEqual([]);
    },
    { auto: true },
  ],
});

export { expect };
