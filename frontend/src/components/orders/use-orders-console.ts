// ---
// title: frontend/src/components/orders/use-orders-console.ts
// description: '배달 주문 검색 필터·1:1 상세 조회·부분 환불 멱등 실행 상태를 캡슐화하는 주문 콘솔 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] orders/page.tsx에서 검색 필터·비동기 주문 조회·상세 드릴다운·부분 환불 실행 로직을 분리하고
//   필터 조립과 환불 입력 검증을 순수 도우미(order-refund-helpers.ts)로 위임해 복잡도를 7 이하로 유지한다.
// [동작] GET /api/v1/orders·GET /api/v1/orders/{orderId}·POST /api/v1/orders/{orderId}/partial-refund
//   호출과 오류·성공 알림을 일관된 상태 인터페이스로 제공한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/accounting-and-orders.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 100건 조회 기준으로 동작한다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { apiClient, type OrderDetailView, type OrderSummaryView, type StoreView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import {
  buildNextRefundIdempotencyKey,
  buildOrderListFilters,
  formatPartialRefundNotice,
  isInvertedOrderDateRange,
  validatePartialRefundDraft,
} from "@/components/orders/order-refund-helpers";
import { toErrorMessage } from "@/lib/errors";
import { monthStartKstIso, todayKstIso } from "@/lib/format";
import { useStableAccessToken } from "@/lib/use-stable-access-token";

export function useOrdersConsole() {
  const { session, canWrite, notify } = useAuth();
  const [fromDate, setFromDate] = useState(monthStartKstIso());
  const [toDate, setToDate] = useState(todayKstIso());
  const [storeId, setStoreId] = useState("");
  const [platformCode, setPlatformCode] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [queryText, setQueryText] = useState("");

  const [stores, setStores] = useState<StoreView[]>([]);
  const [orders, setOrders] = useState<OrderSummaryView[]>([]);
  const [selectedOrderId, setSelectedOrderId] = useState<string | null>(null);
  const [orderDetail, setOrderDetail] = useState<OrderDetailView | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadingDetail, setLoadingDetail] = useState(false);

  const [refundDate, setRefundDate] = useState(todayKstIso());
  const [refundAmount, setRefundAmount] = useState("5000");
  const [refundReason, setRefundReason] = useState("");
  const [refundIdemKey, setRefundIdemKey] = useState(`pref-${todayKstIso()}-01`);
  const [submittingRefund, setSubmittingRefund] = useState(false);

  const accessTokenRef = useStableAccessToken(session?.accessToken);
  const userId = session?.userId ?? null;

  const fetchOrders = useCallback(async () => {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    if (isInvertedOrderDateRange(fromDate, toDate)) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setLoading(true);
    try {
      const filters = buildOrderListFilters({
        fromDate,
        toDate,
        storeId,
        platformCode,
        statusFilter,
        queryText,
      });
      setOrders(await apiClient.listOrders(accessToken, filters));
    } catch (error) {
      notify("error", toErrorMessage(error, "주문 목록 조회에 실패했습니다."));
    } finally {
      setLoading(false);
    }
  }, [accessTokenRef, fromDate, toDate, storeId, platformCode, statusFilter, queryText, notify]);

  useEffect(() => {
    const accessToken = accessTokenRef.current;
    if (!userId || !accessToken || isInvertedOrderDateRange(fromDate, toDate)) return;
    let cancelled = false;
    void Promise.all([
      apiClient.listStores(accessToken),
      apiClient.listOrders(accessToken, { from: fromDate, to: toDate, limit: 100 }),
    ])
      .then(([storeList, orderList]) => {
        if (cancelled) return;
        setStores(storeList);
        setOrders(orderList);
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          notify("error", toErrorMessage(error, "주문 데이터 조회에 실패했습니다."));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, fromDate, toDate, notify]);

  const selectOrder = useCallback(
    async (orderId: string) => {
      const accessToken = accessTokenRef.current;
      if (!accessToken) return;
      setSelectedOrderId(orderId);
      setLoadingDetail(true);
      try {
        const loadedDetail = await apiClient.getOrderDetail(accessToken, orderId);
        setOrderDetail(loadedDetail);
        setRefundIdemKey(buildNextRefundIdempotencyKey(loadedDetail));
      } catch (error) {
        notify("error", toErrorMessage(error, "주문 상세 조회에 실패했습니다."));
      } finally {
        setLoadingDetail(false);
      }
    },
    [accessTokenRef, notify]
  );

  const submitPartialRefund = useCallback(async () => {
    if (!session || !canWrite || !orderDetail) return;
    const validation = validatePartialRefundDraft({
      refundDate,
      refundAmount,
      refundReason,
      refundIdemKey,
    });
    if (!validation.ok) {
      notify("error", validation.errorMessage);
      return;
    }
    setSubmittingRefund(true);
    try {
      const refundResult = await apiClient.createPartialRefund(
        session.accessToken,
        orderDetail.order.id,
        validation.payload
      );
      notify(
        "success",
        formatPartialRefundNotice(
          refundResult.duplicateIgnored,
          refundResult.refundAmountKrw,
          refundResult.remainingRefundableKrw
        )
      );
      setRefundReason("");
      await Promise.all([selectOrder(orderDetail.order.id), fetchOrders()]);
    } catch (error) {
      notify("error", toErrorMessage(error, "부분 환불 실행에 실패했습니다."));
    } finally {
      setSubmittingRefund(false);
    }
  }, [
    canWrite,
    fetchOrders,
    notify,
    orderDetail,
    refundAmount,
    refundDate,
    refundIdemKey,
    refundReason,
    selectOrder,
    session,
  ]);

  return {
    canWrite,
    fromDate,
    setFromDate,
    toDate,
    setToDate,
    storeId,
    setStoreId,
    platformCode,
    setPlatformCode,
    statusFilter,
    setStatusFilter,
    queryText,
    setQueryText,
    stores,
    orders,
    selectedOrderId,
    orderDetail,
    loading,
    loadingDetail,
    refundDate,
    setRefundDate,
    refundAmount,
    setRefundAmount,
    refundReason,
    setRefundReason,
    refundIdemKey,
    setRefundIdemKey,
    submittingRefund,
    fetchOrders,
    selectOrder,
    submitPartialRefund,
  };
}
