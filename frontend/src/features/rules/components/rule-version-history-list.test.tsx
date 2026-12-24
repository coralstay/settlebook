// ---
// title: frontend/src/features/rules/components/rule-version-history-list.test.tsx
// description: '정산 규칙 버전 이력의 최신 버전 우선 순서·ACTIVE 배지 단일 표시·요약 값 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 백엔드는 규칙을 버전 내림차순(findTop100ByTenantIdOrderByVersionDesc)으로 주고 화면은 첫 항목을 ACTIVE로
//   표시하므로, 순서가 바뀌거나 배지가 여러 개 붙으면 운영자가 잘못된 규칙을 현재 규칙으로 읽는다.
// [동작] 준비: v3·v2·v1 스냅샷 → 실행: RuleVersionHistoryList render → 단언: 버전 표시 순서, ACTIVE 배지 1개와 그 위치,
//   수수료율·마감 시각·로열티·절사 방식 요약, 누락된 플랫폼 수수료의 0.00% 표시.
// [확인] cd frontend && npx vitest run src/components/rules
// [한계] 발효 시각이 미래인 버전을 ACTIVE에서 빼는 판정은 화면에 없다(화면은 항상 현재 시각으로 버전을 만든다).

import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { makeRule, makeRuleSpec } from "@/test/fixtures";
import { RuleVersionHistoryList } from "@/features/rules/components/rule-version-history-list";

describe("RuleVersionHistoryList", () => {
  it("renders versions newest first and puts the single ACTIVE badge on the first card", () => {
    render(
      <RuleVersionHistoryList
        rules={[makeRule({ id: "r3", version: 3 }), makeRule({ id: "r2", version: 2 }), makeRule({ id: "r1", version: 1 })]}
      />
    );
    expect(screen.getAllByText(/^v\d+$/).map((el) => el.textContent)).toEqual(["v3", "v2", "v1"]);
    const badges = screen.getAllByText("ACTIVE");
    expect(badges).toHaveLength(1);
    expect(badges[0]?.previousElementSibling?.textContent).toBe("v3");
  });

  it("summarizes commission, cutoff, royalty and rounding for each version", () => {
    render(
      <RuleVersionHistoryList
        rules={[
          makeRule({
            ruleSpec: makeRuleSpec({
              platformCommissionBps: { BAEMIN_SIM: 680 },
              businessDayCutoffHour: 4,
              roundingMode: "FLOOR_KRW",
            }),
          }),
        ]}
      />
    );
    expect(screen.getByText("6.80% / 0.00%")).toBeTruthy();
    expect(screen.getByText("익일 4시")).toBeTruthy();
    expect(screen.getByText("FLAT_RATE")).toBeTruthy();
    expect(screen.getByText("FLOOR_KRW")).toBeTruthy();
  });

  it("renders nothing but the container for an empty history", () => {
    const { container } = render(<RuleVersionHistoryList rules={[]} />);
    expect(container.firstElementChild?.childElementCount).toBe(0);
  });
});
