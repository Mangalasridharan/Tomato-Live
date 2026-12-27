from __future__ import annotations

import asyncio
import math
import time
import httpx

from actors import RiderActor
from config import SimulatorConfig
from metrics import SimulationMetrics, utc_now_iso


def _advance_position(rider: RiderActor, dt_seconds: float, cfg: SimulatorConfig, rng) -> None:
    """Move rider smoothly along heading without teleporting."""
    speed_m_per_s = (cfg.rider_speed_kmph * 1000.0) / 3600.0
    distance_m = speed_m_per_s * dt_seconds
    delta_lat = (distance_m * math.sin(rider.heading_rad)) / 111_320.0
    cos_lat = max(0.1, math.cos(math.radians(rider.lat)))
    delta_lng = (distance_m * math.cos(rider.heading_rad)) / (111_320.0 * cos_lat)

    new_lat = rider.lat + delta_lat
    new_lng = rider.lng + delta_lng

    # Keep rider within ~2km box around center by gently turning back
    if abs(new_lat - cfg.center_lat) > 0.018 or abs(new_lng - cfg.center_lng) > 0.018:
        rider.heading_rad = math.atan2(cfg.center_lat - rider.lat, cfg.center_lng - rider.lng)
    else:
        rider.heading_rad += rng.uniform(-0.25, 0.25)

    rider.lat = max(-85.0, min(85.0, new_lat))
    rider.lng = max(-180.0, min(180.0, new_lng))


async def send_rider_location(
    client: httpx.AsyncClient,
    rider: RiderActor,
    metrics: SimulationMetrics,
) -> None:
    try:
        resp = await client.post(
            f"/api/riders/{rider.id}/location",
            json={"lat": round(rider.lat, 6), "lng": round(rider.lng, 6)},
            headers={"Authorization": f"Bearer {rider.token}"},
        )
        if resp.status_code == 200:
            metrics.location_updates_sent += 1
        else:
            metrics.location_updates_failed += 1
            metrics.record_http_error("/api/riders/{id}/location", resp.status_code)
    except httpx.TimeoutException:
        metrics.timeout_count += 1
        metrics.location_updates_failed += 1
        metrics.record_http_error("/api/riders/{id}/location", 0)
    except httpx.HTTPError:
        metrics.location_updates_failed += 1
        metrics.record_http_error("/api/riders/{id}/location", 0)


async def run_rider_location_loop(
    client: httpx.AsyncClient,
    rider: RiderActor,
    cfg: SimulatorConfig,
    metrics: SimulationMetrics,
    stop_event: asyncio.Event,
    rng,
) -> None:
    if rider.offline:
        return
    # Stagger initial pings to avoid thundering herd
    await asyncio.sleep(rng.uniform(0.0, 0.4))
    await send_rider_location(client, rider, metrics)

    last_ts = time.monotonic()
    while not stop_event.is_set():
        jitter = rng.uniform(-0.4, 0.4)
        sleep_for = max(1.0, cfg.location_update_interval_seconds + jitter)
        try:
            await asyncio.wait_for(stop_event.wait(), timeout=sleep_for)
            break
        except asyncio.TimeoutError:
            pass
        now = time.monotonic()
        _advance_position(rider, now - last_ts, cfg, rng)
        last_ts = now
        await send_rider_location(client, rider, metrics)


async def _deliver_order_lifecycle(
    client: httpx.AsyncClient,
    rider: RiderActor,
    order_id: str,
    cfg: SimulatorConfig,
    metrics: SimulationMetrics,
    rng,
) -> None:
    try:
        # Simulate pickup delay (compressed time)
        await asyncio.sleep(max(0.1, cfg.pickup_delay_seconds * rng.uniform(0.8, 1.2)))
        pickup_resp = await client.post(
            f"/api/orders/{order_id}/status",
            json={"status": "PICKED_UP"},
            headers={"Authorization": f"Bearer {rider.token}"},
        )
        if pickup_resp.status_code != 200:
            metrics.record_http_error("/api/orders/{id}/status:PICKED_UP", pickup_resp.status_code)
            return

        order = metrics.orders_by_id.get(order_id)
        if order:
            order.status = "PICKED_UP"
            order.picked_up_at_mono = time.monotonic()
            order.picked_up_at_utc = utc_now_iso()
        metrics.orders_picked_up += 1

        # Simulate delivery travel duration (compressed time)
        await asyncio.sleep(max(0.2, cfg.delivery_duration_seconds * rng.uniform(0.8, 1.2)))
        deliver_resp = await client.post(
            f"/api/orders/{order_id}/status",
            json={"status": "DELIVERED"},
            headers={"Authorization": f"Bearer {rider.token}"},
        )
        if deliver_resp.status_code != 200:
            metrics.record_http_error("/api/orders/{id}/status:DELIVERED", deliver_resp.status_code)
            return

        if order:
            if order.status != "PICKED_UP":
                metrics.invariant_violations.append(f"Order {order_id} delivered before PICKED_UP")
            order.status = "DELIVERED"
            order.delivered_at_mono = time.monotonic()
            order.delivered_at_utc = utc_now_iso()
        metrics.orders_delivered += 1
    except httpx.TimeoutException:
        metrics.timeout_count += 1
    except httpx.HTTPError:
        pass
    finally:
        rider.in_flight_orders.discard(order_id)
        rider.active_orders -= 1
        if rider.active_orders < 0:
            metrics.invariant_violations.append(f"Rider {rider.id} local active_orders went negative")
            rider.active_orders = 0


async def run_rider_offer_loop(
    client: httpx.AsyncClient,
    rider: RiderActor,
    cfg: SimulatorConfig,
    metrics: SimulationMetrics,
    stop_event: asyncio.Event,
    delivery_tasks: list[asyncio.Task],
    rng,
) -> None:
    if rider.offline:
        return
    await asyncio.sleep(rng.uniform(0.0, cfg.offer_poll_interval_seconds))

    while not stop_event.is_set():
        try:
            resp = await client.get(
                f"/api/riders/{rider.id}/offers",
                headers={"Authorization": f"Bearer {rider.token}"},
            )
            if resp.status_code == 200:
                body = resp.json()
                offers = body.get("offers", []) if isinstance(body, dict) else []
                current_offer_ids: set[str] = set()
                for item in offers:
                    offer_id = str(item.get("offer_id", ""))
                    order_id = str(item.get("order_id", ""))
                    if offer_id and order_id:
                        current_offer_ids.add(offer_id)

                # Track previously seen offers that vanished without acceptance (likely expired)
                stale_pending = list(metrics.pending_offers_by_rider[rider.id] - current_offer_ids)
                for stale_id in stale_pending:
                    if stale_id not in rider.accepted_offers:
                        metrics.expired_offers_observed += 1
                metrics.record_active_pending_snapshot(rider.id, current_offer_ids, rider.capacity)

                for item in offers:
                    offer_id = str(item.get("offer_id", ""))
                    order_id = str(item.get("order_id", ""))
                    if not offer_id or not order_id:
                        continue
                    if offer_id not in rider.seen_offers:
                        rider.seen_offers.add(offer_id)
                        metrics.record_offer_observed(rider.id, offer_id, order_id, rider.capacity)

                    if offer_id in rider.accepted_offers or offer_id in rider.permanently_skipped_offers:
                        continue

                    # Intentionally ignored/declined offers stay skipped permanently
                    if rng.random() * 100.0 < cfg.ignored_offer_percent or rng.random() > cfg.rider_accept_probability:
                        rider.permanently_skipped_offers.add(offer_id)
                        continue

                    # Temporarily at capacity: do NOT permanently skip — reconsider on next poll
                    if rider.active_orders >= rider.capacity:
                        continue

                    accept_resp = await client.post(
                        f"/api/riders/{rider.id}/offers/{offer_id}/accept",
                        headers={"Authorization": f"Bearer {rider.token}"},
                    )
                    metrics.pending_offers_by_rider[rider.id].discard(offer_id)

                    if accept_resp.status_code == 200:
                        rider.accepted_offers.add(offer_id)
                        rider.in_flight_orders.add(order_id)
                        rider.active_orders += 1
                        if rider.active_orders > rider.capacity:
                            metrics.invariant_violations.append(
                                f"Rider {rider.id} exceeded capacity ({rider.active_orders}/{rider.capacity})"
                            )
                        if rider.active_orders > metrics.max_concurrent_rider_workload:
                            metrics.max_concurrent_rider_workload = rider.active_orders

                        metrics.accepted_per_rider[rider.id] += 1
                        order = metrics.orders_by_id.get(order_id)
                        if order:
                            order.assignment_count += 1
                            if order.assignment_count > 1:
                                metrics.invariant_violations.append(
                                    f"Order {order_id} accepted by multiple riders ({order.assignment_count})"
                                )
                            order.assigned_rider_id = rider.id
                            order.status = "ASSIGNED"
                            order.assigned_at_mono = time.monotonic()
                            order.assigned_at_utc = utc_now_iso()
                            if order.ready_at_mono is not None:
                                metrics.ready_to_assignment_ms.append(
                                    (order.assigned_at_mono - order.ready_at_mono) * 1000.0
                                )
                        metrics.orders_assigned += 1

                        task = asyncio.create_task(
                            _deliver_order_lifecycle(client, rider, order_id, cfg, metrics, rng)
                        )
                        delivery_tasks.append(task)
                    elif accept_resp.status_code == 409:
                        metrics.expected_conflicts += 1
                    else:
                        metrics.record_http_error("/api/riders/{id}/offers/{offerId}/accept", accept_resp.status_code)
            else:
                metrics.record_http_error("/api/riders/{id}/offers", resp.status_code)
        except httpx.TimeoutException:
            metrics.timeout_count += 1
            metrics.record_http_error("/api/riders/{id}/offers", 0)
        except httpx.HTTPError:
            metrics.record_http_error("/api/riders/{id}/offers", 0)

        jitter = rng.uniform(-0.15, 0.15)
        sleep_for = max(0.25, cfg.offer_poll_interval_seconds + jitter)
        try:
            await asyncio.wait_for(stop_event.wait(), timeout=sleep_for)
            break
        except asyncio.TimeoutError:
            pass
