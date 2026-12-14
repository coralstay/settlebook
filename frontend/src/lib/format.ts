// ---
// title: frontend/src/lib/format.ts
// description: '원화 금액·베이시스 포인트·한국 시각 포맷팅 및 조건부 클래스 결합 유틸리티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 복식부기 원장과 정산 대시보드 전반에서 정수 원화 금액, 만분율 수수료(bps), 시각 표기를
//   일관된 한국 회계 표기법으로 통일해 가독성과 열 정렬을 유지한다.
// [동작] 정수 원화 금액을 천 단위 콤마·축약 한글 단위(만/억)로 변환하고, bps 값을 퍼센트 문자열로,
//   ISO 타임스탬프를 Asia/Seoul 기준 YYYY-MM-DD HH:mm:ss 문자열로 포맷한다.
// [확인] npm run build(Next.js TypeScript 검사 및 프로덕션 빌드)로 검증한다.
// [한계] 한국 원화(KRW) 정수 단위와 Asia/Seoul 시간대에 특화되어 있으며 다중 통화 포맷은 지원하지 않는다.

export function formatKrw(value: number | null | undefined): string {
  const n = typeof value === "number" && Number.isFinite(value) ? value : 0;
  return `${Math.round(n).toLocaleString("ko-KR")}원`;
}

export function formatCompactKrw(value: number): string {
  const n = typeof value === "number" && Number.isFinite(value) ? value : 0;
  const abs = Math.abs(n);
  const sign = n < 0 ? "-" : "";
  if (abs >= 100_000_000) {
    return `${sign}${(abs / 100_000_000).toFixed(2)}억`;
  }
  if (abs >= 10_000) {
    return `${sign}${Math.round(abs / 10_000).toLocaleString("ko-KR")}만`;
  }
  return `${sign}${Math.round(abs).toLocaleString("ko-KR")}원`;
}

export function formatBps(bps: number): string {
  const n = typeof bps === "number" && Number.isFinite(bps) ? bps : 0;
  return `${(n / 100).toFixed(2)}%`;
}

export function formatKstDateTime(iso: string | null | undefined): string {
  if (!iso) return "-";
  try {
    return new Intl.DateTimeFormat("sv-SE", {
      timeZone: "Asia/Seoul",
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hour12: false,
    }).format(new Date(iso));
  } catch {
    return iso.slice(0, 19).replace("T", " ");
  }
}

export function todayKstIso(): string {
  return new Intl.DateTimeFormat("sv-SE", {
    timeZone: "Asia/Seoul",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
}

export function monthStartKstIso(): string {
  const today = todayKstIso();
  return `${today.slice(0, 8)}01`;
}

export function cn(...classes: Array<string | false | null | undefined>): string {
  return classes.filter(Boolean).join(" ");
}
