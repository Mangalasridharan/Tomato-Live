-- M4-B non-destructive manual migration for PostgreSQL
-- Apply AFTER V1__m4_outbox_and_pending_offer_index.sql and V2__m4_outbox_retry_dedup_index.sql.
-- Do NOT edit V1 or V2; this migration replaces V2's conflicting index safely.

-- 1. Replace V2 unpublished-only retry index with generation-scoped uniqueness
--    so a legitimate retry (gen + 1) can exist while its predecessor (gen) awaits publication bookkeeping.
DROP INDEX IF EXISTS uk_outbox_pending_dispatch_order;

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS dispatch_generation INTEGER NOT NULL DEFAULT 0;

ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS generation INTEGER NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_dispatch_order_generation
    ON outbox_events (aggregate_id, event_type, generation)
    WHERE event_type = 'DISPATCH_ORDER' AND generation IS NOT NULL;

-- 2. Enforce at most ONE accepted offer per order
CREATE UNIQUE INDEX IF NOT EXISTS uk_dispatch_offer_accepted_order
    ON dispatch_offers (order_id)
    WHERE status = 'ACCEPTED';

-- 3. Enforce rider capacity and active_orders invariants
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_rider_capacity_positive'
    ) THEN
        ALTER TABLE riders
            ADD CONSTRAINT chk_rider_capacity_positive CHECK (capacity > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_rider_active_orders_non_negative'
    ) THEN
        ALTER TABLE riders
            ADD CONSTRAINT chk_rider_active_orders_non_negative CHECK (active_orders >= 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_rider_active_orders_within_capacity'
    ) THEN
        ALTER TABLE riders
            ADD CONSTRAINT chk_rider_active_orders_within_capacity CHECK (active_orders <= capacity);
    END IF;
END $$;
