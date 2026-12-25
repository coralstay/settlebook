// ---
// title: frontend/src/features/concurrency-lab/components/theory-and-architecture-sections.tsx
// description: '동시성 4축 실험실의 이론 서두(ACID·아웃박스·CAP·PACELC)와 1~3장 스키마 정합·JPA 플러시·PostgreSQL 18 락 지도 정적 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 동시성 실험실의 정적 교육·아키텍처 설명 섹션(서두 + 1~3장)을 상태 있는 라이브 실험 영역에서 분리해
//   불필요한 리렌더 범위를 줄이고 파일 가독성을 높인다.
// [동작] concurrency-lab-catalog의 정적 메타데이터를 받아 이론 배너와 1~3장 카드를 순수 렌더링한다.
// [확인] src/app/labs/concurrency/page.test.tsx 및 e2e/dp-exhaustive-paths.spec.ts로 검증한다.
// [한계] 카탈로그 정적 텍스트 렌더링 전용이며 API 호출을 포함하지 않는다.

"use client";

import Link from "next/link";
import { ArrowRight, BookOpen, Database, Layers, Scale, ShieldCheck } from "lucide-react";
import {
  JPA_FLUSH_TIMELINE,
  PG_ROW_LOCKS,
  SCHEMA_SYNC_STAGES,
  THEORETICAL_CONCEPTS,
} from "@/features/concurrency-lab/model/concurrency-lab-catalog";
import { cn } from "@/lib/format";

export function TheoryIntroBanner() {
  return (
    <section
      data-testid="concurrency-lab-why-reconciliation"
      className="rounded-2xl border border-indigo-200/80 bg-indigo-50/70 p-5 shadow-xs space-y-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="space-y-1.5 max-w-4xl">
          <div className="inline-flex items-center gap-1.5 rounded-full bg-indigo-100 px-2.5 py-0.5 text-[11px] font-bold text-indigo-800">
            <Scale className="h-3.5 w-3.5" />
            회계 정산 3자 대사 · 트랜잭션 경계 분리(아웃박스) · 동시성 제어(격리 수준·잠금·중복 차단) · CAP / PACELC 실험실
          </div>
          <h2 className="text-base font-bold text-slate-900">
            왜 3자 차액 대사, 트랜잭션 경계 분리(아웃박스 패턴), 동시성 제어는 한 몸인가?
          </h2>
          <p className="text-xs text-slate-700 leading-relaxed">
            이 실험은 배달 플랫폼 주문(1) ↔ Settlebook 불변 복식부기 원장(2) ↔ 외부 회계 전표(3)로 이어지는{" "}
            <strong>회계 정산 3자 대사</strong>를{" "}
            <strong>① 단일 데이터베이스 내부의 ACID 격리 수준·잠금 동시성 제어(실험 1 · 3)</strong>와{" "}
            <strong>② 외부 회계 연동의 트랜잭션 경계 분리(트랜잭션 아웃박스 패턴, 실험 2)</strong> 두 층위로 나누어,{" "}
            <strong>CAP · PACELC 정리</strong> 관점의 4축 트레이드오프(일관성·처리량·지연 시간·단순성)를 실제 PostgreSQL 18에서 실측 검증합니다.
          </p>
        </div>
        <Link
          href="/reconciliation"
          className="shrink-0 inline-flex items-center gap-1.5 rounded-xl border border-indigo-300 bg-white px-3.5 py-2 text-xs font-semibold text-indigo-700 hover:bg-indigo-50 transition"
        >
          3자 차액 대사 화면 보기
          <ArrowRight className="h-3.5 w-3.5" />
        </Link>
      </div>

      <div
        data-testid="concurrency-lab-theory-glossary"
        className="rounded-xl border border-indigo-200/80 bg-white/85 p-3.5 space-y-2.5"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-900">
            <BookOpen className="h-3.5 w-3.5 text-indigo-600" />
            먼저 알고 보는 핵심 용어와 이론적 근간
          </div>
          <span className="text-[11px] text-slate-500">
            단일 DB 내부(ACID · 격리 수준)와 외부 분산 경계(아웃박스 · CAP / PACELC)를 엄격히 구분합니다.
          </span>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-2.5 text-xs">
          {THEORETICAL_CONCEPTS.map((item) => (
            <div
              key={item.id}
              data-testid={`theory-term-${item.id}`}
              className="rounded-lg border border-slate-200/80 bg-white p-2.5 space-y-1"
            >
              <div className="flex flex-wrap items-center justify-between gap-1">
                <p className="font-bold text-slate-900 text-[11px]">{item.term}</p>
                <span className="rounded-full bg-indigo-50 px-2 py-0.5 text-[10px] font-semibold text-indigo-700">
                  {item.scopeBadge}
                </span>
              </div>
              <p className="text-[11px] text-slate-600 leading-relaxed">{item.summary}</p>
            </div>
          ))}
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs">
        <div className="rounded-xl border border-indigo-200/70 bg-white p-3 space-y-1">
          <p className="font-bold text-slate-900">① 주문 ↔ 원장 어긋남 (실험 1 · 단일 DB ACID 쓰기 잠금)</p>
          <p className="text-slate-600 leading-relaxed">
            동시 주문이 누진 매출을 잠금 없이 읽으면 쓰기 스큐(Write Skew)로 원장 로열티가 과소 기장되고, 과도한{" "}
            <code className="font-mono">FOR UPDATE</code>는 자식 외래 키(<code className="font-mono">FOR KEY SHARE</code>)까지 막아 평상시 지연 시간(L)을 키웁니다.
          </p>
        </div>
        <div className="rounded-xl border border-indigo-200/70 bg-white p-3 space-y-1">
          <p className="font-bold text-slate-900">② 원장 ↔ 외부 회계 어긋남 (실험 2 · 트랜잭션 경계 분리 · PA/EL)</p>
          <p className="text-slate-600 leading-relaxed">
            트랜잭션 안에서 외부 HTTP를 호출하면 외부 장애 시 가용성(A)과 <code className="font-mono">HikariCP</code> 풀이 함께 무너집니다.
            아웃박스·<code className="font-mono">Single-Flight</code>·선조회로 경계를 분리해 가용성과 저지연을 지킵니다.
          </p>
        </div>
        <div className="rounded-xl border border-indigo-200/70 bg-white p-3 space-y-1">
          <p className="font-bold text-slate-900">③ 3자 대사 판정 왜곡 (실험 3 · 격리 수준 + 최종 일관성 마감)</p>
          <p className="text-slate-600 leading-relaxed">
            활성 트래픽 중 <code className="font-mono">READ COMMITTED</code>로 집계하면 찢어진 읽기(Torn Read)가 발생하고,
            내부 테이블만 보면 웹훅 침묵 유실·외부 삭제·상쇄 불일치를 0원으로 오판해 2계층 외부 원천 차집합이 필수입니다.
          </p>
        </div>
      </div>
    </section>
  );
}

export function ArchitectureGuideChapters() {
  return (
    <>
      <section data-testid="chapter-1-schema-sync" className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex items-center gap-2">
          <Layers className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">
            1장. 왜 Flyway + jOOQ + Java Persistence API (자바 영속성 API)를 함께 쓰는가?
          </h2>
        </div>
        <p className="text-xs text-slate-600 leading-relaxed">
          Settlebook에서 <strong>jOOQ를 도입한 본질적 목적</strong>은 쿼리 작성 편의성(부수 효과)이 아니라,{" "}
          <strong>Flyway로 만든 실제 PostgreSQL 18 스키마를 코드 생성으로 그대로 끌어와 Java Persistence API 엔티티 스키마와 정합성을 맞추는 것</strong>
          입니다. 쿼리를 jOOQ로 작성하지 않더라도 이 정합 파이프라인이 스키마 드리프트를 컴파일·기동 단계에서 차단합니다.
        </p>

        <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
          {SCHEMA_SYNC_STAGES.map((stage) => (
            <div key={stage.step} className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2 text-xs">
              <div className="flex items-center justify-between gap-2">
                <span className="font-bold text-indigo-700">{stage.step}</span>
                <span className="rounded-md bg-white border border-slate-200 px-2 py-0.5 font-mono text-[10px] font-semibold text-slate-700">
                  {stage.tool}
                </span>
              </div>
              <p className="font-semibold text-slate-900">{stage.role}</p>
              <p className="text-slate-600 leading-relaxed">{stage.detail}</p>
              <p className="rounded-lg bg-indigo-50/80 border border-indigo-200/60 px-2.5 py-1.5 text-[11px] font-medium text-indigo-900">
                {stage.emphasis}
              </p>
            </div>
          ))}
        </div>
      </section>

      <section data-testid="chapter-2-flush-lifecycle" className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex items-center gap-2">
          <ShieldCheck className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">
            2장. em.save부터 flush · commit까지: JPA 락 획득·해제 시점과 jOOQ 혼용 경계
          </h2>
        </div>
        <p className="text-xs text-slate-600 leading-relaxed">
          락 점유 시간은 자바 코드의 줄 번호가 아니라 <strong>SQL이 실제로 PostgreSQL에 날아가는 시점(플러시 또는 즉시 실행)부터 트랜잭션 종료(COMMIT/ROLLBACK)까지</strong>입니다.{" "}
          <strong>flush()는 SQL을 전송해 DB 락을 잡는 시점이지 락을 푸는 시점이 아닙니다.</strong>
        </p>

        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-4 gap-3">
          {JPA_FLUSH_TIMELINE.map((item) => (
            <div key={item.step} className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 space-y-1.5 text-xs">
              <p className="font-bold text-slate-900">{item.step}</p>
              <p className="font-mono text-[11px] text-indigo-700">{item.call}</p>
              <div className="flex flex-wrap gap-1 pt-1">
                <span className="rounded bg-white border border-slate-200 px-1.5 py-0.5 text-[10px] font-semibold text-slate-700">
                  {item.sqlSent}
                </span>
                <span className="rounded bg-amber-100 px-1.5 py-0.5 text-[10px] font-bold text-amber-900">
                  {item.lockState}
                </span>
              </div>
              <p className="text-[11px] text-slate-600 leading-relaxed pt-1">{item.note}</p>
            </div>
          ))}
        </div>

        <div className="rounded-xl border border-amber-200 bg-amber-50/70 p-4 text-xs space-y-1.5">
          <p className="font-bold text-amber-900">jOOQ · JdbcTemplate과 JPA를 한 트랜잭션에 섞을 때 반드시 지키는 경계</p>
          <p className="text-amber-900/90 leading-relaxed">
            <strong>jOOQ와 JdbcTemplate은 쓰기 지연 없이 호출 즉시 SQL을 보내고 즉시 DB 락을 잡으며, Hibernate 1차 캐시를 거치지 않습니다.</strong>{" "}
            따라서 JPA <code className="font-mono">save()</code>만 하고 <code className="font-mono">flush()</code> 없이 jOOQ로 조회하면 방금 저장한 행이 보이지 않고,
            jOOQ로 수정한 뒤 JPA로 조회하면 1차 캐시의 옛날 값이 반환됩니다. Settlebook은 이 때문에 같은 트랜잭션 안에서
            JPA는 <strong>읽기 전용 또는 즉시 <code className="font-mono">saveAndFlush()</code></strong>로 제한하고 쓰기 파이프라인은 jOOQ로 분리했습니다.
          </p>
        </div>
      </section>

      <section data-testid="chapter-3-pg-locks" className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4">
        <div className="flex items-center gap-2">
          <Database className="h-4 w-4 text-indigo-600" />
          <h2 className="text-sm font-bold text-slate-900">
            3장. PostgreSQL 18 락 종류와 충돌 스펙트럼 (행 락 · 외래 키 · 자문 락 · 격리 수준)
          </h2>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-slate-200 text-[11px] font-semibold text-slate-500">
                <th className="py-2 pr-3">행 잠금 모드 (약 → 강)</th>
                <th className="py-2 px-2.5">동반 테이블 잠금</th>
                <th className="py-2 px-2.5">충돌하는 행 잠금</th>
                <th className="py-2 px-2.5">자식 외래 키(FOR KEY SHARE) 차단</th>
                <th className="py-2 pl-2.5">실무 용도</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {PG_ROW_LOCKS.map((row) => (
                <tr key={row.mode} className="align-top">
                  <td className="py-2.5 pr-3 font-mono font-bold text-slate-900">{row.mode}</td>
                  <td className="py-2.5 px-2.5 font-mono text-slate-600">{row.tableLock}</td>
                  <td className="py-2.5 px-2.5 text-slate-700">{row.conflictsWith}</td>
                  <td className="py-2.5 px-2.5">
                    <span
                      className={cn(
                        "inline-flex rounded-full px-2 py-0.5 text-[10px] font-bold",
                        row.fkKeyShareConflict ? "bg-rose-100 text-rose-800" : "bg-emerald-100 text-emerald-800"
                      )}
                    >
                      {row.fkKeyShareConflict ? "충돌 (대기 유발)" : "비충돌 (병렬 허용)"}
                    </span>
                  </td>
                  <td className="py-2.5 pl-2.5 text-slate-600">{row.usage}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs">
          <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 space-y-1">
            <p className="font-bold text-slate-900">내부 구현: 튜플 헤더 + transactionid</p>
            <p className="text-slate-600 leading-relaxed">
              PostgreSQL은 행 락을 메모리가 아니라 힙 튜플 헤더(<code className="font-mono">xmax</code>·<code className="font-mono">MultiXactId</code>)에 기록하고,
              충돌 시 <code className="font-mono">Lock:tuple</code> → <code className="font-mono">Lock:transactionid</code>로 선행 커밋을 대기합니다.
            </p>
          </div>
          <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 space-y-1">
            <p className="font-bold text-slate-900">대기 제어 · 자문 잠금 · 격리 수준</p>
            <p className="text-slate-600 leading-relaxed">
              큐 워커는 <code className="font-mono">FOR UPDATE SKIP LOCKED</code>로 대기 없이 분담하고,
              3자 대사는 <code className="font-mono">REPEATABLE READ</code> 스냅샷 + 비차단 <code className="font-mono">pg_try_advisory_xact_lock</code>으로 409 즉시 거절합니다.
            </p>
          </div>
          <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 space-y-1">
            <p className="font-bold text-slate-900">테이블 8단계 · 타임아웃 안전장치</p>
            <p className="text-slate-600 leading-relaxed">
              일반 DML은 <code className="font-mono">ACCESS SHARE</code>/<code className="font-mono">ROW EXCLUSIVE</code>로 비충돌이지만{" "}
              <code className="font-mono">ALTER TABLE(ACCESS EXCLUSIVE)</code>은 전부 차단합니다. Settlebook은{" "}
              <code className="font-mono">deadlock_timeout(1s)</code> &lt; <code className="font-mono">lock_timeout(5s)</code>로 교착(40P01)과 대기 초과(55P03)를 분리합니다.
            </p>
          </div>
        </div>
      </section>
    </>
  );
}
