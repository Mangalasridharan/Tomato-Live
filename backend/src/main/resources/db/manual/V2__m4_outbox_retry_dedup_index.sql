-- M4-A correction: non-destructive partial unique index preventing duplicate unpublished dispatch retries
-- Review and apply manually against target PostgreSQL database.

CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_pending_dispatch_order
    ON outbox_events (aggregate_id, event_type)
    WHERE published_at IS NULL AND event_type = 'DISPATCH_ORDER';
