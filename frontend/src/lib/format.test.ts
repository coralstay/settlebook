// ---
// title: frontend/src/lib/format.test.ts
// description: '원화 금액·축약 단위·만분율·한국 시각 포맷터의 경계값·비유한수 안전성 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 정산 대시보드와 복식부기 원장의 금액·수수료율·시각 포맷터가 NaN·Infinity·음수·억 단위에서도 깨지지 않아야 한다.
// [동작] formatKrw, formatCompactKrw, formatBps, formatKstDateTime, cn의 정상·경계·오류 입력을 단언한다.
// [확인] npm --prefix frontend test 실행으로 검증한다.
// [한계] 다중 통화·다국어 로케일은 현재 지원 범위 밖이다.

import { describe, expect, it } from "vitest";
import { cn, formatBps, formatCompactKrw, formatKrw, formatKstDateTime } from "./format";

describe("format utilities", () => {
  it("formats KRW amounts safely including null, NaN, and Infinity", () => {
    expect(formatKrw(32500)).toBe("32,500원");
    expect(formatKrw(-1200)).toBe("-1,200원");
    expect(formatKrw(null)).toBe("0원");
    expect(formatKrw(undefined)).toBe("0원");
    expect(formatKrw(Number.NaN)).toBe("0원");
    expect(formatKrw(Number.POSITIVE_INFINITY)).toBe("0원");
  });

  it("formats compact KRW amounts and guards non-finite values", () => {
    expect(formatCompactKrw(9500)).toBe("9,500원");
    expect(formatCompactKrw(150_000)).toBe("15만");
    expect(formatCompactKrw(-250_000_000)).toBe("-2.50억");
    expect(formatCompactKrw(Number.NaN)).toBe("0원");
    expect(formatCompactKrw(Number.NEGATIVE_INFINITY)).toBe("0원");
  });

  it("formats basis points and guards non-finite values", () => {
    expect(formatBps(680)).toBe("6.80%");
    expect(formatBps(0)).toBe("0.00%");
    expect(formatBps(Number.NaN)).toBe("0.00%");
  });

  it("formats ISO timestamps in Asia/Seoul timezone", () => {
    expect(formatKstDateTime("2026-12-14T00:00:00Z")).toBe("2026-12-14 09:00:00");
    expect(formatKstDateTime(null)).toBe("-");
    expect(cn("a", false, null, undefined, "b")).toBe("a b");
  });
});
