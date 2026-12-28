// ---
// title: frontend/src/lib/runtime-proxy.test.ts
// description: '런타임 프록시 출처 정규화·경로 매칭·잘못된 스킴 폴백·쿼리 문자열 보존 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-28'
// ---
// [왜] Cloud Run·GKE·로컬 환경 변수가 달라져도 경로 누락, 이중 슬래시, 잘못된 스킴 주입, 비허용 경로 프록시 오류가 없음을 보장해야 한다.
// [동작] normalizeOrigin과 resolveRuntimeProxyTarget에 정상 HTTPS URL, 후행 슬래시, 빈 문자열, 잘못된 스킴,
//   API·웹훅·Swagger·시뮬레이터·일반 페이지 경로를 주입해 기대 URL 또는 null 반환을 단언한다.
// [확인] npm --prefix frontend run test:coverage 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] 실제 HTTP 소켓 전달과 쿠키 헤더 보존은 standalone 서버 및 라이브 Cloud Run 검수로 확인한다.

import { describe, expect, it } from "vitest";
import {
  DEFAULT_API_ORIGIN,
  DEFAULT_SIM_ORIGIN,
  hasDisallowedProxyPathSyntax,
  isSameOriginProxyRequest,
  isSimulatorMutationAuthRequired,
  normalizeOrigin,
  resolveRuntimeProxyTarget,
} from "./runtime-proxy";

describe("normalizeOrigin", () => {
  it("falls back when env value is missing, blank, invalid, or non-http(s)", () => {
    expect(normalizeOrigin(undefined, DEFAULT_API_ORIGIN)).toBe(DEFAULT_API_ORIGIN);
    expect(normalizeOrigin("   ", DEFAULT_API_ORIGIN)).toBe(DEFAULT_API_ORIGIN);
    expect(normalizeOrigin("not-a-url", DEFAULT_API_ORIGIN)).toBe(DEFAULT_API_ORIGIN);
    expect(normalizeOrigin("javascript:alert(1)", DEFAULT_API_ORIGIN)).toBe(DEFAULT_API_ORIGIN);
    expect(normalizeOrigin("ftp://example.com", DEFAULT_API_ORIGIN)).toBe(DEFAULT_API_ORIGIN);
  });

  it("extracts canonical origin and strips trailing slashes or extra path segments", () => {
    expect(
      normalizeOrigin("https://settlebook-api-abc.a.run.app/", DEFAULT_API_ORIGIN),
    ).toBe("https://settlebook-api-abc.a.run.app");
    expect(
      normalizeOrigin("  http://settlebook-api:8080/ignored/path  ", DEFAULT_API_ORIGIN),
    ).toBe("http://settlebook-api:8080");
  });
});

describe("resolveRuntimeProxyTarget", () => {
  const cloudRunEnv = {
    INTERNAL_API_URL: "https://settlebook-api-prod.a.run.app/",
    INTERNAL_SIM_URL: "https://settlebook-simulator-prod.a.run.app",
  };

  it("routes API, webhook, Swagger, and OpenAPI paths to INTERNAL_API_URL preserving query params", () => {
    expect(
      resolveRuntimeProxyTarget("/api/v1/ledgers", "?page=0&size=20", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/api/v1/ledgers?page=0&size=20");

    expect(
      resolveRuntimeProxyTarget("/webhooks/baemin", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/webhooks/baemin");

    expect(
      resolveRuntimeProxyTarget("/swagger-ui.html", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/swagger-ui.html");

    expect(
      resolveRuntimeProxyTarget("/swagger-ui/index.html", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/swagger-ui/index.html");

    expect(
      resolveRuntimeProxyTarget("/v3/api-docs", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/v3/api-docs");

    expect(
      resolveRuntimeProxyTarget("/.well-known/jwks.json", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/.well-known/jwks.json");
  });

  it("routes /sim paths to INTERNAL_SIM_URL and falls back to loopback defaults when unset", () => {
    expect(
      resolveRuntimeProxyTarget("/sim/delivery/send", "?chaos=true", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-simulator-prod.a.run.app/sim/delivery/send?chaos=true");

    expect(resolveRuntimeProxyTarget("/api/v1/capabilities", "", {})?.toString()).toBe(
      `${DEFAULT_API_ORIGIN}/api/v1/capabilities`,
    );
    expect(resolveRuntimeProxyTarget("/sim/health", "", {})?.toString()).toBe(
      `${DEFAULT_SIM_ORIGIN}/sim/health`,
    );
  });

  it("returns null for UI pages, local Next.js /api/labs/grpc Route Handlers, and lookalike prefixes", () => {
    expect(resolveRuntimeProxyTarget("/", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/ledgers", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/health", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/healthz", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/labs/simulator", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/api-docs-ui", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/api/labs/grpc", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/api/labs/grpc/runs", "", cloudRunEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/api/labs/grpc/stream", "?axis=isolation", cloudRunEnv)).toBeNull();
  });

  it("blocks raw, matrix-semicolon, null-byte, control-char, and percent-encoded path traversal segments", () => {
    const traversalPaths = [
      "/api/v1/../admin/ops",
      "/api/v1/%2e%2e/admin/ops",
      "/sim/%2E%2E/actuator/env",
      "/sim/..;/actuator/prometheus",
      "/sim/..;/erp/v1/vouchers",
      "/api/v1/orders;jsessionid=1",
      "/sim/%3b/chaos",
      "/api/v1/orders%00",
      "/api/v1/orders\u0000",
      "/api/v1/orders\r\n",
      "/api/v1/orders%2f..%2fsecrets",
      "/api/v1/orders%5cadmin",
      "/api/v1/orders\\admin",
    ];
    for (const traversalPath of traversalPaths) {
      expect(hasDisallowedProxyPathSyntax(traversalPath)).toBe(true);
      expect(resolveRuntimeProxyTarget(traversalPath, "", cloudRunEnv)).toBeNull();
    }
    expect(hasDisallowedProxyPathSyntax("/api/v1/orders/123")).toBe(false);
  });

  it("keeps /webhooks/{platform}/events local when WEBHOOK_PUBSUB_INGEST_ENABLED is true", () => {
    const bufferedEnv = { ...cloudRunEnv, WEBHOOK_PUBSUB_INGEST_ENABLED: "true" };
    expect(resolveRuntimeProxyTarget("/webhooks/baemin_sim/events", "", bufferedEnv)).toBeNull();
    expect(resolveRuntimeProxyTarget("/webhooks/coupang_eats_sim/events", "", bufferedEnv)).toBeNull();
    expect(
      resolveRuntimeProxyTarget("/webhooks/baemin_sim/events", "", cloudRunEnv)?.toString(),
    ).toBe("https://settlebook-api-prod.a.run.app/webhooks/baemin_sim/events");
  });

  it("defaults simulator mutation auth to fail-closed unless explicitly set to false", () => {
    expect(isSimulatorMutationAuthRequired({})).toBe(true);
    expect(isSimulatorMutationAuthRequired({ SIM_MUTATION_REQUIRE_AUTH: "" })).toBe(true);
    expect(isSimulatorMutationAuthRequired({ SIM_MUTATION_REQUIRE_AUTH: "true" })).toBe(true);
    expect(isSimulatorMutationAuthRequired({ SIM_MUTATION_REQUIRE_AUTH: "FALSE" })).toBe(false);
    expect(isSimulatorMutationAuthRequired({ SIM_MUTATION_REQUIRE_AUTH: " false " })).toBe(false);
  });
});

describe("isSameOriginProxyRequest", () => {
  it("returns true only when Origin strictly matches gateway Host and scheme", () => {
    expect(
      isSameOriginProxyRequest(
        "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
        "settlebook-web-nwdgfa6bwq-du.a.run.app",
        "https",
        "http:",
        "same-origin",
      ),
    ).toBe(true);
    expect(
      isSameOriginProxyRequest(
        "https://dev---settlebook-web-nwdgfa6bwq-du.a.run.app",
        "dev---settlebook-web-nwdgfa6bwq-du.a.run.app:443",
        "https, http",
        "http:",
        null,
      ),
    ).toBe(true);
    expect(
      isSameOriginProxyRequest("http://localhost:3000", "localhost:3000", null, "http:", "same-origin"),
    ).toBe(true);
  });

  it("returns false for cross-origin, null origin, mismatched scheme, malformed host, or cross-site fetch metadata", () => {
    expect(
      isSameOriginProxyRequest(
        "https://evil.example.com",
        "settlebook-web-nwdgfa6bwq-du.a.run.app",
        "https",
        "https:",
        "cross-site",
      ),
    ).toBe(false);
    expect(
      isSameOriginProxyRequest(
        "null",
        "settlebook-web-nwdgfa6bwq-du.a.run.app",
        "https",
        "https:",
        null,
      ),
    ).toBe(false);
    expect(
      isSameOriginProxyRequest(
        "http://settlebook-web-nwdgfa6bwq-du.a.run.app",
        "settlebook-web-nwdgfa6bwq-du.a.run.app",
        "https",
        "https:",
        "same-origin",
      ),
    ).toBe(false);
    expect(
      isSameOriginProxyRequest(
        "https://settlebook-web-nwdgfa6bwq-du.a.run.app",
        "settlebook-web-nwdgfa6bwq-du.a.run.app",
        "https",
        "https:",
        "cross-site",
      ),
    ).toBe(false);
    expect(
      isSameOriginProxyRequest(
        "https://evil.example.com",
        "evil.example.com/inject",
        "https",
        "https:",
        null,
      ),
    ).toBe(false);
  });
});
