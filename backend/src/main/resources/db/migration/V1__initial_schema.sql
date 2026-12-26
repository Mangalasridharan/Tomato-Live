-- Tomato Live — Flyway Initial Production Schema (V1)
-- Matches all 9 JPA entities and incorporates constraints from manual migrations V1-V3.
-- Target: empty PostgreSQL 16/17 database with spring.jpa.hibernate.ddl-auto=validate.

CREATE TABLE users (
    id            UUID PRIMARY KEY,
    name          VARCHAR(255) NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(255) NOT NULL,
    enabled       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE restaurants (
    id         UUID PRIMARY KEY,
    user_id    UUID NOT NULL,
    name       VARCHAR(255) NOT NULL,
    address    VARCHAR(255) NOT NULL,
    latitude   DOUBLE PRECISION NOT NULL,
    longitude  DOUBLE PRECISION NOT NULL,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ,
    CONSTRAINT uk_restaurants_user UNIQUE (user_id),
    CONSTRAINT fk_restaurants_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE riders (
    id            UUID PRIMARY KEY,
    user_id       UUID NOT NULL,
    capacity      INTEGER NOT NULL DEFAULT 2,
    active_orders INTEGER NOT NULL DEFAULT 0,
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    version       BIGINT,
    created_at    TIMESTAMPTZ NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_riders_user UNIQUE (user_id),
    CONSTRAINT fk_riders_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_rider_capacity_positive CHECK (capacity > 0),
    CONSTRAINT chk_rider_active_orders_non_negative CHECK (active_orders >= 0),
    CONSTRAINT chk_rider_active_orders_within_capacity CHECK (active_orders <= capacity)
);

CREATE TABLE menu_items (
    id            UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL,
    name          VARCHAR(255) NOT NULL,
    description   TEXT,
    price         NUMERIC(12, 2) NOT NULL,
    category      VARCHAR(100) NOT NULL,
    vegetarian    BOOLEAN NOT NULL DEFAULT FALSE,
    available     BOOLEAN NOT NULL DEFAULT TRUE,
    image_url     VARCHAR(255),
    created_at    TIMESTAMPTZ NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_menu_items_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id)
);

CREATE INDEX idx_menu_item_restaurant
    ON menu_items (restaurant_id);

CREATE INDEX idx_menu_item_restaurant_available
    ON menu_items (restaurant_id, available);

CREATE TABLE orders (
    id                  UUID PRIMARY KEY,
    customer_id         UUID NOT NULL,
    restaurant_id       UUID NOT NULL,
    rider_id            UUID,
    status              VARCHAR(20) NOT NULL,
    payment_status      VARCHAR(20) NOT NULL,
    dispatch_status     VARCHAR(20) NOT NULL,
    dispatch_generation INTEGER NOT NULL DEFAULT 0,
    total               NUMERIC(12, 2) NOT NULL,
    delivery_address    VARCHAR(255) NOT NULL,
    delivery_latitude   DOUBLE PRECISION NOT NULL,
    delivery_longitude  DOUBLE PRECISION NOT NULL,
    idempotency_key     VARCHAR(255) NOT NULL,
    request_hash        VARCHAR(64) NOT NULL,
    version             BIGINT,
    created_at          TIMESTAMPTZ NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL,
    ready_at            TIMESTAMPTZ,
    assigned_at         TIMESTAMPTZ,
    picked_up_at        TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    CONSTRAINT uk_order_customer_idempotency UNIQUE (customer_id, idempotency_key),
    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id) REFERENCES users (id),
    CONSTRAINT fk_orders_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id),
    CONSTRAINT fk_orders_rider FOREIGN KEY (rider_id) REFERENCES riders (id)
);

CREATE INDEX idx_order_customer
    ON orders (customer_id);

CREATE INDEX idx_order_restaurant_status
    ON orders (restaurant_id, status);

CREATE INDEX idx_order_rider_status
    ON orders (rider_id, status);

CREATE INDEX idx_order_dispatch_status
    ON orders (dispatch_status);

CREATE TABLE order_items (
    id           UUID PRIMARY KEY,
    order_id     UUID NOT NULL,
    menu_item_id UUID NOT NULL,
    item_name    VARCHAR(255) NOT NULL,
    quantity     INTEGER NOT NULL,
    unit_price   NUMERIC(12, 2) NOT NULL,
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_items_menu_item FOREIGN KEY (menu_item_id) REFERENCES menu_items (id)
);

CREATE INDEX idx_order_item_order
    ON order_items (order_id);

CREATE INDEX idx_order_item_menu_item
    ON order_items (menu_item_id);

CREATE TABLE dispatch_offers (
    id              UUID PRIMARY KEY,
    order_id        UUID NOT NULL,
    rider_id        UUID NOT NULL,
    status          VARCHAR(20) NOT NULL,
    attempt_number  INTEGER NOT NULL,
    distance_meters DOUBLE PRECISION NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    responded_at    TIMESTAMPTZ,
    version         BIGINT,
    CONSTRAINT uk_offer_order_attempt UNIQUE (order_id, attempt_number),
    CONSTRAINT fk_dispatch_offers_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_dispatch_offers_rider FOREIGN KEY (rider_id) REFERENCES riders (id)
);

CREATE INDEX idx_offer_order_status
    ON dispatch_offers (order_id, status);

CREATE INDEX idx_offer_rider_status
    ON dispatch_offers (rider_id, status);

CREATE INDEX idx_offer_status_expiry
    ON dispatch_offers (status, expires_at);

CREATE INDEX idx_dispatch_offer_order_rider
    ON dispatch_offers (order_id, rider_id);

-- At most ONE active PENDING offer per order
CREATE UNIQUE INDEX uk_dispatch_offer_pending_order
    ON dispatch_offers (order_id)
    WHERE status = 'PENDING';

-- At most ONE ACCEPTED offer per order
CREATE UNIQUE INDEX uk_dispatch_offer_accepted_order
    ON dispatch_offers (order_id)
    WHERE status = 'ACCEPTED';

CREATE TABLE payment_events (
    id                UUID PRIMARY KEY,
    external_event_id VARCHAR(255) NOT NULL,
    order_id          UUID NOT NULL,
    event_type        VARCHAR(100) NOT NULL,
    amount            NUMERIC(12, 2) NOT NULL,
    processed_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_payment_events_external_id UNIQUE (external_event_id),
    CONSTRAINT fk_payment_events_order FOREIGN KEY (order_id) REFERENCES orders (id)
);

CREATE INDEX idx_payment_event_order
    ON payment_events (order_id);

CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY,
    event_type      VARCHAR(64) NOT NULL,
    aggregate_id    UUID NOT NULL,
    generation      INTEGER,
    payload         TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    published_at    TIMESTAMPTZ,
    attempts        INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    locked_until    TIMESTAMPTZ
);

CREATE INDEX idx_outbox_unpublished
    ON outbox_events (published_at, next_attempt_at);

CREATE INDEX idx_outbox_aggregate
    ON outbox_events (aggregate_id);

-- Generation-scoped uniqueness for logical dispatch retries
CREATE UNIQUE INDEX uk_outbox_dispatch_order_generation
    ON outbox_events (aggregate_id, event_type, generation)
    WHERE event_type = 'DISPATCH_ORDER' AND generation IS NOT NULL;
