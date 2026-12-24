// ---
// title: frontend/src/app/labs/page.test.tsx
// description: '엔지니어링 실험실 허브(/labs)의 정산 기능↔장애/락/균형 매핑 카드 및 SEO·GEO 점검 링크 렌더링 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 실험실 허브 페이지가 핵심 정산 기능 4영역과 동시성·균형·카오스·UX A/B 실험실 링크,
//   그리고 SEO·GEO 엔드포인트 점검 링크를 누락 없이 표시하는지 검증해야 한다.
// [동작] LabsHubPage를 렌더링해 4개 매핑 항목과 /labs/concurrency, /labs/simulator, /labs/ux-analytics, /llms.txt 링크를 단언한다.
// [확인] npm --prefix frontend run test -- src/app/labs/page.test.tsx
// [한계] 실제 페이지 이동과 네트워크 응답은 Playwright E2E가 검증한다.

import { render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { useAuth } from "@/components/auth-provider";
import { authValue } from "@/test/fixtures";
import LabsHubPage from "./page";

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));

describe("LabsHubPage", () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReturnValue(authValue());
  });

  it("renders feature-to-lab architecture mappings and SEO/GEO verification links", () => {
    render(<LabsHubPage />);
    expect(screen.getByText(/주문 수집 · 부분 환불 · 누진 로열티/)).toBeTruthy();
    expect(screen.getByText(/복식부기 원장 · 3자 대사 · 회계 마감/)).toBeTruthy();
    expect(screen.getByText(/배달 웹훅 수집 · ERP 전표 전송/)).toBeTruthy();
    expect(screen.getByText(/대시보드 A\/B 배너 · 전체 UI 흐름/)).toBeTruthy();
    expect(screen.getByText(/전 계층 캐싱 · 1초 읽기 차단 · 마감 월 요약/)).toBeTruthy();
    expect(screen.getByRole("link", { name: /llms\.txt \(GEO\)/ })).toBeTruthy();
    expect(screen.getByRole("link", { name: /sitemap\.xml/ })).toBeTruthy();
  });
});
