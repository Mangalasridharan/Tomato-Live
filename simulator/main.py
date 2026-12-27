from __future__ import annotations

import argparse
import asyncio
import random
import sys
import time
import uuid
import httpx

from actors import create_actors
from config import PROFILES, load_config
from metrics import SimulationMetrics, utc_now_iso
from orders import create_and_prepare_order, fetch_restaurant_menus
from riders import run_rider_location_loop, run_rider_offer_loop


async def run_simulation(args: argparse.Namespace) -> int:
    cfg = load_config(
        args.profile,
        base_url=args.base_url,
        seed=args.seed,
        center_lat=args.lat,
        center_lng=args.lng,
        drain_seconds=args.drain_seconds,
        allow_remote=args.allow_remote,
        burst=args.burst,
        report_dir=args.report_dir,
    )
    rng = random.Random(cfg.seed)
    run_id = uuid.uuid4().hex[:8]
    metrics = SimulationMetrics(
        run_id=run_id,
        profile=cfg.profile.name,
        seed=cfg.seed,
        base_url=cfg.base_url,
        window_seconds=cfg.profile.window_seconds,
        drain_seconds=cfg.drain_seconds,
    )

    limits = httpx.Limits(
        max_connections=cfg.max_http_connections,
        max_keepalive_connections=cfg.max_http_connections,
    )
    timeout = httpx.Timeout(cfg.http_timeout_seconds)

    sim_start = time.monotonic()
    stop_event = asyncio.Event()
    delivery_tasks: list[asyncio.Task] = []
    order_tasks: list[asyncio.Task] = []
    rider_tasks: list[asyncio.Task] = []

    async with httpx.AsyncClient(base_url=cfg.base_url, limits=limits, timeout=timeout) as client:
        actors = await create_actors(client, cfg, metrics, rng)
        await fetch_restaurant_menus(client, actors, metrics)

        # Start independent rider location & offer polling loops
        for rider in actors.riders:
            rider_tasks.append(
                asyncio.create_task(run_rider_location_loop(client, rider, cfg, metrics, stop_event, rng))
            )
            rider_tasks.append(
                asyncio.create_task(
                    run_rider_offer_loop(client, rider, cfg, metrics, stop_event, delivery_tasks, rng)
                )
            )

        # Let initial rider locations land in Redis GEO before first READY orders arrive
        await asyncio.sleep(0.8)

        # Schedule independent monotonic generation-window snapshot timer BEFORE order generation
        window_start = time.monotonic()

        async def capture_window_snapshot() -> None:
            delay = (window_start + cfg.profile.window_seconds) - time.monotonic()
            if delay > 0:
                await asyncio.sleep(delay)
            if not metrics.window_end_snapshot:
                metrics.window_end_snapshot = metrics.snapshot_counts()

        snapshot_task = asyncio.create_task(capture_window_snapshot())

        # Schedule orders across the configured window (or immediately if --burst)
        total_orders = cfg.profile.orders
        spacing = 0.0 if cfg.burst else (cfg.profile.window_seconds / max(1, total_orders))

        for i in range(total_orders):
            if not cfg.burst and i > 0:
                target_time = window_start + (i * spacing)
                delay = target_time - time.monotonic()
                if delay > 0:
                    await asyncio.sleep(delay)

            customer = actors.customers[i % len(actors.customers)]
            restaurant = actors.restaurants[i % len(actors.restaurants)]
            verify_dup = i < cfg.duplicate_order_checks
            order_tasks.append(
                asyncio.create_task(
                    create_and_prepare_order(
                        client, cfg, customer, restaurant, i, metrics, rng, verify_duplicate=verify_dup
                    )
                )
            )

        order_results = await asyncio.gather(*order_tasks, return_exceptions=True)
        for res in order_results:
            if isinstance(res, Exception):
                metrics.task_exceptions.append(f"order_task:{type(res).__name__}: {res}")

        # Ensure window snapshot is captured even if --burst finished before window end
        await snapshot_task

        # Drain period: poll until all orders finish or drain_seconds expires
        drain_deadline = time.monotonic() + cfg.drain_seconds
        while time.monotonic() < drain_deadline:
            remaining = sum(
                1 for o in metrics.orders_by_logical_id.values()
                if o.status not in ("DELIVERED", "FAILED")
            )
            if remaining == 0:
                break
            await asyncio.sleep(0.5)

        stop_event.set()
        rider_results = await asyncio.gather(*rider_tasks, return_exceptions=True)
        for res in rider_results:
            if isinstance(res, Exception):
                metrics.task_exceptions.append(f"rider_task:{type(res).__name__}: {res}")
        if delivery_tasks:
            delivery_results = await asyncio.gather(*delivery_tasks, return_exceptions=True)
            for res in delivery_results:
                if isinstance(res, Exception):
                    metrics.task_exceptions.append(f"delivery_task:{type(res).__name__}: {res}")

    metrics.total_elapsed_seconds = time.monotonic() - sim_start
    metrics.finished_at_utc = utc_now_iso()

    report_path = metrics.write_json_report(cfg.report_dir)
    metrics.print_console_report(report_path)

    failed = (
        bool(metrics.invariant_violations)
        or bool(metrics.task_exceptions)
        or bool(metrics.http_errors)
        or metrics.orders_failed > 0
        or metrics.duplicate_replay_checks_failed > 0
        or metrics.orders_delivered < metrics.orders_requested
    )
    return 1 if failed else 0


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Tomato Live standalone competition simulator")
    parser.add_argument("--profile", required=True, choices=list(PROFILES.keys()))
    parser.add_argument("--base-url", default=None, help="Target backend URL (default: http://127.0.0.1:8088)")
    parser.add_argument("--seed", type=int, default=None, help="Random seed for reproducible runs")
    parser.add_argument("--lat", type=float, default=None, help="Center latitude")
    parser.add_argument("--lng", type=float, default=None, help="Center longitude")
    parser.add_argument("--drain-seconds", type=float, default=None, help="Drain observation window after order generation")
    parser.add_argument("--report-dir", default=None, help="Directory to write JSON reports")
    parser.add_argument("--burst", action="store_true", help="Submit all orders immediately instead of spreading across window")
    parser.add_argument(
        "--allow-remote",
        action="store_true",
        help="Explicit opt-in required to target non-localhost URLs",
    )
    return parser.parse_args()


if __name__ == "__main__":
    try:
        exit_code = asyncio.run(run_simulation(parse_args()))
        sys.exit(exit_code)
    except KeyboardInterrupt:
        print("\nSimulation cancelled by user.")
        sys.exit(130)
