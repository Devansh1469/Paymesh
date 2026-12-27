-- Routing rules. A rule applies to payments matching all of its (optional) criteria; a NULL
-- criterion matches everything. Rules are disabled, never deleted, so routing history is kept.
CREATE TABLE routing_rules (
    id               UUID         PRIMARY KEY,
    name             VARCHAR(100) NOT NULL,
    effect           VARCHAR(16)  NOT NULL,
    provider         VARCHAR(32)  NOT NULL,
    priority         INT          NOT NULL DEFAULT 0,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    merchant_id      VARCHAR(64),
    method           VARCHAR(16),
    min_amount_paise BIGINT,
    max_amount_paise BIGINT,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT routing_rules_effect_valid CHECK (effect IN ('PREFER', 'EXCLUDE')),
    CONSTRAINT routing_rules_method_valid CHECK (method IS NULL OR method IN ('UPI', 'CARD', 'NETBANKING')),
    CONSTRAINT routing_rules_min_not_negative CHECK (min_amount_paise IS NULL OR min_amount_paise >= 0),
    CONSTRAINT routing_rules_max_not_negative CHECK (max_amount_paise IS NULL OR max_amount_paise >= 0),
    CONSTRAINT routing_rules_range_valid CHECK (
        min_amount_paise IS NULL OR max_amount_paise IS NULL OR min_amount_paise <= max_amount_paise)
);