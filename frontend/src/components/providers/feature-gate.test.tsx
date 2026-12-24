// ---
// title: frontend/src/components/providers/feature-gate.test.tsx
// description: 'Settlebook FeatureGate 및 환경 판정 유틸의 운영 기본 숨김·개발 프리뷰·테넌트별 분기 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 서버 /api/v1/capabilities 응답에 따라 외부 운영 사용자에게는 개발 전용 화면을 숨기고
//   권한 부여 테넌트·개발 환경에서만 화면을 렌더링하는지 빠르게 회귀 검증한다.
// [동작] FeatureGate에 운영 기본 맵·개발/맞춤 권한 맵을 전달해 DOM 렌더링과 fallback 표시를 단언한다.
// [확인] cd frontend && npx vitest run으로 검증한다.
// [한계] 백엔드 403 강제는 FeatureFlagServiceTest에서 별도로 검증한다.

import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { DEFAULT_SETTLEBOOK_FEATURES, FeatureGate, isNonProductionEnvironment } from "@/components/providers/feature-gate";

describe("Settlebook FeatureGate", () => {
  afterEach(() => {
    cleanup();
  });

  it("hides dev_beta_analytics under default production features and renders fallback", () => {
    expect(isNonProductionEnvironment("prod")).toBe(false);
    expect(isNonProductionEnvironment("production")).toBe(false);
    expect(isNonProductionEnvironment("dev")).toBe(true);

    render(
      <FeatureGate
        features={DEFAULT_SETTLEBOOK_FEATURES}
        feature="dev_beta_analytics"
        fallback={<span>prod-only-view</span>}
      >
        <span>beta-analytics-panel</span>
      </FeatureGate>
    );

    expect(screen.getByText("prod-only-view").textContent).toBe("prod-only-view");
    expect(screen.queryByText("beta-analytics-panel")).toBeNull();
  });

  it("renders tenant-entitled feature and hides disabled module per user profile", () => {
    const customFeatures = {
      ...DEFAULT_SETTLEBOOK_FEATURES,
      chaos_simulator: false,
      dev_beta_analytics: true,
    };

    render(
      <div>
        <FeatureGate features={customFeatures} feature="dev_beta_analytics">
          <span>beta-analytics-panel</span>
        </FeatureGate>
        <FeatureGate features={customFeatures} feature="chaos_simulator">
          <span>chaos-simulator-nav</span>
        </FeatureGate>
      </div>
    );

    expect(screen.getByText("beta-analytics-panel").textContent).toBe("beta-analytics-panel");
    expect(screen.queryByText("chaos-simulator-nav")).toBeNull();
  });
});
