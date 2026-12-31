---- MODULE PubSubOutboxVoucherProtocol ----
EXTENDS Naturals, FiniteSets

(*
 * Settlebook Distributed Settlement Protocol Specification
 *
 * Models the end-to-end distributed safety boundary across:
 *   1. Edge Webhook Acceptance -> Google Cloud Pub/Sub Durable Raw Buffer (ADR-0014)
 *   2. PostgreSQL 18 Atomic Immutable Ledger + Transactional Outbox + Pending Voucher
 *   3. Outbox Relay + Circuit-Breaker Transient Deferral (zero retry burn)
 *   4. External ERP Dispatch with Read-Before-Retry under 504 Commit-Then-Timeout faults
 *   5. Accounting Period Close guard protecting closed-period ledger immutability
 *   6. Arbitrary DB / WAS / ERP crash & recovery interleavings
 *)

CONSTANTS Orders, MaxRetries

VARIABLES
    dbUp,
    wasUp,
    erpUp,
    circuitOpen,
    periodClosed,
    acceptedEdge,
    pubsubRaw,
    ledgerPosted,
    outboxState,
    outboxRetries,
    voucherState,
    voucherAttempts,
    erpPostCount,
    erpKnown

vars == <<
    dbUp, wasUp, erpUp, circuitOpen, periodClosed,
    acceptedEdge, pubsubRaw, ledgerPosted,
    outboxState, outboxRetries, voucherState, voucherAttempts,
    erpPostCount, erpKnown
>>

OutboxStatuses == {"NONE", "PENDING", "PUBLISHED", "DEAD_LETTER"}
VoucherStatuses == {"NONE", "PENDING", "FAILED", "SENT", "DEAD_LETTER"}

Init ==
    /\ dbUp = TRUE
    /\ wasUp = TRUE
    /\ erpUp = TRUE
    /\ circuitOpen = FALSE
    /\ periodClosed = FALSE
    /\ acceptedEdge = {}
    /\ pubsubRaw = {}
    /\ ledgerPosted = {}
    /\ outboxState = [orderId \in Orders |-> "NONE"]
    /\ outboxRetries = [orderId \in Orders |-> 0]
    /\ voucherState = [orderId \in Orders |-> "NONE"]
    /\ voucherAttempts = [orderId \in Orders |-> 0]
    /\ erpPostCount = [orderId \in Orders |-> 0]
    /\ erpKnown = {}

(* 1. Edge accepts webhook into Google Cloud Pub/Sub durable buffer even during DB outage *)
AcceptWebhookAtEdge(orderId) ==
    /\ orderId \notin acceptedEdge
    /\ acceptedEdge' = acceptedEdge \cup {orderId}
    /\ pubsubRaw' = pubsubRaw \cup {orderId}
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        ledgerPosted, outboxState, outboxRetries,
        voucherState, voucherAttempts, erpPostCount, erpKnown
       >>

(* 2. Delivery platform redelivers an already-accepted webhook (at-least-once duplicate) *)
DuplicateWebhookAtEdge(orderId) ==
    /\ orderId \in acceptedEdge
    /\ pubsubRaw' = pubsubRaw \cup {orderId}
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, ledgerPosted, outboxState, outboxRetries,
        voucherState, voucherAttempts, erpPostCount, erpKnown
       >>

(* 3. Pub/Sub Push drains raw envelope into PostgreSQL 18 ledger + outbox + voucher atomically *)
DrainPubSubToLedger(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ ~periodClosed
    /\ orderId \in pubsubRaw
    /\ pubsubRaw' = pubsubRaw \ {orderId}
    /\ IF orderId \notin ledgerPosted THEN
           /\ ledgerPosted' = ledgerPosted \cup {orderId}
           /\ outboxState' = [outboxState EXCEPT ![orderId] = "PENDING"]
           /\ voucherState' = [voucherState EXCEPT ![orderId] = "PENDING"]
       ELSE
           /\ UNCHANGED <<ledgerPosted, outboxState, voucherState>>
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, outboxRetries, voucherAttempts, erpPostCount, erpKnown
       >>

(* 4. Circuit breaker OPEN defers dispatch WITHOUT burning retry budget or entering DEAD_LETTER *)
DeferOutboxCircuitOpen(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ circuitOpen
    /\ outboxState[orderId] = "PENDING"
    /\ voucherState[orderId] \in {"PENDING", "FAILED"}
    /\ voucherState' = [voucherState EXCEPT ![orderId] = "FAILED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherAttempts, erpPostCount, erpKnown
       >>

(* 5a. Read-Before-Retry detects prior 504-committed ERP voucher and settles with ZERO extra POST *)
DispatchReadBeforeRetryHit(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ erpUp
    /\ ~circuitOpen
    /\ outboxState[orderId] = "PENDING"
    /\ voucherState[orderId] \in {"PENDING", "FAILED"}
    /\ orderId \in erpKnown
    /\ voucherState' = [voucherState EXCEPT ![orderId] = "SENT"]
    /\ outboxState' = [outboxState EXCEPT ![orderId] = "PUBLISHED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxRetries, voucherAttempts, erpPostCount, erpKnown
       >>

(* 5b. Normal first-time ERP POST succeeds and commits SENT + PUBLISHED *)
DispatchErpSuccess(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ erpUp
    /\ ~circuitOpen
    /\ outboxState[orderId] = "PENDING"
    /\ voucherState[orderId] \in {"PENDING", "FAILED"}
    /\ orderId \notin erpKnown
    /\ erpPostCount' = [erpPostCount EXCEPT ![orderId] = @ + 1]
    /\ erpKnown' = erpKnown \cup {orderId}
    /\ voucherState' = [voucherState EXCEPT ![orderId] = "SENT"]
    /\ outboxState' = [outboxState EXCEPT ![orderId] = "PUBLISHED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxRetries, voucherAttempts
       >>

(* 5c. 504 Commit-Then-Timeout: ERP commits the voucher, but response times out before API records SENT *)
DispatchErpCommitThenTimeout(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ erpUp
    /\ ~circuitOpen
    /\ outboxState[orderId] = "PENDING"
    /\ voucherState[orderId] \in {"PENDING", "FAILED"}
    /\ orderId \notin erpKnown
    /\ outboxRetries[orderId] < MaxRetries
    /\ voucherAttempts[orderId] < MaxRetries
    /\ erpPostCount' = [erpPostCount EXCEPT ![orderId] = @ + 1]
    /\ erpKnown' = erpKnown \cup {orderId}
    /\ outboxRetries' = [outboxRetries EXCEPT ![orderId] = @ + 1]
    /\ voucherAttempts' = [voucherAttempts EXCEPT ![orderId] = @ + 1]
    /\ outboxState' = [outboxState EXCEPT ![orderId] =
            IF outboxRetries[orderId] + 1 >= MaxRetries THEN "DEAD_LETTER" ELSE "PENDING"]
    /\ voucherState' = [voucherState EXCEPT ![orderId] =
            IF voucherAttempts[orderId] + 1 >= MaxRetries THEN "DEAD_LETTER" ELSE "FAILED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted
       >>

(* 5d. Hard 503 ERP outage: ERP does NOT commit; retry budget increments until DEAD_LETTER *)
DispatchErpFailure503(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ ~erpUp
    /\ ~circuitOpen
    /\ outboxState[orderId] = "PENDING"
    /\ voucherState[orderId] \in {"PENDING", "FAILED"}
    /\ outboxRetries[orderId] < MaxRetries
    /\ voucherAttempts[orderId] < MaxRetries
    /\ outboxRetries' = [outboxRetries EXCEPT ![orderId] = @ + 1]
    /\ voucherAttempts' = [voucherAttempts EXCEPT ![orderId] = @ + 1]
    /\ outboxState' = [outboxState EXCEPT ![orderId] =
            IF outboxRetries[orderId] + 1 >= MaxRetries THEN "DEAD_LETTER" ELSE "PENDING"]
    /\ voucherState' = [voucherState EXCEPT ![orderId] =
            IF voucherAttempts[orderId] + 1 >= MaxRetries THEN "DEAD_LETTER" ELSE "FAILED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted, erpPostCount, erpKnown
       >>

(* 6. Operator replay of DEAD_LETTER voucher using Read-Before-Retry *)
ReplayDeadLetterWithReadBeforeRetry(orderId) ==
    /\ dbUp
    /\ wasUp
    /\ erpUp
    /\ ~circuitOpen
    /\ voucherState[orderId] = "DEAD_LETTER"
    /\ IF orderId \in erpKnown THEN
           /\ UNCHANGED <<erpPostCount, erpKnown>>
       ELSE
           /\ erpPostCount' = [erpPostCount EXCEPT ![orderId] = @ + 1]
           /\ erpKnown' = erpKnown \cup {orderId}
    /\ voucherState' = [voucherState EXCEPT ![orderId] = "SENT"]
    /\ outboxState' = [outboxState EXCEPT ![orderId] = "PUBLISHED"]
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted, outboxRetries, voucherAttempts
       >>

(* 7. Accounting Period Close and Reopen *)
TogglePeriodClose ==
    /\ dbUp
    /\ wasUp
    /\ periodClosed' = ~periodClosed
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, circuitOpen,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherState, voucherAttempts,
        erpPostCount, erpKnown
       >>

(* 8. Adversarial Infrastructure Outages and Recoveries (DB, WAS, ERP, Circuit Breaker) *)
ToggleDb ==
    /\ dbUp' = ~dbUp
    /\ UNCHANGED <<
        wasUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherState, voucherAttempts,
        erpPostCount, erpKnown
       >>

ToggleWas ==
    /\ wasUp' = ~wasUp
    /\ UNCHANGED <<
        dbUp, erpUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherState, voucherAttempts,
        erpPostCount, erpKnown
       >>

ToggleErp ==
    /\ erpUp' = ~erpUp
    /\ UNCHANGED <<
        dbUp, wasUp, circuitOpen, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherState, voucherAttempts,
        erpPostCount, erpKnown
       >>

ToggleCircuitBreaker ==
    /\ circuitOpen' = ~circuitOpen
    /\ UNCHANGED <<
        dbUp, wasUp, erpUp, periodClosed,
        acceptedEdge, pubsubRaw, ledgerPosted,
        outboxState, outboxRetries, voucherState, voucherAttempts,
        erpPostCount, erpKnown
       >>

Next ==
    \/ \E orderId \in Orders :
        \/ AcceptWebhookAtEdge(orderId)
        \/ DuplicateWebhookAtEdge(orderId)
        \/ DrainPubSubToLedger(orderId)
        \/ DeferOutboxCircuitOpen(orderId)
        \/ DispatchReadBeforeRetryHit(orderId)
        \/ DispatchErpSuccess(orderId)
        \/ DispatchErpCommitThenTimeout(orderId)
        \/ DispatchErpFailure503(orderId)
        \/ ReplayDeadLetterWithReadBeforeRetry(orderId)
    \/ TogglePeriodClose
    \/ ToggleDb
    \/ ToggleWas
    \/ ToggleErp
    \/ ToggleCircuitBreaker

Spec == Init /\ [][Next]_vars

(* ==================== SAFETY INVARIANTS ==================== *)

TypeInvariant ==
    /\ dbUp \in BOOLEAN
    /\ wasUp \in BOOLEAN
    /\ erpUp \in BOOLEAN
    /\ circuitOpen \in BOOLEAN
    /\ periodClosed \in BOOLEAN
    /\ acceptedEdge \subseteq Orders
    /\ pubsubRaw \subseteq Orders
    /\ ledgerPosted \subseteq Orders
    /\ outboxState \in [Orders -> OutboxStatuses]
    /\ outboxRetries \in [Orders -> 0..MaxRetries]
    /\ voucherState \in [Orders -> VoucherStatuses]
    /\ voucherAttempts \in [Orders -> 0..MaxRetries]
    /\ erpPostCount \in [Orders -> 0..2]
    /\ erpKnown \subseteq Orders

(* Every edge-accepted webhook is either buffered in Pub/Sub or committed in PG ledger *)
NoWebhookLoss ==
    \A orderId \in acceptedEdge : (orderId \in pubsubRaw) \/ (orderId \in ledgerPosted)

(* Read-Before-Retry guarantees ERP receives at most 1 voucher POST per order *)
NoDuplicateErpVoucher ==
    \A orderId \in Orders : erpPostCount[orderId] <= 1

(* SENT voucher always matches immutable ledger and exact 1 ERP ground-truth record *)
SentImpliesErpAndLedgerGroundTruth ==
    \A orderId \in Orders :
        voucherState[orderId] = "SENT" =>
            /\ orderId \in ledgerPosted
            /\ orderId \in erpKnown
            /\ erpPostCount[orderId] = 1

(* Atomic ledger + outbox + voucher creation inside a single DB transaction *)
LedgerImpliesOutboxInitialized ==
    \A orderId \in Orders :
        orderId \in ledgerPosted =>
            /\ outboxState[orderId] # "NONE"
            /\ voucherState[orderId] # "NONE"

(* Transient circuit-breaker deferrals never promote a voucher to DEAD_LETTER *)
DeadLetterRequiresExhaustedBudget ==
    \A orderId \in Orders :
        voucherState[orderId] = "DEAD_LETTER" => voucherAttempts[orderId] = MaxRetries

(* Outbox PUBLISHED always corresponds to a confirmed SENT voucher *)
PublishedImpliesSent ==
    \A orderId \in Orders :
        outboxState[orderId] = "PUBLISHED" => voucherState[orderId] = "SENT"

(* ==================== ACTION PROPERTIES ==================== *)

ImmutableLedgerMonotonicity ==
    [][ledgerPosted \subseteq ledgerPosted']_vars

TerminalSentMonotonicity ==
    [][\A orderId \in Orders : voucherState[orderId] = "SENT" => voucherState'[orderId] = "SENT"]_vars

ClosedPeriodBlocksLedgerMutation ==
    [][periodClosed => ledgerPosted' = ledgerPosted]_vars

====
