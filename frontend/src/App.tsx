// ---
// title: Settlebook 운영 콘솔 루트 React 컴포넌트
// description: '로그인 인증 화면과 정산 규칙·복식부기 원장·3자 차액 대사·회계 전표·외부 시뮬레이터 5개 탭으로 구성된 운영 콘솔 사용자 인터페이스를 렌더링한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 고객사 정산 규칙 미리보기, 키셋 페이지네이션 원장 조회, 3자 차액 대사, 실패 전표 재전송 및
//   외부 장애 주입 시나리오를 하나의 웹 콘솔에서 조작·관측하기 위해 루트 컴포넌트를 구성한다.
// [동작] 미인증 시 이메일·비밀번호 로그인 폼을 표시하고, 인증 후에는 역할(TENANT_ADMIN·SUPER_ADMIN)에
//   따라 쓰기 버튼을 제어하며, 탭 전환과 필터 변경 시 apiClient로 각 도메인 데이터를 비동기 로드한다.
// [확인] npm run build(tsc --noEmit && vite build)와 Docker 이미지 빌드(settlebook-web)로
//   정적 타입 검사와 프로덕션 번들링을 검증했다. 브라우저 런타임 종단 간(End-to-End) 시나리오는 미검증 상태다.
// [한계] 인증 세션을 React 메모리 상태에만 보관하므로 페이지 새로고침 시 로그인 상태가 초기화되며,
//   신규 정산 규칙 버전 생성 폼과 테넌트 웹훅 비밀키 관리 화면은 아직 제공하지 않는다.

import { FormEvent, useCallback, useEffect, useState } from "react";
import {
  apiClient,
  AuthSession,
  ChaosSnapshot,
  CircuitBreakerStatus,
  DailySettlementView,
  KeysetLedgerPage,
  ReconciliationRunView,
  RuleSnapshot,
  SettlementCalculationResult,
  VoucherView,
} from "./api/client";

type TabId = "rules" | "ledgers" | "reconciliation" | "vouchers" | "simulator";

const krw = (value: number): string => `${value.toLocaleString("ko-KR")}원`;

export function App() {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [email, setEmail] = useState("admin@settlebook.dev");
  const [password, setPassword] = useState("Settlebook!2026");
  const [activeTab, setActiveTab] = useState<TabId>("rules");
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const [rules, setRules] = useState<RuleSnapshot[]>([]);
  const [previewAmount, setPreviewAmount] = useState(32000);
  const [previewPlatform, setPreviewPlatform] = useState("BAEMIN_SIM");
  const [previewResult, setPreviewResult] = useState<SettlementCalculationResult | null>(null);

  const [dateFrom, setDateFrom] = useState("2026-12-01");
  const [dateTo, setDateTo] = useState("2026-12-31");
  const [dailySettlements, setDailySettlements] = useState<DailySettlementView[]>([]);
  const [ledgerPage, setLedgerPage] = useState<KeysetLedgerPage | null>(null);

  const [reconDate, setReconDate] = useState("2026-12-13");
  const [reconRuns, setReconRuns] = useState<ReconciliationRunView[]>([]);

  const [vouchers, setVouchers] = useState<VoucherView[]>([]);
  const [voucherFilter, setVoucherFilter] = useState("");
  const [cbStatus, setCbStatus] = useState<CircuitBreakerStatus | null>(null);

  const [chaos, setChaos] = useState<ChaosSnapshot | null>(null);
  const [simPlatform, setSimPlatform] = useState("BAEMIN_SIM");
  const [simAmount, setSimAmount] = useState(29000);
  const [simDuplicates, setSimDuplicates] = useState(1);

  const canWrite = session?.role === "TENANT_ADMIN" || session?.role === "SUPER_ADMIN";

  const loadTabData = useCallback(
    async (tab: TabId, token: string) => {
      setError(null);
      try {
        if (tab === "rules") {
          setRules(await apiClient.listRules(token));
        } else if (tab === "ledgers") {
          const [daily, ledgers] = await Promise.all([
            apiClient.listDailySettlements(token, dateFrom, dateTo),
            apiClient.listLedgersKeyset(token, dateFrom, dateTo),
          ]);
          setDailySettlements(daily);
          setLedgerPage(ledgers);
        } else if (tab === "reconciliation") {
          setReconRuns(await apiClient.listReconciliations(token));
        } else if (tab === "vouchers") {
          const [list, cb] = await Promise.all([
            apiClient.listVouchers(token, voucherFilter || undefined),
            apiClient.circuitBreakerStatus(token),
          ]);
          setVouchers(list);
          setCbStatus(cb);
        } else if (tab === "simulator") {
          setChaos(await apiClient.getChaosState());
        }
      } catch (err) {
        setError(err instanceof Error ? err.message : "요청 처리 중 오류가 발생했습니다.");
      }
    },
    [dateFrom, dateTo, voucherFilter]
  );

  useEffect(() => {
    if (session) {
      void loadTabData(activeTab, session.accessToken);
    }
  }, [activeTab, session, loadTabData]);

  async function handleLogin(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setNotice(null);
    try {
      const auth = await apiClient.login(email, password);
      setSession(auth);
      setNotice(`${auth.email} (${auth.role}) 계정으로 로그인되었습니다.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : "로그인에 실패했습니다.");
    }
  }

  async function handleLogout() {
    try {
      await apiClient.logout();
    } finally {
      setSession(null);
      setNotice(null);
    }
  }

  async function handlePreview() {
    if (!session) return;
    setError(null);
    try {
      const res = await apiClient.previewSettlement(session.accessToken, {
        platformCode: previewPlatform,
        externalOrderId: `PREVIEW-${Date.now()}`,
        orderedAt: new Date().toISOString(),
        grossAmountKrw: previewAmount,
        deliveryFeeKrw: 3000,
        platformCouponKrw: 1000,
        hqCouponKrw: 0,
        storeCouponKrw: 0,
        sharedPromoCouponKrw: 2000,
        vatExemptKrw: 0,
        monthToDateSalesKrw: 29990000,
      });
      setPreviewResult(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : "시뮬레이션 계산에 실패했습니다.");
    }
  }

  async function handleRunReconciliation() {
    if (!session) return;
    setError(null);
    try {
      const run = await apiClient.runReconciliation(session.accessToken, reconDate);
      setNotice(`대사 완료: ${run.status} (차액 ${krw(run.discrepancyKrw)})`);
      await loadTabData("reconciliation", session.accessToken);
    } catch (err) {
      setError(err instanceof Error ? err.message : "대사 실행에 실패했습니다.");
    }
  }

  async function handleReplayFailed() {
    if (!session) return;
    setError(null);
    try {
      const results = await apiClient.replayFailedVouchers(session.accessToken);
      setNotice(`실패·보관 전표 ${results.length}건 재전송을 완료했습니다.`);
      await loadTabData("vouchers", session.accessToken);
    } catch (err) {
      setError(err instanceof Error ? err.message : "재전송에 실패했습니다.");
    }
  }

  async function handleSetChaos(mode: ChaosSnapshot["erpFailureMode"]) {
    setError(null);
    try {
      const updated = await apiClient.setChaosState(mode, -1);
      setChaos(updated);
      setNotice(`외부 회계 시뮬레이터 장애 모드가 ${updated.erpFailureMode}(으)로 변경되었습니다.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : "시뮬레이터 제어에 실패했습니다.");
    }
  }

  async function handleDispatchWebhook() {
    setError(null);
    const id = Date.now();
    try {
      await apiClient.dispatchSimulatedWebhook({
        platformCode: simPlatform,
        tenantCode: "CHICKEN_KING",
        webhookSecret: simPlatform === "BAEMIN_SIM" ? "dev-baemin-hmac-secret" : "dev-coupang-hmac-secret",
        storeCode: "CK-GANGNAM",
        eventId: `evt-ui-${id}`,
        orderId: `ORD-UI-${id}`,
        eventType: "ORDER_COMPLETED",
        orderedAt: new Date().toISOString(),
        grossAmountKrw: simAmount,
        deliveryFeeKrw: 3000,
        platformCouponKrw: 1000,
        hqCouponKrw: 0,
        storeCouponKrw: 0,
        sharedPromoCouponKrw: 1000,
        vatExemptKrw: 0,
        duplicateCount: simDuplicates,
      });
      setNotice(`${simPlatform} 웹훅 ${simDuplicates}회 전송을 완료했습니다.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : "웹훅 시뮬레이션 전송에 실패했습니다.");
    }
  }

  if (!session) {
    return (
      <main className="login-shell">
        <section className="card login-card">
          <h1>Settlebook 운영 콘솔</h1>
          <p className="muted">배달 매출 통합 정산 · 복식부기 원장 · 회계 자동 전표화</p>
          {error && <div className="alert error">{error}</div>}
          <form onSubmit={handleLogin} className="stack">
            <label>
              이메일
              <input value={email} onChange={(e) => setEmail(e.target.value)} type="email" required />
            </label>
            <label>
              비밀번호
              <input value={password} onChange={(e) => setPassword(e.target.value)} type="password" required />
            </label>
            <button type="submit" className="btn-primary">
              로그인
            </button>
          </form>
          <p className="hint">로컬 데모 계정: admin@settlebook.dev / Settlebook!2026</p>
        </section>
      </main>
    );
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div>
          <strong>Settlebook</strong>
          <span className="badge">{session.role}</span>
        </div>
        <div className="topbar-right">
          <span>{session.email}</span>
          <button onClick={handleLogout} className="btn-secondary">
            로그아웃
          </button>
        </div>
      </header>

      <nav className="tabs">
        {(
          [
            ["rules", "정산 규칙 · 미리보기"],
            ["ledgers", "일별 정산 · 복식부기 원장"],
            ["reconciliation", "3자 차액 대사"],
            ["vouchers", "회계 전표 · 회로 차단기"],
            ["simulator", "외부 시뮬레이터 · 장애 주입"],
          ] as Array<[TabId, string]>
        ).map(([id, label]) => (
          <button
            key={id}
            className={activeTab === id ? "tab active" : "tab"}
            onClick={() => setActiveTab(id)}
          >
            {label}
          </button>
        ))}
      </nav>

      <main className="content">
        {error && <div className="alert error">{error}</div>}
        {notice && <div className="alert info">{notice}</div>}

        {activeTab === "rules" && (
          <div className="grid-2">
            <section className="card">
              <h2>고객사 정산 규칙 버전 이력</h2>
              <table>
                <thead>
                  <tr>
                    <th>버전</th>
                    <th>발효 시각</th>
                    <th>마감 시각</th>
                    <th>로열티 정책</th>
                    <th>반올림</th>
                  </tr>
                </thead>
                <tbody>
                  {rules.map((r) => (
                    <tr key={r.id}>
                      <td>v{r.version}</td>
                      <td>{r.effectiveFrom.slice(0, 19).replace("T", " ")}</td>
                      <td>{r.ruleSpec.businessDayCutoffHour}시</td>
                      <td>{r.ruleSpec.royaltyPolicy.type}</td>
                      <td>{r.ruleSpec.roundingMode}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </section>

            <section className="card">
              <h2>정산 · 복식부기 미리보기</h2>
              <div className="row">
                <select value={previewPlatform} onChange={(e) => setPreviewPlatform(e.target.value)}>
                  <option value="BAEMIN_SIM">BAEMIN_SIM</option>
                  <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM</option>
                </select>
                <input
                  type="number"
                  value={previewAmount}
                  onChange={(e) => setPreviewAmount(Number(e.target.value))}
                  min={1000}
                />
                <button onClick={handlePreview} className="btn-primary">
                  계산 실행
                </button>
              </div>
              {previewResult && (
                <div className="stack-sm">
                  <p>
                    적용 규칙 <strong>v{previewResult.ruleVersion}</strong> · 영업일{" "}
                    <strong>{previewResult.businessDate}</strong> · 수수료{" "}
                    <strong>{krw(previewResult.platformFeeKrw)}</strong> · 로열티{" "}
                    <strong>{krw(previewResult.royaltyFeeKrw)}</strong>
                  </p>
                  <table>
                    <thead>
                      <tr>
                        <th>구분</th>
                        <th>계정과목</th>
                        <th>금액</th>
                      </tr>
                    </thead>
                    <tbody>
                      {previewResult.ledgerDraft.lines.map((l) => (
                        <tr key={l.lineNo}>
                          <td>{l.entrySide === "DEBIT" ? "차변" : "대변"}</td>
                          <td>
                            {l.accountCode} {l.accountName}
                          </td>
                          <td>{krw(l.amountKrw)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          </div>
        )}

        {activeTab === "ledgers" && (
          <div className="stack">
            <section className="card">
              <div className="row">
                <input type="date" value={dateFrom} onChange={(e) => setDateFrom(e.target.value)} />
                <input type="date" value={dateTo} onChange={(e) => setDateTo(e.target.value)} />
                <button
                  onClick={() => session && loadTabData("ledgers", session.accessToken)}
                  className="btn-primary"
                >
                  조회
                </button>
              </div>
              <h2>점포별 일일 정산 집계</h2>
              <table>
                <thead>
                  <tr>
                    <th>영업일</th>
                    <th>점포</th>
                    <th>플랫폼</th>
                    <th>주문/취소</th>
                    <th>총매출</th>
                    <th>수수료</th>
                    <th>로열티</th>
                    <th>순정산액</th>
                  </tr>
                </thead>
                <tbody>
                  {dailySettlements.map((s) => (
                    <tr key={s.id}>
                      <td>{s.businessDate}</td>
                      <td>{s.storeName}</td>
                      <td>{s.platformCode}</td>
                      <td>
                        {s.orderCount} / {s.cancelledCount}
                      </td>
                      <td>{krw(s.grossSalesKrw)}</td>
                      <td>{krw(s.platformFeeKrw)}</td>
                      <td>{krw(s.royaltyFeeKrw)}</td>
                      <td>{krw(s.netSettlementKrw)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </section>

            <section className="card">
              <h2>복식부기 원장 (키셋 페이지네이션)</h2>
              <table>
                <thead>
                  <tr>
                    <th>영업일</th>
                    <th>유형</th>
                    <th>규칙</th>
                    <th>차변 합계</th>
                    <th>대변 합계</th>
                    <th>적요</th>
                  </tr>
                </thead>
                <tbody>
                  {ledgerPage?.items.map((e) => (
                    <tr key={e.id}>
                      <td>{e.businessDate}</td>
                      <td>{e.entryType}</td>
                      <td>v{e.ruleVersion}</td>
                      <td>{krw(e.totalDebitKrw)}</td>
                      <td>{krw(e.totalCreditKrw)}</td>
                      <td>{e.description}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {ledgerPage?.hasNext && (
                <button
                  className="btn-secondary"
                  onClick={async () => {
                    if (!session) return;
                    const next = await apiClient.listLedgersKeyset(
                      session.accessToken,
                      dateFrom,
                      dateTo,
                      ledgerPage.nextCursorDate,
                      ledgerPage.nextCursorId
                    );
                    setLedgerPage(next);
                  }}
                >
                  다음 커서 페이지
                </button>
              )}
            </section>
          </div>
        )}

        {activeTab === "reconciliation" && (
          <section className="card">
            <div className="row">
              <input type="date" value={reconDate} onChange={(e) => setReconDate(e.target.value)} />
              <button onClick={handleRunReconciliation} disabled={!canWrite} className="btn-primary">
                3자 차액 대사 실행
              </button>
            </div>
            <table>
              <thead>
                <tr>
                  <th>영업일</th>
                  <th>판정</th>
                  <th>배달 플랫폼 합계</th>
                  <th>복식부기 원장 합계</th>
                  <th>회계 전송 전표 합계</th>
                  <th>차액</th>
                </tr>
              </thead>
              <tbody>
                {reconRuns.map((r) => (
                  <tr key={r.id}>
                    <td>{r.businessDate}</td>
                    <td>
                      <span className={r.status === "MATCHED" ? "pill ok" : "pill warn"}>{r.status}</span>
                    </td>
                    <td>{krw(r.platformTotalKrw)}</td>
                    <td>{krw(r.ledgerTotalKrw)}</td>
                    <td>{krw(r.erpVoucherTotalKrw)}</td>
                    <td>{krw(r.discrepancyKrw)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        )}

        {activeTab === "vouchers" && (
          <section className="card">
            <div className="row-between">
              <div className="row">
                <select value={voucherFilter} onChange={(e) => setVoucherFilter(e.target.value)}>
                  <option value="">전체 상태</option>
                  <option value="SENT">SENT</option>
                  <option value="PENDING">PENDING</option>
                  <option value="FAILED">FAILED</option>
                  <option value="DEAD_LETTER">DEAD_LETTER</option>
                </select>
                <button onClick={handleReplayFailed} disabled={!canWrite} className="btn-primary">
                  실패·보관 전표 일괄 재전송
                </button>
              </div>
              {cbStatus && (
                <span className={cbStatus.state === "CLOSED" ? "pill ok" : "pill warn"}>
                  회로 차단기: {cbStatus.state} (차단 {cbStatus.notPermittedCalls}건)
                </span>
              )}
            </div>
            <table>
              <thead>
                <tr>
                  <th>영업일</th>
                  <th>상태</th>
                  <th>유형</th>
                  <th>금액</th>
                  <th>외부 전표 번호</th>
                  <th>시도</th>
                  <th>오류</th>
                </tr>
              </thead>
              <tbody>
                {vouchers.map((v) => (
                  <tr key={v.id}>
                    <td>{v.businessDate}</td>
                    <td>{v.status}</td>
                    <td>{v.entryType}</td>
                    <td>{krw(v.totalAmountKrw)}</td>
                    <td>{v.externalVoucherNo ?? "-"}</td>
                    <td>{v.attemptCount}</td>
                    <td className="muted">{v.lastError ?? "-"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        )}

        {activeTab === "simulator" && (
          <div className="grid-2">
            <section className="card">
              <h2>외부 배달 플랫폼 웹훅 발송</h2>
              <div className="stack-sm">
                <select value={simPlatform} onChange={(e) => setSimPlatform(e.target.value)}>
                  <option value="BAEMIN_SIM">BAEMIN_SIM (중첩 camelCase)</option>
                  <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM (평탄 snake_case)</option>
                </select>
                <label>
                  주문 금액 (원)
                  <input
                    type="number"
                    value={simAmount}
                    onChange={(e) => setSimAmount(Number(e.target.value))}
                  />
                </label>
                <label>
                  중복 전송 횟수 (멱등성 테스트)
                  <input
                    type="number"
                    value={simDuplicates}
                    min={1}
                    max={5}
                    onChange={(e) => setSimDuplicates(Number(e.target.value))}
                  />
                </label>
                <button onClick={handleDispatchWebhook} className="btn-primary">
                  서명된 웹훅 전송
                </button>
              </div>
            </section>

            <section className="card">
              <h2>외부 회계 시스템 장애 주입</h2>
              <p>
                현재 장애 모드: <strong>{chaos?.erpFailureMode ?? "조회 중"}</strong>
              </p>
              <div className="row">
                <button onClick={() => handleSetChaos("NONE")} className="btn-secondary">
                  정상 복구 (NONE)
                </button>
                <button onClick={() => handleSetChaos("HTTP_503")} className="btn-danger">
                  장애 주입 (HTTP 503)
                </button>
                <button onClick={() => handleSetChaos("HTTP_429")} className="btn-danger">
                  속도 제한 (HTTP 429)
                </button>
              </div>
            </section>
          </div>
        )}
      </main>
    </div>
  );
}
