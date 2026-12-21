// ---
// title: frontend/src/components/concurrency-lab/concurrency-lab-console.tsx
// description: '서두 이론 용어(ACID·아웃박스·CAP·PACELC) 및 3자 대사 연결 도입, 고정 4축 무게중심 게이지, 1~3장 스키마·플러시·PostgreSQL 락 지도, 4장 A/B/C 라이브 비교 실행, 5장 HTTP 키셋 무한 스크롤 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] 동시성 경합과 제어 해법(격리 수준·잠금·중복 선차단·트랜잭션 경계 분리)을 3자 차액 대사의 원인 구조부터 시작해
//   Flyway→jOOQ↔JPA 스키마 정합, em.save→flush→commit 락 생명주기, PostgreSQL 18 락 종류까지 순서대로 이해한 뒤,
//   gRPC 별도 포트 없이 표준 HTTP REST로 A/B/C 무게중심 실험을 직접 돌려
//   트레이드오프 4축(일관성·처리량·지연 시간·단순성)의 변화를 눈으로 검증해야 한다.
// [동작] ① 최상단 이론·용어 서두(ACID·아웃박스·CAP·PACELC) 및 3자 대사 연결 배너·/reconciliation 링크, ② sticky 4축 무게중심 게이지,
//   ③ 1~3장 아키텍처·플러시·PostgreSQL 락 스펙트럼, ④ POST /api/v1/experiments/concurrency-lab/run으로 EXP1~EXP3 A/B/C 실측 실행 및
//   나란히 4축 비교표 출력, ⑤ GET /api/v1/experiments/concurrency-lab/runs + IntersectionObserver 순수 HTTP 키셋 무한 스크롤.
// [확인] src/app/concurrency-lab/page.test.tsx(Vitest) 및 e2e/dp-exhaustive-paths.spec.ts(Playwright 1-스위치·무한 스크롤)로 검증한다.
// [한계] 라이브 실행은 비운영 환경(settlebook.experiment.enabled=true)과 관리자(TENANT_ADMIN) 권한에서 동작하며 운영에서는 참조 결과 열람만 허용한다.

"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertTriangle,
  ArrowRight,
  BookOpen,
  CheckCircle2,
  Database,
  FlaskConical,
  Gauge,
  History,
  Layers,
  Lock,
  Play,
  RefreshCw,
  Scale,
  ShieldCheck,
  XCircle,
} from "lucide-react";
import {
  apiClient,
  type ConcurrencyLabExperimentId,
  type ConcurrencyLabRunRecordView,
  type ConcurrencyLabVariantId,
  type ConcurrencyLabVariantResultView,
  type SingleConcurrencyLabExperimentId,
  type SingleConcurrencyLabVariantId,
} from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  CONCURRENCY_LAB_EXPERIMENTS,
  CONCURRENCY_LAB_EXPERIMENTS_BY_ID,
  JPA_FLUSH_TIMELINE,
  PG_ROW_LOCKS,
  SCHEMA_SYNC_STAGES,
  THEORETICAL_CONCEPTS,
  simplicityGradeLabel,
} from "@/components/concurrency-lab/concurrency-lab-catalog";
import { cn, formatKstDateTime } from "@/lib/format";

const HISTORY_PAGE_SIZE = 3;
const VARIANT_ORDER: readonly SingleConcurrencyLabVariantId[] = ["A", "B", "C"];

export function ConcurrencyLabConsole() {
  const { session, canWrite, hasFeature, notify } = useAuth();
  const [selectedExp, setSelectedExp] = useState<SingleConcurrencyLabExperimentId>("EXP1");
  const [focusedVariant, setFocusedVariant] = useState<SingleConcurrencyLabVariantId>("C");
  const [historyFilter, setHistoryFilter] = useState<ConcurrencyLabExperimentId>("ALL");

  const [runningKey, setRunningKey] = useState<string | null>(null);
  const [latestByKey, setLatestByKey] = useState<Record<string, ConcurrencyLabVariantResultView>>({});

  // Pure HTTP REST keyset cursor infinite scroll state (no gRPC port required)
  const [historyItems, setHistoryItems] = useState<ConcurrencyLabRunRecordView[]>([]);
  const [historyHasNext, setHistoryHasNext] = useState(false);
  const [historyCursorSeq, setHistoryCursorSeq] = useState(0);
  const [historyTotalCount, setHistoryTotalCount] = useState(0);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const accessTokenRef = useRef<string | null>(session?.accessToken ?? null);
  const loadingHistoryRef = useRef(false);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const userId = session?.userId ?? null;
  const canExecuteLab = canWrite && hasFeature("chaos_simulator");

  useEffect(() => {
    accessTokenRef.current = session?.accessToken ?? null;
  }, [session?.accessToken]);

  const absorbResults = useCallback((records: ConcurrencyLabRunRecordView[]) => {
    setLatestByKey((prev) => {
      const next = { ...prev };
      // Process oldest-to-newest so newer runs overwrite older entries for the same EXP+Variant
      for (const rec of [...records].reverse()) {
        for (const res of rec.results) {
          next[`${res.experimentId}:${res.variant}`] = res;
        }
      }
      return next;
    });
  }, []);

  const loadHistoryPage = useCallback(
    async (cursorSeq: number, replace: boolean, filterExp: ConcurrencyLabExperimentId) => {
      const token = accessTokenRef.current;
      if (!token || loadingHistoryRef.current) return;
      loadingHistoryRef.current = true;
      setLoadingHistory(true);
      try {
        const page = await apiClient.listConcurrencyLabRuns(token, {
          cursorSeq,
          limit: HISTORY_PAGE_SIZE,
          experimentId: filterExp,
        });
        setHistoryHasNext(page.hasNext);
        setHistoryCursorSeq(page.nextCursorSeq);
        setHistoryTotalCount(page.totalCount);
        setHistoryItems((prev) => {
          if (replace) return page.items;
          const existingSeqs = new Set(prev.map((item) => item.seq));
          return [...prev, ...page.items.filter((item) => !existingSeqs.has(item.seq))];
        });
        absorbResults(page.items);
      } catch (err) {
        notify("error", err instanceof Error ? err.message : "동시성 제어 4축 실험 이력 조회에 실패했습니다.");
      } finally {
        loadingHistoryRef.current = false;
        setLoadingHistory(false);
      }
    },
    [absorbResults, notify]
  );

  // Initial load + reload on filter change
  useEffect(() => {
    if (!userId) return;
    void loadHistoryPage(0, true, historyFilter);
  }, [userId, historyFilter, loadHistoryPage]);

  // IntersectionObserver infinite scroll sentinel
  useEffect(() => {
    const node = sentinelRef.current;
    if (!node || !historyHasNext || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting) && !loadingHistoryRef.current) {
          void loadHistoryPage(historyCursorSeq, false, historyFilter);
        }
      },
      { rootMargin: "120px" }
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [historyHasNext, historyCursorSeq, historyFilter, loadHistoryPage]);

  async function handleRun(experimentId: ConcurrencyLabExperimentId, variant: ConcurrencyLabVariantId) {
    if (!session || !canExecuteLab || runningKey !== null) return;
    const key = `${experimentId}:${variant}`;
    setRunningKey(key);
    try {
      const record = await apiClient.runConcurrencyLab(session.accessToken, experimentId, variant);
      absorbResults([record]);
      if (variant !== "COMPARE_ALL") {
        setFocusedVariant(variant);
      }
      if (experimentId !== "ALL") {
        setSelectedExp(experimentId);
      }
      const passCount = record.results.filter((r) => r.axes.consistencyPassed).length;
      notify(
        "success",
        `${experimentId} (${variant}) 실측 완료 · 일관성 통과 ${passCount}/${record.results.length} · ${record.totalDurationMs}ms`
      );
      await loadHistoryPage(0, true, historyFilter);
    } catch (err) {
      notify("error", err instanceof Error ? err.message : "동시성 제어 4축 실험 실행에 실패했습니다.");
    } finally {
      setRunningKey(null);
    }
  }

  const activeMeta = CONCURRENCY_LAB_EXPERIMENTS_BY_ID[selectedExp];

  const activeResults = useMemo(() => {
    return VARIANT_ORDER.map((v) => latestByKey[`${selectedExp}:${v}`] ?? null);
  }, [latestByKey, selectedExp]);

  const focusedResult =
    latestByKey[`${selectedExp}:${focusedVariant}`] ??
    activeResults.find((r) => r !== null) ??
    null;

  return (
    <div className="space-y-6">
      {/* TOP INTRO BANNER: Theoretical Foundations (ACID · Outbox · CAP · PACELC) & 3-Way Reconciliation Link */}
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

        {/* Concise Core Terminology & Theoretical Grounding */}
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

      {/* STICKY 4-AXIS TRADE-OFF GAUGE HEADER */}
      <section
        data-testid="sticky-4axis-header"
        aria-label="트레이드오프 4축 무게중심 고정 헤더"
        className="sticky top-16 z-20 rounded-2xl border border-slate-200/80 bg-white/95 backdrop-blur-md p-4 shadow-sm space-y-3"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Gauge className="h-4 w-4 text-indigo-600" />
            <h2 className="text-xs font-bold text-slate-900">
              트레이드오프 4축 무게중심 실시간 게이지 — {activeMeta.shortTitle} ·{" "}
              <span className="text-indigo-700">{focusedResult?.variantTitle ?? `${focusedVariant}안`}</span>
            </h2>
          </div>
          <div className="inline-flex items-center gap-1" role="group" aria-label="무게중심 전략 미리보기 선택">
            {VARIANT_ORDER.map((v) => (
              <button
                key={v}
                type="button"
                data-testid={`focus-variant-${v}`}
                aria-pressed={focusedVariant === v}
                onClick={() => setFocusedVariant(v)}
                className={cn(
                  "rounded-lg px-2.5 py-1 text-[11px] font-bold border transition cursor-pointer",
                  focusedVariant === v
                    ? "bg-indigo-600 border-indigo-600 text-white"
                    : "bg-slate-50 border-slate-200 text-slate-600 hover:border-indigo-300"
                )}
              >
                {v}안 보기
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-2 xl:grid-cols-4 gap-2.5">
          {/* Axis 1: Consistency */}
          <div
            data-testid="axis-gauge-CONSISTENCY"
            className={cn(
              "rounded-xl border px-3 py-2.5",
              focusedResult?.axes.consistencyPassed === false
                ? "border-rose-300 bg-rose-50/70"
                : "border-emerald-200 bg-emerald-50/60"
            )}
          >
            <div className="flex items-center justify-between gap-1">
              <span className="text-[11px] font-bold text-slate-800">1. 일관성 (Consistency)</span>
              <span
                className={cn(
                  "rounded px-1.5 py-0.2 font-mono text-[10px] font-bold",
                  focusedResult?.axes.consistencyPassed === false
                    ? "bg-rose-200 text-rose-800"
                    : "bg-emerald-200 text-emerald-800"
                )}
              >
                {focusedResult ? (focusedResult.axes.consistencyPassed ? "PASS · 0위반" : `FAIL · ${focusedResult.axes.consistencyViolations}위반`) : "대기"}
              </span>
            </div>
            <p className="mt-1 text-[11px] font-semibold text-slate-800 line-clamp-2">
              {focusedResult?.axes.consistencySummary ?? "실험을 실행하거나 기준 결과를 확인하세요."}
            </p>
          </div>

          {/* Axis 2: Throughput */}
          <div data-testid="axis-gauge-THROUGHPUT" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
            <div className="flex items-center justify-between gap-1">
              <span className="text-[11px] font-bold text-slate-800">2. 처리량 (Throughput)</span>
              <span className="rounded bg-indigo-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-indigo-800 tabular-nums">
                {focusedResult ? `${focusedResult.axes.throughputOpsPerSec}건/초` : "-"}
              </span>
            </div>
            <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
              {focusedResult?.axes.throughputSummary ?? "-"}
            </p>
          </div>

          {/* Axis 3: Latency */}
          <div data-testid="axis-gauge-LATENCY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
            <div className="flex items-center justify-between gap-1">
              <span className="text-[11px] font-bold text-slate-800">3. 지연 시간 (Latency)</span>
              <span className="rounded bg-amber-100 px-1.5 py-0.2 font-mono text-[10px] font-bold text-amber-800 tabular-nums">
                {focusedResult ? `p95 ${focusedResult.axes.latencyP95Ms}ms` : "-"}
              </span>
            </div>
            <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
              {focusedResult?.axes.latencySummary ?? "-"}
            </p>
          </div>

          {/* Axis 4: Simplicity */}
          <div data-testid="axis-gauge-SIMPLICITY" className="rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5">
            <div className="flex items-center justify-between gap-1">
              <span className="text-[11px] font-bold text-slate-800">4. 단순성 (Simplicity)</span>
              <span className="rounded bg-slate-200 px-1.5 py-0.2 font-mono text-[10px] font-bold text-slate-700">
                {focusedResult ? simplicityGradeLabel(focusedResult.axes.simplicityGrade) : "-"}
              </span>
            </div>
            <p className="mt-1 text-[11px] text-slate-700 line-clamp-2">
              {focusedResult?.axes.simplicitySummary ?? "-"}
            </p>
          </div>
        </div>
      </section>

      {/* CHAPTER 1: Flyway -> jOOQ <-> JPA Schema Alignment */}
      <section
        data-testid="chapter-1-schema-sync"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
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
            <div
              key={stage.step}
              className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2 text-xs"
            >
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

      {/* CHAPTER 2: JPA em.save -> flush -> commit Lock Lifecycle vs jOOQ Boundary */}
      <section
        data-testid="chapter-2-flush-lifecycle"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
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
            <div
              key={item.step}
              className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 space-y-1.5 text-xs"
            >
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

      {/* CHAPTER 3: PostgreSQL 18 Lock Taxonomy Map */}
      <section
        data-testid="chapter-3-pg-locks"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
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
                        row.fkKeyShareConflict
                          ? "bg-rose-100 text-rose-800"
                          : "bg-emerald-100 text-emerald-800"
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

      {/* CHAPTER 4: Live 4-Axis Weight-Focus Comparison Lab (Pure HTTP REST JSON) */}
      <section
        data-testid="chapter-4-live-lab"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-5"
      >
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <FlaskConical className="h-4 w-4 text-indigo-600" />
              <h2 className="text-sm font-bold text-slate-900">
                4장. 트레이드오프 4축 무게중심 라이브 비교 실험실 (PostgreSQL 18 · 표준 HTTP REST)
              </h2>
            </div>
            <p className="text-xs text-slate-500">
              별도 gRPC 포트 없이 표준 HTTP JSON API로 실제 PostgreSQL 18에서 A안·B안·C안을 직접 실행해 어느 축을 얻고 어느 축을 내주는지 비교합니다.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={!canExecuteLab || runningKey !== null}
              onClick={() => void handleRun(selectedExp, "COMPARE_ALL")}
              className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-40 transition cursor-pointer"
            >
              {canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {runningKey === `${selectedExp}:COMPARE_ALL`
                ? `${selectedExp} A·B·C 실행 중...`
                : `${selectedExp} A·B·C 3종 동시 비교 실행`}
            </button>
            <button
              type="button"
              disabled={!canExecuteLab || runningKey !== null}
              onClick={() => void handleRun("ALL", "COMPARE_ALL")}
              className="inline-flex items-center gap-1.5 rounded-xl border border-indigo-200 bg-indigo-50 px-3.5 py-2 text-xs font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 transition cursor-pointer"
            >
              {canExecuteLab ? <Play className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {runningKey === "ALL:COMPARE_ALL" ? "전체 9종 실측 중..." : "전체 3개 실험(9종) 일괄 실행"}
            </button>
          </div>
        </div>

        {!canExecuteLab && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs font-medium text-amber-800">
            읽기 전용 권한이거나 시뮬레이터 기능이 비활성화되어 실측 비교 결과 열람만 가능합니다. 직접 실행은 관리자(TENANT_ADMIN) 계정에서 수행할 수 있습니다.
          </div>
        )}

        {/* Experiment Switcher Tabs (EXP1 / EXP2 / EXP3) */}
        <div className="flex flex-wrap gap-2" role="tablist" aria-label="4축 비교 실험 선택">
          {CONCURRENCY_LAB_EXPERIMENTS.map((exp) => {
            const active = selectedExp === exp.id;
            return (
              <button
                key={exp.id}
                type="button"
                role="tab"
                data-testid={`exp-tab-${exp.id}`}
                aria-selected={active}
                onClick={() => setSelectedExp(exp.id)}
                className={cn(
                  "rounded-xl border px-3.5 py-2 text-xs font-semibold transition cursor-pointer",
                  active
                    ? "bg-indigo-600 border-indigo-600 text-white shadow-xs"
                    : "bg-slate-50 border-slate-200 text-slate-700 hover:border-indigo-300"
                )}
              >
                {exp.shortTitle}
              </button>
            );
          })}
        </div>

        {/* Selected Experiment Context Box */}
        <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-1.5 text-xs">
          <p className="font-bold text-slate-900">{activeMeta.title}</p>
          <p className="text-slate-600">
            <span className="font-semibold text-slate-800">3자 대사 영향: </span>
            {activeMeta.reconciliationLink}
          </p>
          <p className="text-slate-600">
            <span className="font-semibold text-slate-800">동일 워크로드 조건: </span>
            {activeMeta.workloadSummary}
          </p>
        </div>

        {/* A / B / C Side-by-Side Comparison Cards */}
        <div className="grid grid-cols-1 xl:grid-cols-3 gap-4">
          {VARIANT_ORDER.map((variantId, idx) => {
            const result = activeResults[idx];
            const vMeta = activeMeta.variants[variantId];
            const isFocused = focusedVariant === variantId;
            const isRunningThis =
              runningKey === `${selectedExp}:${variantId}` ||
              runningKey === `${selectedExp}:COMPARE_ALL` ||
              runningKey === "ALL:COMPARE_ALL";

            return (
              <article
                key={`${selectedExp}-${variantId}`}
                data-testid={`variant-card-${selectedExp}-${variantId}`}
                onClick={() => setFocusedVariant(variantId)}
                className={cn(
                  "rounded-2xl border p-4 flex flex-col justify-between space-y-3 transition cursor-pointer",
                  isFocused
                    ? "border-indigo-500 bg-indigo-50/30 ring-2 ring-indigo-500/15"
                    : "border-slate-200 bg-white hover:border-indigo-300"
                )}
              >
                <div className="space-y-3">
                  <div className="flex items-start justify-between gap-2">
                    <div className="space-y-1">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="rounded-md bg-indigo-100 px-2 py-0.5 font-mono text-[11px] font-bold text-indigo-800">
                          {variantId}안
                        </span>
                        <span className="rounded-full bg-slate-100 border border-slate-200 px-2 py-0.5 text-[10px] font-semibold text-slate-600">
                          {vMeta.focus}
                        </span>
                      </div>
                      <h3 className="text-xs font-bold text-slate-900">
                        {result?.variantTitle ?? vMeta.label}
                      </h3>
                    </div>

                    <button
                      type="button"
                      disabled={!canExecuteLab || runningKey !== null}
                      onClick={(e) => {
                        e.stopPropagation();
                        void handleRun(selectedExp, variantId);
                      }}
                      className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1.5 text-[11px] font-semibold text-indigo-700 hover:bg-indigo-100 disabled:opacity-40 cursor-pointer"
                    >
                      {canExecuteLab ? <Play className="h-3 w-3" /> : <Lock className="h-3 w-3" />}
                      {isRunningThis ? "실행 중..." : `${variantId}안 실행`}
                    </button>
                  </div>

                  <p className="text-[11px] text-slate-600 leading-relaxed">
                    <span className="font-semibold text-slate-800">제어 전략: </span>
                    {result?.controlStrategy ?? vMeta.shortDesc}
                  </p>

                  {result ? (
                    <div className="space-y-2 text-xs">
                      {/* 4-Axis Scorecard inside card */}
                      <div className="rounded-xl border border-slate-200 bg-white divide-y divide-slate-100">
                        <div className="p-2.5 flex items-start justify-between gap-2">
                          <span className="font-semibold text-slate-600 shrink-0">1. 일관성</span>
                          <span
                            className={cn(
                              "text-right font-semibold",
                              result.axes.consistencyPassed ? "text-emerald-700" : "text-rose-700"
                            )}
                          >
                            {result.axes.consistencyPassed ? "PASS · " : "FAIL(실격) · "}
                            {result.axes.consistencySummary}
                          </span>
                        </div>
                        <div className="p-2.5 flex items-start justify-between gap-2">
                          <span className="font-semibold text-slate-600 shrink-0">2. 처리량</span>
                          <span className="text-right text-slate-800">{result.axes.throughputSummary}</span>
                        </div>
                        <div className="p-2.5 flex items-start justify-between gap-2">
                          <span className="font-semibold text-slate-600 shrink-0">3. 지연 시간</span>
                          <span className="text-right text-slate-800">{result.axes.latencySummary}</span>
                        </div>
                        <div className="p-2.5 flex items-start justify-between gap-2">
                          <span className="font-semibold text-slate-600 shrink-0">4. 단순성</span>
                          <span className="text-right text-amber-800">
                            [{simplicityGradeLabel(result.axes.simplicityGrade)}] {result.axes.simplicitySummary}
                          </span>
                        </div>
                      </div>

                      {/* Raw PostgreSQL Metrics */}
                      <div className="flex flex-wrap gap-1">
                        {Object.entries(result.rawMetrics).map(([k, v]) => (
                          <span
                            key={k}
                            className="inline-flex items-center gap-1 rounded bg-slate-100 border border-slate-200 px-1.5 py-0.5 font-mono text-[10px] text-slate-700"
                          >
                            <span className="text-slate-500">{k}=</span>
                            <span className="font-bold text-slate-900">{v}</span>
                          </span>
                        ))}
                      </div>

                      {/* Concrete Observations */}
                      <ul className="space-y-1 text-[11px] text-slate-600 list-disc pl-4">
                        {result.observations.map((obs, oIdx) => (
                          <li key={oIdx}>{obs}</li>
                        ))}
                      </ul>
                    </div>
                  ) : (
                    <div className="rounded-xl border border-dashed border-slate-200 p-4 text-center text-[11px] text-slate-500">
                      {loadingHistory ? "실측 데이터를 불러오는 중..." : `${variantId}안 실행 버튼을 눌러 실제 PostgreSQL 18 결과를 측정하세요.`}
                    </div>
                  )}
                </div>

                {result && (
                  <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-[10px] text-slate-500 font-mono">
                    <span className="inline-flex items-center gap-1">
                      {result.axes.consistencyPassed ? (
                        <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
                      ) : (
                        <AlertTriangle className="h-3.5 w-3.5 text-rose-600" />
                      )}
                      {result.axes.consistencyPassed ? "일관성 통과" : "일관성 위반"}
                    </span>
                    <span>소요 {result.durationMs}ms</span>
                  </div>
                )}
              </article>
            );
          })}
        </div>
      </section>

      {/* CHAPTER 5: Pure HTTP Keyset Cursor Infinite Scroll History */}
      <section
        data-testid="chapter-5-infinite-history"
        className="bg-white rounded-2xl border border-slate-200/80 p-6 shadow-xs space-y-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <History className="h-4 w-4 text-indigo-600" />
            <h2 className="text-sm font-bold text-slate-900">
              5장. 누적 4축 실험 실행 이력 (표준 HTTP 키셋 커서 무한 스크롤)
            </h2>
            <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-semibold text-slate-600 tabular-nums">
              {historyItems.length} / {historyTotalCount}건 로드됨
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="이력 실험 필터">
            {(["ALL", "EXP1", "EXP2", "EXP3"] as const).map((item) => (
              <button
                key={item}
                type="button"
                aria-pressed={historyFilter === item}
                onClick={() => setHistoryFilter(item)}
                className={cn(
                  "rounded-full px-2.5 py-1 text-[11px] font-semibold border transition cursor-pointer",
                  historyFilter === item
                    ? "bg-indigo-600 border-indigo-600 text-white"
                    : "bg-white border-slate-200 text-slate-600 hover:bg-slate-50"
                )}
              >
                {item === "ALL" ? "전체 실험" : item}
              </button>
            ))}
          </div>
        </div>

        {historyItems.length === 0 ? (
          <p className="py-8 text-center text-xs text-slate-500">
            {loadingHistory ? "실행 이력을 불러오는 중..." : "조건에 맞는 실행 이력이 없습니다."}
          </p>
        ) : (
          <div className="space-y-3">
            {historyItems.map((run) => (
              <div
                key={run.seq}
                data-testid={`concurrencylab-history-seq-${run.seq}`}
                className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2.5 text-xs"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-mono text-[11px] font-bold text-slate-500">#{run.seq}</span>
                    <span className="rounded-md bg-indigo-50 border border-indigo-200 px-2 py-0.5 font-mono text-[11px] font-bold text-indigo-700">
                      {run.experimentId} · {run.variant}
                    </span>
                    <span className="font-mono text-[11px] text-slate-500">{run.runId}</span>
                  </div>
                  <span className="font-mono text-[11px] text-slate-500 tabular-nums">
                    {run.totalDurationMs}ms · {formatKstDateTime(run.executedAt)}
                  </span>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-3 gap-2">
                  {run.results.map((res) => (
                    <div
                      key={`${run.seq}-${res.experimentId}-${res.variant}`}
                      className="rounded-lg border border-slate-200 bg-white p-2.5 space-y-1 text-[11px]"
                    >
                      <div className="flex items-center justify-between gap-1">
                        <span className="font-bold text-slate-900">
                          {res.experimentId} · {res.variant}안
                        </span>
                        <span
                          className={cn(
                            "inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.2 text-[10px] font-bold",
                            res.axes.consistencyPassed
                              ? "bg-emerald-100 text-emerald-700"
                              : "bg-rose-100 text-rose-700"
                          )}
                        >
                          {res.axes.consistencyPassed ? (
                            <CheckCircle2 className="h-3 w-3" />
                          ) : (
                            <XCircle className="h-3 w-3" />
                          )}
                          {res.axes.consistencyPassed ? "PASS" : "FAIL"}
                        </span>
                      </div>
                      <p className="text-slate-600 truncate">{res.axes.consistencySummary}</p>
                      <p className="font-mono text-[10px] text-slate-500">
                        {res.axes.throughputOpsPerSec}건/초 · p95 {res.axes.latencyP95Ms}ms · 단순성 {res.axes.simplicityGrade}
                      </p>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Keyset Infinite Scroll Sentinel & Accessible Load-More Trigger */}
        <div ref={sentinelRef} data-testid="concurrencylab-scroll-sentinel" className="pt-2 flex items-center justify-center">
          {historyHasNext ? (
            <button
              type="button"
              disabled={loadingHistory}
              onClick={() => void loadHistoryPage(historyCursorSeq, false, historyFilter)}
              className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-4 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50 cursor-pointer"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", loadingHistory && "animate-spin")} />
              {loadingHistory
                ? "다음 키셋 페이지 불러오는 중..."
                : `이전 실행 이력 더 불러오기 (cursorSeq < ${historyCursorSeq})`}
            </button>
          ) : (
            <p className="text-[11px] font-medium text-slate-500">
              모든 4축 실험 이력을 불러왔습니다 ({historyItems.length}건 · 키셋 커서 끝)
            </p>
          )}
        </div>
      </section>
    </div>
  );
}
