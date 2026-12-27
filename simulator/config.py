from __future__ import annotations

import os
from dataclasses import dataclass
from urllib.parse import urlparse

from dotenv import load_dotenv


@dataclass(frozen=True)
class ProfileSpec:
    name: str
    riders: int
    restaurants: int
    customers: int
    orders: int
    window_seconds: float
    rider_capacity: int


PROFILES: dict[str, ProfileSpec] = {
    "smoke": ProfileSpec(
        name="smoke",
        riders=10,
        restaurants=2,
        customers=5,
        orders=20,
        window_seconds=30.0,
        rider_capacity=2,
    ),
    "standard": ProfileSpec(
        name="standard",
        riders=100,
        restaurants=10,
        customers=20,
        orders=200,
        window_seconds=120.0,
        rider_capacity=2,
    ),
    "competition": ProfileSpec(
        name="competition",
        riders=100,
        restaurants=10,
        customers=20,
        orders=300,
        window_seconds=120.0,
        rider_capacity=2,
    ),
    "hotspot": ProfileSpec(
        name="hotspot",
        riders=100,
        restaurants=1,
        customers=20,
        orders=300,
        window_seconds=120.0,
        rider_capacity=2,
    ),
}


@dataclass(frozen=True)
class SimulatorConfig:
    profile: ProfileSpec
    base_url: str
    webhook_secret: str
    center_lat: float
    center_lng: float
    seed: int
    offer_poll_interval_seconds: float
    location_update_interval_seconds: float
    rider_accept_probability: float
    offline_rider_percent: float
    ignored_offer_percent: float
    rider_speed_kmph: float
    pickup_delay_seconds: float
    delivery_duration_seconds: float
    drain_seconds: float
    http_timeout_seconds: float
    max_http_connections: int
    duplicate_order_checks: int
    report_dir: str
    allow_remote: bool
    burst: bool


def is_local_url(url: str) -> bool:
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()
    return host in {"localhost", "127.0.0.1", "::1"}


def load_config(
    profile_name: str,
    *,
    base_url: str | None = None,
    seed: int | None = None,
    center_lat: float | None = None,
    center_lng: float | None = None,
    drain_seconds: float | None = None,
    allow_remote: bool = False,
    burst: bool = False,
    report_dir: str | None = None,
) -> SimulatorConfig:
    load_dotenv()

    key = profile_name.strip().lower()
    if key not in PROFILES:
        raise ValueError(f"Unknown profile '{profile_name}'. Choose one of: {', '.join(PROFILES)}")

    resolved_url = (base_url or os.getenv("BASE_URL", "http://127.0.0.1:8088")).rstrip("/")
    if not is_local_url(resolved_url) and not allow_remote:
        raise ValueError(
            f"Refusing to run against non-local URL '{resolved_url}' without explicit --allow-remote flag."
        )

    webhook_secret = os.getenv("PAYMENT_WEBHOOK_SECRET", "")
    if not webhook_secret:
        raise ValueError("PAYMENT_WEBHOOK_SECRET environment variable must be set (never hardcode secrets).")

    cfg = SimulatorConfig(
        profile=PROFILES[key],
        base_url=resolved_url,
        webhook_secret=webhook_secret,
        center_lat=center_lat if center_lat is not None else float(os.getenv("CENTER_LAT", "12.9716")),
        center_lng=center_lng if center_lng is not None else float(os.getenv("CENTER_LNG", "77.5946")),
        seed=seed if seed is not None else int(os.getenv("RANDOM_SEED", "42")),
        offer_poll_interval_seconds=float(os.getenv("OFFER_POLL_INTERVAL_SECONDS", "1.0")),
        location_update_interval_seconds=float(os.getenv("LOCATION_UPDATE_INTERVAL_SECONDS", "5.0")),
        rider_accept_probability=float(os.getenv("RIDER_ACCEPT_PROBABILITY", "1.0")),
        offline_rider_percent=float(os.getenv("OFFLINE_RIDER_PERCENT", "0.0")),
        ignored_offer_percent=float(os.getenv("IGNORED_OFFER_PERCENT", "0.0")),
        rider_speed_kmph=float(os.getenv("RIDER_SPEED_KMPH", "25.0")),
        pickup_delay_seconds=float(os.getenv("PICKUP_DELAY_SECONDS", "1.0")),
        delivery_duration_seconds=float(os.getenv("DELIVERY_DURATION_SECONDS", "4.0")),
        drain_seconds=drain_seconds if drain_seconds is not None else float(os.getenv("DRAIN_SECONDS", "60.0")),
        http_timeout_seconds=float(os.getenv("HTTP_TIMEOUT_SECONDS", "15.0")),
        max_http_connections=int(os.getenv("MAX_HTTP_CONNECTIONS", "100")),
        duplicate_order_checks=int(os.getenv("DUPLICATE_ORDER_CHECKS", "2")),
        report_dir=report_dir or os.getenv("REPORT_DIR", "reports"),
        allow_remote=allow_remote,
        burst=burst,
    )

    if not (0.0 <= cfg.rider_accept_probability <= 1.0):
        raise ValueError("RIDER_ACCEPT_PROBABILITY must be between 0.0 and 1.0")
    if not (0.0 <= cfg.offline_rider_percent <= 100.0):
        raise ValueError("OFFLINE_RIDER_PERCENT must be between 0 and 100")
    if not (0.0 <= cfg.ignored_offer_percent <= 100.0):
        raise ValueError("IGNORED_OFFER_PERCENT must be between 0 and 100")
    if cfg.http_timeout_seconds <= 0:
        raise ValueError("HTTP_TIMEOUT_SECONDS must be positive")

    return cfg
