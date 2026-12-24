// ---
// title: frontend/e2e/dp-exhaustive-paths.spec.ts
// description: 'ISO/IEC/IEEE 29119-4(1-스위치 상태 전이·비허용 전이·결정 DAG) 및 동적 계획법(Floyd-Warshall·Held-Karp·오일러 회로) 기반 전수 경로 Chromium 회귀 명세'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 수작업 대표 시나리오나 0-스위치(단일 간선)만 돌리면 연속 조작 조합(예: 2페이지→1페이지 즉시 복귀, 키보드 펼침→엔터 접힘,
//   신규 폼 취소 후 재오픈→발효)과 비허용 전이(Sneak Path: 초기 상태에서 취소·이전 버튼 차단)에서 발생하는 회귀를 놓친다.
//   src/test/dp-state-graph.ts가 동적 계획법으로 계산한 1-스위치 간선 쌍 경로·오일러 회로·결정 DAG를 실제 Chromium에서 100% 실행한다.
// [동작] 준비: MockBackend 상태 구성(3페이지 커서·4종 전표 상태·OPEN 회로 차단기·인증/피처 조합) → 실행:
//   ① 6개 콘솔 라우트 간 모든 유향 쌍(6×5=30 전환) 오일러 회로 + Held-Karp 비트마스크 최단 투어 검증,
//   ② 본문 내부 <Link> 5종 전체 + 4개 화면 빈 상태 렌더링 검증,
//   ③ 인증·역할·환경·피처 플래그 결정 DAG 전체 6경로·12간선 실행 및 401→토큰 갱신→재시도 복구 검증,
//   ④ 원장 상태 그래프 1-스위치(10간선·26연속 쌍) + 비허용 전이 차단, ⑤ 전표 필터 그래프 1-스위치(7간선·11연속 쌍)+일괄 재전송,
//   ⑥ 규칙 생명주기 그래프 1-스위치(4간선·4연속 쌍)+정률 로열티 분기, ⑦ 시뮬레이터 그래프 1-스위치(9간선·11연속 쌍)+초기 취소 차단,
//   ⑧ 모바일(@mobile) 서랍 닫기 3경로(닫기 버튼·배경 클릭·메뉴 이동) 실행 →
//   단언: 모든 그래프 간선 및 1-스위치 쌍 100% 도달, 콘솔 오류/경고 0건, OpenAPI 3.1.0 엄격 계약 위반 0건.
// [확인] cd frontend && CI=true npx playwright test e2e/dp-exhaustive-paths.spec.ts
// [한계] 백엔드 응답은 OpenAPI 계약으로 검증된 모의 서버가 제공하므로 실제 데이터베이스·네트워크 지연은 백엔드 통합 테스트가 담당한다.

import {
  makeCircuitBreaker,
  makeEntry,
  makePage,
  makeSession,
  makeVoucher,
  uuid,
} from "../src/test/builders";
import {
  AUTH_DECISION_DAG,
  buildEulerianRouteTransitionTour,
  CONCURRENCY_LAB_GRAPH,
  CONSOLE_ROUTES,
  enumerateDagDecisionPaths,
  enumerateEdgePairs,
  INTERNAL_PAGE_LINKS,
  LEDGER_STATE_GRAPH,
  RULE_STATE_GRAPH,
  SIMULATOR_STATE_GRAPH,
  solveBitmaskRouteTour,
  solveEdgePairCoverWalk,
  VOUCHER_FILTER_GRAPH,
  type ConsoleRoute,
  type VoucherFilterState,
} from "../src/test/dp-state-graph";
import { ACCESS_TOKEN, IDS } from "./support/mock-backend";
import { expect, test } from "./support/test";

const ROUTE_TITLES: Record<ConsoleRoute, string> = {
  "/": "통합 대시보드",
  "/ledgers": "일별 정산 · 복식부기 원장",
  "/orders": "주문 검색 · 부분 환불",
  "/rules": "정산 규칙 · 시뮬레이터",
  "/reconciliation": "3자 차액 대사",
  "/vouchers": "회계 전표 · 회로 차단기",
  "/admin": "운영 관리 · 비밀키 회전",
  "/labs": "실험실 맵 · 기능↔장애 매트릭스",
  "/labs/concurrency": "동시성 · 락 · 균형 실험실",
  "/labs/simulator": "웹훅 · 카오스 장애 실험실",
  "/labs/ux-analytics": "UX 태깅 · A/B 리포트 실험실",
  "/labs/caching": "캐싱 전략 · 계층도 실험실",
};

const VOUCHER_FILTER_META: Record<
  VoucherFilterState,
  { label: string; queryStatus: string | undefined; expectedTotalRows: number }
> = {
  ALL: { label: "전체", queryStatus: undefined, expectedTotalRows: 5 },
  SENT: { label: "전송 완료 (SENT)", queryStatus: "SENT", expectedTotalRows: 2 },
  PENDING: { label: "대기 (PENDING)", queryStatus: "PENDING", expectedTotalRows: 2 },
  FAILED: { label: "실패 (FAILED)", queryStatus: "FAILED", expectedTotalRows: 2 },
  DEAD_LETTER: { label: "격리 보관 (DEAD_LETTER)", queryStatus: "DEAD_LETTER", expectedTotalRows: 2 },
};

test("executes the complete N*(N-1) directed route transition Eulerian tour without full reloads", async ({ page }) => {
  test.setTimeout(150_000);

  // Arrange
  const bitmaskTour = solveBitmaskRouteTour(CONSOLE_ROUTES);
  expect(bitmaskTour.order).toHaveLength(CONSOLE_ROUTES.length + 1);
  expect(bitmaskTour.totalCost).toBe(CONSOLE_ROUTES.length);

  const eulerianEdges = buildEulerianRouteTransitionTour(CONSOLE_ROUTES);
  expect(eulerianEdges).toHaveLength(CONSOLE_ROUTES.length * (CONSOLE_ROUTES.length - 1));

  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
  await page.evaluate(() => {
    (window as unknown as { __dpSpaMarker: string }).__dpSpaMarker = "alive";
  });

  // Act
  const nav = page.getByRole("navigation");
  const isLabRoute = (route: ConsoleRoute): boolean => route === "/labs" || route.startsWith("/labs/");
  const coveredEdgeIds = new Set<string>();
  let currentRoute: ConsoleRoute = "/";

  for (const edge of eulerianEdges) {
    expect(edge.from).toBe(currentRoute);
    const targetTitle = ROUTE_TITLES[edge.to];
    if (isLabRoute(currentRoute) !== isLabRoute(edge.to)) {
      const targetSwitcher = isLabRoute(edge.to) ? "workspace-switch-labs" : "workspace-switch-product";
      await page.getByTestId(targetSwitcher).click();
      const switcherRoute: ConsoleRoute = isLabRoute(edge.to) ? "/labs" : "/";
      await expect(page).toHaveURL(switcherRoute);
      if (edge.to !== switcherRoute) {
        await nav.getByRole("link", { name: new RegExp(`^${targetTitle}`) }).click();
      }
    } else {
      await nav.getByRole("link", { name: new RegExp(`^${targetTitle}`) }).click();
    }
    await expect(page).toHaveURL(edge.to);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(targetTitle);
    await expect(nav.locator('[aria-current="page"]')).toHaveAttribute("href", edge.to);
    coveredEdgeIds.add(edge.id);
    currentRoute = edge.to;
  }

  // Assert
  expect(coveredEdgeIds.size).toBe(CONSOLE_ROUTES.length * (CONSOLE_ROUTES.length - 1));
  expect(currentRoute).toBe("/");
  expect(await page.evaluate(() => (window as unknown as { __dpSpaMarker?: string }).__dpSpaMarker)).toBe("alive");
});

test("traverses every internal in-page link and verifies empty states across console screens", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);
  // Arrange
  const coveredLinkIds = new Set<string>();

  await page.goto("/");
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();

  // Act & Assert: populated in-page links
  await page.getByRole("link", { name: "배달 주문 시뮬레이션" }).click();
  await expect(page).toHaveURL("/labs/simulator");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/labs/simulator"]);
  coveredLinkIds.add("link:overview-to-simulator-btn");

  await page.locator("aside").getByRole("link", { name: /Settlebook/ }).click();
  await expect(page).toHaveURL("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
  coveredLinkIds.add("link:brand-logo-to-overview");

  await page.getByRole("link", { name: "상세 원장 보기" }).click();
  await expect(page).toHaveURL("/ledgers");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/ledgers"]);
  coveredLinkIds.add("link:overview-chart-to-ledgers");

  await page.getByRole("navigation").getByRole("link", { name: /^통합 대시보드/ }).click();
  await expect(page).toHaveURL("/");
  await page.getByRole("link", { name: "전체 원장 · T-계정 보기" }).click();
  await expect(page).toHaveURL("/ledgers");
  coveredLinkIds.add("link:overview-table-to-ledgers");

  // Act & Assert: empty-state coverage across overview, ledgers, reconciliation, and vouchers
  backend.daily = [];
  backend.stores = [];
  backend.ledgerPages = new Map([["|", makePage([])]]);
  backend.recons = [];
  backend.vouchers = [];

  await page.goto("/");
  await expect(page.getByText("아직 집계된 주문 데이터가 없습니다")).toBeVisible();
  await expect(page.getByText("기입된 원장이 없습니다.")).toBeVisible();
  await page.getByRole("link", { name: "첫 주문 웹훅 발송하기" }).click();
  await expect(page).toHaveURL("/labs/simulator");
  coveredLinkIds.add("link:overview-empty-cta-to-simulator");

  await page.goto("/ledgers");
  await expect(page.getByText("선택한 기간의 일별 정산 집계가 없습니다.")).toBeVisible();
  await expect(page.getByText("조회된 복식부기 원장이 없습니다.")).toBeVisible();

  await page.goto("/reconciliation");
  await expect(
    page.getByText("실행된 대사 이력이 없습니다. 상단에서 영업일을 선택해 대사를 실행해 보세요.")
  ).toBeVisible();
  await page.getByRole("link", { name: /동시성 제어 4축 실험실로 이동/ }).click();
  await expect(page).toHaveURL("/labs/concurrency");
  await expect(page.getByTestId("concurrency-lab-why-reconciliation")).toBeVisible();
  coveredLinkIds.add("link:recon-to-concurrency-lab");

  await page.getByRole("link", { name: /3자 차액 대사 화면 보기/ }).click();
  await expect(page).toHaveURL("/reconciliation");
  coveredLinkIds.add("link:concurrency-lab-to-recon");

  await page.goto("/vouchers");
  await expect(page.getByText("표시할 회계 전표가 없습니다.")).toBeVisible();

  expect(coveredLinkIds).toEqual(new Set(INTERNAL_PAGE_LINKS.map((link) => link.id)));
});

test("executes all 6 AUTH_DECISION_DAG paths and recovers transparently from 401 via token refresh", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);

  // Arrange
  const { pathCount, paths } = enumerateDagDecisionPaths(AUTH_DECISION_DAG, "START", new Set(["LOGGED_OUT"]));
  expect(pathCount).toBe(6);
  expect(paths).toHaveLength(6);

  const defaultFeatures = { ...backend.features };
  const coveredEdgeIds = new Set<string>();

  // Act
  for (const path of paths) {
    backend.environment = "prod";
    backend.features = { ...defaultFeatures };
    backend.failNextLoginWith401 = false;

    for (const edge of path) {
      switch (edge.id) {
        case "auth:no-cookie":
          backend.session = null;
          await page.goto("/");
          await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();
          break;
        case "auth:bad-password":
          backend.failNextLoginWith401 = true;
          await page.getByLabel("비밀번호").fill("WrongPassword!999");
          await page.getByRole("button", { name: "콘솔 입장" }).click();
          await expect(page.getByText("이메일 또는 비밀번호가 올바르지 않습니다.")).toBeVisible();
          break;
        case "auth:retry-admin":
          await page.getByLabel("비밀번호").fill("Settlebook!2026");
          await page.getByRole("button", { name: "콘솔 입장" }).click();
          await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
          await expect(page.getByText("운영 쓰기 권한", { exact: true })).toBeVisible();
          break;
        case "auth:demo-admin":
          await page.getByRole("button", { name: /본사 관리자/ }).click();
          await expect(page.getByLabel("이메일")).toHaveValue("admin@settlebook.dev");
          await page.getByRole("button", { name: "콘솔 입장" }).click();
          await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
          await expect(page.getByText("운영 쓰기 권한", { exact: true })).toBeVisible();
          break;
        case "auth:demo-viewer":
          await page.getByRole("button", { name: /재무 감사자/ }).click();
          await expect(page.getByLabel("이메일")).toHaveValue("viewer@settlebook.dev");
          await page.getByRole("button", { name: "콘솔 입장" }).click();
          await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
          await expect(page.getByText("읽기 전용", { exact: true })).toBeVisible();
          break;
        case "auth:cookie-admin":
          backend.session = makeSession({
            accessToken: ACCESS_TOKEN,
            email: "admin@settlebook.dev",
            role: "TENANT_ADMIN",
            expiresAt: "2026-12-15T03:15:00Z",
          });
          await page.goto("/");
          await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
          await expect(page.getByTestId("dev-preview-badge")).toHaveCount(0);
          break;
        case "auth:cookie-dev":
          backend.session = makeSession({
            accessToken: ACCESS_TOKEN,
            email: "admin@settlebook.dev",
            role: "TENANT_ADMIN",
            expiresAt: "2026-12-15T03:15:00Z",
          });
          backend.environment = "dev";
          await page.goto("/");
          await expect(page.getByTestId("dev-preview-badge")).toHaveText("DEV PREVIEW (dev)");
          break;
        case "auth:cookie-restricted":
          backend.session = makeSession({
            accessToken: ACCESS_TOKEN,
            email: "admin@settlebook.dev",
            role: "TENANT_ADMIN",
            expiresAt: "2026-12-15T03:15:00Z",
          });
          backend.features = { ...defaultFeatures, rule_studio: false, chaos_simulator: false };
          await page.goto("/");
          await expect(page.getByRole("navigation").getByRole("link")).toHaveCount(6);
          await page.getByTestId("workspace-switch-labs").click();
          await expect(page).toHaveURL("/labs");
          await expect(page.getByRole("navigation").getByRole("link")).toHaveCount(4);
          break;
        case "auth:logout-admin":
        case "auth:logout-viewer":
        case "auth:logout-dev":
        case "auth:logout-restricted":
          await page.getByRole("button", { name: "로그아웃" }).click();
          await expect(page.getByRole("button", { name: "콘솔 입장" })).toBeVisible();
          await expect(page.getByText("안전하게 로그아웃되었습니다.")).toBeVisible();
          break;
        default:
          throw new Error(`처리되지 않은 인증 DAG 간선: ${edge.id}`);
      }
      coveredEdgeIds.add(edge.id);
    }
  }

  // Assert DAG coverage & 204 logout contract
  expect(coveredEdgeIds).toEqual(new Set(AUTH_DECISION_DAG.edges.map((e) => e.id)));
  const logoutExchanges = backend.exchanges.filter(
    (e) => e.request.method === "POST" && e.request.path === "/api/v1/auth/logout"
  );
  expect(logoutExchanges).toHaveLength(6);
  expect(logoutExchanges.every((e) => e.response.status === 204)).toBe(true);

  // Assert 401 -> single-flight POST /api/v1/auth/refresh -> transparent retry succeeds with zero error toast
  backend.environment = "prod";
  backend.features = { ...defaultFeatures };
  backend.session = makeSession({
    accessToken: ACCESS_TOKEN,
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    expiresAt: "2026-12-15T03:01:50Z",
  });
  await page.goto("/");
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();

  const refreshesBefore = backend.requestsTo("POST", "/api/v1/auth/refresh").length;
  backend.expireTokenOnce = true;
  backend.session = makeSession({
    accessToken: ACCESS_TOKEN,
    email: "admin@settlebook.dev",
    role: "TENANT_ADMIN",
    expiresAt: "2026-12-15T03:15:00Z",
  });

  await page.getByRole("button", { name: "새로고침" }).click();
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/auth/refresh").length).toBeGreaterThan(refreshesBefore);
  expect(backend.exchanges.some((e) => e.response.status === 401 && !e.request.path.startsWith("/api/v1/auth/"))).toBe(
    true
  );
});

test("executes 100% of LEDGER_STATE_GRAPH 1-Switch (26 edge pairs) and blocks invalid transitions", async ({
  page,
  backend,
}) => {
  test.setTimeout(90_000);

  // Arrange
  const cursor2 = uuid(308);
  const entryPage3 = uuid(307);
  const firstPage = backend.ledgerPages.get("|");
  if (!firstPage) throw new Error("기본 원장 1페이지가 필요합니다");

  backend.ledgerPages = new Map([
    ["|", firstPage],
    [
      `2026-12-10|${IDS.entryCursor}`,
      makePage(
        [makeEntry({ id: IDS.entrySecondPage, businessDate: "2026-12-09", description: "둘째 페이지 분개" })],
        { hasNext: true, nextCursorDate: "2026-12-08", nextCursorId: cursor2 }
      ),
    ],
    [
      `2026-12-08|${cursor2}`,
      makePage([makeEntry({ id: entryPage3, businessDate: "2026-12-07", description: "셋째 페이지 분개" })]),
    ],
  ]);

  const walk = solveEdgePairCoverWalk(LEDGER_STATE_GRAPH, "P1_COLLAPSED");
  const expectedPairs = enumerateEdgePairs(LEDGER_STATE_GRAPH);
  const executedEdgeIds = new Set<string>();
  const executedPairIds = new Set<string>();
  let prevEdgeId: string | null = null;

  await page.goto("/ledgers");
  await expect(page.getByText("첫 페이지 분개")).toBeVisible();
  await expect(page.getByText("페이지 1")).toBeVisible();
  // Sneak Path (ISO 29119-4 invalid transition): at Page 1, Previous must be disabled
  await expect(page.getByRole("button", { name: "이전" })).toBeDisabled();

  const firstRow = page.getByRole("row", { name: /첫 페이지 분개/ });
  const toasts = page.getByRole("status");

  // Act
  for (const step of walk.steps) {
    switch (step.action) {
      case "row:click-expand":
        await firstRow.click();
        await expect(firstRow).toHaveAttribute("aria-expanded", "true");
        await expect(page.getByText("차변 (DEBIT)")).toBeVisible();
        break;
      case "row:key-enter-collapse":
        await firstRow.focus();
        await page.keyboard.press("Enter");
        await expect(firstRow).toHaveAttribute("aria-expanded", "false");
        await expect(page.getByText("차변 (DEBIT)")).toHaveCount(0);
        break;
      case "row:key-space-expand":
        await firstRow.focus();
        await page.keyboard.press(" ");
        await expect(firstRow).toHaveAttribute("aria-expanded", "true");
        await expect(page.getByText("차변 (DEBIT)")).toBeVisible();
        break;
      case "row:click-collapse":
        await firstRow.click();
        await expect(firstRow).toHaveAttribute("aria-expanded", "false");
        await expect(page.getByText("차변 (DEBIT)")).toHaveCount(0);
        break;
      case "cursor:next":
        await page.getByRole("button", { name: "다음 커서" }).click();
        if (step.to === "P2") {
          await expect(page.getByText("페이지 2")).toBeVisible();
          await expect(page.getByText("둘째 페이지 분개")).toBeVisible();
        } else {
          await expect(page.getByText("페이지 3")).toBeVisible();
          await expect(page.getByText("셋째 페이지 분개")).toBeVisible();
          // Sneak Path: at terminal Page 3, Next must be disabled
          await expect(page.getByRole("button", { name: "다음 커서" })).toBeDisabled();
        }
        break;
      case "cursor:prev":
        await page.getByRole("button", { name: "이전" }).click();
        if (step.to === "P2") {
          await expect(page.getByText("페이지 2")).toBeVisible();
          await expect(page.getByText("둘째 페이지 분개")).toBeVisible();
        } else {
          await expect(page.getByText("페이지 1")).toBeVisible();
          await expect(page.getByText("첫 페이지 분개")).toBeVisible();
          await expect(page.getByRole("button", { name: "이전" })).toBeDisabled();
        }
        break;
      case "date:invert-and-search": {
        const callsBefore = backend.requestsTo("GET", "/api/v1/reports/ledgers").length;
        await page.getByLabel("시작 영업일").fill("2026-12-20");
        await page.getByLabel("종료 영업일").fill("2026-12-01");
        await page.getByRole("button", { name: "기간 조회" }).click();
        await expect(toasts.getByText("시작 영업일은 종료 영업일보다 늦을 수 없습니다.").last()).toBeVisible();
        expect(backend.requestsTo("GET", "/api/v1/reports/ledgers")).toHaveLength(callsBefore);
        break;
      }
      case "date:restore-and-search": {
        const callsBefore = backend.requestsTo("GET", "/api/v1/reports/ledgers").length;
        await page.getByLabel("시작 영업일").fill("2026-12-01");
        await page.getByLabel("종료 영업일").fill("2026-12-15");
        const reloadDone = page.waitForResponse(
          (res) => res.url().includes("/api/v1/reports/ledgers") && res.request().method() === "GET"
        );
        await page.getByRole("button", { name: "기간 조회" }).click();
        await reloadDone;
        await expect(page.getByRole("button", { name: "기간 조회" })).toBeEnabled();
        await expect(page.getByText("첫 페이지 분개")).toBeVisible();
        await expect(page.getByText("페이지 1")).toBeVisible();
        expect(backend.requestsTo("GET", "/api/v1/reports/ledgers").length).toBeGreaterThan(callsBefore);
        break;
      }
      default:
        throw new Error(`처리되지 않은 원장 상태 전이: ${step.action}`);
    }
    if (prevEdgeId !== null) executedPairIds.add(`${prevEdgeId}>>${step.id}`);
    prevEdgeId = step.id;
    executedEdgeIds.add(step.id);
  }

  // Assert 100% 0-Switch & 100% 1-Switch coverage
  expect(executedEdgeIds).toEqual(new Set(LEDGER_STATE_GRAPH.edges.map((e) => e.id)));
  expect(executedPairIds).toEqual(new Set(expectedPairs.map((p) => p.id)));
});

test("executes 100% of VOUCHER_FILTER_GRAPH 1-Switch (11 edge pairs), OPEN breaker card, and batch replay", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);

  // Arrange
  backend.vouchers = [
    makeVoucher({ id: uuid(411), businessDate: "2026-12-14", status: "SENT", externalVoucherNo: "ERP-411" }),
    makeVoucher({ id: uuid(412), businessDate: "2026-12-14", status: "PENDING", externalVoucherNo: null, sentAt: null }),
    makeVoucher({
      id: uuid(413),
      businessDate: "2026-12-13",
      status: "FAILED",
      externalVoucherNo: null,
      sentAt: null,
      lastError: "HTTP 503",
      attemptCount: 2,
    }),
    makeVoucher({
      id: uuid(414),
      businessDate: "2026-12-12",
      status: "DEAD_LETTER",
      externalVoucherNo: null,
      sentAt: null,
      lastError: "Max retries exceeded",
      attemptCount: 5,
    }),
  ];
  backend.circuitBreaker = makeCircuitBreaker({
    state: "OPEN",
    successfulCalls: 3,
    failedCalls: 5,
    notPermittedCalls: 2,
    failureRate: 62.5,
  });

  const walk = solveEdgePairCoverWalk(VOUCHER_FILTER_GRAPH, "ALL");
  const expectedPairs = enumerateEdgePairs(VOUCHER_FILTER_GRAPH);
  const executedEdgeIds = new Set<string>();
  const executedPairIds = new Set<string>();
  let prevEdgeId: string | null = null;

  await page.goto("/vouchers");
  await expect(page.getByText("OPEN", { exact: true })).toBeVisible();
  await expect(page.getByText(/62\.5%/)).toBeVisible();

  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(5);

  // Act
  for (const step of walk.steps) {
    const meta = VOUCHER_FILTER_META[step.to];
    const pill = page.getByRole("button", { name: meta.label, exact: true });
    const callsBefore = backend.requestsTo("GET", "/api/v1/vouchers").length;
    const vouchersDone = page.waitForResponse(
      (res) => res.url().includes("/api/v1/vouchers") && res.request().method() === "GET"
    );
    await pill.click();
    await vouchersDone;
    await expect(pill).toHaveAttribute("aria-pressed", "true");
    await expect(table.getByRole("row")).toHaveCount(meta.expectedTotalRows);
    expect(backend.requestsTo("GET", "/api/v1/vouchers").length).toBeGreaterThan(callsBefore);
    const lastQuery = backend.requestsTo("GET", "/api/v1/vouchers").at(-1)?.query;
    expect(lastQuery?.status).toBe(meta.queryStatus);
    if (prevEdgeId !== null) executedPairIds.add(`${prevEdgeId}>>${step.id}`);
    prevEdgeId = step.id;
    executedEdgeIds.add(step.id);
  }

  // Assert 100% 0-Switch & 1-Switch filter coverage
  expect(executedEdgeIds).toEqual(new Set(VOUCHER_FILTER_GRAPH.edges.map((e) => e.id)));
  expect(executedPairIds).toEqual(new Set(expectedPairs.map((p) => p.id)));

  // Return to ALL filter, batch replay all 3 non-SENT vouchers, and verify no per-row replay button remains (sneak path)
  await page.getByRole("button", { name: "전체", exact: true }).click();
  await page.getByRole("button", { name: "실패·보관 일괄 재전송" }).click();
  await expect(page.getByText("미전송·실패·보관 전표 3건 일괄 재전송을 완료했습니다.")).toBeVisible();
  expect(backend.requestsTo("POST", "/api/v1/vouchers/replay-failed")).toHaveLength(1);
  await expect(table.getByText("완료")).toHaveCount(4);
  await expect(table.getByRole("button", { name: "재전송" })).toHaveCount(0);
});

test("executes 100% of RULE_STATE_GRAPH 1-Switch (4 edge pairs) including cancel, FLAT_RATE (201), and preview", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);

  // Arrange
  const walk = solveEdgePairCoverWalk(RULE_STATE_GRAPH, "LIST_V2");
  const expectedPairs = enumerateEdgePairs(RULE_STATE_GRAPH);
  const executedEdgeIds = new Set<string>();
  const executedPairIds = new Set<string>();
  let prevEdgeId: string | null = null;

  await page.goto("/rules");
  await expect(page.getByText(/^v\d+$/)).toHaveText(["v2", "v1"]);

  // Act
  for (const step of walk.steps) {
    switch (step.action) {
      case "click:신규 버전":
        await page.getByRole("button", { name: "신규 버전" }).click();
        await expect(page.getByText("새 규칙 버전 즉시 발효")).toBeVisible();
        break;
      case "click:취소":
        await page.getByRole("button", { name: "취소" }).click();
        await expect(page.getByText("새 규칙 버전 즉시 발효")).toHaveCount(0);
        break;
      case "click:버전 저장 및 발효":
        await page.getByLabel("로열티 전략").selectOption("FLAT_RATE");
        await expect(page.getByLabel(/정률 로열티율/)).toBeVisible();
        await page.getByRole("button", { name: "버전 저장 및 발효" }).click();
        await expect(page.getByText("신규 정산 규칙 v3이(가) 즉시 발효되었습니다.")).toBeVisible();
        await expect(page.getByText(/^v\d+$/)).toHaveText(["v3", "v2", "v1"]);
        break;
      case "click:복식부기 분개 미리보기 계산":
        await page.getByRole("button", { name: "복식부기 분개 미리보기 계산" }).click();
        await expect(page.getByText("자동 생성 분개 전표")).toBeVisible();
        await expect(page.getByText(/차변 .* = 대변 /)).toBeVisible();
        break;
      default:
        throw new Error(`처리되지 않은 규칙 상태 전이: ${step.action}`);
    }
    if (prevEdgeId !== null) executedPairIds.add(`${prevEdgeId}>>${step.id}`);
    prevEdgeId = step.id;
    executedEdgeIds.add(step.id);
  }

  // Assert
  expect(executedEdgeIds).toEqual(new Set(RULE_STATE_GRAPH.edges.map((e) => e.id)));
  expect(executedPairIds).toEqual(new Set(expectedPairs.map((p) => p.id)));
  const createRuleExchange = backend.exchanges.find(
    (e) => e.request.method === "POST" && e.request.path === "/api/v1/rules"
  );
  expect(createRuleExchange?.response.status).toBe(201);
  expect(backend.requestsTo("POST", "/api/v1/rules/preview")).toHaveLength(1);
});

test("executes 100% of SIMULATOR_STATE_GRAPH 1-Switch (11 edge pairs) and blocks initial cancel sneak path", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);

  // Arrange
  const walk = solveEdgePairCoverWalk(SIMULATOR_STATE_GRAPH, "IDLE");
  const expectedPairs = enumerateEdgePairs(SIMULATOR_STATE_GRAPH);
  const executedEdgeIds = new Set<string>();
  const executedPairIds = new Set<string>();
  let prevEdgeId: string | null = null;
  let expectedDispatches = 0;

  await page.goto("/labs/simulator");
  await expect(page.getByText("NONE", { exact: true })).toBeVisible();
  // Sneak Path (ISO 29119-4 invalid transition): before any order is dispatched, cancel-last must be disabled
  await expect(page.getByRole("button", { name: /직전 주문 취소 역분개/ })).toBeDisabled();
  const toasts = page.getByRole("status");

  // Act
  for (const step of walk.steps) {
    switch (step.action) {
      case "preset:baemin":
        expectedDispatches += 1;
        await page.getByRole("button", { name: /배민 정상 주문 발송/ }).click();
        await expect(toasts.getByText(/배민 정상 주문 완료 .* 완료/).last()).toBeVisible();
        await expect(page.getByRole("button", { name: /직전 주문 취소 역분개/ })).toBeEnabled();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      case "preset:coupang":
        expectedDispatches += 1;
        await page.getByRole("button", { name: /쿠팡이츠 주문 발송/ }).click();
        await expect(toasts.getByText(/쿠팡이츠 정상 주문 완료 .* 완료/).last()).toBeVisible();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      case "preset:cancel-last":
        expectedDispatches += 1;
        await page.getByRole("button", { name: /직전 주문 취소 역분개/ }).click();
        await expect(toasts.getByText(/직전 주문 취소 역분개 .* 완료/).last()).toBeVisible();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      case "preset:dup3":
        expectedDispatches += 1;
        await page.getByRole("button", { name: /3회 중복 웹훅 멱등 검증/ }).click();
        await expect(toasts.getByText(/3회 중복 웹훅 멱등성 테스트 완료 \(HTTP 202, 200, 200\)/).last()).toBeVisible();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      case "custom:amount-500": {
        await page.getByLabel("음식 금액 (원)").fill("500");
        await page.getByRole("button", { name: "HMAC-SHA256 서명 웹훅 발송" }).click();
        await expect(toasts.getByText("음식 금액은 1,000원 이상의 정수여야 합니다.").last()).toBeVisible();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      }
      case "custom:amount-25000":
        expectedDispatches += 1;
        await page.getByLabel("음식 금액 (원)").fill("25000");
        await page.getByRole("button", { name: "HMAC-SHA256 서명 웹훅 발송" }).click();
        await expect(toasts.getByText(/BAEMIN_SIM 커스텀 ORDER_COMPLETED 완료/).last()).toBeVisible();
        expect(backend.requestsTo("POST", "/sim/delivery/dispatch")).toHaveLength(expectedDispatches);
        break;
      case "chaos:HTTP_503":
        await page.getByRole("button", { name: "HTTP 503 장애" }).click();
        await expect(page.getByText("HTTP_503", { exact: true })).toBeVisible();
        break;
      case "chaos:HTTP_429":
        await page.getByRole("button", { name: "HTTP 429 제한" }).click();
        await expect(page.getByText("HTTP_429", { exact: true })).toBeVisible();
        break;
      case "chaos:NONE":
        await page.getByRole("button", { name: "정상 복구" }).click();
        await expect(page.getByText("NONE", { exact: true })).toBeVisible();
        break;
      default:
        throw new Error(`처리되지 않은 시뮬레이터 상태 전이: ${step.action}`);
    }
    if (prevEdgeId !== null) executedPairIds.add(`${prevEdgeId}>>${step.id}`);
    prevEdgeId = step.id;
    executedEdgeIds.add(step.id);
  }

  // Assert 100% 0-Switch & 100% 1-Switch coverage
  expect(executedEdgeIds).toEqual(new Set(SIMULATOR_STATE_GRAPH.edges.map((e) => e.id)));
  expect(executedPairIds).toEqual(new Set(expectedPairs.map((p) => p.id)));
});

test("covers every mobile drawer close path: X button, backdrop click, and menu navigation @mobile", async ({
  page,
}) => {
  // Arrange
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/"]);
  await expect(page.getByRole("navigation")).toBeHidden();

  // Act & Assert Path 1: Close via X button
  await page.getByRole("button", { name: "메뉴 열기" }).click();
  await expect(page.getByRole("navigation")).toBeVisible();
  await page.getByRole("button", { name: "메뉴 닫기" }).click();
  await expect(page.getByRole("navigation")).toBeHidden();

  // Act & Assert Path 2: Close via backdrop click
  await page.getByRole("button", { name: "메뉴 열기" }).click();
  await expect(page.getByRole("navigation")).toBeVisible();
  await page.locator(".backdrop-blur-xs").click();
  await expect(page.getByRole("navigation")).toBeHidden();

  // Act & Assert Path 3: Navigate to /vouchers and auto-close drawer
  await page.getByRole("button", { name: "메뉴 열기" }).click();
  await page.getByRole("navigation").getByRole("link", { name: /^회계 전표 · 회로 차단기/ }).click();
  await expect(page).toHaveURL("/vouchers");
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(ROUTE_TITLES["/vouchers"]);
  await expect(page.getByRole("navigation")).toBeHidden();
});

test("executes 100% of CONCURRENCY_LAB_GRAPH 1-Switch (7 edge pairs), sticky 4-axis header, pure HTTP keyset infinite scroll, and dark mode", async ({
  page,
  backend,
}) => {
  test.setTimeout(60_000);

  // Arrange
  const walk = solveEdgePairCoverWalk(CONCURRENCY_LAB_GRAPH, "EXP1_VIEW");
  const expectedPairs = enumerateEdgePairs(CONCURRENCY_LAB_GRAPH);
  const executedEdgeIds = new Set<string>();
  const executedPairIds = new Set<string>();
  let prevEdgeId: string | null = null;

  await page.goto("/labs/concurrency");
  await expect(page.getByTestId("concurrency-lab-why-reconciliation")).toBeVisible();
  await expect(page.getByTestId("concurrency-lab-theory-glossary")).toBeVisible();
  await expect(page.getByTestId("chapter-1-schema-sync")).toBeVisible();
  await expect(page.getByTestId("chapter-2-flush-lifecycle")).toBeVisible();
  await expect(page.getByTestId("chapter-3-pg-locks")).toBeVisible();
  await expect(page.getByTestId("sticky-4axis-header")).toBeVisible();

  // Act: 1-Switch cover walk across 4-axis focus, EXP1/EXP2/EXP3 tabs, pure HTTP REST A/B/C runs, and history filter
  for (const step of walk.steps) {
    switch (step.action) {
      case "focus:A":
        await page.getByTestId("focus-variant-A").click();
        await expect(page.getByTestId("axis-gauge-CONSISTENCY")).toContainText("FAIL");
        break;
      case "run:EXP1:A":
        await page.getByRole("button", { name: "A안 실행" }).click();
        await expect(page.getByTestId("variant-card-EXP1-A")).toContainText("EXP1 A안 일관성 위반 실측");
        break;
      case "exp:EXP2":
        await page.getByTestId("exp-tab-EXP2").click();
        await expect(page.getByTestId("variant-card-EXP2-B")).toBeVisible();
        break;
      case "run:EXP2:COMPARE_ALL":
        await page.getByRole("button", { name: /EXP2 A·B·C 3종 동시 비교 실행/ }).click();
        await expect(page.getByTestId("variant-card-EXP2-C")).toContainText("EXP2 C안 정합성 통과");
        break;
      case "exp:EXP3":
        await page.getByTestId("exp-tab-EXP3").click();
        await expect(page.getByTestId("variant-card-EXP3-C")).toBeVisible();
        break;
      case "hist:EXP3":
        await page.getByRole("group", { name: "이력 실험 필터" }).getByRole("button", { name: "EXP3" }).click();
        await expect(page.getByTestId("chapter-5-infinite-history")).toContainText("EXP3");
        break;
      case "reset:EXP1":
        await page.getByRole("group", { name: "이력 실험 필터" }).getByRole("button", { name: "전체 실험" }).click();
        await page.getByTestId("exp-tab-EXP1").click();
        await expect(page.getByTestId("variant-card-EXP1-C")).toBeVisible();
        break;
      default:
        throw new Error(`처리되지 않은 동시성 제어 4축 실험실 전이: ${step.action}`);
    }
    if (prevEdgeId !== null) executedPairIds.add(`${prevEdgeId}>>${step.id}`);
    prevEdgeId = step.id;
    executedEdgeIds.add(step.id);
  }

  // Assert 100% 0-Switch & 1-Switch coverage via pure HTTP REST (zero gRPC calls!)
  expect(executedEdgeIds).toEqual(new Set(CONCURRENCY_LAB_GRAPH.edges.map((e) => e.id)));
  expect(executedPairIds).toEqual(new Set(expectedPairs.map((p) => p.id)));
  expect(backend.requestsTo("POST", "/api/v1/labs/concurrency-lab/run").length).toBeGreaterThanOrEqual(2);
  expect(backend.requestsTo("GET", "/api/v1/labs/concurrency-lab/runs").length).toBeGreaterThanOrEqual(2);
  expect(backend.requestsTo("POST", "/api/labs/grpc/stream")).toHaveLength(0);

  // Verify Sticky 4-Axis Header CSS position + Pure HTTP Keyset Infinite Scroll via IntersectionObserver
  const stickyPos = await page.getByTestId("sticky-4axis-header").evaluate((el) => getComputedStyle(el).position);
  expect(stickyPos).toBe("sticky");

  const sentinel = page.getByTestId("concurrencylab-scroll-sentinel");
  for (let i = 0; i < 6; i += 1) {
    await sentinel.scrollIntoViewIfNeeded();
    if (await page.getByText(/모든 4축 실험 이력을 불러왔습니다/).isVisible()) {
      break;
    }
    await page.waitForTimeout(150);
  }
  await expect(page.getByText(/모든 4축 실험 이력을 불러왔습니다/)).toBeVisible();

  // Dark Mode toggle, DOM class, computed dark background, and reload persistence
  const toggle = page.getByTestId("theme-toggle");
  await expect(toggle).toHaveAttribute("aria-pressed", "false");
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-pressed", "true");
  expect(await page.evaluate(() => document.documentElement.classList.contains("dark"))).toBe(true);
  expect(await page.evaluate(() => window.localStorage.getItem("settlebook-theme"))).toBe("dark");
  await expect(page.locator("body")).toHaveCSS("background-color", "rgb(11, 17, 32)");

  await page.reload();
  await expect(page.getByTestId("theme-toggle")).toHaveAttribute("aria-pressed", "true");
  expect(await page.evaluate(() => document.documentElement.classList.contains("dark"))).toBe(true);

  await page.getByTestId("theme-toggle").click();
  await expect(page.getByTestId("theme-toggle")).toHaveAttribute("aria-pressed", "false");
  expect(await page.evaluate(() => document.documentElement.classList.contains("dark"))).toBe(false);
});
