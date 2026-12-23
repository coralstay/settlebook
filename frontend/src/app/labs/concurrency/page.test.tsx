// ---
// title: frontend/src/app/labs/concurrency/page.test.tsx
// description: '동시성 제어 4축 실험실(/labs/concurrency) 5장 구성·고정 4축 게이지·순수 HTTP A/B/C 라이브 실행·키셋 무한 스크롤·권한 분기 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-23'
// ---
// [왜] 실험실 워크스페이스 메뉴(/labs/concurrency) 최상단의 3자 대사 연결 설명, Flyway→jOOQ↔JPA·플러시 시점·PostgreSQL 18 락 지도,
//   표준 HTTP REST A/B/C 실행 및 키셋 커서 무한 스크롤, 읽기 전용 권한 차단이 회귀 없이 동작해야 한다.
// [동작] 준비: apiClient.listConcurrencyLabRuns·runConcurrencyLab 및 useAuth 모의 → 실행: ConcurrencyLabPage 렌더링·전략 포커스 전환·
//   EXP1/EXP2 전환·A안/COMPARE_ALL 실행·키셋 다음 페이지 로드 → 단언: 5개 섹션 노출, 4축 게이지 갱신, REST 호출 인자, 권한 비활성화.
// [확인] cd frontend && npx vitest run src/app/labs/concurrency
// [한계] 실제 PostgreSQL 18 동시성 경합과 IntersectionObserver 스크롤은 ConcurrencyLabIntegrationTest 및 Playwright E2E가 검증한다.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { apiClient } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { makeConcurrencyLabHistoryPage, makeConcurrencyLabRunRecord, makeConcurrencyLabVariantResult } from "@/test/builders";
import { authValue } from "@/test/fixtures";
import ConcurrencyLabPage from "./page";

const api = vi.hoisted(() => ({
  listConcurrencyLabRuns: vi.fn<typeof apiClient.listConcurrencyLabRuns>(),
  runConcurrencyLab: vi.fn<typeof apiClient.runConcurrencyLab>(),
}));

vi.mock("@/components/auth-provider", () => ({ useAuth: vi.fn() }));
vi.mock("@/api/client", () => ({ apiClient: api }));

describe("ConcurrencyLabPage", () => {
  let auth: ReturnType<typeof authValue>;

  beforeEach(() => {
    auth = authValue();
    vi.mocked(useAuth).mockReturnValue(auth);
    api.listConcurrencyLabRuns.mockReset();
    api.runConcurrencyLab.mockReset();
    api.listConcurrencyLabRuns.mockResolvedValue(
      makeConcurrencyLabHistoryPage({
        items: [makeConcurrencyLabRunRecord({ seq: 3 })],
        hasNext: true,
        nextCursorSeq: 3,
        totalCount: 5,
      })
    );
    api.runConcurrencyLab.mockResolvedValue(
      makeConcurrencyLabRunRecord({
        seq: 4,
        runId: "concurrencylab-exp1-a-4",
        experimentId: "EXP1",
        variant: "A",
        results: [
          makeConcurrencyLabVariantResult({
            experimentId: "EXP1",
            variant: "A",
            variantTitle: "A안 · 무잠금 (READ COMMITTED)",
            axes: {
              consistencyPassed: false,
              consistencyViolations: 1,
              consistencySummary: "쓰기 스큐 발생: 실측 1,600원 vs 기대 3,400원",
              throughputOpsPerSec: 155,
              throughputSummary: "155건/초",
              latencyP50Ms: 18,
              latencyP95Ms: 35,
              latencySummary: "주문 p95 35ms",
              simplicityGrade: "HIGH",
              simplicitySummary: "행 잠금 0개",
            },
          }),
        ],
      })
    );
  });

  it("renders the top 3-way reconciliation explanation, core theory glossary, chapters 1-5, and updates the sticky 4-axis gauge when focusing A/B/C", async () => {
    render(<ConcurrencyLabPage />);
    expect(await screen.findByTestId("concurrency-lab-why-reconciliation")).toBeTruthy();
    const glossary = screen.getByTestId("concurrency-lab-theory-glossary");
    expect(glossary.textContent).toContain("ACID");
    expect(glossary.textContent).toContain("트랜잭션 아웃박스 패턴");
    expect(glossary.textContent).toContain("CAP 정리");
    expect(glossary.textContent).toContain("PACELC 정리");
    expect(glossary.textContent).toContain("최종 일관성");
    expect(screen.getByRole("link", { name: /3자 차액 대사 화면 보기/ }).getAttribute("href")).toBe("/reconciliation");
    expect(screen.getByTestId("sticky-4axis-header")).toBeTruthy();
    expect(screen.getByTestId("chapter-1-schema-sync")).toBeTruthy();
    expect(screen.getByTestId("chapter-2-flush-lifecycle")).toBeTruthy();
    expect(screen.getByTestId("chapter-3-pg-locks")).toBeTruthy();
    expect(screen.getByTestId("chapter-4-live-lab")).toBeTruthy();
    expect(screen.getByTestId("chapter-5-infinite-history")).toBeTruthy();

    // Wait for initial seeded comparison to populate sticky gauge (default focus: C안 PASS)
    await waitFor(() => {
      expect(screen.getByTestId("axis-gauge-CONSISTENCY").textContent).toContain("PASS");
    });

    // Switch focus to A안 -> sticky gauge immediately reflects consistency FAIL
    fireEvent.click(screen.getByTestId("focus-variant-A"));
    expect(screen.getByTestId("axis-gauge-CONSISTENCY").textContent).toContain("FAIL");
  });

  it("executes live A/B/C comparisons via standard HTTP REST and loads next keyset page", async () => {
    render(<ConcurrencyLabPage />);
    await screen.findByTestId("concurrencylab-history-seq-3");

    // Run EXP1 A안 via POST /api/v1/labs/concurrency-lab/run
    fireEvent.click(screen.getByRole("button", { name: "A안 실행" }));
    await waitFor(() => {
      expect(api.runConcurrencyLab).toHaveBeenCalledWith("access-token", "EXP1", "A");
    });
    expect(auth.notify).toHaveBeenCalledWith("success", expect.stringContaining("EXP1 (A) 실측 완료"));

    // Switch to EXP2 tab and trigger COMPARE_ALL
    fireEvent.click(screen.getByTestId("exp-tab-EXP2"));
    fireEvent.click(screen.getByRole("button", { name: /EXP2 A·B·C 3종 동시 비교 실행/ }));
    await waitFor(() => {
      expect(api.runConcurrencyLab).toHaveBeenCalledWith("access-token", "EXP2", "COMPARE_ALL");
    });

    // Filter history by EXP1 and load next keyset page
    api.listConcurrencyLabRuns.mockResolvedValueOnce(
      makeConcurrencyLabHistoryPage({
        items: [makeConcurrencyLabRunRecord({ seq: 2, runId: "concurrencylab-exp1-2" })],
        hasNext: false,
        nextCursorSeq: 0,
        totalCount: 2,
      })
    );
    fireEvent.click(screen.getByRole("button", { name: /이전 실행 이력 더 불러오기/ }));
    await waitFor(() => {
      expect(api.listConcurrencyLabRuns).toHaveBeenCalledWith(
        "access-token",
        { cursorSeq: 3, limit: 3, experimentId: "ALL" }
      );
    });
    expect(await screen.findByTestId("concurrencylab-history-seq-2")).toBeTruthy();
  });

  it("disables execution buttons for read-only viewers while keeping all chapters readable", async () => {
    vi.mocked(useAuth).mockReturnValue(authValue({ canWrite: false }));
    render(<ConcurrencyLabPage />);
    await screen.findByTestId("concurrency-lab-why-reconciliation");
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "A안 실행" }).disabled).toBe(true);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: /EXP1 A·B·C 3종 동시 비교 실행/ }).disabled).toBe(true);
    expect(screen.getByRole<HTMLButtonElement>("button", { name: /전체 3개 실험\(9종\) 일괄 실행/ }).disabled).toBe(true);
  });
});
