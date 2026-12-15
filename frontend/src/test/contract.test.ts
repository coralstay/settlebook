// ---
// title: frontend/src/test/contract.test.ts
// description: 'OpenAPI 계약 검사기(src/test/contract.ts)가 필드 이름·타입·형식·필수·상태 코드·쿼리 위반을 실제로 잡는지 확인하는 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-15'
// ---
// [왜] 검사기가 느슨하면 모든 계약 테스트가 거짓 통과하므로, 검사기 자체가 위반을 잡는다는 것을 고정해야 한다.
// [동작] 준비: 올바른 값과 일부러 어긋난 값 → 실행: checkSchema·checkRequest·checkResponse·findOperation → 단언: 올바른 값은
//   0건, 이름 바뀐 필드·누락 필드·잘못된 타입·uuid/date 형식 오류·범위 초과·선언 안 된 쿼리·없는 상태 코드는 위반으로 보고.
// [확인] cd frontend && npx vitest run src/test/contract.test.ts
// [한계] 검사 규칙의 해석(응답 null 허용 등)은 contract.ts 머리말 [한계]를 따른다.

import { describe, expect, it } from "vitest";
import { makeSession, makeVoucher, uuid } from "./builders";
import { checkRequest, checkResponse, checkSchema, findOperation } from "./contract";

describe("contract checker", () => {
  it("matches path templates and extracts path parameters", () => {
    const matched = findOperation("POST", `/api/v1/vouchers/${uuid(7)}/replay`);
    expect(matched?.template).toBe("/api/v1/vouchers/{voucherId}/replay");
    expect(matched?.pathParams).toEqual({ voucherId: uuid(7) });
    expect(findOperation("DELETE", "/api/v1/vouchers")).toBeNull();
  });

  it("accepts a correct response and nulls for any field", () => {
    expect(checkSchema("VoucherView", makeVoucher())).toEqual([]);
    expect(checkSchema("VoucherView", makeVoucher({ externalVoucherNo: null, sentAt: null, lastError: null }))).toEqual([]);
  });

  it("reports renamed, missing, mistyped and badly formatted fields", () => {
    const { totalAmountKrw, ...rest } = makeVoucher();
    const renamed = { ...rest, totalAmount: totalAmountKrw };
    expect(checkSchema("VoucherView", renamed)).toEqual([
      'VoucherView: 계약 필드 "totalAmountKrw" 누락',
      'VoucherView: 계약에 없는 필드 "totalAmount"',
    ]);
    expect(checkSchema("VoucherView", makeVoucher({ id: "voucher-1" }))).toEqual(['VoucherView/id: must match format "uuid"']);
    expect(checkSchema("VoucherView", { ...makeVoucher(), attemptCount: "3" })).toEqual(["VoucherView/attemptCount: must be integer"]);
    expect(checkSchema("VoucherView", makeVoucher({ businessDate: "2026/12/14" }))).toEqual(['VoucherView/businessDate: must match format "date"']);
  });

  it("checks request bodies with the contract's own required list and bounds", () => {
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "admin@settlebook.dev", password: "pw" })).toEqual([]);
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "admin@settlebook.dev" })).toEqual([
      'POST /api/v1/auth/login 요청 본문: 계약 필드 "password" 누락',
    ]);
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "not-an-email", password: "pw", remember: true })).toEqual([
      'POST /api/v1/auth/login 요청 본문: 계약에 없는 필드 "remember"',
      'POST /api/v1/auth/login 요청 본문/email: must match format "email"',
    ]);
  });

  it("checks query parameters against declared names and formats", () => {
    expect(checkRequest("GET", "/api/v1/reports/ledgers", { from: "2026-12-01", to: "2026-12-15", limit: "15" }, null)).toEqual([]);
    expect(checkRequest("GET", "/api/v1/reports/ledgers", { cursorId: "e-10", limit: "abc", page: "2" }, null)).toEqual([
      'GET /api/v1/reports/ledgers: 계약에 없는 쿼리 파라미터 "page"',
      'GET /api/v1/reports/ledgers query.cursorId="e-10": must match format "uuid"',
      'GET /api/v1/reports/ledgers query.limit="abc": must be integer',
    ]);
  });

  it("checks response status codes and only allows problem-detail error bodies", () => {
    expect(checkResponse("POST", "/api/v1/auth/refresh", 200, makeSession())).toEqual([]);
    expect(checkResponse("POST", "/api/v1/auth/logout", 204, null)).toEqual([
      "POST /api/v1/auth/logout 204 응답: 계약에 없는 상태 코드 (계약: 200)",
    ]);
    expect(checkResponse("POST", "/api/v1/auth/refresh", 401, { detail: "No refresh cookie" })).toEqual([]);
    expect(checkResponse("GET", "/api/v1/vouchers", 502, "<html>bad gateway</html>")).toEqual([
      "GET /api/v1/vouchers 502 응답: 오류 응답은 RFC 9457 문제 상세({detail: string}) 모양이어야 함",
    ]);
    expect(checkResponse("GET", "/api/v1/unknown", 200, {})).toEqual(["GET /api/v1/unknown: 계약에 없는 API"]);
  });
});
