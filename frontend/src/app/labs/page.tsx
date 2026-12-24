// ---
// title: frontend/src/app/labs/page.tsx
// description: '정산 서비스 핵심 기능과 동시성·락·대차균형·카오스·UX A/B 엔지니어링 실험을 1:1 대조하는 실험실 허브 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 운영용 정산 기능 메뉴와 엔지니어링 실험 메뉴를 분리한 뒤, 각 정산 기능에서 어떤 동시성 현상·락·
//   대차 균형·장애 복구·UX A/B 실험을 검증하는지 한 화면에서 탐색할 수 있는 진입 허브가 필요하다.
// [동작] FEATURE_LAB_MAPPINGS 카탈로그를 2단(좌: 정산 서비스 기능, 우: 동시성/장애 현상·해결책·실험실 실행)
//   카드로 렌더링하고, 하단에 SEO·GEO(robots.txt·sitemap.xml·llms.txt) 점검 링크를 제공한다.
// [확인] src/app/labs/page.test.tsx 및 Playwright 내비게이션·SEO E2E로 검증한다.
// [한계] 실험 실행 자체는 각 전용 실험실 라우트에서 수행하며 본 페이지는 구조 매핑과 진입점 역할에 집중한다.

"use client";

import Link from "next/link";
import { ArrowRight, Compass, ExternalLink, FlaskConical, Globe, ShieldCheck } from "lucide-react";
import { useAuth } from "@/components/auth-provider";
import { FEATURE_LAB_MAPPINGS, SEO_GEO_ENDPOINTS } from "@/components/labs/feature-lab-matrix";

export default function LabsHubPage() {
  const { hasFeature } = useAuth();
  const isLabEnabled = (href: string): boolean => {
    if (href === "/labs/simulator") return hasFeature("chaos_simulator");
    if (href === "/labs/concurrency") return hasFeature("reconciliation_audit");
    return true;
  };
  return (
    <div className="space-y-6" data-track-section="labs-hub">
      <section className="rounded-2xl border border-emerald-200/80 bg-gradient-to-r from-emerald-50/80 via-white to-indigo-50/70 p-6">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-2 max-w-3xl">
            <div className="inline-flex items-center gap-1.5 rounded-full bg-emerald-600 px-3 py-1 text-[11px] font-semibold text-white">
              <Compass className="h-3.5 w-3.5" />
              엔지니어링 실험실 · 기능 ↔ 장애/락/균형 매트릭스
            </div>
            <h2 className="text-xl font-bold text-slate-900">
              정산 서비스 기능과 엔지니어링 검증 실험을 분리해 관리합니다
            </h2>
            <p className="text-xs leading-relaxed text-slate-600">
              좌측 메뉴는 실제 정산 업무 화면(<strong>정산 서비스 기능</strong>)과 기술 검증 화면(
              <strong>엔지니어링 실험실</strong>)으로 분리되어 있습니다. 아래 표에서 각 정산 기능이 직면하는
              동시성 경합·락 선택·대차 균형·장애 복구·A/B UX 실험을 바로 대조하고 실행할 수 있습니다.
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            {hasFeature("reconciliation_audit") && (
              <Link
                href="/labs/concurrency"
                data-track-id="labs-hub-open-concurrency"
                className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-semibold text-white hover:bg-slate-800 transition"
              >
                <FlaskConical className="h-3.5 w-3.5 text-emerald-400" />
                동시성 4축 실험실
              </Link>
            )}
            <Link
              href="/labs/ux-analytics"
              data-track-id="labs-hub-open-ux-ab"
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 transition"
            >
              UX 태깅 · A/B 리포트
              <ArrowRight className="h-3.5 w-3.5" />
            </Link>
            <Link
              href="/labs/caching"
              data-track-id="labs-hub-open-caching"
              className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-emerald-700 transition"
            >
              6계층 캐싱 전략 실험실
              <ArrowRight className="h-3.5 w-3.5" />
            </Link>
          </div>
        </div>
      </section>

      <section className="grid grid-cols-1 gap-4" aria-label="기능과 엔지니어링 실험 매핑">
        {FEATURE_LAB_MAPPINGS.map((item) => (
          <article
            key={item.id}
            className="rounded-2xl border border-slate-200 bg-white p-5 shadow-xs grid grid-cols-1 lg:grid-cols-12 gap-5"
          >
            <div className="lg:col-span-4 space-y-2 lg:border-r lg:border-slate-100 lg:pr-5">
              <span className="inline-flex items-center rounded-md bg-indigo-50 border border-indigo-200 px-2 py-0.5 text-[10px] font-bold text-indigo-700 uppercase tracking-wider">
                정산 서비스 기능
              </span>
              <h3 className="text-sm font-bold text-slate-900">{item.featureTitle}</h3>
              <p className="text-xs leading-relaxed text-slate-600">{item.featureSummary}</p>
              <div className="pt-1">
                <Link
                  href={item.featureHref}
                  data-track-id={`${item.trackId}-feature`}
                  className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-700 hover:text-indigo-900"
                >
                  기능 화면으로 이동 ({item.featureHref})
                  <ArrowRight className="h-3.5 w-3.5" />
                </Link>
              </div>
            </div>

            <div className="lg:col-span-8 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="inline-flex items-center rounded-md bg-emerald-50 border border-emerald-200 px-2 py-0.5 text-[10px] font-bold text-emerald-800 uppercase tracking-wider">
                  실험 검증 · 현상 / 락 / 균형
                </span>
                {isLabEnabled(item.labHref) ? (
                  <Link
                    href={item.labHref}
                    data-track-id={item.trackId}
                    data-track-conversion="labs_hub_launch"
                    className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 transition"
                  >
                    {item.labTitle}
                    <ArrowRight className="h-3.5 w-3.5" />
                  </Link>
                ) : (
                  <span className="inline-flex items-center rounded-xl bg-slate-100 px-3 py-1.5 text-xs font-semibold text-slate-500">
                    기능 권한 비활성화
                  </span>
                )}
              </div>

              <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs">
                <div className="rounded-xl bg-rose-50/70 border border-rose-200/70 p-3 space-y-1">
                  <p className="font-bold text-rose-900">발생 가능한 장애 · 경합 현상</p>
                  <p className="text-rose-800/90 leading-relaxed">{item.failurePhenomenon}</p>
                </div>
                <div className="rounded-xl bg-slate-50 border border-slate-200 p-3 space-y-1">
                  <p className="font-bold text-slate-900">적용한 락 · 격리 · 해결책</p>
                  <p className="text-slate-700 leading-relaxed">{item.engineeringSolution}</p>
                </div>
                <div className="rounded-xl bg-emerald-50/60 border border-emerald-200/70 p-3 space-y-1">
                  <p className="font-bold text-emerald-900 inline-flex items-center gap-1">
                    <ShieldCheck className="h-3.5 w-3.5" />
                    정합성 · 균형 실측 기준
                  </p>
                  <p className="text-emerald-800/90 leading-relaxed">{item.balanceOrSloGuarantee}</p>
                </div>
              </div>
            </div>
          </article>
        ))}
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-5 space-y-3" data-track-section="seo-geo-check">
        <div className="flex items-center gap-2">
          <Globe className="h-4 w-4 text-indigo-600" />
          <h3 className="text-sm font-bold text-slate-900">
            SEO · GEO(Generative Engine Optimization) 구현 엔드포인트 점검
          </h3>
        </div>
        <p className="text-xs text-slate-600 leading-relaxed">
          Settlebook은 상용 과장 문구 대신 오픈 엔지니어링 프로젝트 정체성에 맞춘 메타데이터, Schema.org JSON-LD,
          사이트맵, 그리고 생성형 AI 검색기용 <code className="font-mono text-indigo-700">/llms.txt</code>·
          <code className="font-mono text-indigo-700">/llms-full.txt</code> 정본을 제공합니다.
        </p>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-2.5">
          {SEO_GEO_ENDPOINTS.map((ep) => (
            <a
              key={ep.href}
              href={ep.href}
              target="_blank"
              rel="noopener noreferrer"
              data-track-id={`seo-check-${ep.label}`}
              className="rounded-xl border border-slate-200 bg-slate-50/70 hover:bg-indigo-50/60 hover:border-indigo-200 p-3 transition flex flex-col justify-between gap-1.5"
            >
              <div className="flex items-center justify-between text-xs font-mono font-semibold text-slate-900">
                <span>{ep.label}</span>
                <ExternalLink className="h-3 w-3 text-slate-400" />
              </div>
              <p className="text-[11px] text-slate-600 leading-snug">{ep.purpose}</p>
            </a>
          ))}
        </div>
      </section>
    </div>
  );
}
