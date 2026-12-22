// ---
// title: frontend/src/api/types/analytics.ts
// description: '퍼스트파티 UX 태깅 텔레메트리 수집 및 OpenFeature A/B 실험 통계 리포트 TypeScript DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 프론트엔드 UX 태깅 수집기와 A/B 실험 리포트 콘솔이 백엔드 UxAnalyticsViews OpenAPI 스키마와
//   1:1 일치하는 타입 계약을 독립 도메인 모듈로 유지해야 한다.
// [동작] UxTelemetryEventInput, IngestUxTelemetryRequest/Response, AbVariantMetricsView,
//   AbStatisticalComparisonView, TrackedElementSummaryView, RouteEngagementView, UxAbReportView 타입을 내보낸다.
// [확인] npm --prefix frontend run typecheck 및 src/test/builders.contract.test.ts로 검증한다.
// [한계] 백엔드 UxAnalyticsViews 레코드 변경 시 OpenAPI 계약 테스트가 필드 드리프트를 탐지한다.

export type UxTelemetryEventType =
  | "PAGE_VIEW"
  | "UI_CLICK"
  | "SCROLL_DEPTH"
  | "WEB_VITAL"
  | "RAGE_CLICK"
  | "CTA_CONVERSION"
  | "EXPERIMENT_EXPOSURE";

export type UxExposureStage = "ASSIGNED" | "VIEWED";
export type UxVitalName = "LCP" | "INP" | "CLS" | "FCP" | "TTFB";
export type UxViewportBucket = "MOBILE" | "TABLET" | "DESKTOP";

export interface UxTelemetryEventInput {
  sessionId: string;
  routePath: string;
  eventType: UxTelemetryEventType;
  trackId?: string | null;
  trackSection?: string | null;
  elementRole?: string | null;
  scrollDepthPct?: 25 | 50 | 75 | 100 | null;
  vitalName?: UxVitalName | null;
  vitalValueMillis?: number | null;
  experimentKey?: string | null;
  viewportBucket: UxViewportBucket;
  exposureStage?: UxExposureStage | null;
}

export interface IngestUxTelemetryRequest {
  events: UxTelemetryEventInput[];
}

export interface IngestUxTelemetryResponse {
  acceptedCount: number;
  assignedExperimentKey: string;
  assignedVariant: string;
}

export interface AbVariantMetricsView {
  variant: string;
  uniqueSessions: number;
  assignedExposures: number;
  viewedExposures: number;
  pageViews: number;
  uiClicks: number;
  ctaConversions: number;
  convertedSessions: number;
  conversionRatePct: number;
  scrollDepth25RatePct: number;
  scrollDepth50RatePct: number;
  scrollDepth75RatePct: number;
  scrollDepth100RatePct: number;
  rageClicks: number;
  rageClickRatePct: number;
  p95LcpMs: number | null;
  p95InpMs: number | null;
  p95ClsMilli: number | null;
}

export type AbStatisticalVerdict =
  | "INSUFFICIENT_SAMPLE"
  | "TREATMENT_WINS"
  | "CONTROL_WINS"
  | "NO_SIGNIFICANT_DIFFERENCE";

export interface AbStatisticalComparisonView {
  controlVariant: string;
  treatmentVariant: string;
  controlRatePct: number;
  treatmentRatePct: number;
  absoluteLiftPct: number;
  relativeLiftPct: number;
  zScore: number;
  pValue: number;
  confidenceInterval95LowPct: number;
  confidenceInterval95HighPct: number;
  statisticallySignificant: boolean;
  minSessionsPerVariant: number;
  expectedTreatmentRolloutPct: number;
  sampleRatioChiSquare: number;
  sampleRatioPValue: number;
  sampleRatioMismatchDetected: boolean;
  verdict: AbStatisticalVerdict;
}

export interface TrackedElementSummaryView {
  trackId: string;
  trackSection: string;
  clicks: number;
  rageClicks: number;
  conversions: number;
}

export interface RouteEngagementView {
  routePath: string;
  pageViews: number;
  uniqueSessions: number;
  scroll75RatePct: number;
  clicks: number;
  rageClicks: number;
}

export interface UxAbReportView {
  experimentKey: string;
  windowDays: number;
  totalEvents: number;
  totalSessions: number;
  generatedAt: string;
  variants: AbVariantMetricsView[];
  comparison: AbStatisticalComparisonView;
  topElements: TrackedElementSummaryView[];
  routeBreakdown: RouteEngagementView[];
}

export type ExperimentRolloutAction = "SET_ROLLOUT" | "PROMOTE_TREATMENT" | "ROLLBACK_CONTROL" | "PAUSE";
export type ExperimentRolloutStatus = "RUNNING" | "PROMOTED_TREATMENT" | "ROLLED_BACK_CONTROL" | "PAUSED";
export type ExperimentRolloutSource = "DEFAULT_CONFIG" | "TENANT_DB_OVERRIDE";

export interface UpdateExperimentRolloutRequest {
  action: ExperimentRolloutAction;
  rolloutPercentage?: number | null;
  reason?: string | null;
}

export interface ExperimentRolloutControlView {
  experimentKey: string;
  rolloutPercentage: number;
  status: ExperimentRolloutStatus;
  source: ExperimentRolloutSource;
  reason: string | null;
  updatedBy: string;
  updatedAt: string;
  version: number;
}

export type TenantAbExperimentStatus =
  | "DRAFT"
  | "RUNNING"
  | "PROMOTED_TREATMENT"
  | "ROLLED_BACK_CONTROL"
  | "PAUSED"
  | "ARCHIVED";

export type TenantAbExperimentSource = "BUILTIN_CATALOG" | "TENANT_CUSTOM";

export interface CreateTenantExperimentRequest {
  experimentKey: string;
  name: string;
  hypothesis: string;
  targetRoute?: string | null;
  primaryConversionTrackId?: string | null;
  controlVariant?: string | null;
  treatmentVariant?: string | null;
  rolloutPercentage?: number | null;
  expiresAt?: string | null;
  controlPayload?: Record<string, string> | null;
  treatmentPayload?: Record<string, string> | null;
}

export interface UpdateTenantExperimentRequest {
  name: string;
  hypothesis: string;
  targetRoute?: string | null;
  primaryConversionTrackId?: string | null;
  expiresAt?: string | null;
  controlPayload?: Record<string, string> | null;
  treatmentPayload?: Record<string, string> | null;
}

export interface ExperimentLifecycleRequest {
  rolloutPercentage?: number | null;
  reason?: string | null;
}

export interface TenantAbExperimentView {
  id: string;
  tenantId: string;
  experimentKey: string;
  name: string;
  hypothesis: string;
  targetRoute: string;
  primaryConversionTrackId: string | null;
  controlVariant: string;
  treatmentVariant: string;
  rolloutPercentage: number;
  status: TenantAbExperimentStatus;
  source: TenantAbExperimentSource;
  expiresAt: string | null;
  controlPayload: Record<string, string>;
  treatmentPayload: Record<string, string>;
  createdBy: string;
  updatedBy: string;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface AnalyticsTenantScopeView {
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  status: string;
}

export interface TenantExperimentReportEntryView {
  experiment: TenantAbExperimentView;
  control: ExperimentRolloutControlView;
  report: UxAbReportView;
}

export interface TenantUxReportBundleView {
  tenantId: string;
  tenantCode: string;
  tenantName: string;
  windowDays: number;
  generatedAt: string;
  experiments: TenantExperimentReportEntryView[];
}

export type BrandAccentToken = "indigo" | "emerald" | "sky" | "amber" | "rose";

export interface PublicTenantPortalView {
  tenantCode: string;
  tenantName: string;
  brandAccentToken: BrandAccentToken;
  landingHeadline: string;
  landingSubheadline: string;
  active: boolean;
}

export interface RecordPublicAcquisitionRequest {
  tenantCode: string;
  anonymousVisitorId: string;
  landingRoute?: string | null;
  utmSource?: string | null;
  utmMedium?: string | null;
  utmCampaign?: string | null;
  utmContent?: string | null;
  utmTerm?: string | null;
  referrerHost?: string | null;
  viewportBucket?: UxViewportBucket | null;
}

export interface RecordPublicAcquisitionResponse {
  accepted: boolean;
  anonymousVisitorId: string;
  normalizedSource: string;
  normalizedMedium: string;
}

export interface AcquisitionChannelRowView {
  utmSource: string;
  utmMedium: string;
  utmCampaign: string;
  referrerHost: string;
  uniqueVisitors: number;
  totalTouches: number;
  convertedUsers: number;
  loginConversionRatePct: number;
}

export interface AcquisitionFunnelSummaryView {
  windowDays: number;
  totalTouches: number;
  uniqueVisitors: number;
  stitchedUsers: number;
  overallLoginConversionRatePct: number;
  generatedAt: string;
  channels: AcquisitionChannelRowView[];
}
