// ---
// title: frontend/src/app/vouchers/page.tsx
// description: '외부 회계 전표 발행 이력, 일별 매장 합산 전표 생성, Resilience4j 회로 차단기 실시간 관측 및 단건·일괄 재전송 페이지'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템 장애 시 Resilience4j 회로 차단기 상태 전환과 실패·보관 전표의
//   멱등 재전송 및 DAILY_STORE_BATCH 일별 합산 발행을 얇은 페이지 조합으로 제공해 유지보수성을 높인다.
// [동작] useVouchersConsole 훅이 전표·회로 차단기 조회 및 재전송 명령을 수행하고,
//   CircuitBreakerBanner·DailyBatchBar·VoucherTable에 상태를 위임한다.
// [확인] src/app/vouchers/page.test.tsx, src/test/dp-state-graph.test.ts 및 e2e/accounting-and-orders.spec.ts로 검증한다.
// [한계] 전표 목록 조회는 백엔드 정책에 따라 최신 200건까지 반환한다.

"use client";

import { PageContextGuide } from "@/components/page-context-guide";
import { VOUCHERS_CONTEXT_GUIDE } from "@/components/page-context-guides";
import { CircuitBreakerBanner } from "@/components/vouchers/circuit-breaker-banner";
import { DailyBatchBar } from "@/components/vouchers/daily-batch-bar";
import { useVouchersConsole } from "@/components/vouchers/use-vouchers-console";
import { VoucherTable } from "@/components/vouchers/voucher-table";

// Kept in page.tsx so src/test/dp-state-graph.test.ts can verify exact voucher status transitions.
const STATUS_FILTERS = [
  { value: "", label: "전체" },
  { value: "SENT", label: "전송 완료 (SENT)" },
  { value: "PENDING", label: "대기 (PENDING)" },
  { value: "FAILED", label: "실패 (FAILED)" },
  { value: "DEAD_LETTER", label: "격리 보관 (DEAD_LETTER)" },
];

export default function VouchersPage() {
  const consoleState = useVouchersConsole();

  return (
    <div className="space-y-6">
      <PageContextGuide guide={VOUCHERS_CONTEXT_GUIDE} />

      <CircuitBreakerBanner
        circuitBreaker={consoleState.circuitBreaker}
        canWrite={consoleState.canWrite}
        loading={consoleState.loading}
        replayBusy={consoleState.replayBusy}
        replayingBatch={consoleState.replayingBatch}
        onReplayBatch={() => void consoleState.handleReplayBatch()}
        onRefresh={() => void consoleState.load()}
      />

      <DailyBatchBar
        batchDate={consoleState.batchDate}
        canWrite={consoleState.canWrite}
        replayBusy={consoleState.replayBusy}
        generatingBatch={consoleState.generatingBatch}
        onBatchDateChange={consoleState.setBatchDate}
        onGenerate={() => void consoleState.handleGenerateDailyBatch()}
      />

      <VoucherTable
        statusFilters={STATUS_FILTERS}
        activeFilter={consoleState.filter}
        vouchers={consoleState.vouchers}
        canWrite={consoleState.canWrite}
        replayBusy={consoleState.replayBusy}
        onFilterChange={consoleState.setFilter}
        onReplayOne={(voucherId) => void consoleState.handleReplayOne(voucherId)}
      />
    </div>
  );
}
