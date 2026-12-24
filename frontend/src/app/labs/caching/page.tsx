// ---
// title: frontend/src/app/labs/caching/page.tsx
// description: '브라우저~PostgreSQL 18 6계층 캐싱 전략·실시간 관측·라이브 스탬피드/Key-Only 풀링 벤치마크 실험실 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 기능 메뉴와 분리된 엔지니어링 실험실 경로(/labs/caching)에서 6계층 캐싱 아키텍처,
//   글로벌 금융 API 보안 근거, 실시간 적중률·PostgreSQL 버퍼 히트율, 라이브 벤치마크를 제공해야 한다.
// [동작] 상단 내비게이션 연결 배너와 CachingLabConsole을 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx 및 e2e/labs-ux-and-seo.spec.ts로 검증한다.
// [한계] 라이브 벤치마크 실행 버튼은 TENANT_ADMIN·SUPER_ADMIN 권한 세션에서만 활성화된다.

"use client";

import Link from "next/link";
import { ArrowLeft, Compass, Scale, Sliders } from "lucide-react";
import { CachingLabConsole } from "@/components/caching-lab/caching-lab-console";

export default function CachingLabPage() {
  return (
    <div className="space-y-4" data-track-section="caching-lab-workspace">
      <div className="rounded-xl border border-indigo-200 bg-indigo-50/70 px-4 py-2.5 flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="flex flex-wrap items-center gap-2 text-indigo-950">
          <Compass className="h-3.5 w-3.5 text-indigo-700" />
          <span className="font-semibold">엔지니어링 실험실 · 6계층 캐싱 전략 · Key-Only 풀링</span>
          <span className="text-indigo-800/80">
            (대상 정산 기능: 정산 규칙 스냅샷, 마감 월 일별 정산 요약, 공개 포털 CDN 태그)
          </span>
        </div>
        <div className="flex items-center gap-2">
          <Link
            href="/rules"
            data-track-id="caching-lab-link-rules"
            className="inline-flex items-center gap-1 rounded-lg bg-white border border-indigo-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-indigo-50"
          >
            <Sliders className="h-3 w-3 text-indigo-600" />
            정산 규칙 기능
          </Link>
          <Link
            href="/reconciliation"
            data-track-id="caching-lab-link-recon"
            className="inline-flex items-center gap-1 rounded-lg bg-white border border-indigo-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-indigo-50"
          >
            <Scale className="h-3 w-3 text-indigo-600" />
            회계 마감 · 대사 기능
          </Link>
          <Link
            href="/labs"
            data-track-id="caching-lab-back-hub"
            className="inline-flex items-center gap-1 text-[11px] font-semibold text-indigo-800 hover:underline"
          >
            <ArrowLeft className="h-3 w-3" />
            실험실 맵
          </Link>
        </div>
      </div>
      <CachingLabConsole />
    </div>
  );
}
