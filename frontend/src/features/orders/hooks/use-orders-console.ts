// ---
// title: frontend/src/features/orders/hooks/use-orders-console.ts
// description: '배달 주문 검색 필터·1:1 상세 조회·부분 환불 훅을 조합하는 주문 콘솔 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 주문 검색 필터·목록·상세 드릴다운 상태와 부분 환불 폼(useOrderPartialRefund)을 명확히 분리해
//   단일 훅의 상태 밀집도와 반환 표면 크기를 줄인다.
// [동작] GET /api/v1/orders·GET /api/v1/orders/{orderId} 조회와 useOrderPartialRefund를 조합해 반환한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/accounting-and-orders.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 100건 조회 기준으로 동작한다.

"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiClient, type OrderDetailView, type OrderSummaryView, type StoreView } from "@/api/client";
import { useAuth } from "@/features/auth";
import { useOrderPartialRefund } from "@/features/orders/hooks/use-order-partial-refund";
import { buildOrderListFilters, type OrderFilterInputs } from "@/features/orders/model/order-refund-helpers";
import { useStableAccessToken } from "@/hooks/use-stable-access-token";
import { toErrorMessage } from "@/lib/errors";
import { isInvertedDateRange, monthStartKstIso, todayKstIso } from "@/lib/format";

export function useOrdersConsole() {
  const { session, canWrite, notify } = useAuth();
  const [filters, setFilters] = useState<OrderFilterInputs>({
    fromDate: monthStartKstIso(),
    toDate: todayKstIso(),
    storeId: "",
    platformCode: "",
    statusFilter: "",
    queryText: "",
  });

  const [stores, setStores] = useState<StoreView[]>([]);
  const [orders, setOrders] = useState<OrderSummaryView[]>([]);
  const [selectedOrderId, setSelectedOrderId] = useState<string | null>(null);
  const [orderDetail, setOrderDetail] = useState<OrderDetailView | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [lastFetchedAt, setLastFetchedAt] = useState<string | null>(null);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const latestFiltersRef = useRef(filters);
  useEffect(() => {
    latestFiltersRef.current = filters;
  }, [filters]);
  const userId = session?.userId ?? null;

  const updateFilter = useCallback(<Key extends keyof OrderFilterInputs>(key: Key, value: OrderFilterInputs[Key]) => {
    setFilters((previous) => ({ ...previous, [key]: value }));
  }, []);

  const fetchOrders = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    if (isInvertedDateRange(filters.fromDate, filters.toDate)) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setLoading(true);
    try {
      setOrders(await apiClient.listOrders(accessToken, buildOrderListFilters(filters)));
      setLastFetchedAt(new Date().toISOString());
    } catch (error) {
      notify("error", toErrorMessage(error, "주문 목록 조회에 실패했습니다."));
    } finally {
      setLoading(false);
    }
  }, [accessTokenRef, filters, notify]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!userId || !accessToken) return;
    let cancelled = false;
    void apiClient
      .listStores(accessToken)
      .then((storeList) => {
        if (!cancelled) {
          setStores(storeList);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          notify("error", toErrorMessage(error, "매장 목록 조회에 실패했습니다."));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, notify]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!userId || !accessToken || isInvertedDateRange(filters.fromDate, filters.toDate)) return;
    let cancelled = false;
    const activeFilters: OrderFilterInputs = {
      ...latestFiltersRef.current,
      fromDate: filters.fromDate,
      toDate: filters.toDate,
    };
    void apiClient
      .listOrders(accessToken, buildOrderListFilters(activeFilters))
      .then((orderList) => {
        if (cancelled) return;
        setOrders(orderList);
        setLastFetchedAt(new Date().toISOString());
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          notify("error", toErrorMessage(error, "주문 데이터 조회에 실패했습니다."));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, filters.fromDate, filters.toDate, notify]);

  const loadOrderDetail = useCallback(
    async (orderId: string, onLoaded?: (detail: OrderDetailView) => void) => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return;
      setSelectedOrderId(orderId);
      setLoadingDetail(true);
      try {
        const loadedDetail = await apiClient.getOrderDetail(accessToken, orderId);
        setOrderDetail(loadedDetail);
        onLoaded?.(loadedDetail);
      } catch (error) {
        notify("error", toErrorMessage(error, "주문 상세 조회에 실패했습니다."));
      } finally {
        setLoadingDetail(false);
      }
    },
    [accessTokenRef, notify]
  );

  const { refundForm, syncIdempotencyKeyForDetail } = useOrderPartialRefund({
    accessToken: session?.accessToken ?? null,
    canWrite,
    orderDetail,
    notify,
    onAfterRefund: async (orderId) => {
      await Promise.all([loadOrderDetail(orderId, syncIdempotencyKeyForDetail), fetchOrders()]);
    },
  });

  const selectOrder = useCallback(
    async (orderId: string) => {
      await loadOrderDetail(orderId, syncIdempotencyKeyForDetail);
    },
    [loadOrderDetail, syncIdempotencyKeyForDetail]
  );

  return {
    canWrite,
    filters,
    updateFilter,
    stores,
    orders,
    selectedOrderId,
    orderDetail,
    loading,
    loadingDetail,
    lastFetchedAt,
    refundForm,
    fetchOrders,
    selectOrder,
  };
}
