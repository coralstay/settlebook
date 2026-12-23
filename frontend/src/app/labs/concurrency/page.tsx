// ---
// title: frontend/src/app/labs/concurrency/page.tsx
// description: '3자 대사 연결, Flyway·jOOQ·JPA 스키마 정합, 플러시·락 생명주기, PostgreSQL 18 락 지도 및 4축 A/B/C 동시성 제어 라이브 실험실 전용 페이지'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-23'
// ---
// [왜] 동시성 제어 4축 비교 실험실을 3자 차액 대사 화면과 분리된 독립 실험실 경로(/labs/concurrency)로 제공하되,
//   최상단에서 3자 대사와의 연결 고리를 먼저 설명하고 표준 HTTP REST로 A/B/C 비교 실험을 직접 실행할 수 있어야 한다.
// [동작] ConcurrencyLabConsole 클라이언트 컴포넌트를 렌더링해 1~5장 순서와 순수 HTTP 키셋 무한 스크롤을 제공한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 라이브 PostgreSQL 실험 실행은 관리자(TENANT_ADMIN) 및 chaos_simulator 권한이 활성화된 비운영 환경에서 수행한다.

"use client";

import Link from "next/link";
import { ArrowLeft, Compass, Receipt, Scale } from "lucide-react";
import { ConcurrencyLabConsole } from "@/components/concurrency-lab/concurrency-lab-console";

export default function ConcurrencyLabPage() {
  return (
    <div className="space-y-4" data-track-section="concurrency-lab-workspace">
      <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-2.5 flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="flex flex-wrap items-center gap-2 text-emerald-950">
          <Compass className="h-3.5 w-3.5 text-emerald-700" />
          <span className="font-semibold">엔지니어링 실험실 · 동시성 · 락 · 균형 검증</span>
          <span className="text-emerald-800/80">
            (대상 정산 기능: 누적 매출 누진 로열티, 동시 부분 환불, 3자 대사 및 회계 마감)
          </span>
        </div>
        <div className="flex items-center gap-2">
          <Link
            href="/orders"
            data-track-id="conc-lab-link-orders"
            className="inline-flex items-center gap-1 rounded-lg bg-white border border-emerald-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-emerald-50"
          >
            <Receipt className="h-3 w-3 text-indigo-600" />
            주문 · 환불 기능
          </Link>
          <Link
            href="/reconciliation"
            data-track-id="conc-lab-link-recon"
            className="inline-flex items-center gap-1 rounded-lg bg-white border border-emerald-200 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-emerald-50"
          >
            <Scale className="h-3 w-3 text-indigo-600" />
            3자 대사 기능
          </Link>
          <Link
            href="/labs"
            data-track-id="conc-lab-back-hub"
            className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-800 hover:underline"
          >
            <ArrowLeft className="h-3 w-3" />
            실험실 맵
          </Link>
        </div>
      </div>
      <ConcurrencyLabConsole />
    </div>
  );
}
