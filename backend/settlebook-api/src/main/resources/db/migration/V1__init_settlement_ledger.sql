-- ============================================================================
-- V1: Core Multi-Tenant Delivery Settlement & Double-Entry Accounting Schema
-- PostgreSQL 17+
-- - Integer KRW amounts (BIGINT) to prevent floating-point rounding drift
-- - Immutable append-only raw events & double-entry ledger (reversal entries)
-- - Monthly RANGE partitioning on business_date for high-volume tables
-- - Deferred constraint trigger enforcing SUM(debit) == SUM(credit) per entry
-- ============================================================================

-- 1. Tenants (Franchise HQ / Brand Enterprise Customers)
CREATE TABLE tenants (
    id          UUID PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE'
                CHECK (status IN ('ACTIVE', 'SUSPENDED', 'ARCHIVED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 2. Console Users (RBAC: SUPER_ADMIN, TENANT_ADMIN, FINANCE_VIEWER)
CREATE TABLE users (
    id            UUID PRIMARY KEY,
    tenant_id     UUID         REFERENCES tenants(id),
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(32)  NOT NULL
                  CHECK (role IN ('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')),
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_tenant_role CHECK (
        (role = 'SUPER_ADMIN' AND tenant_id IS NULL)
        OR (role <> 'SUPER_ADMIN' AND tenant_id IS NOT NULL)
    )
);

CREATE INDEX idx_users_tenant_id ON users (tenant_id) WHERE tenant_id IS NOT NULL;

-- 3. Franchise Stores belonging to a Tenant
CREATE TABLE stores (
    id                       UUID PRIMARY KEY,
    tenant_id                UUID         NOT NULL REFERENCES tenants(id),
    store_code               VARCHAR(64)  NOT NULL,
    name                     VARCHAR(200) NOT NULL,
    business_registration_no VARCHAR(32)  NOT NULL,
    status                   VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE'
                             CHECK (status IN ('ACTIVE', 'INACTIVE', 'CLOSED')),
    created_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_stores_tenant_code UNIQUE (tenant_id, store_code)
);

CREATE INDEX idx_stores_tenant_status ON stores (tenant_id, status);

-- 4. Versioned Tenant Settlement Rules (Immutable JSONB Snapshots)
CREATE TABLE tenant_settlement_rules (
    id             UUID PRIMARY KEY,
    tenant_id      UUID         NOT NULL REFERENCES tenants(id),
    version        INTEGER      NOT NULL CHECK (version > 0),
    effective_from TIMESTAMPTZ  NOT NULL,
    rule_spec      JSONB        NOT NULL,
    created_by     VARCHAR(255) NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tenant_rules_version UNIQUE (tenant_id, version)
);

CREATE INDEX idx_tenant_rules_effective
    ON tenant_settlement_rules (tenant_id, effective_from DESC, version DESC);

-- 5. Raw Delivery Platform Events (Append-Only, Monthly RANGE Partitioned)
CREATE TABLE raw_delivery_events (
    id                UUID        NOT NULL,
    tenant_id         UUID        NOT NULL REFERENCES tenants(id),
    business_date     DATE        NOT NULL,
    platform_code     VARCHAR(32) NOT NULL,
    external_event_id VARCHAR(128) NOT NULL,
    event_type        VARCHAR(64) NOT NULL,
    signature_header  VARCHAR(256),
    payload           JSONB       NOT NULL,
    received_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id, business_date),
    CONSTRAINT uq_raw_delivery_idempotency
        UNIQUE (tenant_id, platform_code, external_event_id, business_date)
) PARTITION BY RANGE (business_date);

CREATE INDEX idx_raw_delivery_tenant_date_received
    ON raw_delivery_events (tenant_id, business_date, received_at DESC);

-- 6. Normalized Delivery Orders (Canonical Model across Platforms)
CREATE TABLE normalized_orders (
    id                   UUID         NOT NULL PRIMARY KEY,
    tenant_id            UUID         NOT NULL REFERENCES tenants(id),
    store_id             UUID         NOT NULL REFERENCES stores(id),
    raw_event_id         UUID         NOT NULL,
    business_date        DATE         NOT NULL,
    platform_code        VARCHAR(32)  NOT NULL,
    external_order_id    VARCHAR(128) NOT NULL,
    order_status         VARCHAR(32)  NOT NULL
                         CHECK (order_status IN ('COMPLETED', 'PARTIALLY_CANCELLED', 'CANCELLED', 'ADJUSTED')),
    ordered_at           TIMESTAMPTZ  NOT NULL,
    gross_amount_krw     BIGINT       NOT NULL CHECK (gross_amount_krw >= 0),
    delivery_fee_krw     BIGINT       NOT NULL DEFAULT 0 CHECK (delivery_fee_krw >= 0),
    platform_coupon_krw  BIGINT       NOT NULL DEFAULT 0 CHECK (platform_coupon_krw >= 0),
    hq_coupon_krw        BIGINT       NOT NULL DEFAULT 0 CHECK (hq_coupon_krw >= 0),
    store_coupon_krw     BIGINT       NOT NULL DEFAULT 0 CHECK (store_coupon_krw >= 0),
    vat_exempt_krw       BIGINT       NOT NULL DEFAULT 0 CHECK (vat_exempt_krw >= 0),
    net_payment_krw      BIGINT       NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_normalized_orders_external
        UNIQUE (tenant_id, platform_code, external_order_id),
    CONSTRAINT fk_normalized_orders_raw_event
        FOREIGN KEY (raw_event_id, business_date) REFERENCES raw_delivery_events (id, business_date)
);

CREATE INDEX idx_normalized_orders_tenant_date_store
    ON normalized_orders (tenant_id, business_date, store_id, platform_code);

-- 7. Double-Entry Ledger Entries (Immutable, Monthly RANGE Partitioned)
CREATE TABLE ledger_entries (
    id                UUID         NOT NULL,
    tenant_id         UUID         NOT NULL REFERENCES tenants(id),
    store_id          UUID         NOT NULL REFERENCES stores(id),
    business_date     DATE         NOT NULL,
    order_id          UUID         REFERENCES normalized_orders(id),
    rule_version      INTEGER      NOT NULL CHECK (rule_version > 0),
    entry_type        VARCHAR(32)  NOT NULL
                      CHECK (entry_type IN ('ORIGINAL', 'REVERSAL', 'ADJUSTMENT')),
    reversed_entry_id UUID,
    idempotency_key   VARCHAR(128) NOT NULL,
    total_debit_krw   BIGINT       NOT NULL CHECK (total_debit_krw > 0),
    total_credit_krw  BIGINT       NOT NULL CHECK (total_credit_krw > 0),
    description       VARCHAR(500) NOT NULL,
    posted_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id, business_date),
    CONSTRAINT uq_ledger_entries_idempotency
        UNIQUE (tenant_id, idempotency_key, business_date),
    CONSTRAINT chk_ledger_entries_balanced
        CHECK (total_debit_krw = total_credit_krw)
) PARTITION BY RANGE (business_date);

CREATE INDEX idx_ledger_entries_tenant_date_id
    ON ledger_entries (tenant_id, business_date DESC, id DESC);

CREATE INDEX idx_ledger_entries_store_date
    ON ledger_entries (tenant_id, store_id, business_date DESC);

-- 8. Double-Entry Ledger Lines (Immutable Debit/Credit Legs, Monthly Partitioned)
CREATE TABLE ledger_lines (
    id              UUID         NOT NULL,
    tenant_id       UUID         NOT NULL REFERENCES tenants(id),
    ledger_entry_id UUID         NOT NULL,
    business_date   DATE         NOT NULL,
    line_no         SMALLINT     NOT NULL CHECK (line_no > 0),
    entry_side      VARCHAR(10)  NOT NULL CHECK (entry_side IN ('DEBIT', 'CREDIT')),
    account_code    VARCHAR(32)  NOT NULL,
    account_name    VARCHAR(120) NOT NULL,
    amount_krw      BIGINT       NOT NULL CHECK (amount_krw > 0),
    memo            VARCHAR(300),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id, business_date),
    CONSTRAINT uq_ledger_lines_entry_seq
        UNIQUE (ledger_entry_id, business_date, line_no),
    CONSTRAINT fk_ledger_lines_entry
        FOREIGN KEY (ledger_entry_id, business_date) REFERENCES ledger_entries (id, business_date)
) PARTITION BY RANGE (business_date);

CREATE INDEX idx_ledger_lines_tenant_date_account
    ON ledger_lines (tenant_id, business_date, account_code);

CREATE INDEX idx_ledger_lines_entry
    ON ledger_lines (ledger_entry_id, business_date);

-- 9. Transactional Outbox Events (Atomically committed with domain state)
CREATE TABLE outbox_events (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenants(id),
    aggregate_type  VARCHAR(64)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(64)  NOT NULL,
    topic_name      VARCHAR(128) NOT NULL,
    payload         JSONB        NOT NULL,
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'PUBLISHED', 'DEAD_LETTER')),
    retry_count     INTEGER      NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ,
    last_error      TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_outbox_pending_poll
    ON outbox_events (next_attempt_at, created_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_outbox_tenant_status
    ON outbox_events (tenant_id, status, created_at DESC);

-- 10. Accounting ERP Vouchers (External Sync Tracking & Idempotent Replay)
CREATE TABLE accounting_vouchers (
    id                  UUID         PRIMARY KEY,
    tenant_id           UUID         NOT NULL REFERENCES tenants(id),
    business_date       DATE         NOT NULL,
    ledger_entry_id     UUID         NOT NULL,
    idempotency_key     VARCHAR(128) NOT NULL,
    erp_provider        VARCHAR(64)  NOT NULL,
    status              VARCHAR(32)  NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'DEAD_LETTER')),
    external_voucher_no VARCHAR(128),
    attempt_count       INTEGER      NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error          TEXT,
    sent_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_accounting_vouchers_idempotency
        UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_accounting_vouchers_entry
        FOREIGN KEY (ledger_entry_id, business_date) REFERENCES ledger_entries (id, business_date)
);

CREATE INDEX idx_accounting_vouchers_tenant_status
    ON accounting_vouchers (tenant_id, status, business_date DESC);

-- 11. Daily Store Settlement Aggregations (Materialized Pipeline Output)
CREATE TABLE daily_store_settlements (
    id                  UUID        PRIMARY KEY,
    tenant_id           UUID        NOT NULL REFERENCES tenants(id),
    store_id            UUID        NOT NULL REFERENCES stores(id),
    business_date       DATE        NOT NULL,
    platform_code       VARCHAR(32) NOT NULL,
    order_count         INTEGER     NOT NULL DEFAULT 0 CHECK (order_count >= 0),
    cancelled_count     INTEGER     NOT NULL DEFAULT 0 CHECK (cancelled_count >= 0),
    gross_sales_krw     BIGINT      NOT NULL DEFAULT 0,
    platform_fee_krw    BIGINT      NOT NULL DEFAULT 0,
    royalty_fee_krw     BIGINT      NOT NULL DEFAULT 0,
    delivery_fee_krw    BIGINT      NOT NULL DEFAULT 0,
    coupon_hq_krw       BIGINT      NOT NULL DEFAULT 0,
    coupon_store_krw    BIGINT      NOT NULL DEFAULT 0,
    vat_amount_krw      BIGINT      NOT NULL DEFAULT 0,
    net_settlement_krw  BIGINT      NOT NULL DEFAULT 0,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_daily_store_settlements
        UNIQUE (tenant_id, store_id, business_date, platform_code)
);

CREATE INDEX idx_daily_settlements_tenant_date
    ON daily_store_settlements (tenant_id, business_date DESC, store_id);

-- 12. 3-Way Reconciliation Runs (Delivery Platform vs Ledger vs Accounting ERP)
CREATE TABLE reconciliation_runs (
    id                    UUID        PRIMARY KEY,
    tenant_id             UUID        NOT NULL REFERENCES tenants(id),
    business_date         DATE        NOT NULL,
    status                VARCHAR(32) NOT NULL CHECK (status IN ('MATCHED', 'MISMATCHED')),
    platform_total_krw    BIGINT      NOT NULL,
    ledger_total_krw      BIGINT      NOT NULL,
    erp_voucher_total_krw BIGINT      NOT NULL,
    discrepancy_krw       BIGINT      NOT NULL,
    details               JSONB       NOT NULL DEFAULT '{}'::jsonb,
    executed_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_reconciliation_tenant_date
    ON reconciliation_runs (tenant_id, business_date DESC, executed_at DESC);

-- ============================================================================
-- Deferred Double-Entry Balance Verification Trigger
-- Guarantees at COMMIT time that ledger_lines SUM(DEBIT) == SUM(CREDIT) == header total
-- ============================================================================
CREATE OR REPLACE FUNCTION verify_ledger_entry_balance()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_entry_id      UUID;
    v_business_date DATE;
    v_header_debit  BIGINT;
    v_header_credit BIGINT;
    v_lines_debit   BIGINT;
    v_lines_credit  BIGINT;
    v_line_count    INTEGER;
BEGIN
    v_entry_id := COALESCE(NEW.ledger_entry_id, OLD.ledger_entry_id);
    v_business_date := COALESCE(NEW.business_date, OLD.business_date);

    SELECT total_debit_krw, total_credit_krw
      INTO v_header_debit, v_header_credit
      FROM ledger_entries
     WHERE id = v_entry_id
       AND business_date = v_business_date;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT COUNT(*),
           COALESCE(SUM(CASE WHEN entry_side = 'DEBIT'  THEN amount_krw ELSE 0 END), 0),
           COALESCE(SUM(CASE WHEN entry_side = 'CREDIT' THEN amount_krw ELSE 0 END), 0)
      INTO v_line_count, v_lines_debit, v_lines_credit
      FROM ledger_lines
     WHERE ledger_entry_id = v_entry_id
       AND business_date = v_business_date;

    IF v_line_count < 2 THEN
        RAISE EXCEPTION 'Double-entry violation for ledger_entry % (%): at least 2 lines required, got %',
            v_entry_id, v_business_date, v_line_count
            USING ERRCODE = '23514';
    END IF;

    IF v_lines_debit <> v_lines_credit OR v_lines_debit <> v_header_debit OR v_lines_credit <> v_header_credit THEN
        RAISE EXCEPTION 'Double-entry imbalance for ledger_entry % (%): lines debit=%, credit=%, header debit=%, credit=%',
            v_entry_id, v_business_date, v_lines_debit, v_lines_credit, v_header_debit, v_header_credit
            USING ERRCODE = '23514';
    END IF;

    RETURN NULL;
END;
$$;

-- ============================================================================
-- Monthly Partition Provisioning Helper
-- Creates monthly RANGE partitions for raw_delivery_events, ledger_entries, ledger_lines
-- and attaches the deferred double-entry trigger onto each ledger_lines partition.
-- ============================================================================
CREATE OR REPLACE FUNCTION ensure_monthly_partitions(p_month_start DATE)
RETURNS VOID
LANGUAGE plpgsql
AS $$
DECLARE
    v_start      DATE := date_trunc('month', p_month_start)::DATE;
    v_end        DATE := (date_trunc('month', p_month_start) + INTERVAL '1 month')::DATE;
    v_suffix     TEXT := to_char(v_start, 'YYYY_MM');
    v_raw_tbl    TEXT := 'raw_delivery_events_' || v_suffix;
    v_entry_tbl  TEXT := 'ledger_entries_' || v_suffix;
    v_line_tbl   TEXT := 'ledger_lines_' || v_suffix;
    v_trig_name  TEXT := 'trg_verify_balance_' || v_suffix;
BEGIN
    EXECUTE format(
        'CREATE TABLE IF NOT EXISTS %I PARTITION OF raw_delivery_events FOR VALUES FROM (%L) TO (%L)',
        v_raw_tbl, v_start, v_end
    );
    EXECUTE format(
        'CREATE TABLE IF NOT EXISTS %I PARTITION OF ledger_entries FOR VALUES FROM (%L) TO (%L)',
        v_entry_tbl, v_start, v_end
    );
    EXECUTE format(
        'CREATE TABLE IF NOT EXISTS %I PARTITION OF ledger_lines FOR VALUES FROM (%L) TO (%L)',
        v_line_tbl, v_start, v_end
    );

    IF NOT EXISTS (
        SELECT 1
          FROM pg_trigger t
          JOIN pg_class c ON c.oid = t.tgrelid
         WHERE t.tgname = v_trig_name
           AND c.relname = v_line_tbl
    ) THEN
        EXECUTE format(
            'CREATE CONSTRAINT TRIGGER %I AFTER INSERT OR UPDATE OR DELETE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_ledger_entry_balance()',
            v_trig_name, v_line_tbl
        );
    END IF;
END;
$$;

-- Provision 24 monthly partitions (2026-01 through 2027-12)
DO $$
DECLARE
    v_m DATE := DATE '2026-01-01';
BEGIN
    WHILE v_m <= DATE '2027-12-01' LOOP
        PERFORM ensure_monthly_partitions(v_m);
        v_m := (v_m + INTERVAL '1 month')::DATE;
    END LOOP;
END;
$$;
