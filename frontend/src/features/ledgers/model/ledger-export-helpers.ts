// ---
// title: frontend/src/features/ledgers/model/ledger-export-helpers.ts
// description: '일별 정산·키셋 원장 스냅샷 조회 및 CSV 다운로드 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] useLedgersConsole 훅에서 스냅샷 조회 및 CSV 직렬화 다운로드를 순수 데이터 모델 헬퍼로 분리해
//   훅 길이와 중복 로직을 줄인다.
// [동작] CursorPoint와 FetchLedgerSnapshotOptions로 일별 정산·키셋 원장을 병렬 조회하고 CSV 다운로드를 트리거한다.
// [확인] src/app/ledgers/page.test.tsx 및 e2e/ledgers.spec.ts로 검증한다.
// [한계] 백엔드 15건 단위 키셋 페이지네이션과 CSV 상한(500일별/2,000전표)을 따른다.

import { apiClient, type DailySettlementView, type KeysetLedgerPage } from "@/api/client";
import { triggerCsvDownload } from "@/lib/csv-download";

export interface CursorPoint {
  readonly date: string | null;
  readonly id: string | null;
}

export const ROOT_CURSOR: CursorPoint = { date: null, id: null };

export interface FetchLedgerSnapshotOptions {
  readonly accessToken: string;
  readonly from: string;
  readonly to: string;
  readonly cursor: CursorPoint;
  readonly includeDaily: boolean;
  readonly signal: AbortSignal;
}

export async function fetchLedgerSnapshot({
  accessToken,
  from,
  to,
  cursor,
  includeDaily,
  signal,
}: FetchLedgerSnapshotOptions): Promise<{
  dailyRows: DailySettlementView[] | null;
  ledgerPage: KeysetLedgerPage;
}> {
  const ledgerQuery = { from, to, cursorDate: cursor.date, cursorId: cursor.id, limit: 15 };
  if (includeDaily) {
    const [dailyRows, ledgerPage] = await Promise.all([
      apiClient.listDailySettlements(accessToken, from, to, signal),
      apiClient.listLedgersKeyset(accessToken, ledgerQuery, signal),
    ]);
    return { dailyRows, ledgerPage };
  }
  const ledgerPage = await apiClient.listLedgersKeyset(accessToken, ledgerQuery, signal);
  return { dailyRows: null, ledgerPage };
}

export async function downloadLedgerReportCsv(
  accessToken: string,
  kind: "daily" | "ledgers",
  from: string,
  to: string
): Promise<string> {
  const csvText =
    kind === "daily"
      ? await apiClient.downloadDailySettlementsCsv(accessToken, from, to)
      : await apiClient.downloadLedgersCsv(accessToken, from, to);
  const prefix = kind === "daily" ? "daily-settlements" : "ledgers";
  const filename = `${prefix}_${from || "all"}_${to || "all"}.csv`;
  triggerCsvDownload(filename, csvText);
  return filename;
}
