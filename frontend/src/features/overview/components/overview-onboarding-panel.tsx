// ---
// title: frontend/src/features/overview/components/overview-onboarding-panel.tsx
// description: '현재 로그인 역할의 권한 경계와 핵심 업무 온보딩 4단계 바로가기를 제공하는 대시보드 하단 안내 패널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-31'
// updated_date: '2027-01-01'
// ---
// [왜] 신규 운영자·재무 담당자·관리자가 대시보드 첫 화면에서 자기 역할의 쓰기 경계와 핵심 업무 순서를 바로 파악하도록 돕는다.
// [동작] resolveRoleOnboardingGuide 결과를 받아 접기/펼치기 가능한 하단 카드에 역할 배지, 권한 경계, 기능 플래그별 허용 단계 링크를 렌더링한다.
// [확인] src/features/overview/model/role-onboarding-guide.test.tsx 및 src/app/page.test.tsx로 검증한다.
// [한계] 온보딩 완료 여부 저장을 위한 별도 서버 API는 두지 않고 정적 역할 가이드만 표시한다.

"use client";

import Link from "next/link";
import { ArrowUpRight, Compass, ShieldCheck } from "lucide-react";
import type { AuthSession, SettlebookFeatureKey } from "@/api/types";
import { resolveRoleOnboardingGuide } from "@/features/overview/model/role-onboarding-guide";

interface OverviewOnboardingPanelProps {
  readonly role: AuthSession["role"] | null;
  readonly hasFeature: (feature: SettlebookFeatureKey) => boolean;
}

export function OverviewOnboardingPanel({ role, hasFeature }: OverviewOnboardingPanelProps) {
  const onboardingGuide = resolveRoleOnboardingGuide(role, hasFeature);

  return (
    <details
      open
      data-testid="overview-role-onboarding-panel"
      className="rounded-2xl border border-slate-200 bg-white p-5 shadow-xs"
    >
      <summary className="flex cursor-pointer list-none flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-indigo-50 text-indigo-600">
            <Compass className="h-4 w-4" />
          </div>
          <div>
            <p className="text-sm font-bold text-slate-900">역할별 빠른 온보딩 동선</p>
            <p className="text-xs text-slate-500">{onboardingGuide.roleLabel}</p>
          </div>
        </div>
        <span className="inline-flex items-center gap-1.5 rounded-full bg-slate-100 px-3 py-1 text-[11px] font-semibold text-slate-700">
          <ShieldCheck className="h-3.5 w-3.5 text-emerald-600" />
          {onboardingGuide.sliceReference}
        </span>
      </summary>

      <div className="mt-4 space-y-4 border-t border-slate-100 pt-4">
        <p className="rounded-xl bg-slate-50 px-3.5 py-2.5 text-xs text-slate-600">
          <span className="font-semibold text-slate-800">권한 경계: </span>
          {onboardingGuide.boundarySummary}
        </p>

        <div className="grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-4">
          {onboardingGuide.steps.map((onboardingStep) => (
            <Link
              key={onboardingStep.href}
              href={onboardingStep.href}
              className="group flex flex-col justify-between rounded-xl border border-slate-200 bg-slate-50/50 p-3.5 transition hover:border-indigo-300 hover:bg-indigo-50/40"
            >
              <div>
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[11px] font-bold text-indigo-600">{onboardingStep.orderLabel}</span>
                  <ArrowUpRight className="h-3.5 w-3.5 text-slate-400 transition group-hover:text-indigo-600" />
                </div>
                <p className="mt-1.5 text-xs font-bold text-slate-900">{onboardingStep.title}</p>
                <p className="mt-1 text-[11px] leading-relaxed text-slate-600">{onboardingStep.detail}</p>
              </div>
              <span className="mt-3 font-mono text-[10px] text-slate-400">{onboardingStep.href}</span>
            </Link>
          ))}
        </div>
      </div>
    </details>
  );
}
