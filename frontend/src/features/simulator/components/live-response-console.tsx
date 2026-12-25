// ---
// title: frontend/src/features/simulator/components/live-response-console.tsx
// description: '실시간 웹훅 발송 HTTP 상태 코드 및 응답 본문 인스펙터 터미널 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] simulator/page.tsx에서 실시간 응답 로그 출력을 독립 컴포넌트로 분리해 가독성을 높인다.
// [동작] SimulatorLogEntry 목록을 최신 순으로 콘솔 카드에 렌더링한다.
// [확인] src/app/labs/simulator/page.test.tsx 및 e2e/operations.spec.ts로 검증한다.
// [한계] 로그는 브라우저 세션 메모리에만 보관되며 새로고침 시 초기화된다.

"use client";

import { Terminal } from "lucide-react";
import type { SimulatorLogEntry } from "@/features/simulator/hooks/use-simulator-deck";

export function LiveResponseConsole({
  logs,
}: {
  readonly logs: readonly SimulatorLogEntry[];
}) {
  return (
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
            <div
              key={entry.id}
              className="rounded-xl bg-white/[0.04] border border-white/10 p-3 font-mono text-[11px]"
            >
              <div className="flex items-center justify-between text-slate-400 mb-1">
                <span className="text-indigo-300 font-semibold">{entry.title}</span>
                <span>
                  {entry.at} · HTTP [{entry.result.statusCodes.join(", ")}]
                </span>
              </div>
              {entry.result.responses.map((body, index) => (
                <p key={index} className="text-emerald-300 break-all">
                  #{index + 1} {body}
                </p>
              ))}
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
