-- ============================================================================
-- V3: Refresh Token Rotation Store & Per-Tenant Webhook HMAC Secrets
-- ============================================================================

CREATE TABLE refresh_tokens (
    id          UUID         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES users(id),
    tenant_id   UUID         REFERENCES tenants(id),
    family_id   UUID         NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL UNIQUE,
    issued_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ  NOT NULL,
    rotated_at  TIMESTAMPTZ,
    revoked_at  TIMESTAMPTZ
);

CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_user_active ON refresh_tokens (user_id) WHERE revoked_at IS NULL;

CREATE TABLE tenant_webhook_secrets (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenants(id),
    platform_code VARCHAR(32)  NOT NULL,
    secret_key    VARCHAR(256) NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    rotated_at    TIMESTAMPTZ
);

CREATE UNIQUE INDEX uq_tenant_webhook_active_secret
    ON tenant_webhook_secrets (tenant_id, platform_code)
    WHERE active = TRUE;

GRANT SELECT, INSERT, UPDATE, DELETE ON refresh_tokens, tenant_webhook_secrets TO settlebook_app;
