// ---
// title: frontend/src/features/auth/components/login-brand-showcase.tsx
// description: '로그인 화면 좌측의 Settlebook 아키텍처 신뢰 패널(RLS·복식부기·아웃박스·클라우드 보안) 프레젠테이션 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] LoginScreen(311줄)에서 정적 브랜드·아키텍처 신뢰 패널을 분리해 로그인 폼과 정적 소개 UI의 책임을 나눈다.
// [동작] 4대 핵심 아키텍처 카드와 서울 리전 기술 스택 푸터를 순수 프레젠테이션 컴포넌트로 렌더링한다.
// [확인] src/features/auth/components/login-screen.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 데스크톱 브레이크포인트(lg) 이상에서만 표시되며 상태나 이벤트를 갖지 않는다.

import { BookCheck, Cloud, ShieldCheck, Zap } from "lucide-react";

const ARCHITECTURE_HIGHLIGHTS = [
  {
    icon: ShieldCheck,
    title: "PostgreSQL 18 행 수준 보안",
    desc: "비슈퍼유저 NOBYPASSRLS로 고객사 데이터 완전 격리",
  },
  {
    icon: BookCheck,
    title: "불변 복식부기 · 역분개",
    desc: "COMMIT 지연 트리거로 차변=대변 수학적 균형 강제",
  },
  {
    icon: Zap,
    title: "트랜잭션 아웃박스 · Pub/Sub",
    desc: "SKIP LOCKED 리스와 Resilience4j 회로 차단기 격리",
  },
  {
    icon: Cloud,
    title: "Google Cloud 네이티브 보안",
    desc: "Cloud Armor WAF · Secret Manager · Workload Identity",
  },
] as const;

export function LoginBrandShowcase() {
  return (
    <aside className="hidden lg:flex lg:col-span-7 flex-col justify-between bg-slate-950 text-white p-12 relative overflow-hidden">
      <div
        className="pointer-events-none absolute -top-24 -right-24 h-96 w-96 rounded-full opacity-25 blur-3xl"
        style={{ background: "radial-gradient(circle, #6366f1 0%, transparent 70%)" }}
      />
      <div
        className="pointer-events-none absolute -bottom-32 -left-24 h-96 w-96 rounded-full opacity-20 blur-3xl"
        style={{ background: "radial-gradient(circle, #10b981 0%, transparent 70%)" }}
      />

      <div className="relative z-10 flex items-center gap-3">
        <div className="h-10 w-10 rounded-xl bg-indigo-500/20 border border-indigo-400/30 flex items-center justify-center">
          <BookCheck className="h-5 w-5 text-indigo-300" />
        </div>
        <div>
          <p className="text-lg font-semibold tracking-tight">Settlebook</p>
          <p className="text-xs text-slate-400">Multi-Tenant Delivery Settlement &amp; Double-Entry ERP</p>
        </div>
      </div>

      <div className="relative z-10 max-w-xl space-y-6">
        <div className="inline-flex items-center gap-2 rounded-full bg-emerald-500/10 border border-emerald-400/25 px-3.5 py-1 text-xs font-medium text-emerald-300">
          <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
          Google Kubernetes Engine Autopilot · PostgreSQL 18 Live
        </div>
        <h1 className="text-4xl font-bold leading-tight tracking-tight text-white">
          배달 매출 통합 정산부터
          <br />
          <span className="text-indigo-300">불변 복식부기·회계 전표화</span>까지
        </h1>
        <p className="text-slate-300 text-sm leading-relaxed">
          복수 배달 플랫폼의 상이한 주문·취소·쿠폰 이벤트를 정규화하고, 고객사별 버전 정산 규칙으로
          원 단위 오차 없는 복식부기 원장과 외부 회계 전표를 자동 생성·대사합니다.
        </p>

        <div className="grid grid-cols-2 gap-3 pt-2">
          {ARCHITECTURE_HIGHLIGHTS.map((item) => (
            <div
              key={item.title}
              className="rounded-xl border border-white/10 bg-white/[0.04] p-4 backdrop-blur-sm"
            >
              <item.icon className="h-4 w-4 text-indigo-300 mb-2" />
              <p className="text-xs font-semibold text-white">{item.title}</p>
              <p className="text-[11px] text-slate-400 mt-1 leading-relaxed">{item.desc}</p>
            </div>
          ))}
        </div>
      </div>

      <div className="relative z-10 flex items-center justify-between text-xs text-slate-400 border-t border-white/10 pt-5">
        <span>Spring Boot 4.2 · Java 25 · Next.js 16 · jOOQ · ArchUnit</span>
        <span>서울 리전 (asia-northeast3)</span>
      </div>
    </aside>
  );
}
