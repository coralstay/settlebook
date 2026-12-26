// ---
// title: frontend/src/features/orders/hooks/use-orders-console.ts
// description: '배달 주문 검색 필터·1:1 상세 조회·부분 환불 훅을 조합하는 주문 콘솔 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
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

function isAbortError(error: unknown): boolean {
  return error instanceof Error && error.name === "AbortError";
}

function isLatestActiveRequest(requestSeq: number, latestSeq: number, signal: AbortSignal): boolean {
  return requestSeq === latestSeq && !signal.aborted;
}

function shouldReportRequestError(
  requestSeq: number,
  latestSeq: number,
  signal: AbortSignal,
  error: unknown
): boolean {
  return isLatestActiveRequest(requestSeq, latestSeq, signal) && !isAbortError(error);
}

function replaceAbortController(controllerRef: { current: AbortController | null }): AbortController {
  controllerRef.current?.abort();
  const nextController = new AbortController();
  controllerRef.current = nextController;
  return nextController;
}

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
  const selectedOrderIdRef = useRef<string | null>(null);
  const listAbortRef = useRef<AbortController | null>(null);
  const detailAbortRef = useRef<AbortController | null>(null);
  const listRequestSeqRef = useRef(0);
  const detailRequestSeqRef = useRef(0);

  const abortListRequest = useCallback(() => {
    listAbortRef.current?.abort();
  }, []);

  const abortAllRequests = useCallback(() => {
    listAbortRef.current?.abort();
    detailAbortRef.current?.abort();
  }, []);

  useEffect(() => {
    latestFiltersRef.current = filters;
  }, [filters]);
  useEffect(() => abortAllRequests, [abortAllRequests]);
  const userId = session?.userId ?? null;

  const updateFilter = useCallback(<Key extends keyof OrderFilterInputs>(key: Key, value: OrderFilterInputs[Key]) => {
    setFilters((previous) => ({ ...previous, [key]: value }));
  }, []);

  const executeOrdersFetch = useCallback(
    async (queryFilters: OrderFilterInputs, fallbackError: string) => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return;
      const controller = replaceAbortController(listAbortRef);
      const requestSeq = ++listRequestSeqRef.current;
      setLoading(true);
      try {
        const orderList = await apiClient.listOrders(
          accessToken,
          buildOrderListFilters(queryFilters),
          controller.signal
        );
        if (!isLatestActiveRequest(requestSeq, listRequestSeqRef.current, controller.signal)) return;
        setOrders(orderList);
        setLastFetchedAt(new Date().toISOString());
      } catch (error) {
        if (shouldReportRequestError(requestSeq, listRequestSeqRef.current, controller.signal, error)) {
          notify("error", toErrorMessage(error, fallbackError));
        }
      } finally {
        if (requestSeq === listRequestSeqRef.current) {
          setLoading(false);
        }
      }
    },
    [accessTokenRef, notify]
  );

  const fetchOrders = useCallback(async () => {
    if (!accessTokenRef.current) return;
    if (isInvertedDateRange(filters.fromDate, filters.toDate)) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    await executeOrdersFetch(filters, "주문 목록 조회에 실패했습니다.");
  }, [accessTokenRef, executeOrdersFetch, filters, notify]);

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
    if (!userId || !accessTokenRef.current || isInvertedDateRange(filters.fromDate, filters.toDate)) return;
    const activeFilters: OrderFilterInputs = {
      ...latestFiltersRef.current,
      fromDate: filters.fromDate,
      toDate: filters.toDate,
    };
    void executeOrdersFetch(activeFilters, "주문 데이터 조회에 실패했습니다.");
    return abortListRequest;
  }, [accessTokenRef, executeOrdersFetch, abortListRequest, userId, filters.fromDate, filters.toDate]);

  const loadOrderDetail = useCallback(
    async (orderId: string, onLoaded?: (detail: OrderDetailView) => void) => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return;
      const controller = replaceAbortController(detailAbortRef);
      const requestSeq = ++detailRequestSeqRef.current;
      selectedOrderIdRef.current = orderId;
      setSelectedOrderId(orderId);
      setOrderDetail((previous) => (previous?.order.id === orderId ? previous : null));
      setLoadingDetail(true);
      try {
        const loadedDetail = await apiClient.getOrderDetail(accessToken, orderId, controller.signal);
        if (!isLatestActiveRequest(requestSeq, detailRequestSeqRef.current, controller.signal)) return;
        setOrderDetail(loadedDetail);
        onLoaded?.(loadedDetail);
      } catch (error) {
        if (shouldReportRequestError(requestSeq, detailRequestSeqRef.current, controller.signal, error)) {
          notify("error", toErrorMessage(error, "주문 상세 조회에 실패했습니다."));
        }
      } finally {
        if (requestSeq === detailRequestSeqRef.current) {
          setLoadingDetail(false);
        }
      }
    },
    [accessTokenRef, notify]
  );

  const { refundForm, syncIdempotencyKeyForDetail } = useOrderPartialRefund({
    accessToken: session?.accessToken ?? null,
    canWrite,
    orderDetail,
    notify,
    onAfterRefund: async (refundedOrderId) => {
      const reloads: Promise<void>[] = [fetchOrders()];
      if (selectedOrderIdRef.current === refundedOrderId) {
        reloads.push(loadOrderDetail(refundedOrderId, syncIdempotencyKeyForDetail));
      }
      await Promise.all(reloads);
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
