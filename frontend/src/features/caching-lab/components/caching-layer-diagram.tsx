// ---
// title: frontend/src/features/caching-lab/components/caching-layer-diagram.tsx
// description: '브라우저(L1)부터 PostgreSQL 18(L6)까지 6계층 캐싱 아키텍처·금액 no-store 경계·Key-Only 풀링 흐름 시각화 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 전 계층 캐싱 계층도에서 어느 계층이 금액 API를 차단하고 어느 계층이 설정·마감 월을 Key-Only Pull로
//   가속하는지 한눈에 이해할 수 있는 시각 구조가 필요하다.
// [동작] CACHING_LAYER_SPECS 6개 계층과 Key-Only Invalidation + Lazy Pull 4단계 흐름을 카드로 렌더링한다.
// [확인] src/app/labs/caching/page.test.tsx 및 Playwright E2E로 검증한다.
// [한계] 정적 계층 명세 표시 전용이며 실시간 적중률은 LiveTelemetryAndBenchmark가 표시한다.

"use client";

import { ArrowDown, Database, Layers, ShieldAlert } from "lucide-react";
import { CACHING_LAYER_SPECS, type CachingLayerSpec } from "@/features/caching-lab/model/caching-strategy-catalog";

function policyBadgeClass(policy: CachingLayerSpec["financialPolicy"]): string {
  if (policy === "FORBIDDEN_NO_STORE") return "bg-rose-50 text-rose-800 border-rose-200";
  if (policy === "PUBLIC_NON_SENSITIVE") return "bg-sky-50 text-sky-800 border-sky-200";
  if (policy === "CONFIG_AND_CLOSED_ONLY") return "bg-emerald-50 text-emerald-800 border-emerald-200";
  return "bg-indigo-50 text-indigo-800 border-indigo-200";
}

function policyBadgeLabel(policy: CachingLayerSpec["financialPolicy"]): string {
  if (policy === "FORBIDDEN_NO_STORE") return "금액 API 캐시 전면 금지 (no-store)";
  if (policy === "PUBLIC_NON_SENSITIVE") return "공개 비민감 자원만 Cache-Tag 허용";
  if (policy === "CONFIG_AND_CLOSED_ONLY") return "설정 3종 + 마감 월만 L4 허용";
  return "열린 금액·원장 단일 진실 원천 (SSOT)";
}

export function CachingLayerDiagram() {
  return (
    <section className="space-y-4" aria-label="6계층 캐싱 아키텍처 계층도">
      <div className="rounded-2xl border border-slate-200 bg-white p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Layers className="h-4 w-4 text-indigo-600" />
            <h3 className="text-sm font-bold text-slate-900">
              End-to-End 6계층 캐싱 계층도 (L1 브라우저 → L2 CDN → L3 Next.js → L4a Caffeine → L4b Valkey → L6 PostgreSQL 18)
            </h3>
          </div>
          <span className="inline-flex items-center gap-1 rounded-full bg-rose-50 border border-rose-200 px-2.5 py-0.5 text-[11px] font-semibold text-rose-800">
            <ShieldAlert className="h-3 w-3" />
            열린 금액·미마감 원장 = L1~L4 전면 우회 (ArchUnit 규칙 #44)
          </span>
        </div>

        <div className="space-y-2.5">
          {CACHING_LAYER_SPECS.map((layer, index) => (
            <div key={layer.layerCode} className="space-y-2">
              <article className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 grid grid-cols-1 lg:grid-cols-12 gap-3">
                <div className="lg:col-span-4 space-y-1.5">
                  <div className="flex items-center gap-2">
                    <span className="inline-flex items-center justify-center rounded-lg bg-slate-900 px-2 py-0.5 text-xs font-mono font-bold text-white">
                      {layer.layerCode}
                    </span>
                    <span className="text-[11px] font-semibold text-slate-500">{layer.scopeTag}</span>
                  </div>
                  <h4 className="text-sm font-bold text-slate-900">{layer.layerTitle}</h4>
                  <span
                    className={`inline-flex items-center rounded-md border px-2 py-0.5 text-[10px] font-semibold ${policyBadgeClass(layer.financialPolicy)}`}
                  >
                    {policyBadgeLabel(layer.financialPolicy)}
                  </span>
                </div>

                <div className="lg:col-span-4 space-y-1 text-xs">
                  <p className="font-semibold text-slate-800">
                    최선 목표: <span className="font-mono text-emerald-700">{layer.bestLatencyTarget}</span>
                  </p>
                  <p className="text-slate-600">
                    최악 상한: <span className="font-mono text-slate-800">{layer.worstWarmCeiling}</span>
                  </p>
                  <p className="text-[11px] text-slate-500">근거 표준: {layer.standardReference}</p>
                </div>

                <div className="lg:col-span-4 space-y-1 text-xs">
                  <p className="font-semibold text-slate-800">무효화 · 일관성 원리</p>
                  <p className="text-slate-600 leading-relaxed">{layer.invalidationMechanism}</p>
                  <p className="text-[11px] font-mono text-indigo-700 break-words">{layer.concreteImplementation}</p>
                </div>
              </article>
              {index < CACHING_LAYER_SPECS.length - 1 && (
                <div className="flex justify-center">
                  <ArrowDown className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                </div>
              )}
            </div>
          ))}
        </div>
      </div>

      <div className="rounded-2xl border border-indigo-200/80 bg-indigo-50/40 p-5 space-y-3">
        <div className="flex items-center gap-2">
          <Database className="h-4 w-4 text-indigo-700" />
          <h3 className="text-sm font-bold text-slate-900">
            Key-Only Invalidation + Lazy Pull 프로토콜 (페이로드 Push 0바이트)
          </h3>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-4 gap-3 text-xs">
          <div className="rounded-xl bg-white border border-indigo-100 p-3 space-y-1">
            <p className="font-bold text-indigo-900">1. 쓰기 트랜잭션 커밋</p>
            <p className="text-slate-600">PostgreSQL 저장 + V21 cache_versions 8바이트 에포크 +1 원자 증가</p>
          </div>
          <div className="rounded-xl bg-white border border-indigo-100 p-3 space-y-1">
            <p className="font-bold text-indigo-900">2. afterCommit 키만 전파</p>
            <p className="text-slate-600">페이로드 0B 키 신호만 Valkey Pub/Sub(NOLOOP) 또는 CDN Cache-Tag 발행</p>
          </div>
          <div className="rounded-xl bg-white border border-indigo-100 p-3 space-y-1">
            <p className="font-bold text-indigo-900">3. 수신 인스턴스 L4a 삭제</p>
            <p className="text-slate-600">다른 노드는 페이로드를 받지 않고 로컬 키만 즉시 무효화(순서 역전 차단)</p>
          </div>
          <div className="rounded-xl bg-white border border-indigo-100 p-3 space-y-1">
            <p className="font-bold text-indigo-900">4. 다음 읽기 시 1회 Pull</p>
            <p className="text-slate-600">실제 트래픽이 올 때 Single-Flight로 L4b(MGET) 또는 L6 DB에서 1회 풀링</p>
          </div>
        </div>
      </div>
    </section>
  );
}
