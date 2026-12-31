-- Merchant webhooks. An endpoint is where a merchant wants events sent. An event is recorded in the same
-- transaction as the payment or refund outcome it describes, and gets one delivery row per subscribed endpoint.

CREATE TABLE webhook_endpoints (
    id                         UUID          PRIMARY KEY,
    merchant_id                VARCHAR(64)   NOT NULL,
    url                        VARCHAR(2048) NOT NULL,
    -- Comma-separated event names. Empty means every event.
    event_types                VARCHAR(255)  NOT NULL DEFAULT '',
    enabled                    BOOLEAN       NOT NULL DEFAULT TRUE,
    -- AES-GCM ciphertexts. The secret is shown once and never stored in the clear.
    secret_ciphertext          VARCHAR(255)  NOT NULL,
    previous_secret_ciphertext VARCHAR(255),
    previous_secret_expires_at TIMESTAMPTZ,
    created_at                 TIMESTAMPTZ   NOT NULL,
    updated_at                 TIMESTAMPTZ   NOT NULL,
    CONSTRAINT webhook_endpoints_previous_pair CHECK (
        (previous_secret_ciphertext IS NULL) = (previous_secret_expires_at IS NULL)),
    -- One endpoint per merchant per URL: registering the same one twice is a mistake, not a feature.
    CONSTRAINT webhook_endpoints_merchant_url_unique UNIQUE (merchant_id, url)
);

-- The exact JSON that is signed and sent. Kept as text on purpose: a signature covers bytes, and re-serialising
-- a stored document could change them.
CREATE TABLE webhook_events (
    id          UUID         PRIMARY KEY,
    merchant_id VARCHAR(64)  NOT NULL,
    payment_id  UUID         NOT NULL REFERENCES payments (id),
    type        VARCHAR(32)  NOT NULL,
    payload     TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT webhook_events_type_valid CHECK (
        type IN ('payment.succeeded', 'payment.failed', 'refund.succeeded', 'refund.failed'))
);

CREATE INDEX webhook_events_payment_idx ON webhook_events (payment_id);

CREATE TABLE webhook_deliveries (
    id               BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id         UUID         NOT NULL REFERENCES webhook_events (id),
    endpoint_id      UUID         NOT NULL REFERENCES webhook_endpoints (id),
    -- The ordering key: one payment's deliveries to one endpoint are sent one at a time, in id order.
    payment_id       UUID         NOT NULL,
    status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    attempts         INT          NOT NULL DEFAULT 0,
    -- Doubles as the lease while a delivery is being attempted, like the ledger outbox.
    next_attempt_at  TIMESTAMPTZ  NOT NULL,
    last_status_code INT,
    last_error       VARCHAR(255),
    created_at       TIMESTAMPTZ  NOT NULL,
    delivered_at     TIMESTAMPTZ,
    CONSTRAINT webhook_deliveries_status_valid CHECK (status IN ('PENDING', 'DELIVERED', 'DEAD')),
    CONSTRAINT webhook_deliveries_delivered_iff CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL))
);

-- The rows a worker scans, and the ones that decide whether an earlier delivery is still ahead of this one.
CREATE INDEX webhook_deliveries_due_idx ON webhook_deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX webhook_deliveries_order_idx ON webhook_deliveries (endpoint_id, payment_id, id) WHERE status = 'PENDING';
CREATE INDEX webhook_deliveries_endpoint_idx ON webhook_deliveries (endpoint_id, id DESC);
-- An event waits for at most one delivery to an endpoint at a time (a replay is refused while one is pending).
CREATE UNIQUE INDEX webhook_deliveries_one_pending ON webhook_deliveries (event_id, endpoint_id) WHERE status = 'PENDING';