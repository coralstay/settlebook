// ---
// title: frontend/src/features/security/components/active-sessions-section.tsx
// description: '다중 기기 활성 세션 목록과 개별·전체 세션 즉시 폐기 제어를 렌더링하는 순수 프레젠테이션 섹션'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 세션 목록 표시 UI를 상태 조율 훅과 분리해 순수하고 테스트 가능한 컴포넌트로 유지한다.
// [동작] ActiveSessionView 배열을 받아 기기 요약·IP·발급/만료 시각과 개별 폐기·모든 기기 로그아웃 버튼을 표시한다.
// [확인] src/features/security/components/account-security-modal.test.tsx 및 e2e/account-security.spec.ts로 검증한다.
// [한계] 실제 리프레시 토큰 패밀리 폐기는 백엔드 /api/v1/auth/sessions 엔드포인트가 수행한다.

"use client";

import { Laptop, LogOut, Trash2 } from "lucide-react";
import type { ActiveSessionView } from "@/api/types";
import { formatKstDateTime } from "@/lib/format";

interface ActiveSessionsSectionProps {
  readonly sessions: readonly ActiveSessionView[];
  readonly revokingSessionId: string | null;
  readonly onRevokeSession: (familyId: string) => Promise<void>;
  readonly onLogoutAll: () => Promise<void>;
}

export function ActiveSessionsSection({
  sessions,
  revokingSessionId,
  onRevokeSession,
  onLogoutAll,
}: ActiveSessionsSectionProps) {
  return (
    <section className="rounded-2xl border border-slate-200 p-4 space-y-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="font-bold text-slate-900 flex items-center gap-1.5">
          <Laptop className="h-3.5 w-3.5 text-indigo-600" />
          활성 세션 목록 ({sessions.length}건)
        </h3>
        <button
          type="button"
          disabled={revokingSessionId !== null}
          onClick={() => void onLogoutAll()}
          className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-semibold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
        >
          <LogOut className="h-3 w-3" />
          모든 기기 로그아웃
        </button>
      </div>
      <div className="divide-y divide-slate-100">
        {sessions.length === 0 ? (
          <p className="py-3 text-slate-400">조회된 활성 세션이 없습니다.</p>
        ) : (
          sessions.map((item) => (
            <div key={item.familyId} className="py-2.5 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="font-mono text-slate-800 truncate">
                  {item.clientIp || "unknown"} · {item.userAgentSummary || "browser"}
                  {item.currentSession && (
                    <span className="ml-2 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700">
                      현재 세션
                    </span>
                  )}
                </p>
                <p className="text-[10px] font-mono text-slate-400">
                  발급: {formatKstDateTime(item.issuedAt)} · 만료: {formatKstDateTime(item.expiresAt)}
                </p>
              </div>
              <button
                type="button"
                disabled={revokingSessionId !== null}
                onClick={() => void onRevokeSession(item.familyId)}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 disabled:opacity-50 cursor-pointer shrink-0"
              >
                <Trash2 className="h-3 w-3" />
                세션 폐기
              </button>
            </div>
          ))
        )}
      </div>
    </section>
  );
}
