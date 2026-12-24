// ---
// title: frontend/src/test/dp-state-graph.test.ts
// description: '동적 계획법(Floyd-Warshall·Held-Karp·오일러 회로·1-스위치 간선 쌍 덮개·DAG 열거)의 경계값·오류 데이터·완결성 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 동적 계획법 경로 생성기 자체에 경계값·오류 처리 결함이 있거나, 새 라우트·링크·피처·필터가 그래프 모델에서 누락되면
//   전수 회귀 검증이 거짓 통과한다. Code Complete 2판 22장(경계값·잘못된 데이터), Vladimir Khorikov 단위 테스트(출력 기반 AAA),
//   ISO/IEC/IEEE 29119-4(0-스위치 및 1-스위치 상태 전이 커버리지)와 Ammann·Offutt 그래프 커버리지 기준을 직접 검증한다.
// [동작] 준비: 정상·경계·오류 그래프 픽스처 및 실제 frontend/src 파일시스템 스캔 →
//   실행: floydWarshall·reconstructShortestPath·solveBitmaskRouteTour·buildEulerianRouteTransitionTour·solveAllEdgeCoverWalk·
//   enumerateEdgePairs·solveEdgePairCoverWalk·enumerateDagDecisionPaths 호출 →
//   단언: ① 정상 최단 경로·병렬 간선 최소 비용 선택, ② 빈·단일·상한(15초과)·미도달·순환·중복 간선 오류 차단,
//   ③ 0-스위치(간선 100%) 및 1-스위치(연속 전이 쌍 100%·비강결합 막다른 상태 회피), ④ 실제 저장소 라우트·링크·피처·필터 누락 0건.
// [확인] cd frontend && npx vitest run src/test/dp-state-graph.test.ts
// [한계] 동적 문자열 조합으로 생성되는 링크나 외부 도메인 주소는 정적 정규식 스캔 범위 밖이다.

import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  AUTH_DECISION_DAG,
  buildEulerianRouteTransitionTour,
  CONCURRENCY_LAB_GRAPH,
  CONSOLE_ROUTES,
  enumerateDagDecisionPaths,
  enumerateEdgePairs,
  floydWarshall,
  INTERNAL_PAGE_LINKS,
  LEDGER_STATE_GRAPH,
  PUBLIC_PORTAL_LINKS,
  reconstructShortestPath,
  RULE_STATE_GRAPH,
  SIMULATOR_STATE_GRAPH,
  solveAllEdgeCoverWalk,
  solveBitmaskRouteTour,
  solveEdgePairCoverWalk,
  SYSTEM_ROUTES,
  VOUCHER_FILTER_GRAPH,
  type StateGraph,
} from "./dp-state-graph";

const FRONTEND_ROOT = process.cwd();
const APP_DIR = path.join(FRONTEND_ROOT, "src", "app");

function discoverNextAppRoutes(dir: string, prefix = ""): string[] {
  const routes: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      routes.push(...discoverNextAppRoutes(full, `${prefix}/${entry.name}`));
    } else if (entry.name === "page.tsx" || entry.name === "route.ts") {
      routes.push(prefix === "" ? "/" : prefix);
    }
  }
  return routes.sort();
}

function walkTsxFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...walkTsxFiles(full));
    } else if (entry.name.endsWith(".tsx") && !entry.name.endsWith(".test.tsx")) {
      out.push(full);
    }
  }
  return out;
}

describe("Floyd-Warshall DP shortest paths (Output-Based AAA & Code Complete boundary/bad-data)", () => {
  it("selects the lower-cost multi-hop path and keeps the cheaper of parallel edges", () => {
    // Arrange
    const graph: StateGraph<"A" | "B" | "C" | "D"> = {
      states: ["A", "B", "C", "D"],
      edges: [
        { id: "e1-slow", from: "A", to: "B", action: "slow", cost: 9 },
        { id: "e1-fast", from: "A", to: "B", action: "fast", cost: 2 },
        { id: "e2", from: "B", to: "C", action: "b->c", cost: 2 },
        { id: "e3", from: "C", to: "D", action: "c->d", cost: 2 },
        { id: "e4", from: "A", to: "D", action: "direct-expensive", cost: 10 },
        { id: "e5", from: "D", to: "A", action: "d->a", cost: 1 },
      ],
    };

    // Act
    const fw = floydWarshall(graph);
    const aToD = reconstructShortestPath(fw, "A", "D");
    const bToA = reconstructShortestPath(fw, "B", "A");
    const identity = reconstructShortestPath(fw, "A", "A");

    // Assert
    expect(fw.dist.get("A")?.get("D")).toBe(6);
    expect(aToD.map((e) => e.id)).toEqual(["e1-fast", "e2", "e3"]);
    expect(fw.dist.get("B")?.get("A")).toBe(5);
    expect(bToA.map((e) => e.id)).toEqual(["e2", "e3", "e5"]);
    expect(identity).toEqual([]);
  });

  it("rejects edges referencing undeclared states and unreachable reconstruction targets", () => {
    // Arrange
    const badGraph = {
      states: ["A", "B"] as const,
      edges: [{ id: "bad", from: "Z" as "A", to: "B" as const, action: "invalid" }],
    };
    const disconnected: StateGraph<"A" | "B"> = {
      states: ["A", "B"],
      edges: [],
    };
    const fw = floydWarshall(disconnected);

    // Act & Assert
    expect(() => floydWarshall(badGraph)).toThrow(/알 수 없는 정점/);
    expect(() => reconstructShortestPath(fw, "A", "B")).toThrow(/도달 불가능/);
  });
});

describe("Held-Karp Bitmask DP & Eulerian Circuit (Boundary-Value Analysis: n=0, 1, 2, 6, 16)", () => {
  it("handles lower boundaries n=0 and n=1 and rejects upper-bound overflow n=16", () => {
    // Arrange
    const sixteenRoutes = Array.from({ length: 16 }, (_, i) => `/r${i}`);

    // Act & Assert
    expect(solveBitmaskRouteTour([])).toEqual({ order: [], totalCost: 0 });
    expect(solveBitmaskRouteTour(["/"])).toEqual({ order: ["/"], totalCost: 0 });
    expect(buildEulerianRouteTransitionTour([])).toEqual([]);
    expect(buildEulerianRouteTransitionTour(["/"])).toEqual([]);
    expect(() => solveBitmaskRouteTour(sixteenRoutes)).toThrow(/최대 15개/);
  });

  it("solves exact minimum-cost Hamiltonian cycle over all 6 console routes", () => {
    // Arrange: cyclic ring cost 1, all non-adjacent jumps cost 5
    const costFn = (from: (typeof CONSOLE_ROUTES)[number], to: (typeof CONSOLE_ROUTES)[number]): number => {
      const i = CONSOLE_ROUTES.indexOf(from);
      const j = CONSOLE_ROUTES.indexOf(to);
      return (j - i + CONSOLE_ROUTES.length) % CONSOLE_ROUTES.length === 1 ? 1 : 5;
    };

    // Act
    const weighted = solveBitmaskRouteTour(CONSOLE_ROUTES, costFn);

    // Assert
    expect(weighted.totalCost).toBe(CONSOLE_ROUTES.length);
    expect(weighted.order).toEqual([...CONSOLE_ROUTES, "/"]);
  });

  it("covers all N*(N-1) directed route transitions in an exact Eulerian circuit", () => {
    // Act
    const expectedEdges = CONSOLE_ROUTES.length * (CONSOLE_ROUTES.length - 1);
    const tour = buildEulerianRouteTransitionTour(CONSOLE_ROUTES);
    const uniquePairs = new Set(tour.map((e) => `${e.from}->${e.to}`));

    // Assert
    expect(tour).toHaveLength(expectedEdges);
    expect(uniquePairs.size).toBe(expectedEdges);
    expect(tour[0]?.from).toBe("/");
    expect(tour.at(-1)?.to).toBe("/");
    for (let i = 1; i < tour.length; i += 1) {
      expect(tour[i]?.from, `Eulerian continuity broken at index ${i}`).toBe(tour[i - 1]?.to);
    }
  });
});

describe("ISO/IEC/IEEE 29119-4 State Transition Coverage (0-Switch Edge & 1-Switch Edge-Pair DP Walks)", () => {
  const stateMachines: { name: string; graph: StateGraph; start: string; expectedPairs: number }[] = [
    { name: "voucher filters", graph: VOUCHER_FILTER_GRAPH, start: "ALL", expectedPairs: 11 },
    { name: "ledger cursors & T-account", graph: LEDGER_STATE_GRAPH, start: "P1_COLLAPSED", expectedPairs: 26 },
    { name: "rules lifecycle (non-strongly-connected)", graph: RULE_STATE_GRAPH, start: "LIST_V2", expectedPairs: 4 },
    { name: "simulator presets & chaos", graph: SIMULATOR_STATE_GRAPH, start: "IDLE", expectedPairs: 11 },
    { name: "4-axis concurrency control lab workflow", graph: CONCURRENCY_LAB_GRAPH, start: "EXP1_VIEW", expectedPairs: 7 },
  ];

  it.each(stateMachines)(
    "achieves 100% 0-Switch (Edge) coverage on $name",
    ({ name, graph, start }) => {
      // Act
      const walk = solveAllEdgeCoverWalk(graph, start);

      // Assert
      expect(walk.coveredEdgeIds.size, `${name}: every directed edge covered`).toBe(graph.edges.length);
      expect(walk.visitedStates.size, `${name}: every state visited`).toBe(graph.states.length);
      let cur = walk.start;
      for (const step of walk.steps) {
        expect(step.from, `${name}: contiguous 0-switch transition at ${step.id}`).toBe(cur);
        cur = step.to;
      }
    }
  );

  it.each(stateMachines)(
    "achieves 100% 1-Switch (Edge-Pair) coverage on $name ($expectedPairs consecutive pairs)",
    ({ name, graph, start, expectedPairs }) => {
      // Arrange
      const allPairs = enumerateEdgePairs(graph);

      // Act
      const walk = solveEdgePairCoverWalk(graph, start);

      // Assert
      expect(allPairs, `${name}: expected pair count`).toHaveLength(expectedPairs);
      expect(walk.coveredEdgeIds.size, `${name}: every edge covered`).toBe(graph.edges.length);
      expect(walk.visitedStates.size, `${name}: every state visited`).toBe(graph.states.length);
      expect(walk.coveredEdgePairIds.size, `${name}: every 1-switch edge pair covered`).toBe(allPairs.length);

      // Independently verify continuity and actual consecutive pair presence in steps[]
      const observedPairs = new Set<string>();
      let cur = walk.start;
      for (let i = 0; i < walk.steps.length; i += 1) {
        const step = walk.steps[i];
        if (!step) continue;
        expect(step.from, `${name}: contiguous 1-switch transition at index ${i}`).toBe(cur);
        cur = step.to;
        const prev = i > 0 ? walk.steps[i - 1] : undefined;
        if (prev?.to === step.from) {
          observedPairs.add(`${prev.id}>>${step.id}`);
        }
      }
      expect(observedPairs).toEqual(new Set(allPairs.map((pair) => pair.id)));
    }
  );

  it("rejects duplicate edge identifiers and unreachable edges in edge-cover solvers", () => {
    // Arrange
    const dupGraph: StateGraph<"A" | "B"> = {
      states: ["A", "B"],
      edges: [
        { id: "dup", from: "A", to: "B", action: "one" },
        { id: "dup", from: "B", to: "A", action: "two" },
      ],
    };
    const unreachableGraph: StateGraph<"A" | "B" | "C"> = {
      states: ["A", "B", "C"],
      edges: [
        { id: "ab", from: "A", to: "B", action: "a->b" },
        { id: "cb", from: "C", to: "B", action: "c->b" },
      ],
    };

    // Act & Assert
    expect(() => solveAllEdgeCoverWalk(dupGraph, "A")).toThrow(/중복된 간선 식별자/);
    expect(() => solveEdgePairCoverWalk(dupGraph, "A")).toThrow(/중복된 간선 식별자/);
    expect(() => solveAllEdgeCoverWalk(unreachableGraph, "A")).toThrow(/도달 불가능한 간선/);
    expect(() => solveEdgePairCoverWalk(unreachableGraph, "A")).toThrow(/도달 불가능한 간선/);
  });
});

describe("Memoized DAG Decision Path DP (Enumeration & Cycle Rejection)", () => {
  it("enumerates all 6 auth/role/environment/feature decision paths covering 100% of DAG edges", () => {
    // Act
    const { pathCount, paths } = enumerateDagDecisionPaths(AUTH_DECISION_DAG, "START", new Set(["LOGGED_OUT"]));
    const coveredEdges = new Set(paths.flat().map((e) => e.id));

    // Assert
    expect(pathCount).toBe(6);
    expect(paths).toHaveLength(pathCount);
    expect(coveredEdges.size).toBe(AUTH_DECISION_DAG.edges.length);
  });

  it("rejects cyclic graphs instead of recursing infinitely", () => {
    // Arrange
    const cyclic: StateGraph<"A" | "B"> = {
      states: ["A", "B"],
      edges: [
        { id: "ab", from: "A", to: "B", action: "go" },
        { id: "ba", from: "B", to: "A", action: "back" },
      ],
    };

    // Act & Assert
    expect(() => enumerateDagDecisionPaths(cyclic, "A", new Set(["C" as "A"]))).toThrow(/순환 그래프/);
  });
});

describe("Zero-gap static completeness gate against real Next.js source tree", () => {
  it("includes 100% of Next.js App Router pages and route handlers in the DP model", () => {
    // Arrange
    const discovered = discoverNextAppRoutes(APP_DIR);
    const modeled = new Set<string>([...CONSOLE_ROUTES, ...SYSTEM_ROUTES]);

    // Act
    const uncovered = discovered.filter((route) => !modeled.has(route));

    // Assert
    expect(uncovered, "새 Next.js 라우트가 DP 회귀 그래프에 빠져 있습니다").toEqual([]);
  });

  it("includes 100% of internal <Link href=...> destinations across src/app and src/components", () => {
    // Arrange
    const allStaticHrefs = new Set<string>();
    for (const file of walkTsxFiles(path.join(FRONTEND_ROOT, "src"))) {
      const source = readFileSync(file, "utf-8");
      for (const match of source.matchAll(/href="(\/[^"]*)"/g)) {
        const href = match[1];
        if (!href || href.startsWith("/swagger-ui")) continue;
        allStaticHrefs.add(href);
      }
    }
    const modeledTargets = new Set<string>([
      ...CONSOLE_ROUTES,
      ...INTERNAL_PAGE_LINKS.map((e) => e.to),
      ...PUBLIC_PORTAL_LINKS,
    ]);

    // Act
    const missing = [...allStaticHrefs].filter((href) => !modeledTargets.has(href));

    // Assert
    expect(missing).toEqual([]);
    expect(allStaticHrefs).toEqual(
      new Set([
        "/",
        "/labs",
        "/labs/caching",
        "/labs/concurrency",
        "/labs/simulator",
        "/labs/ux-analytics",
        "/ledgers",
        "/orders",
        "/reconciliation",
        "/rules",
        "/vouchers",
        ...PUBLIC_PORTAL_LINKS,
      ])
    );
  });

  it("includes 100% of Voucher status filters declared in src/app/vouchers/page.tsx", () => {
    // Arrange
    const source = readFileSync(path.join(APP_DIR, "vouchers", "page.tsx"), "utf-8");

    // Act
    const values = [...source.matchAll(/\{\s*value:\s*"([^"]*)"/g)].map((m) => (m[1] === "" ? "ALL" : m[1]));

    // Assert
    expect(values).toEqual([...VOUCHER_FILTER_GRAPH.states]);
  });
});
