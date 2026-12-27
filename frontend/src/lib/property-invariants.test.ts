// ---
// title: frontend/src/lib/property-invariants.test.ts
// description: 'fast-check 속성 기반 테스팅(PBT)으로 프록시 경로 보안·오류 파서·부분 환불 검증·선제 갱신 타이머·포맷 유틸 불변식 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 고정 예제 단위 테스트만으로는 무작위 유니코드·제어문자·퍼센트 인코딩 경로·극단 타임스탬프·소수점/지수 표기 금액 조합에서
//   발생하는 경계 붕괴나 예외 누출을 모두 탐색하기 어렵다.
// [동작] fast-check(속성당 500회 생성·자동 축소, 고정 시드 20261227)으로 runtime-proxy, http-error,
//   order-refund-helpers, use-auth-session-sync, format 순수 도메인 헬퍼의 전함수성·멱등성·경계 불변식을 검증한다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] 브라우저 네트워크·React DOM 상호작용이 아닌 순수 TypeScript 도메인 헬퍼에 한정된다.

import * as fc from "fast-check";
import { describe, expect, it } from "vitest";
import {
  buildQueryString,
  canRetryJsonWithRefresh,
  parseProblemErrorBody,
} from "@/api/http-error";
import { validatePartialRefundDraft } from "@/features/orders/model/order-refund-helpers";
import { computeProactiveRefreshDelayMs } from "@/features/auth/hooks/use-auth-session-sync";
import { formatBps, formatCompactKrw, formatKrw, isInvertedDateRange } from "./format";
import {
  DEFAULT_API_ORIGIN,
  DEFAULT_SIM_ORIGIN,
  hasDisallowedProxyPathSyntax,
  isSameOriginProxyRequest,
  normalizeOrigin,
  resolveRuntimeProxyTarget,
} from "./runtime-proxy";

const PROPERTY_RUN_OPTIONS = { numRuns: 500, seed: 20261227 } as const;

async function assertProperty<Ts>(property: fc.Property<Ts>): Promise<void> {
  await fc.assert(property, PROPERTY_RUN_OPTIONS);
}
const SAFE_SEGMENT_ARBITRARY = fc.stringMatching(/^[a-zA-Z0-9._-]{1,24}$/).filter(
  (segment) => segment !== "." && segment !== ".." && !segment.includes("..")
);
const SAFE_HOST_ARBITRARY = fc
  .tuple(
    fc.stringMatching(/^[a-z][a-z0-9-]{0,12}$/),
    fc.constantFrom("example.com", "settlebook.internal", "run.app")
  )
  .map(([subdomain, suffix]) => `${subdomain}.${suffix}`);

describe("fast-check property-based invariants: runtime-proxy", () => {
  it("always rejects traversal, semicolon matrix paths, encoded slashes, and ASCII control chars", async () => {
    const disallowedTokenArbitrary = fc.constantFrom(
      "..",
      ";",
      "\\",
      "%2e",
      "%2E",
      "%2f",
      "%2F",
      "%5c",
      "%3b",
      "%00",
      "\u0000",
      "\r",
      "\n",
      "\u001f",
      "\u007f"
    );
    const prefixArbitrary = fc.constantFrom("/api/v1", "/webhooks", "/sim/delivery", "/swagger-ui");

    await assertProperty(
      fc.property(
        prefixArbitrary,
        SAFE_SEGMENT_ARBITRARY,
        disallowedTokenArbitrary,
        SAFE_SEGMENT_ARBITRARY,
        (prefix, leftSegment, disallowedToken, rightSegment) => {
          const craftedPath = `${prefix}/${leftSegment}/${disallowedToken}/${rightSegment}`;
          expect(hasDisallowedProxyPathSyntax(craftedPath)).toBe(true);
          expect(resolveRuntimeProxyTarget(craftedPath, "", {})).toBeNull();
        }
      )
    );
  });

  it("normalizeOrigin is total, idempotent, and strictly confined to http(s) canonical origins", async () => {
    await assertProperty(
      fc.property(fc.option(fc.string(), { nil: undefined }), (rawCandidate) => {
        const normalized = normalizeOrigin(rawCandidate, DEFAULT_API_ORIGIN);
        const normalizedTwice = normalizeOrigin(normalized, DEFAULT_API_ORIGIN);
        const parsed = new URL(normalized);

        expect(normalizedTwice).toBe(normalized);
        expect(["http:", "https:"]).toContain(parsed.protocol);
        expect(parsed.origin).toBe(normalized);
      })
    );
  });

  it("resolveRuntimeProxyTarget never escapes the configured origin and never proxies /api/labs/grpc", async () => {
    const allowedPrefixArbitrary = fc.constantFrom("/api/v1", "/webhooks", "/swagger-ui", "/v3/api-docs", "/sim");
    const envArbitrary = fc.record({
      INTERNAL_API_URL: fc.constantFrom("https://api.settlebook.internal/", "http://127.0.0.1:8080"),
      INTERNAL_SIM_URL: fc.constantFrom("https://sim.settlebook.internal/", "http://127.0.0.1:8081"),
    });

    await assertProperty(
      fc.property(
        allowedPrefixArbitrary,
        fc.array(SAFE_SEGMENT_ARBITRARY, { minLength: 1, maxLength: 4 }),
        fc.stringMatching(/^[a-z0-9=&_-]{1,20}$/),
        envArbitrary,
        (prefix, segments, queryBody, env) => {
          const pathname = `${prefix}/${segments.join("/")}`;
          const search = `?${queryBody}`;
          const target = resolveRuntimeProxyTarget(pathname, search, env);
          const expectedOrigin = prefix === "/sim"
            ? normalizeOrigin(env.INTERNAL_SIM_URL, DEFAULT_SIM_ORIGIN)
            : normalizeOrigin(env.INTERNAL_API_URL, DEFAULT_API_ORIGIN);

          expect(target).not.toBeNull();
          expect(target?.origin).toBe(expectedOrigin);
          expect(target?.search).toBe(search);
        }
      )
    );

    await assertProperty(
      fc.property(fc.array(SAFE_SEGMENT_ARBITRARY, { minLength: 0, maxLength: 3 }), (segments) => {
        const grpcPath = segments.length === 0 ? "/api/labs/grpc" : `/api/labs/grpc/${segments.join("/")}`;
        expect(resolveRuntimeProxyTarget(grpcPath, "", {})).toBeNull();
      })
    );
  });

  it("isSameOriginProxyRequest enforces same-origin host, scheme, port, and Sec-Fetch-Site invariants", async () => {
    await assertProperty(
      fc.property(
        fc.constantFrom("http", "https"),
        SAFE_HOST_ARBITRARY,
        SAFE_HOST_ARBITRARY,
        fc.constantFrom<string | null>(null, "same-origin", "cross-site", "same-site"),
        (protocol, host, otherHost, fetchSite) => {
          const matchingOrigin = `${protocol}://${host}`;
          const result = isSameOriginProxyRequest(matchingOrigin, host, protocol, protocol, fetchSite);
          const shouldAllow = fetchSite === null || fetchSite === "same-origin";
          expect(result).toBe(shouldAllow);

          const otherProtocol = protocol === "http" ? "https" : "http";
          expect(isSameOriginProxyRequest(`${otherProtocol}://${host}`, host, protocol, protocol, "same-origin")).toBe(false);
          expect(isSameOriginProxyRequest(`${protocol}://${host}:9443`, host, protocol, protocol, "same-origin")).toBe(false);
          if (host !== otherHost) {
            expect(isSameOriginProxyRequest(`${protocol}://${otherHost}`, host, protocol, protocol, "same-origin")).toBe(false);
          }
          expect(isSameOriginProxyRequest(null, host, protocol, protocol, "same-origin")).toBe(false);
          expect(isSameOriginProxyRequest(matchingOrigin, null, protocol, protocol, "same-origin")).toBe(false);
          expect(isSameOriginProxyRequest(matchingOrigin, `evil@${host}`, protocol, protocol, "same-origin")).toBe(false);
          expect(isSameOriginProxyRequest(`javascript://${host}`, host, protocol, protocol, "same-origin")).toBe(false);
        }
      )
    );
  });
});

describe("fast-check property-based invariants: http-error", () => {
  it("parseProblemErrorBody is total for arbitrary inputs and enforces precedence, HTML fallback, and 200-char plain-text cap", async () => {
    await assertProperty(
      fc.property(fc.string({ maxLength: 500 }), (rawBody) => {
        const parsed = parseProblemErrorBody(rawBody, "FALLBACK_DETAIL", "HTML_FALLBACK");
        expect(typeof parsed.detail).toBe("string");
        expect(parsed.detail.length).toBeGreaterThan(0);
      })
    );

    await assertProperty(
      fc.property(fc.stringMatching(/^[A-Za-z0-9 _:-]{201,400}$/), (longPlainText) => {
        const parsed = parseProblemErrorBody(longPlainText, "FALLBACK_DETAIL", "HTML_FALLBACK");
        expect(parsed.detail.length).toBeLessThanOrEqual(200);
        expect(parsed.code).toBeUndefined();
      })
    );

    await assertProperty(
      fc.property(fc.stringMatching(/^[a-z0-9 ]{1,40}$/), (htmlInnerText) => {
        const parsed = parseProblemErrorBody(`<html><body>${htmlInnerText}</body></html>`, "FALLBACK_DETAIL", "HTML_FALLBACK");
        expect(parsed).toEqual({ detail: "HTML_FALLBACK", code: undefined });
      })
    );

    const nonBlankTextArbitrary = fc.stringMatching(/^[A-Za-z0-9 _:-]{1,40}$/).filter((value) => value.trim() !== "");

    await assertProperty(
      fc.property(
        fc.option(nonBlankTextArbitrary, { nil: undefined }),
        fc.option(nonBlankTextArbitrary, { nil: undefined }),
        fc.option(nonBlankTextArbitrary, { nil: undefined }),
        fc.option(nonBlankTextArbitrary, { nil: undefined }),
        (detailField, messageField, titleField, codeField) => {
          const payload = JSON.stringify({
            detail: detailField,
            message: messageField,
            title: titleField,
            code: codeField,
          });
          const parsed = parseProblemErrorBody(payload, "FALLBACK", "HTML_FALLBACK");
          const expectedDetail =
            detailField?.trim() ?? messageField?.trim() ?? titleField?.trim() ?? "FALLBACK";
          expect(parsed.detail).toBe(expectedDetail);
          expect(parsed.code).toBe(codeField?.trim());
        }
      )
    );

    await assertProperty(
      fc.property(fc.oneof(fc.integer(), fc.boolean(), fc.constant(null), fc.array(fc.integer())), (nonObjectValue) => {
        const parsed = parseProblemErrorBody(JSON.stringify(nonObjectValue), "FALLBACK_NON_OBJECT", "HTML_FALLBACK");
        expect(parsed).toEqual({ detail: "FALLBACK_NON_OBJECT", code: undefined });
      })
    );
  });

  it("canRetryJsonWithRefresh never retries non-401 or login/refresh/logout and gates credential paths on Bearer", async () => {
    const nonRetryableUrlArbitrary = fc.constantFrom(
      "/api/v1/auth/login",
      "/api/v1/auth/refresh",
      "/api/v1/auth/logout"
    );
    const credentialUrlArbitrary = fc.constantFrom(
      "/api/v1/auth/change-password",
      "/api/v1/auth/mfa/totp/verify",
      "/api/v1/auth/mfa/totp/disable"
    );

    await assertProperty(
      fc.property(
        fc.integer({ min: 100, max: 599 }),
        nonRetryableUrlArbitrary,
        fc.stringMatching(/^[a-z0-9=?#&-]{0,20}$/),
        (status, baseUrl, suffix) => {
          expect(canRetryJsonWithRefresh(status, `${baseUrl}?${suffix}`, "token-123", "Bearer realm=api")).toBe(false);
        }
      )
    );

    await assertProperty(
      fc.property(
        credentialUrlArbitrary,
        fc.boolean(),
        (credentialUrl, includeBearerChallenge) => {
          const header = includeBearerChallenge ? 'Bearer error="invalid_token"' : 'Basic realm="credentials"';
          expect(canRetryJsonWithRefresh(401, credentialUrl, "token-123", header)).toBe(includeBearerChallenge);
        }
      )
    );

    await assertProperty(
      fc.property(
        fc.integer({ min: 100, max: 599 }),
        fc.constantFrom("/api/v1/orders", "/api/v1/ledgers", "/api/v1/auth/me", "/api/v1/auth/sessions"),
        fc.option(fc.constant("token-123"), { nil: undefined }),
        (status, protectedUrl, accessToken) => {
          expect(canRetryJsonWithRefresh(status, protectedUrl, accessToken, "")).toBe(
            status === 401 && accessToken !== undefined
          );
        }
      )
    );
  });

  it("buildQueryString round-trips all defined non-empty parameters and omits empty entries", async () => {
    const queryKeyArbitrary = fc.stringMatching(/^[a-zA-Z][a-zA-Z0-9_]{0,12}$/);
    const queryValueArbitrary = fc.oneof(
      fc.string({ maxLength: 24 }),
      fc.integer({ min: -10_000, max: 10_000 }),
      fc.constant(null),
      fc.constant(undefined)
    );

    await assertProperty(
      fc.property(fc.dictionary(queryKeyArbitrary, queryValueArbitrary, { maxKeys: 8 }), (entries) => {
        const queryString = buildQueryString(entries);
        const parsedParams = new URLSearchParams(queryString.startsWith("?") ? queryString.slice(1) : queryString);

        for (const [key, value] of Object.entries(entries)) {
          if (value === undefined || value === null || value === "") {
            expect(parsedParams.has(key)).toBe(false);
          } else {
            expect(parsedParams.get(key)).toBe(String(value));
          }
        }
      })
    );
  });
});

describe("fast-check property-based invariants: partial refund draft and auth timer", () => {
  it("validatePartialRefundDraft accepts positive integer KRW drafts and rejects floats, negatives, and blanks", async () => {
    const nonBlankFieldArbitrary = fc.stringMatching(/^[a-zA-Z0-9_-]{1,30}$/);

    await assertProperty(
      fc.property(
        fc.integer({ min: 1, max: 100_000_000 }),
        nonBlankFieldArbitrary,
        nonBlankFieldArbitrary,
        (amountKrw, reason, idempotencyKey) => {
          const validation = validatePartialRefundDraft({
            refundDate: "2026-12-27",
            refundAmount: `  ${amountKrw}  `,
            refundReason: ` ${reason} `,
            refundIdempotencyKey: ` ${idempotencyKey} `,
          });
          expect(validation.ok).toBe(true);
          if (validation.ok) {
            expect(validation.payload.refundAmountKrw).toBe(amountKrw);
            expect(validation.payload.reason).toBe(reason);
            expect(validation.payload.idempotencyKey).toBe(idempotencyKey);
          }
        }
      )
    );

    await assertProperty(
      fc.property(
        fc.oneof(
          fc.integer({ min: -100_000, max: 0 }).map(String),
          fc.tuple(fc.integer({ min: 1, max: 100_000 }), fc.integer({ min: 1, max: 99 })).map(
            ([whole, fraction]) => `${whole}.${fraction}`
          ),
          fc.constantFrom("", "   ", "NaN", "Infinity", "1000won", "1e21", "99999999999999999999", "0x10", "1000.0")
        ),
        (invalidAmount) => {
          const validation = validatePartialRefundDraft({
            refundDate: "2026-12-27",
            refundAmount: invalidAmount,
            refundReason: "부분 환불 사유",
            refundIdempotencyKey: "pref-key-1",
          });
          expect(validation.ok).toBe(false);
        }
      )
    );

    await assertProperty(
      fc.property(
        fc.constantFrom("", "   ", "\t"),
        fc.constantFrom("date", "reason", "key"),
        (blankField, targetField) => {
          const validation = validatePartialRefundDraft({
            refundDate: targetField === "date" ? blankField : "2026-12-27",
            refundAmount: "5000",
            refundReason: targetField === "reason" ? blankField : "부분 환불 사유",
            refundIdempotencyKey: targetField === "key" ? blankField : "pref-key-1",
          });
          expect(validation.ok).toBe(false);
        }
      )
    );
  });

  it("computeProactiveRefreshDelayMs always clamps into [5_000, 2_147_483_647] and is monotonic in expiry", async () => {
    const validEpochMsArbitrary = fc.integer({ min: 0, max: 4_102_444_800_000 });

    await assertProperty(
      fc.property(
        validEpochMsArbitrary,
        validEpochMsArbitrary,
        fc.integer({ min: -50_000, max: 100_000 }),
        (expiresAtMs, nowMs, rawJitterMs) => {
          const delayMs = computeProactiveRefreshDelayMs(new Date(expiresAtMs).toISOString(), nowMs, rawJitterMs);
          expect(delayMs).not.toBeNull();
          expect(delayMs ?? -1).toBeGreaterThanOrEqual(5_000);
          expect(delayMs ?? Number.MAX_SAFE_INTEGER).toBeLessThanOrEqual(2_147_483_647);

          const laterDelayMs = computeProactiveRefreshDelayMs(
            new Date(expiresAtMs + 60_000).toISOString(),
            nowMs,
            rawJitterMs
          );
          expect(laterDelayMs).not.toBeNull();
          expect(laterDelayMs ?? -1).toBeGreaterThanOrEqual(delayMs ?? Number.MAX_SAFE_INTEGER);
        }
      )
    );
  });

  it("format utilities are total and preserve KRW sign symmetry and date range asymmetry", async () => {
    await assertProperty(
      fc.property(fc.double({ min: -1e12, max: 1e12, noNaN: true }), (numericValue) => {
        const formatted = formatKrw(numericValue);
        expect(formatted.endsWith("원")).toBe(true);
        expect(formatBps(numericValue).endsWith("%")).toBe(true);
      })
    );

    await assertProperty(
      fc.property(fc.integer({ min: 1, max: 1_000_000_000 }), (positiveKrw) => {
        expect(formatCompactKrw(-positiveKrw)).toBe(`-${formatCompactKrw(positiveKrw)}`);
      })
    );

    const isoDateArbitrary = fc
      .tuple(fc.integer({ min: 2020, max: 2035 }), fc.integer({ min: 1, max: 12 }), fc.integer({ min: 1, max: 28 }))
      .map(
        ([year, month, day]) =>
          `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`
      );

    await assertProperty(
      fc.property(isoDateArbitrary, isoDateArbitrary, (firstDate, secondDate) => {
        expect(isInvertedDateRange(firstDate, firstDate)).toBe(false);
        expect(isInvertedDateRange(firstDate, secondDate)).toBe(firstDate > secondDate);
      })
    );
  });
});
