// ---
// title: frontend/src/test/frontend-architecture.test.ts
// description: '백엔드 ArchitectureBoundaryTest에 대응하는 프론트엔드 기계적 아키텍처 불변식(계층 경계·보안·오프라인 QR·모듈 크기 상한) 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 프론트엔드에서도 잘못된 패턴(UI 계층의 원시 fetch, localStorage 토큰 저장, 외부 QR API 호출,
//   타입 검사 우회 주석, 450줄 초과 거대 컴포넌트)을 리뷰 기억에 의존하지 않고 테스트로 자동 차단한다.
// [동작] frontend/src 아래 운영 TypeScript/TSX 파일 전체를 정적 스캔해 7개 아키텍처·보안·가독성 규칙 위반 0건을 단언한다.
// [확인] npm --prefix frontend run test -- src/test/frontend-architecture.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 정적 소스 스캔이므로 런타임 DOM 동작과 네트워크 계약은 컴포넌트 테스트·Playwright E2E가 함께 보증한다.

import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";

const SRC_ROOT = path.resolve(process.cwd(), "src");
const MAX_UI_COMPONENT_LINES = 300;
const MAX_PURE_TS_LINES = 300;

function walkSourceFiles(dir: string): string[] {
  const results: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...walkSourceFiles(full));
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      results.push(full);
    }
  }
  return results.sort();
}

function isProdFile(absPath: string): boolean {
  const rel = path.relative(SRC_ROOT, absPath);
  return !rel.includes(".test.") && !rel.startsWith(`test${path.sep}`);
}

function isUiFile(absPath: string): boolean {
  const rel = path.relative(SRC_ROOT, absPath);
  return (
    (rel.startsWith(`components${path.sep}`) ||
      rel.startsWith(`features${path.sep}`) ||
      rel.startsWith(`hooks${path.sep}`) ||
      rel.startsWith(`app${path.sep}`)) &&
    !rel.startsWith(`app${path.sep}api${path.sep}`) &&
    !rel.startsWith(`app${path.sep}healthz${path.sep}`)
  );
}

function stripLineComments(source: string): string {
  return source
    .split("\n")
    .filter((line) => !line.trimStart().startsWith("//"))
    .join("\n");
}

describe("Frontend architectural boundaries (Lauren Tan mechanical guardrails)", () => {
  const prodFiles = walkSourceFiles(SRC_ROOT).filter(isProdFile);
  const uiFiles = prodFiles.filter(isUiFile);

  it("forbids @ts-ignore and @ts-expect-error escape hatches in production code", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const content = readFileSync(file, "utf-8");
      if (/@ts-ignore|@ts-expect-error/.test(content)) {
        violations.push(path.relative(SRC_ROOT, file));
      }
    }
    expect(violations).toEqual([]);
  });

  it("forbids raw fetch() calls in UI components and client pages", () => {
    const violations: string[] = [];
    for (const file of uiFiles) {
      const code = stripLineComments(readFileSync(file, "utf-8"));
      if (/\bfetch\s*\(/.test(code)) {
        violations.push(path.relative(SRC_ROOT, file));
      }
    }
    expect(violations).toEqual([]);
  });

  it("forbids Math.random() and eval/new Function in production code", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const code = stripLineComments(readFileSync(file, "utf-8"));
      if (/\bMath\.random\s*\(|\beval\s*\(|new\s+Function\s*\(/.test(code)) {
        violations.push(path.relative(SRC_ROOT, file));
      }
    }
    expect(violations).toEqual([]);
  });

  it("restricts localStorage exclusively to theme persistence (never JWT/session tokens)", () => {
    const allowedLocalStorageFiles = new Set([
      path.join("app", "layout.tsx"),
      path.join("components", "providers", "theme-provider.tsx"),
    ]);
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file);
      const code = stripLineComments(readFileSync(file, "utf-8"));
      if (/\blocalStorage\b/.test(code) && !allowedLocalStorageFiles.has(rel)) {
        violations.push(rel);
      }
    }
    expect(violations).toEqual([]);
  });

  it("restricts dangerouslySetInnerHTML strictly to CSP-nonced layout theme initializer", () => {
    const allowed = new Set([path.join("app", "layout.tsx")]);
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file);
      const code = stripLineComments(readFileSync(file, "utf-8"));
      if (code.includes("dangerouslySetInnerHTML") && !allowed.has(rel)) {
        violations.push(rel);
      }
    }
    expect(violations).toEqual([]);
  });

  it("forbids third-party QR image services (TOTP QR must stay 100% offline SVG)", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const content = readFileSync(file, "utf-8");
      if (/api\.qrserver\.com|chart\.googleapis\.com\/chart|quickchart\.io\/qr/i.test(content)) {
        violations.push(path.relative(SRC_ROOT, file));
      }
    }
    expect(violations).toEqual([]);
  });

  it(`keeps every UI component and page concise (<= ${MAX_UI_COMPONENT_LINES} lines)`, () => {
    const oversized: string[] = [];
    for (const file of uiFiles) {
      const rel = path.relative(SRC_ROOT, file);
      if (rel.endsWith("-catalog.ts") || rel.endsWith("-guides.ts")) {
        continue;
      }
      const lineCount = readFileSync(file, "utf-8").split("\n").length;
      if (lineCount > MAX_UI_COMPONENT_LINES) {
        oversized.push(`${rel} (${lineCount} lines)`);
      }
    }
    expect(oversized).toEqual([]);
  });

  it(`keeps every non-type TypeScript logic module concise (<= ${MAX_PURE_TS_LINES} lines)`, () => {
    const oversized: string[] = [];
    for (const file of prodFiles) {
      if (!file.endsWith(".ts")) {
        continue;
      }
      const rel = path.relative(SRC_ROOT, file);
      if (
        rel.startsWith(`api${path.sep}types${path.sep}`) ||
        rel.endsWith("-catalog.ts") ||
        rel.endsWith("-guides.ts")
      ) {
        continue;
      }
      const lineCount = readFileSync(file, "utf-8").split("\n").length;
      if (lineCount > MAX_PURE_TS_LINES) {
        oversized.push(`${rel} (${lineCount} lines)`);
      }
    }
    expect(oversized).toEqual([]);
  });

  it("keeps SEO and GEO metadata routes and llms.txt assets present", () => {
    const requiredSeoGeoPaths = [
      path.join(SRC_ROOT, "app", "robots.ts"),
      path.join(SRC_ROOT, "app", "sitemap.ts"),
      path.join(SRC_ROOT, "app", "manifest.ts"),
      path.join(SRC_ROOT, "app", "llms.txt", "route.ts"),
      path.join(SRC_ROOT, "app", "llms-full.txt", "route.ts"),
    ];
    const missing = requiredSeoGeoPaths.filter((p) => !existsSync(p));
    expect(missing).toEqual([]);
  });

  // =========================================================================
  // Bulletproof React F1 Directory & Public API Boundaries (ADR-0008)
  // =========================================================================

  it("enforces Bulletproof React Public API barrels (no cross-feature or app deep imports into feature internals)", () => {
    const violations: string[] = [];
    const deepImportRe = /from\s+["']@\/features\/([^/"']+)\/(components|hooks|model)\/[^"']+["']/g;
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const ownFeatureMatch = /^features\/([^/]+)\//.exec(rel);
      const ownFeature = ownFeatureMatch?.[1] ?? null;
      const code = stripLineComments(readFileSync(file, "utf-8"));
      for (const match of code.matchAll(deepImportRe)) {
        const targetFeature = match[1];
        if (targetFeature && targetFeature !== ownFeature) {
          violations.push(`${rel} -> @/features/${targetFeature}/${match[2]}/...`);
        }
      }
    }
    expect(violations).toEqual([]);
  });

  it("forbids reverse dependencies from shared layers (common/providers/hooks/lib/api) into src/features", () => {
    const violations: string[] = [];
    const sharedPrefixes = [
      "components/common/",
      "components/providers/",
      "hooks/",
      "lib/",
      "api/",
    ];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      if (!sharedPrefixes.some((prefix) => rel.startsWith(prefix))) {
        continue;
      }
      const code = stripLineComments(readFileSync(file, "utf-8"));
      if (/from\s+["']@\/features\//.test(code)) {
        violations.push(rel);
      }
    }
    expect(violations).toEqual([]);
  });

  it("keeps src/components root organized under layout, providers, or common (zero flat root files)", () => {
    const componentsRoot = path.join(SRC_ROOT, "components");
    const strayRootFiles = readdirSync(componentsRoot, { withFileTypes: true })
      .filter((entry) => entry.isFile())
      .map((entry) => entry.name);
    expect(strayRootFiles).toEqual([]);
  });

  it("enforces Bulletproof React segment purity inside src/features (components=.tsx, hooks=use-*.ts, model=pure .ts)", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const match = /^features\/[^/]+\/(components|hooks|model)\/([^/]+)$/.exec(rel);
      if (!match) {
        continue;
      }
      const [, segment, fileName] = match;
      if (segment === "components" && !fileName?.endsWith(".tsx")) {
        violations.push(`${rel} (components segment must contain .tsx UI files only)`);
      }
      if (segment === "hooks" && !(fileName?.startsWith("use-") && fileName.endsWith(".ts"))) {
        violations.push(`${rel} (hooks segment must contain use-*.ts files only)`);
      }
      if (segment === "model" && !fileName?.endsWith(".ts")) {
        violations.push(`${rel} (model segment must contain pure .ts files only)`);
      }
    }
    expect(violations).toEqual([]);
  });
});
