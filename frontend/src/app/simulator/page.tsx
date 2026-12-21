// ---
// title: frontend/src/app/simulator/page.tsx
// description: '배달앱 서명 웹훅 발송 프리셋·중복 멱등성·취소 역분개·회계 ERP 장애 주입 시뮬레이터 데크'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-21'
// ---
// [왜] 검수자와 운영자가 별도 스크립트 없이 웹 콘솔에서 상이한 배달 플랫폼 전문(배민/쿠팡이츠/요기요),
//   중복 웹훅 멱등성, 주문 취소 역분개, 외부 회계 시스템 503/429 장애 주입을 원클릭으로 재현해야 한다.
// [동작] external-simulator의 /sim/delivery/dispatch와 /sim/chaos를 호출하고, 최근 주문 번호를
//   기억해 주문 취소 역분개 프리셋을 즉시 실행하며, 응답 HTTP 상태 코드와 본문을 로그 콘솔에 최신순 8건까지 누적한다(로그 키는 시각이 아닌 증가 번호).
// [확인] npm run build(Next.js 프로덕션 빌드) 및 실운영 GKE 배포 시뮬레이터 연동 검증으로 확인한다. Vitest 회귀 테스트 src/app/simulator/page.test.tsx도 실행한다.
// [한계] 데모 프랜차이즈(CHICKEN_KING)의 기본 점포(CK-GANGNAM·CK-HONGDAE)와 개발 웹훅 비밀키 기준으로 발송한다.

"use client";

import { useEffect, useRef, useState } from "react";
import {
  AlertTriangle,
  Copy,
  Flame,
  RotateCcw,
  Send,
  ShieldCheck,
  Terminal,
  Zap,
} from "lucide-react";
import { apiClient, ChaosSnapshot, DispatchResult } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { PageContextGuide } from "@/components/page-context-guide";
import { SIMULATOR_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { cn } from "@/lib/format";

type SimPlatform = "BAEMIN_SIM" | "COUPANG_EATS_SIM" | "YOGIYO_SIM";

const PLATFORM_ORDER_PREFIX: Record<SimPlatform, string> = {
  BAEMIN_SIM: "BM",
  COUPANG_EATS_SIM: "CE",
  YOGIYO_SIM: "YG",
};

const PLATFORM_DEMO_SECRET: Record<SimPlatform, string> = {
  BAEMIN_SIM: "dev-baemin-hmac-secret",
  COUPANG_EATS_SIM: "dev-coupang-hmac-secret",
  YOGIYO_SIM: "dev-yogiyo-hmac-secret",
};

interface LogEntry {
  id: string;
  at: string;
  title: string;
  result: DispatchResult;
}

export default function SimulatorPage() {
  const { session, canWrite, notify } = useAuth();
  const [chaos, setChaos] = useState<ChaosSnapshot | null>(null);
  const [platform, setPlatform] = useState<SimPlatform>("BAEMIN_SIM");
  const [storeCode, setStoreCode] = useState("CK-GANGNAM");
  const [eventType, setEventType] = useState<"ORDER_COMPLETED" | "ORDER_CANCELLED">("ORDER_COMPLETED");
  const [orderId, setOrderId] = useState("");
  const [grossAmount, setGrossAmount] = useState(32000);
  const [duplicateCount, setDuplicateCount] = useState(1);
  const [sending, setSending] = useState(false);
  const [updatingChaos, setUpdatingChaos] = useState(false);
  const [lastOrder, setLastOrder] = useState<{ platform: SimPlatform; store: string; orderId: string; amount: number } | null>(null);
  const [logs, setLogs] = useState<LogEntry[]>([]);
  const logSeqRef = useRef(0);

  useEffect(() => {
    let cancelled = false;
    void apiClient
      .getChaosState()
      .then((snapshot) => {
        if (!cancelled) setChaos(snapshot);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          notify("error", err instanceof Error ? err.message : "시뮬레이터 상태 조회에 실패했습니다.");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [notify]);

  async function sendWebhook(params: {
    title: string;
    platformCode: SimPlatform;
    store: string;
    type: "ORDER_COMPLETED" | "ORDER_CANCELLED";
    targetOrderId?: string;
    amount: number;
    dups: number;
  }) {
    if (!canWrite) {
      notify("error", "시뮬레이터 웹훅 발송은 관리자(TENANT_ADMIN) 권한이 필요합니다.");
      return;
    }
    if (!Number.isFinite(params.amount) || params.amount < 1000) {
      notify("error", "음식 금액은 1,000원 이상의 정수여야 합니다.");
      return;
    }
    const safeDups = Math.max(1, Math.min(5, Math.round(params.dups || 1)));
    setSending(true);
    const ts = Date.now();
    const requestedOrderId = params.targetOrderId?.trim() ?? "";
    const resolvedOrderId =
      requestedOrderId !== "" ? requestedOrderId : `ORD-${PLATFORM_ORDER_PREFIX[params.platformCode]}-${ts}`;
    try {
      const res = await apiClient.dispatchSimulatedWebhook({
        platformCode: params.platformCode,
        tenantCode: "CHICKEN_KING",
        webhookSecret: PLATFORM_DEMO_SECRET[params.platformCode],
        storeCode: params.store,
        eventId: `evt-${ts}-${Math.floor(Math.random() * 1000)}`,
        orderId: resolvedOrderId,
        eventType: params.type,
        orderedAt: new Date().toISOString(),
        grossAmountKrw: Math.round(params.amount),
        deliveryFeeKrw: 3000,
        platformCouponKrw: 1000,
        hqCouponKrw: 500,
        storeCouponKrw: 500,
        sharedPromoCouponKrw: 1000,
        vatExemptKrw: 0,
        duplicateCount: safeDups,
      }, session?.accessToken);

      if (params.type === "ORDER_COMPLETED") {
        setLastOrder({
          platform: params.platformCode,
          store: params.store,
          orderId: resolvedOrderId,
          amount: Math.round(params.amount),
        });
      }
      const kstTime = new Date().toLocaleTimeString("ko-KR", { timeZone: "Asia/Seoul" });
      logSeqRef.current += 1;
      const logId = `${logSeqRef.current}-${resolvedOrderId}`;
      setLogs((prev) => [{ id: logId, at: kstTime, title: params.title, result: res }, ...prev.slice(0, 7)]);
      notify("success", `${params.title} 완료 (HTTP ${res.statusCodes.join(", ")})`);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "웹훅 발송에 실패했습니다.");
    } finally {
      setSending(false);
    }
  }

  async function applyChaos(mode: ChaosSnapshot["erpFailureMode"], latencyMs = 0) {
    if (!canWrite) {
      notify("error", "장애 주입 제어는 관리자(TENANT_ADMIN) 권한이 필요합니다.");
      return;
    }
    setUpdatingChaos(true);
    try {
      const updated = await apiClient.setChaosState(
        mode,
        mode === "NONE" ? 0 : -1,
        latencyMs,
        session?.accessToken
      );
      setChaos(updated);
      notify(
        mode === "NONE" ? "success" : "info",
        `외부 회계 ERP 시뮬레이터 모드: ${updated.erpFailureMode}`
      );
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "장애 모드 변경에 실패했습니다.");
    } finally {
      setUpdatingChaos(false);
    }
  }

  return (
    <div className="space-y-6">
      <PageContextGuide guide={SIMULATOR_CONTEXT_GUIDE} />

      {!canWrite && (
        <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-xs font-medium text-amber-800">
          읽기 전용 권한(FINANCE_VIEWER)으로 접속 중입니다. 웹훅 발송 및 외부 회계 장애 주입은 관리자 계정에서만 실행할 수 있습니다.
        </div>
      )}
      {/* Quick Scenario Presets */}
      <section className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-5 gap-3">
        <button
          type="button"
          disabled={!canWrite || sending}
          onClick={() =>
            void sendWebhook({
              title: "배민 정상 주문 완료 (중첩 camelCase)",
              platformCode: "BAEMIN_SIM",
              store: "CK-GANGNAM",
              type: "ORDER_COMPLETED",
              amount: 32000,
              dups: 1,
            })
          }
          className="text-left rounded-2xl border border-slate-200 bg-white hover:border-indigo-300 hover:bg-indigo-50/40 p-4 shadow-xs transition cursor-pointer"
        >
          <Zap className="h-4 w-4 text-indigo-600 mb-2" />
          <p className="text-xs font-bold text-slate-900">배민 정상 주문 발송</p>
          <p className="text-[11px] text-slate-500 mt-1">강남직영점 32,000원 · 중첩 camelCase HMAC</p>
        </button>

        <button
          type="button"
          disabled={!canWrite || sending}
          onClick={() =>
            void sendWebhook({
              title: "쿠팡이츠 정상 주문 완료 (평면 snake_case)",
              platformCode: "COUPANG_EATS_SIM",
              store: "CK-HONGDAE",
              type: "ORDER_COMPLETED",
              amount: 27000,
              dups: 1,
            })
          }
          className="text-left rounded-2xl border border-slate-200 bg-white hover:border-emerald-300 hover:bg-emerald-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
        >
          <Zap className="h-4 w-4 text-emerald-600 mb-2" />
          <p className="text-xs font-bold text-slate-900">쿠팡이츠 주문 발송</p>
          <p className="text-[11px] text-slate-500 mt-1">홍대점 27,000원 · 평면 snake_case HMAC</p>
        </button>

        <button
          type="button"
          disabled={!canWrite || sending}
          onClick={() =>
            void sendWebhook({
              title: "요기요 정상 주문 완료 (봉투형 meta/shop/order)",
              platformCode: "YOGIYO_SIM",
              store: "CK-GANGNAM",
              type: "ORDER_COMPLETED",
              amount: 29000,
              dups: 1,
            })
          }
          className="text-left rounded-2xl border border-slate-200 bg-white hover:border-rose-300 hover:bg-rose-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
        >
          <Zap className="h-4 w-4 text-rose-600 mb-2" />
          <p className="text-xs font-bold text-slate-900">요기요 주문 발송</p>
          <p className="text-[11px] text-slate-500 mt-1">강남직영점 29,000원 · 봉투형 meta/shop/order HMAC</p>
        </button>

        <button
          type="button"
          disabled={!canWrite || sending}
          onClick={() =>
            void sendWebhook({
              title: "3회 중복 웹훅 멱등성 테스트",
              platformCode: "BAEMIN_SIM",
              store: "CK-GANGNAM",
              type: "ORDER_COMPLETED",
              amount: 35000,
              dups: 3,
            })
          }
          className="text-left rounded-2xl border border-slate-200 bg-white hover:border-indigo-300 hover:bg-indigo-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
        >
          <Copy className="h-4 w-4 text-indigo-600 mb-2" />
          <p className="text-xs font-bold text-slate-900">3회 중복 웹훅 멱등 검증</p>
          <p className="text-[11px] text-slate-500 mt-1">동일 eventId 3회 연속 발송 → 1건 처리 + 2건 무시</p>
        </button>

        <button
          type="button"
          disabled={!canWrite || sending || !lastOrder}
          onClick={() =>
            lastOrder &&
            void sendWebhook({
              title: `직전 주문 취소 역분개 (${lastOrder.orderId})`,
              platformCode: lastOrder.platform,
              store: lastOrder.store,
              type: "ORDER_CANCELLED",
              targetOrderId: lastOrder.orderId,
              amount: lastOrder.amount,
              dups: 1,
            })
          }
          className="text-left rounded-2xl border border-slate-200 bg-white hover:border-rose-300 hover:bg-rose-50/40 disabled:opacity-50 p-4 shadow-xs transition cursor-pointer"
        >
          <RotateCcw className="h-4 w-4 text-rose-600 mb-2" />
          <p className="text-xs font-bold text-slate-900">직전 주문 취소 역분개</p>
          <p className="text-[11px] text-slate-500 mt-1 truncate">
            {lastOrder ? `대상: ${lastOrder.orderId}` : "먼저 완료 주문을 1건 발송하세요"}
          </p>
        </button>
      </section>

      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6">
        {/* Custom Dispatcher */}
        <section className="xl:col-span-7 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
          <div className="flex items-center gap-2">
            <Send className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">커스텀 서명 웹훅 발송기</h2>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-3 gap-3 text-xs">
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">배달 플랫폼</span>
              <select
                value={platform}
                onChange={(e) => setPlatform(e.target.value as SimPlatform)}
                className="w-full rounded-xl border border-slate-200 px-3 py-2"
              >
                <option value="BAEMIN_SIM">BAEMIN_SIM</option>
                <option value="COUPANG_EATS_SIM">COUPANG_EATS_SIM</option>
                <option value="YOGIYO_SIM">YOGIYO_SIM</option>
              </select>
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">대상 가맹점</span>
              <select
                value={storeCode}
                onChange={(e) => setStoreCode(e.target.value)}
                className="w-full rounded-xl border border-slate-200 px-3 py-2"
              >
                <option value="CK-GANGNAM">CK-GANGNAM (강남직영점)</option>
                <option value="CK-HONGDAE">CK-HONGDAE (홍대점)</option>
              </select>
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">이벤트 유형</span>
              <select
                value={eventType}
                onChange={(e) => setEventType(e.target.value as "ORDER_COMPLETED" | "ORDER_CANCELLED")}
                className="w-full rounded-xl border border-slate-200 px-3 py-2"
              >
                <option value="ORDER_COMPLETED">ORDER_COMPLETED</option>
                <option value="ORDER_CANCELLED">ORDER_CANCELLED</option>
              </select>
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">음식 금액 (원)</span>
              <input
                type="number"
                min={1000}
                value={grossAmount}
                onChange={(e) => setGrossAmount(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">중복 발송 횟수</span>
              <input
                type="number"
                min={1}
                max={5}
                value={duplicateCount}
                onChange={(e) => setDuplicateCount(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 tabular-nums"
              />
            </label>
            <label className="space-y-1">
              <span className="font-semibold text-slate-600">주문 번호 (비우면 자동)</span>
              <input
                type="text"
                placeholder="ORD-..."
                value={orderId}
                onChange={(e) => setOrderId(e.target.value)}
                className="w-full rounded-xl border border-slate-200 px-3 py-2 font-mono"
              />
            </label>
          </div>

          <button
            type="button"
            disabled={!canWrite || sending}
            onClick={() =>
              void sendWebhook({
                title: `${platform} 커스텀 ${eventType}`,
                platformCode: platform,
                store: storeCode,
                type: eventType,
                targetOrderId: orderId,
                amount: grossAmount,
                dups: duplicateCount,
              })
            }
            className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50 cursor-pointer"
          >
            <Send className="h-3.5 w-3.5" />
            {sending ? "전송 중..." : "HMAC-SHA256 서명 웹훅 발송"}
          </button>
        </section>

        {/* Chaos Injector */}
        <section className="xl:col-span-5 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Flame className="h-4 w-4 text-rose-600" />
              <h2 className="text-sm font-bold text-slate-900">외부 회계 ERP 장애 주입</h2>
            </div>
            <span
              className={cn(
                "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
                chaos?.erpFailureMode === "NONE"
                  ? "bg-emerald-100 text-emerald-700"
                  : "bg-rose-100 text-rose-700"
              )}
            >
              {chaos?.erpFailureMode ?? "조회 중"}
            </span>
          </div>

          <p className="text-xs text-slate-500 leading-relaxed">
            외부 회계 전사적 자원 관리 시스템 장애를 주입하면 배달 웹훅 수집과 복식부기 원장 기입은
            정상 지속되고, 전표 전송만 실패 격리 후 Resilience4j 회로 차단기가 개방(OPEN)됩니다.
          </p>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
            <button
              type="button"
              disabled={!canWrite || updatingChaos}
              onClick={() => void applyChaos("NONE", 0)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2.5 text-xs font-semibold text-emerald-700 hover:bg-emerald-100 disabled:opacity-50 cursor-pointer"
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              정상 복구
            </button>
            <button
              type="button"
              disabled={!canWrite || updatingChaos}
              onClick={() => void applyChaos("HTTP_503", 0)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2.5 text-xs font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
            >
              <AlertTriangle className="h-3.5 w-3.5" />
              HTTP 503 장애
            </button>
            <button
              type="button"
              disabled={!canWrite || updatingChaos}
              onClick={() => void applyChaos("HTTP_429", 0)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2.5 text-xs font-semibold text-amber-800 hover:bg-amber-100 disabled:opacity-50 cursor-pointer"
            >
              <AlertTriangle className="h-3.5 w-3.5" />
              HTTP 429 제한
            </button>
          </div>
        </section>
      </div>

      {/* Live Response Inspector */}
      <section className="bg-slate-950 rounded-2xl border border-slate-800 p-5 text-slate-200 space-y-3">
        <div className="flex items-center gap-2 text-xs font-semibold text-slate-300">
          <Terminal className="h-4 w-4 text-emerald-400" />
          실시간 웹훅 발송 응답 로그 ({logs.length})
        </div>
        {logs.length === 0 ? (
          <p className="text-xs text-slate-500 font-mono">
            상단 시나리오 버튼 또는 커스텀 발송기로 웹훅을 전송하면 HTTP 상태 코드와 API 응답 본문이 기록됩니다.
          </p>
        ) : (
          <div className="space-y-2.5 max-h-72 overflow-y-auto">
            {logs.map((entry) => (
              <div key={entry.id} className="rounded-xl bg-white/[0.04] border border-white/10 p-3 font-mono text-[11px]">
                <div className="flex items-center justify-between text-slate-400 mb-1">
                  <span className="text-indigo-300 font-semibold">{entry.title}</span>
                  <span>
                    {entry.at} · HTTP [{entry.result.statusCodes.join(", ")}]
                  </span>
                </div>
                {entry.result.responses.map((body, idx) => (
                  <p key={idx} className="text-emerald-300 break-all">
                    #{idx + 1} {body}
                  </p>
                ))}
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
