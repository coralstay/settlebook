// ---
// title: frontend/src/features/overview/components/overview-ab-banner.tsx
// description: '대시보드 OpenFeature A/B 실험 슬롯(treatment 인사이트 배너 / control 퀵 바) 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] app/page.tsx에서 OpenFeature A/B 실험 슬롯 분기와 API 리비전 배지 렌더링을 분리해
//   대시보드 페이지의 조건 분기를 줄이고 실험 UI 경계를 명확히 한다.
// [동작] treatment 변형이면 실효 공제율·최근 대사 상태·2종 CTA 배너를, control 변형이면 간결한 퀵 바를 렌더링한다.
// [확인] src/app/page.test.tsx 및 e2e/dashboard.spec.ts로 검증한다.
// [한계] 읽기 전용 레이아웃 변형만 제공하며 정산 수치 계산에는 관여하지 않는다.

"use client";

import Link from "next/link";
import { Gauge, Scale } from "lucide-react";

interface OverviewAbBannerProps {
  readonly variant: string;
  readonly revision: unknown;
  readonly effectiveFeeRatePercent: string;
  readonly latestReconStatus: string | null;
  readonly showReconciliationCta: boolean;
  readonly observeVisibility: (element: HTMLElement | null) => void;
}

function resolveRevisionText(revision: unknown): string | null {
  return typeof revision === "string" && revision.trim().length > 0 ? revision : null;
}

export function OverviewAbBanner({
  variant,
  revision,
  effectiveFeeRatePercent,
  latestReconStatus,
  showReconciliationCta,
  observeVisibility,
}: OverviewAbBannerProps) {
  if (variant === "treatment") {
    const revisionText = resolveRevisionText(revision);
    return (
      <section
        ref={observeVisibility}
        data-testid="ab-treatment-insight-banner"
        data-track-section="ab-insight-banner"
        className="rounded-2xl border border-indigo-200/80 bg-gradient-to-r from-indigo-50/90 via-white to-emerald-50/70 px-5 py-4 flex flex-wrap items-center justify-between gap-4"
      >
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <span className="inline-flex items-center rounded-full bg-indigo-600 px-2.5 py-0.5 text-[10px] font-semibold text-white">
              OpenFeature A/B · treatment
            </span>
            {revisionText && (
              <span className="text-[11px] font-mono text-slate-500">api rev {revisionText}</span>
            )}
          </div>
          <p className="text-sm font-semibold text-slate-900">
            실효 공제율 {effectiveFeeRatePercent}% · 최근 3자 대사 상태{" "}
            <span className="text-indigo-700">{latestReconStatus ?? "미실행"}</span>
          </p>
          <p className="text-xs text-slate-600">
            읽기 전용 대시보드 실험 변형입니다(복식부기 원장 및 정산 금액 계산 불변).
          </p>
        </div>
        {showReconciliationCta && (
          <div className="flex items-center gap-2">
            <Link
              href="/reconciliation"
              data-track-id="ab-treatment-recon-cta"
              data-track-conversion="dashboard_ab_cta"
              className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-indigo-200 px-3 py-2 text-xs font-semibold text-indigo-700 hover:bg-indigo-50 transition"
            >
              <Scale className="h-3.5 w-3.5" />
              3자 대사 점검
            </Link>
            <Link
              href="/labs/concurrency"
              data-track-id="ab-treatment-lab-cta"
              data-track-conversion="dashboard_ab_cta"
              className="inline-flex items-center gap-1.5 rounded-xl bg-white border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition"
            >
              <Gauge className="h-3.5 w-3.5" />
              동시성 제어 실험실
            </Link>
          </div>
        )}
      </section>
    );
  }

  if (!showReconciliationCta) {
    return null;
  }

  return (
    <div
      ref={observeVisibility}
      data-testid="ab-control-quick-bar"
      data-track-section="ab-control-bar"
      className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200/80 bg-white px-4 py-2.5 text-xs text-slate-600"
    >
      <span>
        OpenFeature A/B · <strong className="text-slate-900">control</strong> · 당월 실효 공제율{" "}
        {effectiveFeeRatePercent}%
      </span>
      <Link
        href="/reconciliation"
        data-track-id="ab-control-recon-cta"
        data-track-conversion="dashboard_ab_cta"
        className="inline-flex items-center gap-1 font-semibold text-indigo-700 hover:text-indigo-900"
      >
        <Scale className="h-3.5 w-3.5" />
        3자 대사 바로가기
      </Link>
    </div>
  );
}
