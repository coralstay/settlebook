---- MODULE OrderRefundReconciliationPeriodProtocol ----
EXTENDS Naturals, FiniteSets

(*
 * Settlebook Business & Accounting Lifecycle Specification (Slices B2 + B4)
 *
 * Models the exact finite-state safety boundary across:
 *   1. Order Approval -> Immutable ORIGINAL double-entry ledger posting
 *   2. Multiple Partial Refunds (bounded by GrossAmount, never over-refunded)
 *   3. Full Cancellation -> REVERSAL of exact remaining unrefunded balance
 *   4. Two-Tier Set-Theoretic External Reconciliation (MATCHED <=> P = L, 0-KRW tolerance)
 *   5. Two-Person Cross-Approval Accounting Period Close (approver # requester) & Reopen
 *   6. Closed-Period Immutability (post-close changes permitted ONLY via separate ADJUSTMENT ledger)
 *)

CONSTANTS Orders, Operators, GrossAmount

VARIABLES
    orderStatus,
    refundedAmount,
    netLedger,
    externalNet,
    reconcileStatus,
    closeRequester,
    closeApprover,
    periodClosed,
    closedSnapshot,
    adjustmentCount

vars == <<
    orderStatus, refundedAmount, netLedger, externalNet,
    reconcileStatus, closeRequester, closeApprover,
    periodClosed, closedSnapshot, adjustmentCount
>>

OrderStatuses == {"NONE", "APPROVED", "PARTIALLY_REFUNDED", "CANCELLED"}
ReconcileStatuses == {"UNRUN", "MATCHED", "MISMATCHED"}
OptionalOperators == Operators \cup {"NONE"}

Init ==
    /\ orderStatus = [orderId \in Orders |-> "NONE"]
    /\ refundedAmount = [orderId \in Orders |-> 0]
    /\ netLedger = [orderId \in Orders |-> 0]
    /\ externalNet = [orderId \in Orders |-> 0]
    /\ reconcileStatus = "UNRUN"
    /\ closeRequester = "NONE"
    /\ closeApprover = "NONE"
    /\ periodClosed = FALSE
    /\ closedSnapshot = [orderId \in Orders |-> 0]
    /\ adjustmentCount = 0

(* 1. Approve an order in an open period: post immutable ORIGINAL ledger balance *)
ApproveOrder(orderId) ==
    /\ ~periodClosed
    /\ orderStatus[orderId] = "NONE"
    /\ orderStatus' = [orderStatus EXCEPT ![orderId] = "APPROVED"]
    /\ netLedger' = [netLedger EXCEPT ![orderId] = GrossAmount]
    /\ reconcileStatus' = "UNRUN"
    /\ closeRequester' = "NONE"
    /\ UNCHANGED <<refundedAmount, externalNet, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 2. Partial refund in an open period: strictly bounded so cumulative refunds never exceed GrossAmount *)
PartialRefund(orderId, refundDelta) ==
    /\ ~periodClosed
    /\ orderStatus[orderId] \in {"APPROVED", "PARTIALLY_REFUNDED"}
    /\ refundDelta \in 1..GrossAmount
    /\ refundedAmount[orderId] + refundDelta < GrossAmount
    /\ refundedAmount' = [refundedAmount EXCEPT ![orderId] = @ + refundDelta]
    /\ netLedger' = [netLedger EXCEPT ![orderId] = @ - refundDelta]
    /\ orderStatus' = [orderStatus EXCEPT ![orderId] = "PARTIALLY_REFUNDED"]
    /\ reconcileStatus' = "UNRUN"
    /\ closeRequester' = "NONE"
    /\ UNCHANGED <<externalNet, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 3. Full cancellation (or final refund bringing balance to 0): posts REVERSAL for exact remaining balance *)
FullCancel(orderId) ==
    /\ ~periodClosed
    /\ orderStatus[orderId] \in {"APPROVED", "PARTIALLY_REFUNDED"}
    /\ refundedAmount' = [refundedAmount EXCEPT ![orderId] = GrossAmount]
    /\ netLedger' = [netLedger EXCEPT ![orderId] = 0]
    /\ orderStatus' = [orderStatus EXCEPT ![orderId] = "CANCELLED"]
    /\ reconcileStatus' = "UNRUN"
    /\ closeRequester' = "NONE"
    /\ UNCHANGED <<externalNet, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 4a. External platform ground-truth report synchronizes cleanly with internal net *)
SyncExternalExact(orderId) ==
    /\ ~periodClosed
    /\ externalNet[orderId] # netLedger[orderId]
    /\ externalNet' = [externalNet EXCEPT ![orderId] = netLedger[orderId]]
    /\ reconcileStatus' = "UNRUN"
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, closeRequester, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 4b. External platform injects a 1-KRW discrepancy drift (tests zero-tolerance rejection) *)
InjectExternalOneKrwDrift(orderId) ==
    /\ ~periodClosed
    /\ externalNet[orderId] < GrossAmount
    /\ externalNet' = [externalNet EXCEPT ![orderId] = @ + 1]
    /\ reconcileStatus' = "UNRUN"
    /\ closeRequester' = "NONE"
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 5. Two-tier set-theoretic reconciliation: MATCHED iff every order matches with 0-KRW tolerance *)
RunReconciliation ==
    /\ ~periodClosed
    /\ reconcileStatus' =
        IF \A orderId \in Orders : externalNet[orderId] = netLedger[orderId]
        THEN "MATCHED"
        ELSE "MISMATCHED"
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, externalNet, closeRequester, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 6a. Operator 1 requests period close (allowed only after MATCHED reconciliation) *)
RequestPeriodClose(operator) ==
    /\ ~periodClosed
    /\ reconcileStatus = "MATCHED"
    /\ closeRequester = "NONE"
    /\ closeRequester' = operator
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, externalNet, reconcileStatus, closeApprover, periodClosed, closedSnapshot, adjustmentCount>>

(* 6b. Distinct Operator 2 approves close (2-person cross-approval) and freezes closedSnapshot *)
ApprovePeriodClose(operator) ==
    /\ ~periodClosed
    /\ reconcileStatus = "MATCHED"
    /\ closeRequester # "NONE"
    /\ operator # closeRequester
    /\ closeApprover' = operator
    /\ periodClosed' = TRUE
    /\ closedSnapshot' = netLedger
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, externalNet, reconcileStatus, closeRequester, adjustmentCount>>

(* 7. Post-close manual adjustment records separate ADJUSTMENT without mutating closedSnapshot/netLedger *)
PostManualAdjustment ==
    /\ periodClosed
    /\ adjustmentCount < 2
    /\ adjustmentCount' = adjustmentCount + 1
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, externalNet, reconcileStatus, closeRequester, closeApprover, periodClosed, closedSnapshot>>

(* 8. Explicit audited reopen transitions period back to open and clears close approval *)
ReopenPeriod ==
    /\ periodClosed
    /\ periodClosed' = FALSE
    /\ closeRequester' = "NONE"
    /\ closeApprover' = "NONE"
    /\ reconcileStatus' = "UNRUN"
    /\ UNCHANGED <<orderStatus, refundedAmount, netLedger, externalNet, closedSnapshot, adjustmentCount>>

Next ==
    \/ \E orderId \in Orders : ApproveOrder(orderId)
    \/ \E orderId \in Orders, refundDelta \in 1..GrossAmount : PartialRefund(orderId, refundDelta)
    \/ \E orderId \in Orders : FullCancel(orderId)
    \/ \E orderId \in Orders : SyncExternalExact(orderId)
    \/ \E orderId \in Orders : InjectExternalOneKrwDrift(orderId)
    \/ RunReconciliation
    \/ \E operator \in Operators : RequestPeriodClose(operator)
    \/ \E operator \in Operators : ApprovePeriodClose(operator)
    \/ PostManualAdjustment
    \/ ReopenPeriod

Spec == Init /\ [][Next]_vars

(* ---- Safety Invariants ---- *)

TypeInvariant ==
    /\ orderStatus \in [Orders -> OrderStatuses]
    /\ refundedAmount \in [Orders -> 0..GrossAmount]
    /\ netLedger \in [Orders -> 0..GrossAmount]
    /\ externalNet \in [Orders -> 0..GrossAmount]
    /\ reconcileStatus \in ReconcileStatuses
    /\ closeRequester \in OptionalOperators
    /\ closeApprover \in OptionalOperators
    /\ periodClosed \in BOOLEAN
    /\ closedSnapshot \in [Orders -> 0..GrossAmount]
    /\ adjustmentCount \in 0..2

NoOverRefund ==
    \A orderId \in Orders : refundedAmount[orderId] <= GrossAmount

LedgerEqualsNetOrder ==
    \A orderId \in Orders :
        netLedger[orderId] =
            IF orderStatus[orderId] = "NONE" THEN 0 ELSE GrossAmount - refundedAmount[orderId]

CancelledOrderZeroNet ==
    \A orderId \in Orders :
        orderStatus[orderId] = "CANCELLED" => netLedger[orderId] = 0

TwoPersonApprovalEnforced ==
    periodClosed => (
        closeRequester # "NONE"
        /\ closeApprover # "NONE"
        /\ closeRequester # closeApprover
    )

MatchedIffExactExternalEquality ==
    reconcileStatus = "MATCHED" => (\A orderId \in Orders : externalNet[orderId] = netLedger[orderId])

ClosedPeriodImmutability ==
    periodClosed => (\A orderId \in Orders : netLedger[orderId] = closedSnapshot[orderId])

====
