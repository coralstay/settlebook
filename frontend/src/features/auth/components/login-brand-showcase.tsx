// ---
// title: frontend/src/features/auth/components/login-brand-showcase.tsx
// description: '로그인 화면 좌측의 Settlebook 아키텍처 신뢰 패널(RLS·복식부기·아웃박스·클라우드 보안) 프레젠테이션 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] LoginScreen(311줄)에서 정적 브랜드·아키텍처 신뢰 패널을 분리해 로그인 폼과 정적 소개 UI의 책임을 나눈다.
// [동작] 4대 핵심 아키텍처 카드, 3대 콘솔 액터 권한 요약 및 서울 리전 서버리스 푸터를 순수 프레젠테이션 컴포넌트로 렌더링한다.
// [확인] src/features/auth/components/login-screen.test.tsx 및 npm --prefix frontend run verify로 검증한다.
// [한계] 데스크톱 브레이크포인트(lg) 이상에서만 표시되며 상태나 이벤트를 갖지 않는다.

import { BookCheck, Cloud, Scale, ShieldCheck, Zap } from "lucide-react";

const ARCHITECTURE_HIGHLIGHTS = [
  {
    icon: ShieldCheck,
    title: "PostgreSQL 18 행 수준 보안 · Z3 증명",
    desc: "비슈퍼유저 NOBYPASSRLS 격리 및 85개 엔드포인트 RBAC 6정리 Z3 UNSAT 검증",
  },
  {
    icon: BookCheck,
    title: "불변 복식부기 · 1원 오차 불허",
    desc: "COMMIT 지연 균형 트리거와 누적 정수 안분·키 차집합 3자 대사(MATCHED ⇔ P = L)",
  },
  {
    icon: Zap,
    title: "Pub/Sub 원시 버퍼 · TLA+ 검증 아웃박스",
    desc: "SKIP LOCKED 리스·Read-Before-Retry·Resilience4j 회로 차단기(TLC 84,961상태)",
  },
  {
    icon: Cloud,
    title: "Cloud Run v2 서버리스 · 제로 트러스트",
    desc: "Direct VPC Egress · Nonce CSP · 실시간 JWT 회수 · 월 $10 비용 가드레일",
  },
] as const;

const CONSOLE_ACTOR_ROLES = [
  {
    role: "SUPER_ADMIN",
    scope: "고객사 온보딩 · 다중 테넌트 전환 · 전체 운영·감사",
  },
  {
    role: "TENANT_ADMIN",
    scope: "정산 규칙 발행 · 부분 환불 · 전표 재전송 · 3자 대사 · 회계 마감",
  },
  {
    role: "FINANCE_VIEWER",
    scope: "원장 · 주문 · 대사 · A/B 통계 읽기 전용 조회 및 CSV 내보내기",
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

      <div className="relative z-10 max-w-xl space-y-5">
        <div className="inline-flex items-center gap-2 rounded-full bg-emerald-500/10 border border-emerald-400/25 px-3.5 py-1 text-xs font-medium text-emerald-300">
          <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
          Cloud Run v2 (asia-northeast3) · PostgreSQL 18 · Pub/Sub 원시 버퍼
        </div>
        <h1 className="text-4xl font-bold leading-tight tracking-tight text-white">
          배달 매출 통합 정산부터
          <br />
          <span className="text-indigo-300">불변 복식부기·3자 대사</span>까지
        </h1>
        <p className="text-slate-300 text-sm leading-relaxed">
          배달 플랫폼 3사의 주문·취소·쿠폰 웹훅을 정규화하고, 고객사별 버전 정산 규칙으로
          원 단위 오차 없는 복식부기 원장과 외부 회계 전표를 생성·대사합니다.
        </p>

        <div className="grid grid-cols-2 gap-3 pt-1">
          {ARCHITECTURE_HIGHLIGHTS.map((item) => (
            <div
              key={item.title}
              className="rounded-xl border border-white/10 bg-white/[0.04] p-3.5 backdrop-blur-sm"
            >
              <item.icon className="h-4 w-4 text-indigo-300 mb-1.5" />
              <p className="text-xs font-semibold text-white">{item.title}</p>
              <p className="text-[11px] text-slate-400 mt-1 leading-relaxed">{item.desc}</p>
            </div>
          ))}
        </div>

        <div className="rounded-xl border border-white/10 bg-white/[0.03] p-3.5 space-y-2">
          <div className="flex items-center gap-1.5 text-[11px] font-semibold text-indigo-200">
            <Scale className="h-3.5 w-3.5" />
            콘솔 역할별 권한 경계 (역할 기반 접근 제어)
          </div>
          <div className="space-y-1.5">
            {CONSOLE_ACTOR_ROLES.map((actorRole) => (
              <div key={actorRole.role} className="flex items-baseline gap-2 text-[11px]">
                <span className="font-mono font-semibold text-emerald-300 shrink-0">{actorRole.role}</span>
                <span className="text-slate-300">{actorRole.scope}</span>
              </div>
            ))}
          </div>
        </div>
      </div>

      <div className="relative z-10 flex items-center justify-between text-xs text-slate-400 border-t border-white/10 pt-5">
        <span>Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Next.js 16 · Z3 · TLA+</span>
        <span>서울 리전 (asia-northeast3)</span>
      </div>
    </aside>
  );
}
