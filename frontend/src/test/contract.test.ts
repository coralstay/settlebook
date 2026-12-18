// ---
// title: frontend/src/test/contract.test.ts
// description: 'OpenAPI 계약 검사기(src/test/contract.ts)의 동등 분할·3값 경계값·엄격한 null 허용·상태 코드·쿼리 위반 차단 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-17'
// ---
// [왜] 계약 검사기가 느슨하거나 경계값에서 off-by-one 오류가 있으면 모든 프론트엔드 계약 테스트가 거짓 통과한다.
//   ISO/IEC/IEEE 29119-4(동등 분할·3값 경계값 분석)와 Khorikov AAA 원칙에 따라 검사기 자체의 차단 능력을 고정한다.
// [동작] 준비: 유효·경계·위반 DTO/요청/응답 샘플 → 실행: findOperation·checkSchema·checkRequest·checkResponse →
//   단언: 정상 및 유효 경계(0, 12 등)는 0건, null 위반·허용되지 않은 열거값·경계 이탈(-1, 13)·이름 변경·형식 오류·
//   계약 외 쿼리·잘못된 상태 코드(200 vs 204/201)는 정확한 위반 메시지로 차단됨.
// [확인] cd frontend && npx vitest run src/test/contract.test.ts
// [한계] 검사 대상 범위와 /sim/* 제외 경계는 contract.ts 머리말 [한계]를 따른다.

import { describe, expect, it } from "vitest";
import { makeRuleSpec, makeSession, makeVoucher, uuid } from "./builders";
import { checkRequest, checkResponse, checkSchema, findOperation } from "./contract";

describe("OpenAPI contract checker (ISO/IEC/IEEE 29119-4 EP & 3-Value BVA)", () => {
  it("matches parameterized path templates and returns null for undeclared HTTP methods", () => {
    // Arrange
    const voucherId = uuid(7);

    // Act
    const matched = findOperation("POST", `/api/v1/vouchers/${voucherId}/replay`);
    const undeclared = findOperation("DELETE", "/api/v1/vouchers");

    // Assert
    expect(matched?.template).toBe("/api/v1/vouchers/{voucherId}/replay");
    expect(matched?.pathParams).toEqual({ voucherId });
    expect(undeclared).toBeNull();
  });

  it.each(["SENT", "PENDING", "FAILED", "DEAD_LETTER"] as const)(
    "accepts every declared VoucherView.status enum value (%s) and nullable fields",
    (status) => {
      // Arrange
      const voucher = makeVoucher({ status, externalVoucherNo: null, sentAt: null, lastError: null });

      // Act
      const violations = checkSchema("VoucherView", voucher);

      // Assert
      expect(violations).toEqual([]);
    }
  );

  it("rejects null on non-null fields and rejects undeclared enum members", () => {
    // Arrange
    const nullId = { ...makeVoucher(), id: null };
    const nullStatus = { ...makeVoucher(), status: null };
    const unknownStatus = { ...makeVoucher(), status: "UNKNOWN" };

    // Act & Assert
    expect(checkSchema("VoucherView", nullId)).toEqual(["VoucherView/id: must be string"]);
    expect(checkSchema("VoucherView", nullStatus)).toEqual([
      "VoucherView/status: must be string",
      "VoucherView/status: must be equal to one of the allowed values",
    ]);
    expect(checkSchema("VoucherView", unknownStatus)).toEqual([
      "VoucherView/status: must be equal to one of the allowed values",
    ]);
  });

  it.each([
    { cutoffHour: -1, valid: false, label: "below minimum (min-1)" },
    { cutoffHour: 0, valid: true, label: "exact minimum (min)" },
    { cutoffHour: 1, valid: true, label: "above minimum (min+1)" },
    { cutoffHour: 11, valid: true, label: "below maximum (max-1)" },
    { cutoffHour: 12, valid: true, label: "exact maximum (max)" },
    { cutoffHour: 13, valid: false, label: "above maximum (max+1)" },
  ])("enforces 3-value boundary-value analysis on SettlementRuleSpec.businessDayCutoffHour=$cutoffHour ($label)", ({ cutoffHour, valid }) => {
    // Arrange
    const spec = makeRuleSpec({ businessDayCutoffHour: cutoffHour });

    // Act
    const violations = checkSchema("SettlementRuleSpec", spec);

    // Assert
    if (valid) {
      expect(violations).toEqual([]);
    } else {
      expect(violations.length).toBeGreaterThan(0);
    }
  });

  it.each([
    { attemptCount: -1, valid: false },
    { attemptCount: 0, valid: true },
    { attemptCount: 1, valid: true },
  ])("enforces lower boundary on VoucherView.attemptCount=$attemptCount", ({ attemptCount, valid }) => {
    // Arrange
    const voucher = makeVoucher({ attemptCount });

    // Act
    const violations = checkSchema("VoucherView", voucher);

    // Assert
    expect(violations.length === 0).toBe(valid);
  });

  it("reports renamed, missing, mistyped, and badly formatted fields", () => {
    // Arrange
    const { totalAmountKrw, ...rest } = makeVoucher();
    const renamed = { ...rest, totalAmount: totalAmountKrw };

    // Act & Assert
    expect(checkSchema("VoucherView", renamed)).toEqual([
      'VoucherView: 계약 필드 "totalAmountKrw" 누락',
      'VoucherView: 계약에 없는 필드 "totalAmount"',
    ]);
    expect(checkSchema("VoucherView", makeVoucher({ id: "voucher-1" }))).toEqual(['VoucherView/id: must match format "uuid"']);
    expect(checkSchema("VoucherView", { ...makeVoucher(), attemptCount: "3" })).toEqual(["VoucherView/attemptCount: must be integer"]);
    expect(checkSchema("VoucherView", makeVoucher({ businessDate: "2026/12/14" }))).toEqual(['VoucherView/businessDate: must match format "date"']);
  });

  it("validates request bodies including required fields, optional $ref fields, and additionalProperties=false", () => {
    // Arrange
    const validSampleOrder = {
      platformCode: "BAEMIN_SIM",
      externalOrderId: "ORD-1",
      orderedAt: "2026-12-15T03:00:00Z",
      grossAmountKrw: 32000,
      deliveryFeeKrw: 3000,
      platformCouponKrw: 1000,
      hqCouponKrw: 0,
      storeCouponKrw: 0,
      sharedPromoCouponKrw: 0,
      vatExemptKrw: 0,
      monthToDateSalesKrw: 0,
    };

    // Act & Assert
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "admin@settlebook.dev", password: "pw" })).toEqual([]);
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "admin@settlebook.dev" })).toEqual([
      'POST /api/v1/auth/login 요청 본문: 계약 필드 "password" 누락',
    ]);
    expect(checkRequest("POST", "/api/v1/auth/login", {}, { email: "not-an-email", password: "pw", remember: true })).toEqual([
      'POST /api/v1/auth/login 요청 본문: 계약에 없는 필드 "remember"',
      'POST /api/v1/auth/login 요청 본문/email: must match format "email"',
    ]);
    expect(checkRequest("POST", "/api/v1/rules/preview", {}, { sampleOrder: validSampleOrder })).toEqual([]);
    expect(
      checkRequest("POST", "/api/v1/rules/preview", {}, { sampleOrder: validSampleOrder, overrideRuleSpec: makeRuleSpec() })
    ).toEqual([]);
  });

  it("checks query parameters against declared names and formats", () => {
    // Act & Assert
    expect(checkRequest("GET", "/api/v1/reports/ledgers", { from: "2026-12-01", to: "2026-12-15", limit: "15" }, null)).toEqual([]);
    expect(checkRequest("GET", "/api/v1/reports/ledgers", { cursorId: "e-10", limit: "abc", page: "2" }, null)).toEqual([
      'GET /api/v1/reports/ledgers: 계약에 없는 쿼리 파라미터 "page"',
      'GET /api/v1/reports/ledgers query.cursorId="e-10": must match format "uuid"',
      'GET /api/v1/reports/ledgers query.limit="abc": must be integer',
    ]);
  });

  it("enforces exact OpenAPI response status codes (200/201/204) and RFC 9457 error bodies", () => {
    // Act & Assert
    expect(checkResponse("POST", "/api/v1/auth/refresh", 200, makeSession())).toEqual([]);
    expect(checkResponse("POST", "/api/v1/auth/logout", 204, null)).toEqual([]);
    expect(checkResponse("POST", "/api/v1/auth/logout", 200, null)).toEqual([
      "POST /api/v1/auth/logout 200 응답: 계약에 없는 상태 코드 (계약: 204)",
    ]);
    expect(checkResponse("POST", "/api/v1/rules", 200, {})).toEqual([
      "POST /api/v1/rules 200 응답: 계약에 없는 상태 코드 (계약: 201)",
    ]);
    expect(checkResponse("POST", "/api/v1/auth/refresh", 401, { detail: "No refresh cookie" })).toEqual([]);
    expect(checkResponse("GET", "/api/v1/vouchers", 502, "<html>bad gateway</html>")).toEqual([
      "GET /api/v1/vouchers 502 응답: 오류 응답은 RFC 9457 문제 상세({detail: string}) 모양이어야 함",
    ]);
    expect(checkResponse("GET", "/api/v1/unknown", 200, {})).toEqual(["GET /api/v1/unknown: 계약에 없는 API"]);
  });
});
