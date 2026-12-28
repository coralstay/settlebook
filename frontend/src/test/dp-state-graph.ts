// ---
// title: frontend/src/test/dp-state-graph.ts
// description: '프론트엔드 라우트·화면 상태 전이 그래프에 대해 동적 계획법(Floyd-Warshall·Held-Karp 비트마스크·DAG 경로 수)과 오일러 회로로 빈틈없는 회귀 경로를 계산하는 순수 모듈'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-28'
// ---
// [왜] 손으로 몇 개 시나리오만 고르면 특정 화면 전환 조합·필터 전이·권한/빈 상태 분기가 빠지기 쉽다.
//   화면과 전이를 유향 그래프로 모델링하고 동적 계획법(Dynamic Programming)으로 모든 정점·모든 간선·모든 결정 경로를
//   기계적으로 덮어야 회귀 검증에 빈틈이 생기지 않는다.
// [동작] ① floydWarshall(): 모든 정점 쌍 최단 경로 DP 테이블(dist·nextEdge) 구축, ② solveBitmaskRouteTour(): Held-Karp
//   비트마스크 DP로 전체 콘솔 라우트 최소 순회 경로 계산, ③ buildEulerianRouteTransitionTour(): 6개 콘솔 라우트 간 모든
//   유향 쌍(6×5=30개 전환)을 정확히 1회씩 밟는 최적 오일러 회로 생성, ④ solveAllEdgeCoverWalk(): Floyd-Warshall DP 최단
//   다리 연결과 막다른 상태 회피 룩어헤드로 모든 간선(ISO/IEC/IEEE 29119-4 0-스위치) 100% 덮는 경로 생성,
//   ⑤ enumerateEdgePairs()·solveEdgePairCoverWalk(): 모든 연속 전이 쌍(ISO/IEC/IEEE 29119-4 1-스위치 / Edge-Pair Coverage)을
//   100% 덮는 DP 경로 생성, ⑥ enumerateDagDecisionPaths(): 메모이제이션 DP로 비순환 결정 그래프의 전체 경로 열거.
//   테스트 러너 의존성이 없어 Vitest·Playwright 양쪽에서 공유한다.
// [확인] src/test/dp-state-graph.test.ts(알고리즘 정확성·실제 파일시스템 라우트/링크/피처/필터 100% 포함 게이트) 및
//   e2e/dp-exhaustive-paths.spec.ts(실제 Chromium에서 계산된 경로 100% 실행)로 검증한다.
// [한계] 그래프 모델은 코드 변경 시 정적 완결성 테스트(dp-state-graph.test.ts)로 동기화를 강제하지만,
//   라우트 파일 밖의 숨은 URL 쿼리나 외부 도메인 링크는 탐색 범위에 포함하지 않는다.

export interface StateEdge<S extends string = string> {
  id: string;
  from: S;
  to: S;
  action: string;
  cost?: number;
}

export interface StateGraph<S extends string = string> {
  states: readonly S[];
  edges: readonly StateEdge<S>[];
}

export interface FloydWarshallResult<S extends string> {
  dist: Map<S, Map<S, number>>;
  nextEdge: Map<S, Map<S, StateEdge<S> | null>>;
}

export interface EdgeCoverWalk<S extends string> {
  start: S;
  steps: StateEdge<S>[];
  visitedStates: Set<S>;
  coveredEdgeIds: Set<string>;
}

export interface EdgePair<S extends string = string> {
  id: string;
  first: StateEdge<S>;
  second: StateEdge<S>;
}

export interface EdgePairCoverWalk<S extends string> extends EdgeCoverWalk<S> {
  coveredEdgePairIds: Set<string>;
}

/** Floyd-Warshall 동적 계획법: 모든 상태 쌍 (u, v)의 최소 비용과 첫 간선을 계산한다. */
export function floydWarshall<S extends string>(graph: StateGraph<S>): FloydWarshallResult<S> {
  const dist = new Map<S, Map<S, number>>();
  const nextEdge = new Map<S, Map<S, StateEdge<S> | null>>();

  for (const u of graph.states) {
    const rowDist = new Map<S, number>();
    const rowNext = new Map<S, StateEdge<S> | null>();
    for (const v of graph.states) {
      rowDist.set(v, u === v ? 0 : Number.POSITIVE_INFINITY);
      rowNext.set(v, null);
    }
    dist.set(u, rowDist);
    nextEdge.set(u, rowNext);
  }

  for (const edge of graph.edges) {
    const cost = edge.cost ?? 1;
    const rowDist = dist.get(edge.from);
    const rowNext = nextEdge.get(edge.from);
    if (!rowDist || !rowNext) {
      throw new Error(`알 수 없는 정점을 참조하는 간선: ${edge.id} (${edge.from} -> ${edge.to})`);
    }
    const prev = rowDist.get(edge.to) ?? Number.POSITIVE_INFINITY;
    if (cost < prev) {
      rowDist.set(edge.to, cost);
      rowNext.set(edge.to, edge);
    }
  }

  for (const k of graph.states) {
    const distK = dist.get(k);
    if (!distK) continue;
    for (const i of graph.states) {
      const distI = dist.get(i);
      const nextI = nextEdge.get(i);
      if (!distI || !nextI) continue;
      const dik = distI.get(k) ?? Number.POSITIVE_INFINITY;
      if (!Number.isFinite(dik)) continue;
      for (const j of graph.states) {
        const dkj = distK.get(j) ?? Number.POSITIVE_INFINITY;
        if (!Number.isFinite(dkj)) continue;
        const candidate = dik + dkj;
        if (candidate < (distI.get(j) ?? Number.POSITIVE_INFINITY)) {
          distI.set(j, candidate);
          nextI.set(j, nextI.get(k) ?? null);
        }
      }
    }
  }

  return { dist, nextEdge };
}

/** Floyd-Warshall DP 테이블에서 from → to 최단 간선 열을 복원한다. */
export function reconstructShortestPath<S extends string>(
  fw: FloydWarshallResult<S>,
  from: S,
  to: S
): StateEdge<S>[] {
  if (from === to) return [];
  const d = fw.dist.get(from)?.get(to) ?? Number.POSITIVE_INFINITY;
  if (!Number.isFinite(d)) {
    throw new Error(`도달 불가능한 상태 전이: ${from} -> ${to}`);
  }
  const path: StateEdge<S>[] = [];
  let cur: S = from;
  const guard = fw.dist.size + 1;
  while (cur !== to) {
    if (path.length > guard) {
      throw new Error(`최단 경로 복원 중 순환 감지: ${from} -> ${to}`);
    }
    const edge = fw.nextEdge.get(cur)?.get(to);
    if (!edge) {
      throw new Error(`최단 경로 테이블 불일치: ${cur} -> ${to}`);
    }
    path.push(edge);
    cur = edge.to;
  }
  return path;
}

/** Held-Karp 비트마스크 동적 계획법: 시작 라우트에서 모든 라우트를 1회씩 방문하고 복귀하는 최소 비용 경로를 계산한다. */
export function solveBitmaskRouteTour<S extends string>(
  routes: readonly S[],
  costFn: (from: S, to: S) => number = () => 1
): { order: S[]; totalCost: number } {
  const n = routes.length;
  if (n === 0) return { order: [], totalCost: 0 };
  if (n === 1) {
    const only = routes[0];
    if (!only) return { order: [], totalCost: 0 };
    return { order: [only], totalCost: 0 };
  }
  if (n > 15) {
    throw new Error(`비트마스크 DP는 최대 15개 라우트까지만 지원합니다 (입력: ${String(n)})`);
  }

  const size = 1 << n;
  const dp: number[][] = Array.from({ length: size }, () => Array<number>(n).fill(Number.POSITIVE_INFINITY));
  const parent: number[][] = Array.from({ length: size }, () => Array<number>(n).fill(-1));
  const startRow = dp[1];
  if (startRow) startRow[0] = 0;

  for (let mask = 1; mask < size; mask += 1) {
    if ((mask & 1) === 0) continue;
    const dpRow = dp[mask];
    if (!dpRow) continue;
    for (let u = 0; u < n; u += 1) {
      const curCost = dpRow[u] ?? Number.POSITIVE_INFINITY;
      if (!Number.isFinite(curCost)) continue;
      const fromRoute = routes[u];
      if (!fromRoute) continue;
      for (let v = 1; v < n; v += 1) {
        if ((mask & (1 << v)) !== 0) continue;
        const toRoute = routes[v];
        if (!toRoute) continue;
        const nextMask = mask | (1 << v);
        const candidate = curCost + costFn(fromRoute, toRoute);
        const nextRow = dp[nextMask];
        const parentRow = parent[nextMask];
        if (nextRow && parentRow && candidate < (nextRow[v] ?? Number.POSITIVE_INFINITY)) {
          nextRow[v] = candidate;
          parentRow[v] = u;
        }
      }
    }
  }

  const fullMask = size - 1;
  const fullRow = dp[fullMask];
  let bestLast = -1;
  let bestTotal = Number.POSITIVE_INFINITY;
  const firstRoute = routes[0];
  if (!firstRoute) return { order: [], totalCost: 0 };

  for (let last = 1; last < n; last += 1) {
    const lastRoute = routes[last];
    if (!lastRoute) continue;
    const total = (fullRow?.[last] ?? Number.POSITIVE_INFINITY) + costFn(lastRoute, firstRoute);
    if (total < bestTotal) {
      bestTotal = total;
      bestLast = last;
    }
  }

  if (bestLast === -1) {
    throw new Error("모든 라우트를 순회하는 닫힌 경로가 존재하지 않습니다.");
  }

  const rev: S[] = [firstRoute];
  let mask = fullMask;
  let cur = bestLast;
  while (cur !== -1) {
    const r = routes[cur];
    if (r) rev.push(r);
    const prev = parent[mask]?.[cur] ?? -1;
    mask ^= 1 << cur;
    cur = prev;
  }
  rev.reverse();
  return { order: rev, totalCost: bestTotal };
}

/**
 * 완전 유향 라우트 그래프(모든 서로 다른 (u, v) 전환)의 모든 간선 N*(N-1)개를 정확히 1회씩 밟는 오일러 회로를 생성한다.
 * Hierholzer 알고리즘으로 추가 중복 이동 0회의 이론상 최단 전수 전환 시퀀스를 보장한다.
 */
export function buildEulerianRouteTransitionTour<S extends string>(routes: readonly S[]): StateEdge<S>[] {
  if (routes.length < 2) return [];
  const adj = new Map<S, StateEdge<S>[]>();
  for (const from of routes) {
    const out: StateEdge<S>[] = [];
    for (const to of routes) {
      if (from === to) continue;
      out.push({ id: `nav:${from}->${to}`, from, to, action: `sidebar:${to}` });
    }
    adj.set(from, out);
  }

  const start = routes[0];
  if (!start) return [];
  const edgeStack: StateEdge<S>[] = [];
  const vertexStack: S[] = [start];
  const circuit: StateEdge<S>[] = [];

  while (vertexStack.length > 0) {
    const top = vertexStack[vertexStack.length - 1];
    if (!top) break;
    const outgoing = adj.get(top);
    if (outgoing && outgoing.length > 0) {
      const next = outgoing.shift();
      if (next) {
        edgeStack.push(next);
        vertexStack.push(next.to);
      }
    } else {
      vertexStack.pop();
      const completed = edgeStack.pop();
      if (completed) circuit.push(completed);
    }
  }

  circuit.reverse();
  return circuit;
}

/**
 * Floyd-Warshall DP 최단 다리 연결과 막다른 상태 회피 룩어헤드로 유향 상태 그래프의 모든 간선(0-스위치)을 1회 이상 밟는 경로를 생성한다.
 * 남은 모든 미방문 간선이 계속 도달 가능한 후보를 우선 선택해 종단 상태가 있는 비강결합 그래프에서도 완결 경로를 찾는다.
 */
export function solveAllEdgeCoverWalk<S extends string>(graph: StateGraph<S>, start: S): EdgeCoverWalk<S> {
  const fw = floydWarshall(graph);
  const remaining = new Map<string, StateEdge<S>>();
  for (const edge of graph.edges) {
    if (remaining.has(edge.id)) {
      throw new Error(`중복된 간선 식별자: ${edge.id}`);
    }
    const reachFromStart = fw.dist.get(start)?.get(edge.from) ?? Number.POSITIVE_INFINITY;
    if (!Number.isFinite(reachFromStart)) {
      throw new Error(`시작 상태 ${start}에서 도달 불가능한 간선: ${edge.id} (${edge.from} -> ${edge.to})`);
    }
    remaining.set(edge.id, edge);
  }

  const steps: StateEdge<S>[] = [];
  const visitedStates = new Set<S>([start]);
  const coveredEdgeIds = new Set<string>();
  let cur: S = start;

  const canReachRemainingAfter = (edge: StateEdge<S>): boolean => {
    for (const other of remaining.values()) {
      if (other.id === edge.id) continue;
      if (!Number.isFinite(fw.dist.get(edge.to)?.get(other.from) ?? Number.POSITIVE_INFINITY)) {
        return false;
      }
    }
    return true;
  };

  while (remaining.size > 0) {
    let bestEdge: StateEdge<S> | null = null;
    let bestSafe = false;
    let bestDist = Number.POSITIVE_INFINITY;

    for (const edge of remaining.values()) {
      const d = fw.dist.get(cur)?.get(edge.from) ?? Number.POSITIVE_INFINITY;
      if (!Number.isFinite(d)) continue;
      const safe = canReachRemainingAfter(edge);
      if (bestEdge === null || (safe && !bestSafe) || (safe === bestSafe && d < bestDist)) {
        bestEdge = edge;
        bestSafe = safe;
        bestDist = d;
        if (safe && d === 0) break;
      }
    }

    if (!bestEdge || !Number.isFinite(bestDist)) {
      const stuck = [...remaining.keys()].join(", ");
      throw new Error(`현재 상태 ${cur}에서 남은 간선으로 이동할 수 없습니다: ${stuck}`);
    }

    const bridge = reconstructShortestPath(fw, cur, bestEdge.from);
    for (const step of bridge) {
      steps.push(step);
      visitedStates.add(step.to);
      coveredEdgeIds.add(step.id);
      remaining.delete(step.id);
      cur = step.to;
    }

    if (remaining.has(bestEdge.id)) {
      steps.push(bestEdge);
      visitedStates.add(bestEdge.to);
      coveredEdgeIds.add(bestEdge.id);
      remaining.delete(bestEdge.id);
      cur = bestEdge.to;
    }
  }

  return { start, steps, visitedStates, coveredEdgeIds };
}

/** ISO/IEC/IEEE 29119-4 1-스위치(Edge-Pair Coverage): 모든 유효한 길이 2 연속 전이 쌍 (e1, e2)(e1.to === e2.from)을 열거한다. */
export function enumerateEdgePairs<S extends string>(graph: StateGraph<S>): EdgePair<S>[] {
  const byFrom = new Map<S, StateEdge<S>[]>();
  for (const state of graph.states) byFrom.set(state, []);
  for (const edge of graph.edges) {
    const list = byFrom.get(edge.from);
    if (!list) {
      throw new Error(`알 수 없는 정점을 참조하는 간선: ${edge.id} (${edge.from} -> ${edge.to})`);
    }
    list.push(edge);
  }
  const pairs: EdgePair<S>[] = [];
  for (const first of graph.edges) {
    for (const second of byFrom.get(first.to) ?? []) {
      pairs.push({ id: `${first.id}>>${second.id}`, first, second });
    }
  }
  return pairs;
}

/**
 * Floyd-Warshall DP 최단 다리 연결과 막다른 상태 회피 룩어헤드로 모든 간선(0-스위치)과 모든 길이 2 연속 전이 쌍(1-스위치)을
 * 100% 덮는 경로를 생성한다(Paul Ammann & Jeff Offutt Edge-Pair Coverage / ISO/IEC/IEEE 29119-4 State Transition 1-Switch).
 */
export function solveEdgePairCoverWalk<S extends string>(graph: StateGraph<S>, start: S): EdgePairCoverWalk<S> {
  const fw = floydWarshall(graph);
  const edgeIds = new Set<string>();
  for (const edge of graph.edges) {
    if (edgeIds.has(edge.id)) {
      throw new Error(`중복된 간선 식별자: ${edge.id}`);
    }
    edgeIds.add(edge.id);
    if (!Number.isFinite(fw.dist.get(start)?.get(edge.from) ?? Number.POSITIVE_INFINITY)) {
      throw new Error(`시작 상태 ${start}에서 도달 불가능한 간선: ${edge.id} (${edge.from} -> ${edge.to})`);
    }
  }

  const allPairs = enumerateEdgePairs(graph);
  const remainingPairs = new Map<string, EdgePair<S>>(allPairs.map((pair) => [pair.id, pair]));
  const remainingEdges = new Map<string, StateEdge<S>>(graph.edges.map((edge) => [edge.id, edge]));

  const steps: StateEdge<S>[] = [];
  const visitedStates = new Set<S>([start]);
  const coveredEdgeIds = new Set<string>();
  const coveredEdgePairIds = new Set<string>();
  const cursor: { state: S; lastEdge: StateEdge<S> | null } = { state: start, lastEdge: null };

  const appendEdge = (edge: StateEdge<S>): void => {
    if (cursor.lastEdge?.to === edge.from) {
      const pairId = `${cursor.lastEdge.id}>>${edge.id}`;
      coveredEdgePairIds.add(pairId);
      remainingPairs.delete(pairId);
    }
    steps.push(edge);
    visitedStates.add(edge.to);
    coveredEdgeIds.add(edge.id);
    remainingEdges.delete(edge.id);
    cursor.state = edge.to;
    cursor.lastEdge = edge;
  };

  const canReachRemainingPairsAfter = (nextState: S, excludePairId: string): boolean => {
    for (const other of remainingPairs.values()) {
      if (other.id === excludePairId) continue;
      if (!Number.isFinite(fw.dist.get(nextState)?.get(other.first.from) ?? Number.POSITIVE_INFINITY)) {
        return false;
      }
    }
    return true;
  };

  while (remainingPairs.size > 0) {
    let bestPair: EdgePair<S> | null = null;
    let bestSafe = false;
    let bestCost = Number.POSITIVE_INFINITY;
    let bestImmediate = false;

    for (const pair of remainingPairs.values()) {
      const immediate = cursor.lastEdge?.id === pair.first.id;
      const d = immediate ? 0 : (fw.dist.get(cursor.state)?.get(pair.first.from) ?? Number.POSITIVE_INFINITY);
      if (!Number.isFinite(d)) continue;
      const safe = canReachRemainingPairsAfter(pair.second.to, pair.id);
      const isBetter =
        bestPair === null ||
        (safe && !bestSafe) ||
        (safe === bestSafe && immediate && !bestImmediate) ||
        (safe === bestSafe && immediate === bestImmediate && d < bestCost);
      if (isBetter) {
        bestPair = pair;
        bestSafe = safe;
        bestCost = d;
        bestImmediate = immediate;
        if (safe && immediate) break;
      }
    }

    if (!bestPair || !Number.isFinite(bestCost)) {
      const stuck = [...remainingPairs.keys()].join(", ");
      throw new Error(`현재 상태 ${cursor.state}에서 남은 1-스위치 전이 쌍으로 이동할 수 없습니다: ${stuck}`);
    }

    if (bestImmediate) {
      appendEdge(bestPair.second);
    } else {
      for (const step of reconstructShortestPath(fw, cursor.state, bestPair.first.from)) {
        appendEdge(step);
      }
      if (remainingPairs.has(bestPair.id)) {
        appendEdge(bestPair.first);
        appendEdge(bestPair.second);
      }
    }
  }

  // Edge pairs cover every edge that has at least one incoming or outgoing neighbor; cover any isolated single-hop edge too.
  while (remainingEdges.size > 0) {
    let bestEdge: StateEdge<S> | null = null;
    let bestDist = Number.POSITIVE_INFINITY;
    for (const edge of remainingEdges.values()) {
      const d = fw.dist.get(cursor.state)?.get(edge.from) ?? Number.POSITIVE_INFINITY;
      if (d < bestDist) {
        bestDist = d;
        bestEdge = edge;
      }
    }
    if (!bestEdge || !Number.isFinite(bestDist)) {
      throw new Error(`현재 상태 ${cursor.state}에서 남은 단일 간선으로 이동할 수 없습니다.`);
    }
    for (const step of reconstructShortestPath(fw, cursor.state, bestEdge.from)) {
      appendEdge(step);
    }
    if (remainingEdges.has(bestEdge.id)) {
      appendEdge(bestEdge);
    }
  }

  return { start, steps, visitedStates, coveredEdgeIds, coveredEdgePairIds };
}

/** 비순환 결정 그래프(DAG)에서 시작→종단 모든 결정 경로 수(메모이제이션 DP)와 경로 목록을 열거한다. */
export function enumerateDagDecisionPaths<S extends string>(
  graph: StateGraph<S>,
  start: S,
  terminals: ReadonlySet<S>
): { pathCount: number; paths: StateEdge<S>[][] } {
  const outgoing = new Map<S, StateEdge<S>[]>();
  for (const s of graph.states) outgoing.set(s, []);
  for (const edge of graph.edges) {
    const bucket = outgoing.get(edge.from);
    if (!bucket) throw new Error(`알 수 없는 정점: ${edge.from}`);
    bucket.push(edge);
  }

  const memoCount = new Map<S, number>();
  const visiting = new Set<S>();

  function countWays(node: S): number {
    const cached = memoCount.get(node);
    if (cached !== undefined) return cached;
    if (visiting.has(node)) {
      throw new Error(`DAG가 아닌 순환 그래프입니다: ${node}`);
    }
    if (terminals.has(node)) {
      memoCount.set(node, 1);
      return 1;
    }
    visiting.add(node);
    let total = 0;
    for (const edge of outgoing.get(node) ?? []) {
      total += countWays(edge.to);
    }
    visiting.delete(node);
    memoCount.set(node, total);
    return total;
  }

  const memoPaths = new Map<S, StateEdge<S>[][]>();
  function buildPaths(node: S): StateEdge<S>[][] {
    const cached = memoPaths.get(node);
    if (cached !== undefined) return cached;
    if (terminals.has(node)) {
      const base: StateEdge<S>[][] = [[]];
      memoPaths.set(node, base);
      return base;
    }
    const result: StateEdge<S>[][] = [];
    for (const edge of outgoing.get(node) ?? []) {
      for (const suffix of buildPaths(edge.to)) {
        result.push([edge, ...suffix]);
      }
    }
    memoPaths.set(node, result);
    return result;
  }

  const pathCount = countWays(start);
  const paths = buildPaths(start);
  return { pathCount, paths };
}

// ---------------------------------------------------------------------------
// Settlebook 프론트엔드 정식 라우트·상태 전이 모델 (단일 정본)
// ---------------------------------------------------------------------------

export const CONSOLE_ROUTES = [
  "/",
  "/ledgers",
  "/orders",
  "/rules",
  "/reconciliation",
  "/vouchers",
  "/admin",
  "/labs",
  "/labs/concurrency",
  "/labs/simulator",
  "/labs/ux-analytics",
  "/labs/caching",
] as const;
export type ConsoleRoute = (typeof CONSOLE_ROUTES)[number];

export const SYSTEM_ROUTES = [
  "/.well-known/security.txt",
  "/api/labs/grpc/runs",
  "/api/labs/grpc/stream",
  "/health",
  "/healthz",
  "/llms.txt",
  "/llms-full.txt",
  "/login",
  "/tenants/[tenantCode]",
  "/webhooks/[platform]/events",
  "/does-not-exist",
] as const;

export const PUBLIC_PORTAL_LINKS = [
  "/login",
  "/tenants/chicken-king?utm_source=blog&utm_medium=organic&utm_campaign=launch_2026",
] as const;

export const INTERNAL_PAGE_LINKS: readonly StateEdge<ConsoleRoute>[] = [
  { id: "link:overview-to-simulator-btn", from: "/", to: "/labs/simulator", action: "click:배달 주문 시뮬레이션" },
  { id: "link:overview-chart-to-ledgers", from: "/", to: "/ledgers", action: "click:상세 원장 보기" },
  { id: "link:overview-table-to-ledgers", from: "/", to: "/ledgers", action: "click:전체 원장 · T-계정 보기" },
  { id: "link:overview-empty-cta-to-simulator", from: "/", to: "/labs/simulator", action: "click:첫 주문 웹훅 발송하기" },
  { id: "link:brand-logo-to-overview", from: "/labs/simulator", to: "/", action: "click:brand-logo" },
  { id: "link:recon-to-concurrency-lab", from: "/reconciliation", to: "/labs/concurrency", action: "click:동시성 제어 4축 실험실로 이동" },
  { id: "link:concurrency-lab-to-recon", from: "/labs/concurrency", to: "/reconciliation", action: "click:3자 차액 대사 화면 보기" },
];

export type VoucherFilterState = "ALL" | "SENT" | "PENDING" | "FAILED" | "DEAD_LETTER";
export const VOUCHER_FILTER_STATES: readonly VoucherFilterState[] = ["ALL", "SENT", "PENDING", "FAILED", "DEAD_LETTER"];

/** 전표 5개 상태 필터 간 대표 순환 + 전체 복귀를 포함한 유향 그래프. */
export const VOUCHER_FILTER_GRAPH: StateGraph<VoucherFilterState> = {
  states: VOUCHER_FILTER_STATES,
  edges: [
    { id: "vf:ALL->SENT", from: "ALL", to: "SENT", action: "filter:SENT" },
    { id: "vf:SENT->PENDING", from: "SENT", to: "PENDING", action: "filter:PENDING" },
    { id: "vf:PENDING->FAILED", from: "PENDING", to: "FAILED", action: "filter:FAILED" },
    { id: "vf:FAILED->DEAD_LETTER", from: "FAILED", to: "DEAD_LETTER", action: "filter:DEAD_LETTER" },
    { id: "vf:DEAD_LETTER->ALL", from: "DEAD_LETTER", to: "ALL", action: "filter:ALL" },
    { id: "vf:ALL->FAILED", from: "ALL", to: "FAILED", action: "filter:FAILED" },
    { id: "vf:FAILED->ALL", from: "FAILED", to: "ALL", action: "filter:ALL" },
  ],
};

export type LedgerUiState = "P1_COLLAPSED" | "P1_EXPANDED" | "P2" | "P3" | "INVERTED_BLOCKED";

/** 원장 페이지의 키셋 커서 앞/뒤 이동·T-계정 펼침/접힘·기간 역전 차단 상태 그래프. */
export const LEDGER_STATE_GRAPH: StateGraph<LedgerUiState> = {
  states: ["P1_COLLAPSED", "P1_EXPANDED", "P2", "P3", "INVERTED_BLOCKED"],
  edges: [
    { id: "lg:expand-click", from: "P1_COLLAPSED", to: "P1_EXPANDED", action: "row:click-expand" },
    { id: "lg:collapse-enter", from: "P1_EXPANDED", to: "P1_COLLAPSED", action: "row:key-enter-collapse" },
    { id: "lg:expand-space", from: "P1_COLLAPSED", to: "P1_EXPANDED", action: "row:key-space-expand" },
    { id: "lg:collapse-click", from: "P1_EXPANDED", to: "P1_COLLAPSED", action: "row:click-collapse" },
    { id: "lg:p1->p2", from: "P1_COLLAPSED", to: "P2", action: "cursor:next" },
    { id: "lg:p2->p3", from: "P2", to: "P3", action: "cursor:next" },
    { id: "lg:p3->p2", from: "P3", to: "P2", action: "cursor:prev" },
    { id: "lg:p2->p1", from: "P2", to: "P1_COLLAPSED", action: "cursor:prev" },
    { id: "lg:invert-date", from: "P1_COLLAPSED", to: "INVERTED_BLOCKED", action: "date:invert-and-search" },
    { id: "lg:restore-date", from: "INVERTED_BLOCKED", to: "P1_COLLAPSED", action: "date:restore-and-search" },
  ],
};

export type RuleUiState = "LIST_V2" | "FORM_OPEN" | "LIST_V3" | "PREVIEW_SHOWN";

/** 정산 규칙 화면의 신규 버전 폼 열기·취소·발효·미리보기 계산 상태 그래프. */
export const RULE_STATE_GRAPH: StateGraph<RuleUiState> = {
  states: ["LIST_V2", "FORM_OPEN", "LIST_V3", "PREVIEW_SHOWN"],
  edges: [
    { id: "rl:open-form", from: "LIST_V2", to: "FORM_OPEN", action: "click:신규 버전" },
    { id: "rl:cancel-form", from: "FORM_OPEN", to: "LIST_V2", action: "click:취소" },
    { id: "rl:submit-v3", from: "FORM_OPEN", to: "LIST_V3", action: "click:버전 저장 및 발효" },
    { id: "rl:run-preview", from: "LIST_V3", to: "PREVIEW_SHOWN", action: "click:복식부기 분개 미리보기 계산" },
  ],
};

export type SimulatorUiState =
  | "IDLE"
  | "ORDER_SENT"
  | "CANCEL_SENT"
  | "DUP_SENT"
  | "CUSTOM_INVALID"
  | "CUSTOM_SENT"
  | "CHAOS_503"
  | "CHAOS_429";

/** 외부 시뮬레이터 화면의 4종 프리셋·커스텀 검증/발송·장애 3모드 전이 그래프. */
export const SIMULATOR_STATE_GRAPH: StateGraph<SimulatorUiState> = {
  states: ["IDLE", "ORDER_SENT", "CANCEL_SENT", "DUP_SENT", "CUSTOM_INVALID", "CUSTOM_SENT", "CHAOS_503", "CHAOS_429"],
  edges: [
    { id: "sim:baemin", from: "IDLE", to: "ORDER_SENT", action: "preset:baemin" },
    { id: "sim:coupang", from: "ORDER_SENT", to: "ORDER_SENT", action: "preset:coupang" },
    { id: "sim:cancel-last", from: "ORDER_SENT", to: "CANCEL_SENT", action: "preset:cancel-last" },
    { id: "sim:dup3", from: "CANCEL_SENT", to: "DUP_SENT", action: "preset:dup3" },
    { id: "sim:custom-bad", from: "DUP_SENT", to: "CUSTOM_INVALID", action: "custom:amount-500" },
    { id: "sim:custom-ok", from: "CUSTOM_INVALID", to: "CUSTOM_SENT", action: "custom:amount-25000" },
    { id: "sim:chaos-503", from: "CUSTOM_SENT", to: "CHAOS_503", action: "chaos:HTTP_503" },
    { id: "sim:chaos-429", from: "CHAOS_503", to: "CHAOS_429", action: "chaos:HTTP_429" },
    { id: "sim:chaos-none", from: "CHAOS_429", to: "IDLE", action: "chaos:NONE" },
  ],
};

export type ConcurrencyLabUiState =
  | "EXP1_VIEW"
  | "FOCUS_A"
  | "EXP1_RAN_A"
  | "EXP2_VIEW"
  | "EXP2_RAN_COMPARE"
  | "EXP3_VIEW"
  | "HIST_FILTERED";

/** 독립 /concurrency-lab 화면의 4축 무게중심 전환·EXP1~EXP3 전환·순수 HTTP 실행·이력 필터 전이 그래프. */
export const CONCURRENCY_LAB_GRAPH: StateGraph<ConcurrencyLabUiState> = {
  states: [
    "EXP1_VIEW",
    "FOCUS_A",
    "EXP1_RAN_A",
    "EXP2_VIEW",
    "EXP2_RAN_COMPARE",
    "EXP3_VIEW",
    "HIST_FILTERED",
  ],
  edges: [
    { id: "lab:focus-a", from: "EXP1_VIEW", to: "FOCUS_A", action: "focus:A" },
    { id: "lab:run-exp1-a", from: "FOCUS_A", to: "EXP1_RAN_A", action: "run:EXP1:A" },
    { id: "lab:tab-exp2", from: "EXP1_RAN_A", to: "EXP2_VIEW", action: "exp:EXP2" },
    { id: "lab:run-exp2-all", from: "EXP2_VIEW", to: "EXP2_RAN_COMPARE", action: "run:EXP2:COMPARE_ALL" },
    { id: "lab:tab-exp3", from: "EXP2_RAN_COMPARE", to: "EXP3_VIEW", action: "exp:EXP3" },
    { id: "lab:hist-exp3", from: "EXP3_VIEW", to: "HIST_FILTERED", action: "hist:EXP3" },
    { id: "lab:reset-exp1", from: "HIST_FILTERED", to: "EXP1_VIEW", action: "reset:EXP1" },
  ],
};

export type AuthDecisionNode =
  | "START"
  | "LOGIN_SCREEN"
  | "LOGIN_401"
  | "AUTH_ADMIN"
  | "AUTH_VIEWER"
  | "AUTH_DEV_PREVIEW"
  | "AUTH_RESTRICTED_FLAGS"
  | "LOGGED_OUT";

/** 인증·역할·환경·피처 플래그 결정 DAG (모든 분기를 빠짐없이 열거). */
export const AUTH_DECISION_DAG: StateGraph<AuthDecisionNode> = {
  states: [
    "START",
    "LOGIN_SCREEN",
    "LOGIN_401",
    "AUTH_ADMIN",
    "AUTH_VIEWER",
    "AUTH_DEV_PREVIEW",
    "AUTH_RESTRICTED_FLAGS",
    "LOGGED_OUT",
  ],
  edges: [
    { id: "auth:no-cookie", from: "START", to: "LOGIN_SCREEN", action: "refresh:401" },
    { id: "auth:bad-password", from: "LOGIN_SCREEN", to: "LOGIN_401", action: "login:401" },
    { id: "auth:retry-admin", from: "LOGIN_401", to: "AUTH_ADMIN", action: "login:admin" },
    { id: "auth:demo-admin", from: "LOGIN_SCREEN", to: "AUTH_ADMIN", action: "demo:admin->login" },
    { id: "auth:demo-viewer", from: "LOGIN_SCREEN", to: "AUTH_VIEWER", action: "demo:viewer->login" },
    { id: "auth:cookie-admin", from: "START", to: "AUTH_ADMIN", action: "refresh:200-admin" },
    { id: "auth:cookie-dev", from: "START", to: "AUTH_DEV_PREVIEW", action: "refresh:200-dev" },
    { id: "auth:cookie-restricted", from: "START", to: "AUTH_RESTRICTED_FLAGS", action: "refresh:200-restricted" },
    { id: "auth:logout-admin", from: "AUTH_ADMIN", to: "LOGGED_OUT", action: "click:logout" },
    { id: "auth:logout-viewer", from: "AUTH_VIEWER", to: "LOGGED_OUT", action: "click:logout" },
    { id: "auth:logout-dev", from: "AUTH_DEV_PREVIEW", to: "LOGGED_OUT", action: "click:logout" },
    { id: "auth:logout-restricted", from: "AUTH_RESTRICTED_FLAGS", to: "LOGGED_OUT", action: "click:logout" },
  ],
};
