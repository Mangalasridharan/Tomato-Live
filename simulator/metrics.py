from __future__ import annotations

from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import datetime, timezone
import json
import math
from pathlib import Path
from typing import Any


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def percentile(values: list[float], pct: float) -> float | None:
    if not values:
        return None
    sorted_vals = sorted(values)
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 2)
    rank = (pct / 100.0) * (len(sorted_vals) - 1)
    lo = math.floor(rank)
    hi = math.ceil(rank)
    if lo == hi:
        return round(sorted_vals[lo], 2)
    frac = rank - lo
    return round(sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * frac, 2)


def summarize_latencies(values: list[float]) -> dict[str, float | int | None]:
    return {
        "count": len(values),
        "p50_ms": percentile(values, 50),
        "p95_ms": percentile(values, 95),
        "p99_ms": percentile(values, 99),
        "max_ms": round(max(values), 2) if values else None,
    }


@dataclass
class OrderRecord:
    logical_id: str
    idempotency_key: str
    customer_id: str
    restaurant_id: str
    order_id: str | None = None
    total: float | None = None
    status: str = "INIT"
    assigned_rider_id: str | None = None
    assignment_count: int = 0
    failed_reason: str | None = None

    created_at_utc: str | None = None
    paid_at_utc: str | None = None
    accepted_at_utc: str | None = None
    ready_at_utc: str | None = None
    first_offer_observed_at_utc: str | None = None
    assigned_at_utc: str | None = None
    picked_up_at_utc: str | None = None
    delivered_at_utc: str | None = None

    created_at_mono: float | None = None
    paid_at_mono: float | None = None
    accepted_at_mono: float | None = None
    ready_at_mono: float | None = None
    first_offer_observed_at_mono: float | None = None
    assigned_at_mono: float | None = None
    picked_up_at_mono: float | None = None
    delivered_at_mono: float | None = None


@dataclass
class SimulationMetrics:
    run_id: str
    profile: str
    seed: int
    base_url: str
    window_seconds: float
    drain_seconds: float
    started_at_utc: str = field(default_factory=utc_now_iso)
    finished_at_utc: str | None = None
    total_elapsed_seconds: float = 0.0

    riders_created: int = 0
    restaurants_created: int = 0
    customers_created: int = 0

    orders_requested: int = 0
    orders_created: int = 0
    duplicate_logical_orders: int = 0
    duplicate_replay_checks_passed: int = 0
    duplicate_replay_checks_failed: int = 0
    payments_successful: int = 0
    orders_accepted: int = 0
    orders_ready: int = 0
    offers_observed: int = 0
    orders_assigned: int = 0
    orders_picked_up: int = 0
    orders_delivered: int = 0
    orders_failed: int = 0

    location_updates_sent: int = 0
    location_updates_failed: int = 0
    expired_offers_observed: int = 0
    timeout_count: int = 0
    expected_conflicts: int = 0
    unexpected_conflicts: int = 0
    max_concurrent_rider_workload: int = 0

    http_errors: Counter[str] = field(default_factory=Counter)
    order_create_latencies_ms: list[float] = field(default_factory=list)
    payment_latencies_ms: list[float] = field(default_factory=list)
    ready_to_first_offer_ms: list[float] = field(default_factory=list)
    ready_to_assignment_ms: list[float] = field(default_factory=list)

    orders_by_id: dict[str, OrderRecord] = field(default_factory=dict)
    orders_by_logical_id: dict[str, OrderRecord] = field(default_factory=dict)

    offers_per_rider: Counter[str] = field(default_factory=Counter)
    accepted_per_rider: Counter[str] = field(default_factory=Counter)
    pending_offers_by_rider: dict[str, set[str]] = field(default_factory=lambda: defaultdict(set))
    max_simultaneous_pending_per_rider: Counter[str] = field(default_factory=Counter)
    riders_exceeding_capacity_in_pending_offers: set[str] = field(default_factory=set)

    invariant_violations: list[str] = field(default_factory=list)
    task_exceptions: list[str] = field(default_factory=list)
    window_end_snapshot: dict[str, Any] = field(default_factory=dict)

    def record_http_error(self, endpoint: str, status_code: int) -> None:
        key = f"{endpoint}:{status_code}"
        self.http_errors[key] += 1

    def record_active_pending_snapshot(self, rider_id: str, current_offer_ids: set[str], rider_capacity: int) -> None:
        self.pending_offers_by_rider[rider_id] = set(current_offer_ids)
        count = len(current_offer_ids)
        if count > self.max_simultaneous_pending_per_rider[rider_id]:
            self.max_simultaneous_pending_per_rider[rider_id] = count
        if count > rider_capacity:
            self.riders_exceeding_capacity_in_pending_offers.add(rider_id)

    def record_offer_observed(self, rider_id: str, offer_id: str, order_id: str, rider_capacity: int) -> None:
        self.offers_observed += 1
        self.offers_per_rider[rider_id] += 1
        pending = self.pending_offers_by_rider[rider_id]
        pending.add(offer_id)
        if len(pending) > self.max_simultaneous_pending_per_rider[rider_id]:
            self.max_simultaneous_pending_per_rider[rider_id] = len(pending)
        if len(pending) > rider_capacity:
            self.riders_exceeding_capacity_in_pending_offers.add(rider_id)

        order = self.orders_by_id.get(order_id)
        if order and order.first_offer_observed_at_mono is None:
            now_mono = __import__("time").monotonic()
            order.first_offer_observed_at_mono = now_mono
            order.first_offer_observed_at_utc = utc_now_iso()
            if order.ready_at_mono is not None:
                self.ready_to_first_offer_ms.append((now_mono - order.ready_at_mono) * 1000.0)

    def snapshot_counts(self) -> dict[str, int]:
        pending_orders = sum(
            1 for o in self.orders_by_logical_id.values()
            if o.status not in ("DELIVERED", "FAILED")
        )
        return {
            "orders_created": self.orders_created,
            "payments_successful": self.payments_successful,
            "orders_accepted": self.orders_accepted,
            "orders_ready": self.orders_ready,
            "orders_assigned": self.orders_assigned,
            "orders_picked_up": self.orders_picked_up,
            "orders_delivered": self.orders_delivered,
            "orders_pending": pending_orders,
            "orders_failed": self.orders_failed,
        }

    def build_report(self) -> dict[str, Any]:
        distinct_riders_offered = len(self.offers_per_rider)
        unused_riders = max(0, self.riders_created - distinct_riders_offered)
        unresolved = [
            {
                "logical_id": o.logical_id,
                "order_id": o.order_id,
                "status": o.status,
                "restaurant_id": o.restaurant_id,
                "assigned_rider_id": o.assigned_rider_id,
                "failed_reason": o.failed_reason,
            }
            for o in self.orders_by_logical_id.values()
            if o.status != "DELIVERED"
        ]
        throughput = round(self.orders_delivered / self.total_elapsed_seconds, 3) if self.total_elapsed_seconds > 0 else 0.0

        return {
            "run_id": self.run_id,
            "profile": self.profile,
            "seed": self.seed,
            "base_url": self.base_url,
            "started_at_utc": self.started_at_utc,
            "finished_at_utc": self.finished_at_utc,
            "window_seconds": self.window_seconds,
            "drain_seconds": self.drain_seconds,
            "total_elapsed_seconds": round(self.total_elapsed_seconds, 3),
            "actors": {
                "riders_created": self.riders_created,
                "restaurants_created": self.restaurants_created,
                "customers_created": self.customers_created,
            },
            "orders": {
                "requested": self.orders_requested,
                "created": self.orders_created,
                "duplicate_logical_orders": self.duplicate_logical_orders,
                "duplicate_replay_checks_passed": self.duplicate_replay_checks_passed,
                "duplicate_replay_checks_failed": self.duplicate_replay_checks_failed,
                "payments_successful": self.payments_successful,
                "accepted": self.orders_accepted,
                "ready": self.orders_ready,
                "assigned": self.orders_assigned,
                "picked_up": self.orders_picked_up,
                "delivered": self.orders_delivered,
                "pending": sum(1 for o in self.orders_by_logical_id.values() if o.status not in ("DELIVERED", "FAILED")),
                "failed": self.orders_failed,
                "throughput_delivered_per_sec": throughput,
            },
            "window_end_snapshot": self.window_end_snapshot,
            "latencies": {
                "order_creation": summarize_latencies(self.order_create_latencies_ms),
                "payment": summarize_latencies(self.payment_latencies_ms),
                "ready_to_first_observed_offer": summarize_latencies(self.ready_to_first_offer_ms),
                "ready_to_assignment": summarize_latencies(self.ready_to_assignment_ms),
            },
            "note_offer_timing": "ready_to_first_observed_offer measures client-observed polling detection time, not authoritative server offer creation time.",
            "riders": {
                "location_updates_sent": self.location_updates_sent,
                "location_updates_failed": self.location_updates_failed,
                "max_concurrent_rider_workload": self.max_concurrent_rider_workload,
            },
            "errors_and_conflicts": {
                "expected_conflicts_409": self.expected_conflicts,
                "unexpected_conflicts_409": self.unexpected_conflicts,
                "timeout_count": self.timeout_count,
                "expired_offers_observed": self.expired_offers_observed,
                "http_errors": dict(self.http_errors),
            },
            "dispatch_distribution": {
                "offers_observed": self.offers_observed,
                "distinct_riders_receiving_offers": distinct_riders_offered,
                "unused_riders": unused_riders,
                "max_offers_to_single_rider": max(self.offers_per_rider.values(), default=0),
                "max_simultaneous_pending_offers_per_rider": max(self.max_simultaneous_pending_per_rider.values(), default=0),
                "riders_exceeding_capacity_in_pending_offers": len(self.riders_exceeding_capacity_in_pending_offers),
                "offers_per_rider": dict(self.offers_per_rider),
                "accepted_per_rider": dict(self.accepted_per_rider),
            },
            "client_observable_invariant_violations": list(self.invariant_violations),
            "task_exceptions": list(self.task_exceptions),
            "unresolved_orders": unresolved,
            "order_ids": [o.order_id for o in self.orders_by_logical_id.values() if o.order_id],
        }

    def write_json_report(self, report_dir: str) -> Path:
        out_dir = Path(report_dir)
        out_dir.mkdir(parents=True, exist_ok=True)
        path = out_dir / f"sim_{self.profile}_{self.run_id}.json"
        path.write_text(json.dumps(self.build_report(), indent=2), encoding="utf-8")
        return path

    def print_console_report(self, report_path: Path) -> None:
        r = self.build_report()
        o = r["orders"]
        d = r["dispatch_distribution"]
        l = r["latencies"]
        e = r["errors_and_conflicts"]
        print("\n=== Tomato Live Simulation Report ===")
        print(f"Run ID: {r['run_id']} | Profile: {r['profile']} | Seed: {r['seed']} | Elapsed: {r['total_elapsed_seconds']}s")
        print(f"Actors: riders={r['actors']['riders_created']} restaurants={r['actors']['restaurants_created']} customers={r['actors']['customers_created']}")
        print(f"Window-end snapshot ({r['window_seconds']}s): {r['window_end_snapshot']}")
        print(
            f"Final orders: requested={o['requested']} created={o['created']} paid={o['payments_successful']} "
            f"accepted={o['accepted']} ready={o['ready']} assigned={o['assigned']} "
            f"picked_up={o['picked_up']} delivered={o['delivered']} pending={o['pending']} failed={o['failed']}"
        )
        print(f"Duplicate replay checks: passed={o['duplicate_replay_checks_passed']} failed={o['duplicate_replay_checks_failed']}")
        print(f"Throughput: {o['throughput_delivered_per_sec']} delivered orders/sec")
        print(f"Order create ms: {l['order_creation']}")
        print(f"Payment ms:      {l['payment']}")
        print(f"READY->offer ms (client-observed): {l['ready_to_first_observed_offer']}")
        print(f"READY->assign ms:                  {l['ready_to_assignment']}")
        print(
            f"Dispatch dist: offers={d['offers_observed']} distinct_riders={d['distinct_riders_receiving_offers']} "
            f"unused={d['unused_riders']} max_offers_1_rider={d['max_offers_to_single_rider']} "
            f"max_pending_1_rider={d['max_simultaneous_pending_offers_per_rider']} "
            f"riders_over_cap_pending={d['riders_exceeding_capacity_in_pending_offers']}"
        )
        print(
            f"Locations: sent={r['riders']['location_updates_sent']} failed={r['riders']['location_updates_failed']} "
            f"| max_rider_workload={r['riders']['max_concurrent_rider_workload']}"
        )
        print(
            f"Conflicts/Errors: expected_409={e['expected_conflicts_409']} unexpected_409={e['unexpected_conflicts_409']} "
            f"timeouts={e['timeout_count']} http_errors={e['http_errors']}"
        )
        print(f"Client-observable invariant violations: {len(r['client_observable_invariant_violations'])}")
        for v in r["client_observable_invariant_violations"]:
            print(f"  VIOLATION: {v}")
        print(f"JSON report written to: {report_path}\n")
