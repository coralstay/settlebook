// ---
// title: frontend/src/components/orders/use-orders-console.ts
// description: '배달 주문 검색 필터·1:1 상세 조회·부분 환불 멱등 실행 상태를 캡슐화하는 주문 콘솔 피처 훅'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] orders/page.tsx에서 검색 필터·비동기 주문 조회·상세 드릴다운·부분 환불 검증 로직을 분리해
//   페이지 컴포넌트를 순수 프레젠테이션 조합에 집중시키고 가독성을 높인다.
// [동작] GET /api/v1/orders·GET /api/v1/orders/{orderId}·POST /api/v1/orders/{orderId}/partial-refund
//   호출과 오류·성공 알림을 일관된 상태 인터페이스로 제공한다.
// [확인] src/app/orders/page.test.tsx(Vitest), e2e/accounting-and-orders.spec.ts(Playwright), npm run verify로 검증한다.
// [한계] 단일 검색 결과는 백엔드 상한 100건 조회 기준으로 동작한다.

"use client";

import { useCallback, useEffect, useState } from "react";
import { apiClient, type OrderDetailView, type OrderSummaryView, type StoreView } from "@/api/client";
import { useAuth } from "@/components/auth-provider";
import { formatKrw, monthStartKstIso, todayKstIso } from "@/lib/format";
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
    if (fromDate && toDate && fromDate > toDate) {
      notify("error", "시작 영업일은 종료 영업일보다 늦을 수 없습니다.");
      return;
    }
    setLoading(true);
    try {
      const orderList = await apiClient.listOrders(accessToken, {
        ...(fromDate ? { from: fromDate } : {}),
        ...(toDate ? { to: toDate } : {}),
        ...(storeId ? { storeId } : {}),
        ...(platformCode ? { platformCode } : {}),
        ...(statusFilter ? { status: statusFilter } : {}),
        ...(queryText.trim() ? { query: queryText.trim() } : {}),
        limit: 100,
      });
      setOrders(orderList);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "주문 목록 조회에 실패했습니다.");
    } finally {
      setLoading(false);
    }
  }, [accessTokenRef, fromDate, toDate, storeId, platformCode, statusFilter, queryText, notify]);

  useEffect(() => {
    if (!userId) return;
    if (fromDate && toDate && fromDate > toDate) return;
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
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
          notify("error", error instanceof Error ? error.message : "주문 데이터 조회에 실패했습니다.");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [accessTokenRef, userId, fromDate, toDate, notify]);

  async function selectOrder(orderId: string) {
    const accessToken = accessTokenRef.current;
    if (!accessToken) return;
    setSelectedOrderId(orderId);
    setLoadingDetail(true);
    try {
      const loadedDetail = await apiClient.getOrderDetail(accessToken, orderId);
      setOrderDetail(loadedDetail);
      setRefundIdemKey(`pref-${loadedDetail.order.externalOrderId.slice(-12)}-${loadedDetail.ledgerEntries.length + 1}`);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "주문 상세 조회에 실패했습니다.");
    } finally {
      setLoadingDetail(false);
    }
  }

  async function submitPartialRefund() {
    if (!session || !canWrite || !orderDetail) return;
    const parsedAmountKrw = Number(refundAmount);
    if (!Number.isFinite(parsedAmountKrw) || parsedAmountKrw <= 0) {
      notify("error", "부분 환불 금액(원)은 1원 이상이어야 합니다.");
      return;
    }
    if (!refundReason.trim() || !refundIdemKey.trim()) {
      notify("error", "부분 환불 사유와 멱등 키를 모두 입력해야 합니다.");
      return;
    }
    setSubmittingRefund(true);
    try {
      const refundResult = await apiClient.createPartialRefund(session.accessToken, orderDetail.order.id, {
        businessDate: refundDate,
        refundAmountKrw: Math.trunc(parsedAmountKrw),
        reason: refundReason.trim(),
        idempotencyKey: refundIdemKey.trim(),
      });
      notify(
        "success",
        refundResult.duplicateIgnored
          ? `동일 멱등 키의 기존 부분 환불 결과를 반환했습니다 (${formatKrw(refundResult.refundAmountKrw)}).`
          : `부분 환불 ${formatKrw(refundResult.refundAmountKrw)} 처리 완료 (잔여 환불 가능액 ${formatKrw(refundResult.remainingRefundableKrw)}).`
      );
      setRefundReason("");
      await Promise.all([selectOrder(orderDetail.order.id), fetchOrders()]);
    } catch (error) {
      notify("error", error instanceof Error ? error.message : "부분 환불 실행에 실패했습니다.");
    } finally {
      setSubmittingRefund(false);
    }
  }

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
