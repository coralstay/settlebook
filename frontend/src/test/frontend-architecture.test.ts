// ---
// title: frontend/src/test/frontend-architecture.test.ts
// description: '백엔드 ArchitectureBoundaryTest에 대응하는 프론트엔드 기계적 아키텍처 불변식 19규칙 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 프론트엔드에서도 잘못된 패턴(UI 원시 fetch, localStorage 토큰 저장, 외부 QR API, 타입 검사 우회,
//   교차 기능 딥/상대/동적 임포트, 공유 계층 역의존, 기능 간 순환 의존, 비대 페이지/컴포넌트, 깨진 헤더 테스트 경로)을
//   리뷰 기억에 의존하지 않고 테스트로 자동 차단한다.
// [동작] frontend/src 아래 운영 TypeScript/TSX 파일 전체를 정적 스캔해 19개 아키텍처·보안·가독성·균일 피처 계층·문서 정합 규칙 위반 0건을 단언한다.
// [확인] npm --prefix frontend run test -- src/test/frontend-architecture.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 정적 소스 스캔이므로 런타임 DOM 동작과 네트워크 계약은 컴포넌트 테스트·Playwright E2E가 함께 보증한다.

import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";

const SRC_ROOT = path.resolve(process.cwd(), "src");
const FRONTEND_ROOT = process.cwd();
const MAX_UI_COMPONENT_LINES = 300;
const MAX_PURE_TS_LINES = 300;
const MAX_APP_PAGE_LINES = 100;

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
    !rel.startsWith(`app${path.sep}health${path.sep}`) &&
    !rel.startsWith(`app${path.sep}healthz${path.sep}`)
  );
}

function stripLineComments(source: string): string {
  return source
    .split("\n")
    .filter((line) => !line.trimStart().startsWith("//"))
    .join("\n");
}

function extractImportSpecifiers(code: string): string[] {
  const specifiers: string[] = [];
  const staticPattern = /(?:from|import)\s+["']([^"']+)["']/g;
  const dynamicPattern = /import\(\s*["']([^"']+)["']\s*\)/g;
  for (const match of code.matchAll(staticPattern)) {
    if (match[1]) specifiers.push(match[1]);
  }
  for (const match of code.matchAll(dynamicPattern)) {
    if (match[1]) specifiers.push(match[1]);
  }
  return specifiers;
}

function resolveImportToSrcRelative(fileAbsPath: string, specifier: string): string | null {
  if (specifier.startsWith("@/")) {
    return specifier.slice(2);
  }
  if (specifier.startsWith(".")) {
    const resolved = path.resolve(path.dirname(fileAbsPath), specifier);
    return path.relative(SRC_ROOT, resolved).split(path.sep).join("/");
  }
  return null;
}

describe("Frontend architectural boundaries (Lauren Tan & Bulletproof React 19 mechanical guardrails)", () => {
  const allSrcFiles = walkSourceFiles(SRC_ROOT);
  const prodFiles = allSrcFiles.filter(isProdFile);
  const uiFiles = prodFiles.filter(isUiFile);

  it("1. forbids @ts-ignore and @ts-expect-error escape hatches in production code", () => {
    const violations = prodFiles
      .filter((file) => /@ts-ignore|@ts-expect-error/.test(readFileSync(file, "utf-8")))
      .map((file) => path.relative(SRC_ROOT, file));
    expect(violations).toEqual([]);
  });

  it("2. forbids raw fetch() calls in UI components and client pages", () => {
    const violations = uiFiles
      .filter((file) => /\bfetch\s*\(/.test(stripLineComments(readFileSync(file, "utf-8"))))
      .map((file) => path.relative(SRC_ROOT, file));
    expect(violations).toEqual([]);
  });

  it("3. forbids Math.random() and eval/new Function in production code", () => {
    const violations = prodFiles
      .filter((file) =>
        /\bMath\.random\s*\(|\beval\s*\(|new\s+Function\s*\(/.test(stripLineComments(readFileSync(file, "utf-8")))
      )
      .map((file) => path.relative(SRC_ROOT, file));
    expect(violations).toEqual([]);
  });

  it("4. restricts localStorage exclusively to theme persistence (never JWT/session tokens)", () => {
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

  it("5. restricts dangerouslySetInnerHTML strictly to CSP-nonced layout theme initializer", () => {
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

  it("6. forbids third-party QR image services (TOTP QR must stay 100% offline SVG)", () => {
    const violations = prodFiles
      .filter((file) => /api\.qrserver\.com|chart\.googleapis\.com\/chart|quickchart\.io\/qr/i.test(readFileSync(file, "utf-8")))
      .map((file) => path.relative(SRC_ROOT, file));
    expect(violations).toEqual([]);
  });

  it(`7. keeps every UI component and page concise (<= ${MAX_UI_COMPONENT_LINES} lines)`, () => {
    const oversized: string[] = [];
    for (const file of uiFiles) {
      const rel = path.relative(SRC_ROOT, file);
      if (rel.endsWith("-catalog.ts")) {
        continue;
      }
      const lineCount = readFileSync(file, "utf-8").split("\n").length;
      if (lineCount > MAX_UI_COMPONENT_LINES) {
        oversized.push(`${rel} (${lineCount} lines)`);
      }
    }
    expect(oversized).toEqual([]);
  });

  it(`8. keeps every non-type TypeScript logic module concise (<= ${MAX_PURE_TS_LINES} lines)`, () => {
    const oversized: string[] = [];
    for (const file of prodFiles) {
      if (!file.endsWith(".ts")) {
        continue;
      }
      const rel = path.relative(SRC_ROOT, file);
      if (rel.startsWith(`api${path.sep}types${path.sep}`) || rel.endsWith("-catalog.ts")) {
        continue;
      }
      const lineCount = readFileSync(file, "utf-8").split("\n").length;
      if (lineCount > MAX_PURE_TS_LINES) {
        oversized.push(`${rel} (${lineCount} lines)`);
      }
    }
    expect(oversized).toEqual([]);
  });

  it(`9. keeps every Next.js App Router page.tsx thin (<= ${MAX_APP_PAGE_LINES} lines)`, () => {
    const thickPages: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      if (!/^app\/.*page\.tsx$/.test(rel)) {
        continue;
      }
      const lineCount = readFileSync(file, "utf-8").split("\n").length;
      if (lineCount > MAX_APP_PAGE_LINES) {
        thickPages.push(`${rel} (${lineCount} lines)`);
      }
    }
    expect(thickPages).toEqual([]);
  });

  it("10. keeps SEO and GEO metadata routes and llms.txt assets present", () => {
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

  it("11. enforces Bulletproof React Public API barrels across static, relative, and dynamic imports", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const ownFeature = /^features\/([^/]+)\//.exec(rel)?.[1] ?? null;
      const code = stripLineComments(readFileSync(file, "utf-8"));
      for (const specifier of extractImportSpecifiers(code)) {
        const resolved = resolveImportToSrcRelative(file, specifier);
        if (!resolved) continue;
        const deepMatch = /^features\/([^/]+)\/(components|hooks|model)\//.exec(resolved);
        if (deepMatch?.[1] && deepMatch[1] !== ownFeature) {
          violations.push(`${rel} -> ${specifier} (resolves to ${resolved})`);
        }
      }
    }
    expect(violations).toEqual([]);
  });

  it("12. forbids ALL reverse dependencies from shared layers (components/**, hooks, lib, api) into src/features", () => {
    const violations: string[] = [];
    const sharedPrefixes = ["components/", "hooks/", "lib/", "api/"];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      if (!sharedPrefixes.some((prefix) => rel.startsWith(prefix))) {
        continue;
      }
      const code = stripLineComments(readFileSync(file, "utf-8"));
      for (const specifier of extractImportSpecifiers(code)) {
        const resolved = resolveImportToSrcRelative(file, specifier);
        if (resolved && (resolved === "features" || resolved.startsWith("features/"))) {
          violations.push(`${rel} -> ${specifier}`);
        }
      }
    }
    expect(violations).toEqual([]);
  });

  it("13. forbids non-app modules from importing anything inside src/app", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      if (rel.startsWith("app/")) {
        continue;
      }
      const code = stripLineComments(readFileSync(file, "utf-8"));
      for (const specifier of extractImportSpecifiers(code)) {
        const resolved = resolveImportToSrcRelative(file, specifier);
        if (resolved && (resolved === "app" || resolved.startsWith("app/"))) {
          violations.push(`${rel} -> ${specifier}`);
        }
      }
    }
    expect(violations).toEqual([]);
  });

  it("14. keeps src/components root organized under layout, providers, or common (zero flat root files)", () => {
    const componentsRoot = path.join(SRC_ROOT, "components");
    const strayRootFiles = readdirSync(componentsRoot, { withFileTypes: true })
      .filter((entry) => entry.isFile())
      .map((entry) => entry.name);
    expect(strayRootFiles).toEqual([]);
  });

  it("15. enforces Bulletproof React segment purity inside src/features (components=.tsx, hooks=use-*.ts, model=pure .ts)", () => {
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

  it("16. ensures zero circular dependencies among feature modules", () => {
    const featureGraph = new Map<string, Set<string>>();
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const ownFeature = /^features\/([^/]+)\//.exec(rel)?.[1];
      if (!ownFeature) continue;
      if (!featureGraph.has(ownFeature)) featureGraph.set(ownFeature, new Set());
      const code = stripLineComments(readFileSync(file, "utf-8"));
      for (const specifier of extractImportSpecifiers(code)) {
        const resolved = resolveImportToSrcRelative(file, specifier);
        const targetFeature = resolved ? /^features\/([^/]+)(?:\/|$)/.exec(resolved)?.[1] : undefined;
        if (targetFeature && targetFeature !== ownFeature) {
          featureGraph.get(ownFeature)?.add(targetFeature);
        }
      }
    }
    const cycles: string[] = [];
    const visiting = new Set<string>();
    const visited = new Set<string>();
    function dfs(node: string, stack: string[]) {
      visiting.add(node);
      for (const neighbor of featureGraph.get(node) ?? []) {
        if (visiting.has(neighbor)) {
          cycles.push([...stack.slice(stack.indexOf(neighbor)), neighbor].join(" -> "));
        } else if (!visited.has(neighbor)) {
          dfs(neighbor, [...stack, neighbor]);
        }
      }
      visiting.delete(node);
      visited.add(node);
    }
    for (const feature of featureGraph.keys()) {
      if (!visited.has(feature)) {
        dfs(feature, [feature]);
      }
    }
    expect(cycles).toEqual([]);
  });

  it("17. forbids duplicate barrel imports from the same @/ module within one file", () => {
    const violations: string[] = [];
    for (const file of prodFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const code = stripLineComments(readFileSync(file, "utf-8"));
      const seen = new Set<string>();
      for (const match of code.matchAll(/^\s*import\s+(?:type\s+)?[\s\S]*?\s+from\s+["'](@\/[^"']+)["'];/gm)) {
        const target = match[1];
        if (!target) continue;
        if (seen.has(target)) {
          violations.push(`${rel} duplicates import from ${target}`);
        }
        seen.add(target);
      }
    }
    expect(violations).toEqual([]);
  });

  it("18. keeps all src/... file path references in source headers valid (zero stale paths)", () => {
    const staleRefs: string[] = [];
    for (const file of allSrcFiles) {
      const rel = path.relative(SRC_ROOT, file).split(path.sep).join("/");
      const headerBlock = readFileSync(file, "utf-8").split("\n").slice(0, 20).join("\n");
      for (const match of headerBlock.matchAll(/src\/[A-Za-z0-9_./[\]-]+\.(?:tsx|ts)\b/g)) {
        const referencedPath = match[0];
        if (!existsSync(path.join(FRONTEND_ROOT, referencedPath))) {
          staleRefs.push(`${rel} -> ${referencedPath}`);
        }
      }
    }
    expect(staleRefs).toEqual([]);
  });

  it("19. enforces uniform feature layering (index.ts + components/ + model/ + zero stray root files) regardless of feature size", () => {
    const featuresRoot = path.join(SRC_ROOT, "features");
    const allowedSegments = new Set(["components", "hooks", "model"]);
    const violations: string[] = [];

    for (const featureEntry of readdirSync(featuresRoot, { withFileTypes: true })) {
      if (!featureEntry.isDirectory()) {
        violations.push(`features/${featureEntry.name} must be a feature directory`);
        continue;
      }
      const featureDir = path.join(featuresRoot, featureEntry.name);
      const children = readdirSync(featureDir, { withFileTypes: true });
      const childNames = new Set(children.map((entry) => entry.name));

      if (!childNames.has("index.ts")) {
        violations.push(`features/${featureEntry.name} is missing index.ts public API barrel`);
      }
      for (const child of children) {
        if (child.isFile() && child.name !== "index.ts") {
          violations.push(`features/${featureEntry.name}/${child.name} is flat under feature root; move into components/hooks/model`);
        }
        if (child.isDirectory() && !allowedSegments.has(child.name)) {
          violations.push(`features/${featureEntry.name}/${child.name} is outside allowed Bulletproof React segments`);
        }
      }
      for (const requiredSegment of ["components", "model"]) {
        const segmentDir = path.join(featureDir, requiredSegment);
        const hasProdFile =
          existsSync(segmentDir) &&
          walkSourceFiles(segmentDir).some((file) => !path.basename(file).includes(".test."));
        if (!hasProdFile) {
          violations.push(`features/${featureEntry.name}/${requiredSegment}/ must contain at least one production module`);
        }
      }
    }

    expect(violations).toEqual([]);
  });
});
