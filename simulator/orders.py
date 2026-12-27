from __future__ import annotations

import asyncio
import time
import uuid
import httpx

from actors import ActorPool, CustomerActor, RestaurantActor
from config import SimulatorConfig
from metrics import OrderRecord, SimulationMetrics, utc_now_iso
from payments import send_payment_webhook


async def fetch_restaurant_menus(
    client: httpx.AsyncClient,
    actors: ActorPool,
    metrics: SimulationMetrics,
) -> None:
    """Discover real menu item IDs for every evaluation restaurant via GET /api/restaurants/{id}/menu."""
    headers = {"Authorization": f"Bearer {actors.customers[0].token}"} if actors.customers else {}
    for rest in actors.restaurants:
        resp = await client.get(f"/api/restaurants/{rest.id}/menu", headers=headers)
        if resp.status_code != 200:
            metrics.record_http_error("/api/restaurants/{id}/menu", resp.status_code)
            raise RuntimeError(f"Failed to fetch menu for restaurant {rest.id}: HTTP {resp.status_code}")
        payload = resp.json()
        items = payload.get("data", []) if isinstance(payload, dict) else payload
        rest.menu_item_ids = [str(item["id"]) for item in items if item.get("available", True) and item.get("id")]
        if not rest.menu_item_ids:
            raise RuntimeError(f"Restaurant {rest.id} has no available menu items")


async def _transition_order(
    client: httpx.AsyncClient,
    order_id: str,
    target_status: str,
    token: str,
    metrics: SimulationMetrics,
) -> bool:
    try:
        resp = await client.post(
            f"/api/orders/{order_id}/status",
            json={"status": target_status},
            headers={"Authorization": f"Bearer {token}"},
        )
    except httpx.TimeoutException:
        metrics.timeout_count += 1
        metrics.record_http_error(f"/api/orders/{{id}}/status:{target_status}", 0)
        return False
    except httpx.HTTPError:
        metrics.record_http_error(f"/api/orders/{{id}}/status:{target_status}", 0)
        return False

    if resp.status_code == 200:
        return True
    if resp.status_code == 409:
        metrics.unexpected_conflicts += 1
    metrics.record_http_error(f"/api/orders/{{id}}/status:{target_status}", resp.status_code)
    return False


async def create_and_prepare_order(
    client: httpx.AsyncClient,
    cfg: SimulatorConfig,
    customer: CustomerActor,
    restaurant: RestaurantActor,
    index: int,
    metrics: SimulationMetrics,
    rng,
    verify_duplicate: bool = False,
) -> OrderRecord:
    logical_id = f"ord-{index:04d}"
    idem_key = f"sim-{metrics.run_id}-{logical_id}-{uuid.uuid4().hex[:8]}"
    menu_item_id = rng.choice(restaurant.menu_item_ids)
    request_body = {
        "restaurantId": restaurant.id,
        "items": [{"menuItemId": menu_item_id, "quantity": rng.randint(1, 2)}],
        "deliveryAddress": f"Sim Delivery Address #{index}",
        "deliveryLatitude": cfg.center_lat + rng.uniform(-0.012, 0.012),
        "deliveryLongitude": cfg.center_lng + rng.uniform(-0.012, 0.012),
    }

    record = OrderRecord(
        logical_id=logical_id,
        idempotency_key=idem_key,
        customer_id=customer.id,
        restaurant_id=restaurant.id,
    )
    metrics.orders_by_logical_id[logical_id] = record
    metrics.orders_requested += 1

    start = time.monotonic()
    resp = None
    for attempt in range(2):
        try:
            resp = await client.post(
                "/api/orders",
                json=request_body,
                headers={
                    "Authorization": f"Bearer {customer.token}",
                    "Idempotency-Key": idem_key,
                },
            )
            break
        except httpx.TimeoutException:
            metrics.timeout_count += 1
            if attempt == 1:
                metrics.record_http_error("/api/orders", 0)
                record.status = "FAILED"
                record.failed_reason = "create_timeout"
                metrics.orders_failed += 1
                return record
        except httpx.HTTPError:
            if attempt == 1:
                metrics.record_http_error("/api/orders", 0)
                record.status = "FAILED"
                record.failed_reason = "create_http_error"
                metrics.orders_failed += 1
                return record

    elapsed_ms = (time.monotonic() - start) * 1000.0
    if resp is None or resp.status_code not in (200, 201):
        code = resp.status_code if resp is not None else 0
        metrics.record_http_error("/api/orders", code)
        record.status = "FAILED"
        record.failed_reason = f"create_http_{code}"
        metrics.orders_failed += 1
        return record

    data = resp.json()
    for field in ("id", "status", "total"):
        if field not in data:
            record.status = "FAILED"
            record.failed_reason = f"missing_field_{field}"
            metrics.orders_failed += 1
            metrics.invariant_violations.append(f"Order {logical_id} response missing root field '{field}'")
            return record

    record.order_id = str(data["id"])
    record.total = float(data["total"])
    record.status = str(data["status"])
    record.created_at_mono = time.monotonic()
    record.created_at_utc = utc_now_iso()
    metrics.orders_by_id[record.order_id] = record
    metrics.order_create_latencies_ms.append(elapsed_ms)
    metrics.orders_created += 1

    # Verify idempotent replay on selected orders
    if verify_duplicate:
        try:
            dup_resp = await client.post(
                "/api/orders",
                json=request_body,
                headers={
                    "Authorization": f"Bearer {customer.token}",
                    "Idempotency-Key": idem_key,
                },
            )
            if dup_resp.status_code in (200, 201) and str(dup_resp.json().get("id")) == record.order_id:
                metrics.duplicate_replay_checks_passed += 1
            else:
                metrics.duplicate_replay_checks_failed += 1
                metrics.duplicate_logical_orders += 1
                metrics.invariant_violations.append(
                    f"Duplicate Idempotency-Key for {logical_id} did not return same order ID"
                )
        except httpx.HTTPError:
            metrics.duplicate_replay_checks_failed += 1

    # Payment webhook (must succeed before restaurant acceptance)
    paid = await send_payment_webhook(client, cfg, record, metrics)
    if not paid:
        record.status = "FAILED"
        record.failed_reason = "payment_failed"
        metrics.orders_failed += 1
        return record

    # Restaurant acceptance: PLACED -> ACCEPTED
    accepted = await _transition_order(client, record.order_id, "ACCEPTED", restaurant.token, metrics)
    if not accepted:
        record.status = "FAILED"
        record.failed_reason = "restaurant_accept_failed"
        metrics.orders_failed += 1
        return record
    record.status = "ACCEPTED"
    record.accepted_at_mono = time.monotonic()
    record.accepted_at_utc = utc_now_iso()
    metrics.orders_accepted += 1

    # Brief prep simulation before marking READY
    await asyncio.sleep(rng.uniform(0.05, 0.25))

    ready = await _transition_order(client, record.order_id, "READY", restaurant.token, metrics)
    if not ready:
        record.status = "FAILED"
        record.failed_reason = "restaurant_ready_failed"
        metrics.orders_failed += 1
        return record
    record.status = "READY"
    record.ready_at_mono = time.monotonic()
    record.ready_at_utc = utc_now_iso()
    metrics.orders_ready += 1
    return record
