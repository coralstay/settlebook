// ---
// title: frontend/src/app/simulator/page.tsx
// description: '배달앱 서명 웹훅 발송 프리셋·커스텀 발송기·회계 ERP 장애 주입·응답 인스펙터 시뮬레이터 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
// ---
// [왜] 시뮬레이터 상태·발송 로직(useSimulatorDeck)과 5종 프리셋 그리드(WebhookPresetGrid)를 분리해
//   페이지 컴포넌트를 210줄 이하의 명확한 레이아웃 조합으로 유지한다.
// [동작] useSimulatorDeck 훅으로 카오스 상태·발송·로그를 조율하고, 프리셋 그리드·커스텀 HMAC 웹훅 폼·
//   외부 ERP 장애 주입 패널·실시간 응답 로그 콘솔을 렌더링한다.
// [확인] src/app/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 데모 프랜차이즈(CHICKEN_KING) 가맹점(CK-GANGNAM·CK-HONGDAE) 기준으로 발송한다.

"use client";

import Link from "next/link";
import { useState } from "react";
import { AlertTriangle, ArrowLeft, Compass, FileSpreadsheet, Flame, Send, ShieldCheck, Terminal } from "lucide-react";
import { PageContextGuide } from "@/components/page-context-guide";
import { SIMULATOR_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { type SimPlatform, useSimulatorDeck } from "@/components/simulator/use-simulator-deck";
import { WebhookPresetGrid } from "@/components/simulator/webhook-preset-grid";
import { cn } from "@/lib/format";

export default function SimulatorPage() {
  const deck = useSimulatorDeck();
  const [platform, setPlatform] = useState<SimPlatform>("BAEMIN_SIM");
  const [storeCode, setStoreCode] = useState("CK-GANGNAM");
  const [eventType, setEventType] = useState<"ORDER_COMPLETED" | "ORDER_CANCELLED">("ORDER_COMPLETED");
  const [orderId, setOrderId] = useState("");
  const [grossAmount, setGrossAmount] = useState(32000);
  const [duplicateCount, setDuplicateCount] = useState(1);

  return (
    <div className="space-y-6" data-track-section="simulator-lab-workspace">
      <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-2.5 flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="flex flex-wrap items-center gap-2 text-emerald-950">
          <Compass className="h-3.5 w-3.5 text-emerald-700" />
          <span className="font-semibold">엔지니어링 실험실 · 웹훅 서명 · 카오스 장애 주입</span>
          <span className="text-emerald-800/80">
            (대상 정산 기능: 배달 3사 웹훅 수집, 아웃박스 재전송, 회계 전표 회로 차단기)
          </span>
        </div>
        <div className="flex items-center gap-2">
          <Link
            href="/vouchers"
            data-track-id="sim-lab-link-vouchers"
            className="inline-flex items-center gap-1 rounded-lg bg-white border border-emerald-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-emerald-50"
          >
            <FileSpreadsheet className="h-3 w-3 text-indigo-600" />
            회계 전표 기능
          </Link>
          <Link
            href="/labs"
            data-track-id="sim-lab-back-hub"
            className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-800 hover:underline"
          >
            <ArrowLeft className="h-3 w-3" />
            실험실 맵
          </Link>
        </div>
      </div>
      <PageContextGuide guide={SIMULATOR_CONTEXT_GUIDE} />

      {!deck.canWrite && (
        <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-xs font-medium text-amber-800">
          읽기 전용 권한(FINANCE_VIEWER)으로 접속 중입니다. 웹훅 발송 및 외부 회계 장애 주입은 관리자 계정에서만 실행할 수 있습니다.
        </div>
      )}

      <WebhookPresetGrid
        canWrite={deck.canWrite}
        sending={deck.sending}
        lastOrder={deck.lastOrder}
        onDispatch={deck.sendWebhook}
      />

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
            disabled={!deck.canWrite || deck.sending}
            onClick={() =>
              void deck.sendWebhook({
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
            {deck.sending ? "전송 중..." : "HMAC-SHA256 서명 웹훅 발송"}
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
                deck.chaos?.erpFailureMode === "NONE"
                  ? "bg-emerald-100 text-emerald-700"
                  : "bg-rose-100 text-rose-700"
              )}
            >
              {deck.chaos?.erpFailureMode ?? "조회 중"}
            </span>
          </div>

          <p className="text-xs text-slate-500 leading-relaxed">
            외부 회계 전사적 자원 관리 시스템 장애를 주입하면 배달 웹훅 수집과 복식부기 원장 기입은
            정상 지속되고, 전표 전송만 실패 격리 후 Resilience4j 회로 차단기가 개방(OPEN)됩니다.
          </p>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
            <button
              type="button"
              disabled={!deck.canWrite || deck.updatingChaos}
              onClick={() => void deck.applyChaos("NONE", 0)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2.5 text-xs font-semibold text-emerald-700 hover:bg-emerald-100 disabled:opacity-50 cursor-pointer"
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              정상 복구
            </button>
            <button
              type="button"
              disabled={!deck.canWrite || deck.updatingChaos}
              onClick={() => void deck.applyChaos("HTTP_503", 0)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2.5 text-xs font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
            >
              <AlertTriangle className="h-3.5 w-3.5" />
              HTTP 503 장애
            </button>
            <button
              type="button"
              disabled={!deck.canWrite || deck.updatingChaos}
              onClick={() => void deck.applyChaos("HTTP_429", 0)}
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
          실시간 웹훅 발송 응답 로그 ({deck.logs.length})
        </div>
        {deck.logs.length === 0 ? (
          <p className="text-xs text-slate-500 font-mono">
            상단 시나리오 버튼 또는 커스텀 발송기로 웹훅을 전송하면 HTTP 상태 코드와 API 응답 본문이 기록됩니다.
          </p>
        ) : (
          <div className="space-y-2.5 max-h-72 overflow-y-auto">
            {deck.logs.map((entry) => (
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
