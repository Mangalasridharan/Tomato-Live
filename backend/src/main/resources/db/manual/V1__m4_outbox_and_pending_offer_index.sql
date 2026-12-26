-- M4-A non-destructive manual migration for PostgreSQL
-- Do NOT execute blindly against production data; review and apply in target environment.

CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID PRIMARY KEY,
    event_type      VARCHAR(64) NOT NULL,
    aggregate_id    UUID NOT NULL,
    payload         TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    published_at    TIMESTAMPTZ NULL,
    attempts        INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    locked_until    TIMESTAMPTZ NULL
);

CREATE INDEX IF NOT EXISTS idx_outbox_unpublished
    ON outbox_events (published_at, next_attempt_at);

CREATE INDEX IF NOT EXISTS idx_outbox_aggregate
    ON outbox_events (aggregate_id);

-- Enforce at most ONE active PENDING dispatch offer per order
CREATE UNIQUE INDEX IF NOT EXISTS uk_dispatch_offer_pending_order
    ON dispatch_offers (order_id)
    WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_dispatch_offer_order_rider
    ON dispatch_offers (order_id, rider_id);
