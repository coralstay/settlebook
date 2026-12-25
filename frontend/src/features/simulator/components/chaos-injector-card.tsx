// ---
// title: frontend/src/features/simulator/components/chaos-injector-card.tsx
// description: '외부 회계 ERP 장애(HTTP 503·HTTP 429·정상 복구) 주입 제어 카드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] simulator/page.tsx에서 카오스 장애 주입 제어 카드를 분리해 각 패널의 책임을 명확히 한다.
// [동작] 현재 erpFailureMode 상태를 표시하고 정상 복구·HTTP 503·HTTP 429 장애 주입 명령을 호출한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 읽기 전용 계정에서는 버튼이 비활성화된다.

"use client";

import { AlertTriangle, Flame, ShieldCheck } from "lucide-react";
import type { ChaosSnapshot } from "@/api/client";
import { cn } from "@/lib/format";

interface ChaosInjectorCardProps {
  readonly chaos: ChaosSnapshot | null;
  readonly canWrite: boolean;
  readonly updatingChaos: boolean;
  readonly onApplyChaos: (mode: "NONE" | "HTTP_503" | "HTTP_429", delayMs: number) => Promise<void>;
}

export function ChaosInjectorCard({
  chaos,
  canWrite,
  updatingChaos,
  onApplyChaos,
}: ChaosInjectorCardProps) {
  const modeLabel = chaos ? chaos.erpFailureMode : "조회 중";
  const isHealthy = chaos?.erpFailureMode === "NONE";
  const disabled = !canWrite || updatingChaos;

  return (
    <section className="xl:col-span-5 bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-2">
          <Flame className="h-4 w-4 text-rose-600" />
          <h2 className="text-sm font-bold text-slate-900">외부 회계 ERP 장애 주입</h2>
        </div>
        <span
          className={cn(
            "rounded-full px-2.5 py-0.5 text-[10px] font-bold",
            isHealthy ? "bg-emerald-100 text-emerald-700" : "bg-rose-100 text-rose-700"
          )}
        >
          {modeLabel}
        </span>
      </div>

      <p className="text-xs text-slate-500 leading-relaxed">
        외부 회계 전사적 자원 관리 시스템 장애를 주입하면 배달 웹훅 수집과 복식부기 원장 기입은
        정상 지속되고, 전표 전송만 실패 격리 후 Resilience4j 회로 차단기가 개방(OPEN)됩니다.
      </p>

      <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
        <button
          type="button"
          disabled={disabled}
          onClick={() => void onApplyChaos("NONE", 0)}
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2.5 text-xs font-semibold text-emerald-700 hover:bg-emerald-100 disabled:opacity-50 cursor-pointer"
        >
          <ShieldCheck className="h-3.5 w-3.5" />
          정상 복구
        </button>
        <button
          type="button"
          disabled={disabled}
          onClick={() => void onApplyChaos("HTTP_503", 0)}
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2.5 text-xs font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
        >
          <AlertTriangle className="h-3.5 w-3.5" />
          HTTP 503 장애
        </button>
        <button
          type="button"
          disabled={disabled}
          onClick={() => void onApplyChaos("HTTP_429", 0)}
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2.5 text-xs font-semibold text-amber-800 hover:bg-amber-100 disabled:opacity-50 cursor-pointer"
        >
          <AlertTriangle className="h-3.5 w-3.5" />
          HTTP 429 제한
        </button>
      </div>
    </section>
  );
}
