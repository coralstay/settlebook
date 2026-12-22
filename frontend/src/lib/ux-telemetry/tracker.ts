// ---
// title: frontend/src/lib/ux-telemetry/tracker.ts
// description: '개인정보(PII) 미수집 클릭·분노 클릭·스크롤 도달률·경로 정규화·Opt-out 판정을 담당하는 순수 퍼스트파티 UX 태깅 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 외부 유료 분석 SDK 없이도 클릭·스크롤 깊이·분노 클릭(rage click)·전환 태그를 수집하되,
//   입력 폼 텍스트·이메일·쿼리스트링 같은 개인정보와 localStorage 의존을 구조적으로 배제해야 한다.
// [동작] 경로 쿼리스트링 제거(normalizeRoutePath), 뷰포트 구간 분류, data-track-* 속성 추출(입력 필드 값 미수집),
//   600ms 이내 3회 이상 동일 대상 클릭 분노 클릭 판정(RageClickDetector), 25/50/75/100% 스크롤 마일스톤 계산을 순수 함수로 제공한다.
// [확인] src/lib/ux-telemetry/tracker.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 마우스 포인터 좌표 히트맵 대신 접근성·시맨틱 기반 data-track-id 단위로 집계해 개인 화면 크기 편차와 PII 위험을 제거한다.

import type { UxTelemetryEventInput, UxViewportBucket } from "@/api/types";

export const SCROLL_MILESTONES = [25, 50, 75, 100] as const;
export type ScrollMilestone = (typeof SCROLL_MILESTONES)[number];

const SESSION_ID_STORAGE_KEY = "settlebook_ux_session_id";
const OPT_OUT_STORAGE_KEY = "settlebook_ux_opt_out";
const SAFE_TOKEN_RE = /[^A-Za-z0-9._:/-]/g;

export interface CapturedUxEventRecord {
  readonly id: string;
  readonly capturedAtIso: string;
  readonly event: UxTelemetryEventInput;
}

export interface ExtractedClickTarget {
  readonly trackId: string;
  readonly trackSection: string;
  readonly elementRole: string;
  readonly conversionKey: string | null;
}

export function normalizeRoutePath(rawPath: string | null | undefined): string {
  if (!rawPath) return "/";
  const withoutQuery = rawPath.split("?")[0]?.split("#")[0] ?? "/";
  const cleaned = withoutQuery.trim().replace(/[\r\n\t]/g, "");
  if (!cleaned) return "/";
  const prefixed = cleaned.startsWith("/") ? cleaned : `/${cleaned}`;
  return prefixed.slice(0, 160);
}

export function classifyViewportBucket(widthPx: number): UxViewportBucket {
  if (widthPx < 768) return "MOBILE";
  if (widthPx < 1024) return "TABLET";
  return "DESKTOP";
}

export function sanitizeTrackToken(raw: string | null | undefined, maxLen: number): string | null {
  if (!raw) return null;
  const cleaned = raw.trim().replace(SAFE_TOKEN_RE, "-").slice(0, maxLen);
  return cleaned.length > 0 ? cleaned : null;
}

export function getOrCreateUxSessionId(): string {
  if (typeof window === "undefined") {
    return "ux-ssr";
  }
  try {
    const existing = window.sessionStorage.getItem(SESSION_ID_STORAGE_KEY);
    if (existing && /^[A-Za-z0-9._-]{4,64}$/.test(existing)) {
      return existing;
    }
    const generated =
      typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
        ? `ux-${crypto.randomUUID()}`
        : `ux-${Date.now().toString(36)}`;
    window.sessionStorage.setItem(SESSION_ID_STORAGE_KEY, generated);
    return generated;
  } catch {
    return typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
      ? `ux-${crypto.randomUUID()}`
      : `ux-${Date.now().toString(36)}`;
  }
}

export function readTelemetryEnabledPreference(): boolean {
  if (typeof window === "undefined") {
    return true;
  }
  const dnt = typeof navigator !== "undefined" ? navigator.doNotTrack : null;
  if (dnt === "1") {
    return false;
  }
  try {
    return window.sessionStorage.getItem(OPT_OUT_STORAGE_KEY) !== "1";
  } catch {
    return true;
  }
}

export function writeTelemetryEnabledPreference(enabled: boolean): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    if (enabled) {
      window.sessionStorage.removeItem(OPT_OUT_STORAGE_KEY);
    } else {
      window.sessionStorage.setItem(OPT_OUT_STORAGE_KEY, "1");
    }
  } catch {
    // Ignore restricted sessionStorage contexts
  }
}

const UUID_OR_NUMERIC_SEGMENT_RE =
  /\/(?:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|\d{3,})(?=\/|$)/gi;

function extractSafeInternalHrefPath(rawHref: string | null): string | null {
  if (!rawHref) return null;
  const trimmed = rawHref.trim();
  // Strictly allow single-slash internal relative paths; reject mailto:, tel:, http(s):, //, javascript:
  if (!trimmed.startsWith("/") || trimmed.startsWith("//")) {
    return null;
  }
  const normalized = normalizeRoutePath(trimmed).replace(UUID_OR_NUMERIC_SEGMENT_RE, "/:id");
  return sanitizeTrackToken(normalized, 64);
}
/**
 * Extracts semantic tracking attributes from a clicked DOM element without ever reading form values or user text PII.
 */
export function extractClickTarget(target: EventTarget | null): ExtractedClickTarget | null {
  if (typeof Element === "undefined" || !(target instanceof Element)) {
    return null;
  }
  const interactive = target.closest(
    "[data-track-id],[data-track-conversion],a,button,[role='button'],[role='tab']"
  );
  if (!interactive) {
    return null;
  }
  const tagName = interactive.tagName.toLowerCase();
  if (tagName === "input" || tagName === "textarea" || tagName === "select") {
    return null;
  }

  const explicitId = sanitizeTrackToken(interactive.getAttribute("data-track-id"), 96);
  const conversionKey = sanitizeTrackToken(interactive.getAttribute("data-track-conversion"), 96);
  const sectionHost = interactive.closest("[data-track-section]");
  const trackSection = sanitizeTrackToken(sectionHost?.getAttribute("data-track-section"), 64) ?? "workspace";
  const roleAttr = sanitizeTrackToken(interactive.getAttribute("role"), 32);
  const elementRole = roleAttr ?? (tagName === "a" ? "link" : tagName);

  const testId = sanitizeTrackToken(interactive.getAttribute("data-testid"), 64);
  const hrefPath = tagName === "a" ? extractSafeInternalHrefPath(interactive.getAttribute("href")) : null;
  const fallbackId = testId ? `testid:${testId}` : hrefPath ? `link:${hrefPath}` : `${elementRole}:${trackSection}`;

  return {
    trackId: explicitId ?? conversionKey ?? fallbackId,
    trackSection,
    elementRole,
    conversionKey,
  };
}

export function computeReachedScrollMilestones(
  scrollTop: number,
  viewportHeight: number,
  documentHeight: number,
  alreadyEmitted: ReadonlySet<ScrollMilestone>
): ScrollMilestone[] {
  if (documentHeight <= 0 || viewportHeight <= 0) {
    return [];
  }
  const maxScrollable = Math.max(0, documentHeight - viewportHeight);
  const percent =
    maxScrollable === 0
      ? 100
      : Math.min(100, Math.max(0, Math.round(((scrollTop + viewportHeight) / documentHeight) * 100)));

  const newlyReached: ScrollMilestone[] = [];
  for (const milestone of SCROLL_MILESTONES) {
    if (percent >= milestone && !alreadyEmitted.has(milestone)) {
      newlyReached.push(milestone);
    }
  }
  return newlyReached;
}

/**
 * Pure sliding-window rage-click detector: emits true when the same semantic trackId receives >= 3 clicks within 600ms.
 */
export class RageClickDetector {
  private static readonly MAX_TRACKED_KEYS = 200;
  private readonly windowMs: number;
  private readonly threshold: number;
  private readonly historyByTarget = new Map<string, number[]>();

  constructor(windowMs = 600, threshold = 3) {
    this.windowMs = windowMs;
    this.threshold = threshold;
  }

  recordClick(targetKey: string, nowMs: number): boolean {
    if (this.historyByTarget.size >= RageClickDetector.MAX_TRACKED_KEYS && !this.historyByTarget.has(targetKey)) {
      for (const [k, stamps] of this.historyByTarget) {
        if (stamps.every((ts) => nowMs - ts > this.windowMs)) {
          this.historyByTarget.delete(k);
        }
      }
      if (this.historyByTarget.size >= RageClickDetector.MAX_TRACKED_KEYS) {
        const oldestKey = this.historyByTarget.keys().next().value;
        if (oldestKey !== undefined) {
          this.historyByTarget.delete(oldestKey);
        }
      }
    }
    const existing = this.historyByTarget.get(targetKey) ?? [];
    const recent = existing.filter((ts) => nowMs - ts <= this.windowMs);
    recent.push(nowMs);
    if (recent.length >= this.threshold) {
      this.historyByTarget.set(targetKey, []);
      return true;
    }
    this.historyByTarget.set(targetKey, recent);
    return false;
  }

  reset(): void {
    this.historyByTarget.clear();
  }
}
