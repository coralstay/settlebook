// ---
// title: frontend/src/lib/cloudrun-iam.test.ts
// description: 'Cloud Run 내부 IAM OIDC ID 토큰 캐싱·만료 갱신·단일비행·오류 전파 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 내부 Cloud Run IAM 인증 활성화 시 메타데이터 서버 과호출, 만료 직전 토큰 재사용, 빈 토큰 수용,
//   동시 요청 중복 호출이 발생하지 않음을 단위 테스트로 고정해야 한다.
// [동작] globalThis.fetch를 모의해 정상 OIDC JWT 파싱·캐시 적중·만료 60초 전 갱신·동시 단일비행·HTTP 500 실패를 검증한다.
// [확인] npm --prefix frontend run test:coverage 실행으로 검증한다.
// [한계] 실제 GCP 메타데이터 서버 네트워크 지연과 서비스 계정 IAM 권한 바인딩은 라이브 배포에서 확인한다.

import { afterEach, describe, expect, it, vi } from "vitest";
import {
  buildCloudRunMetadataIdentityUrl,
  clearCloudRunIdTokenCache,
  fetchCloudRunIdToken,
  parseJwtExpirationMs,
} from "./cloudrun-iam";

function makeFakeJwt(expSeconds: number): string {
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(JSON.stringify({ exp: expSeconds, aud: "https://settlebook-api.a.run.app" })).toString(
    "base64url",
  );
  return `${header}.${payload}.signature`;
}

describe("cloudrun-iam ID token client", () => {
  afterEach(() => {
    clearCloudRunIdTokenCache();
    vi.unstubAllGlobals();
  });

  it("builds GCP metadata identity URL and parses JWT exp claim", () => {
    const url = buildCloudRunMetadataIdentityUrl("https://settlebook-api.a.run.app");
    expect(url).toContain("metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity");
    expect(url).toContain("audience=https%3A%2F%2Fsettlebook-api.a.run.app");
    expect(url).toContain("format=full");

    expect(parseJwtExpirationMs(makeFakeJwt(1_800_000_000))).toBe(1_800_000_000_000);
    expect(parseJwtExpirationMs("not-a-jwt")).toBeNull();
  });

  it("caches ID tokens until 60s before exp, deduplicates concurrent fetches, and refreshes near expiry", async () => {
    const t0 = 1_790_000_000_000;
    const firstToken = makeFakeJwt(Math.floor(t0 / 1_000) + 600);
    const secondToken = makeFakeJwt(Math.floor(t0 / 1_000) + 1_200);

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(firstToken, { status: 200 }))
      .mockResolvedValueOnce(new Response(secondToken, { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);

    // Concurrent calls share a single metadata request
    const [a, b] = await Promise.all([
      fetchCloudRunIdToken("https://settlebook-api.a.run.app", t0),
      fetchCloudRunIdToken("https://settlebook-api.a.run.app", t0),
    ]);
    expect(a).toBe(firstToken);
    expect(b).toBe(firstToken);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const requestInit = fetchMock.mock.calls[0]?.[1] as RequestInit | undefined;
    expect(new Headers(requestInit?.headers).get("Metadata-Flavor")).toBe("Google");

    // Still within validity (>60s left) -> cache hit
    const cached = await fetchCloudRunIdToken("https://settlebook-api.a.run.app", t0 + 300_000);
    expect(cached).toBe(firstToken);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // Within 60s safety margin -> refresh
    const refreshed = await fetchCloudRunIdToken("https://settlebook-api.a.run.app", t0 + 550_000);
    expect(refreshed).toBe(secondToken);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("rejects non-200 or empty metadata responses fail-closed", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValueOnce(new Response("forbidden", { status: 403 })));
    await expect(fetchCloudRunIdToken("https://settlebook-api.a.run.app")).rejects.toThrow("HTTP 403");

    vi.stubGlobal("fetch", vi.fn().mockResolvedValueOnce(new Response("   ", { status: 200 })));
    await expect(fetchCloudRunIdToken("https://settlebook-api.a.run.app")).rejects.toThrow("empty ID token");
  });
});
