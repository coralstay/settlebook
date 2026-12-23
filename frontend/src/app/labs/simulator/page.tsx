// ---
// title: frontend/src/app/labs/simulator/page.tsx
// description: '배달앱 서명 웹훅 발송 프리셋·커스텀 발송기·회계 ERP 장애 주입·응답 인스펙터 시뮬레이터 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 커스텀 발송기(CustomWebhookForm)·장애 주입기(ChaosInjectorCard)·응답 콘솔(LiveResponseConsole)을
//   각각 분리해 페이지 컴포넌트를 100줄 미만의 선언적 조합으로 단순화한다.
// [동작] useSimulatorDeck 훅으로 카오스 상태·발송·로그를 조율하고 4개 시뮬레이터 패널에 전달한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 데모 프랜차이즈(CHICKEN_KING) 가맹점(CK-GANGNAM·CK-HONGDAE) 기준으로 발송한다.

"use client";

import Link from "next/link";
import { ArrowLeft, Compass, FileSpreadsheet } from "lucide-react";
import { PageContextGuide } from "@/components/page-context-guide";
import { SIMULATOR_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { ChaosInjectorCard } from "@/components/simulator/chaos-injector-card";
import { CustomWebhookForm } from "@/components/simulator/custom-webhook-form";
import { LiveResponseConsole } from "@/components/simulator/live-response-console";
import { useSimulatorDeck } from "@/components/simulator/use-simulator-deck";
import { WebhookPresetGrid } from "@/components/simulator/webhook-preset-grid";

export default function SimulatorPage() {
  const deck = useSimulatorDeck();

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
        <CustomWebhookForm
          canWrite={deck.canWrite}
          sending={deck.sending}
          onDispatch={deck.sendWebhook}
        />
        <ChaosInjectorCard
          chaos={deck.chaos}
          canWrite={deck.canWrite}
          updatingChaos={deck.updatingChaos}
          onApplyChaos={deck.applyChaos}
        />
      </div>

      <LiveResponseConsole logs={deck.logs} />
    </div>
  );
}
