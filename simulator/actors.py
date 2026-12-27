from __future__ import annotations

from dataclasses import dataclass, field
import httpx

from config import SimulatorConfig
from metrics import SimulationMetrics


@dataclass
class RiderActor:
    id: str
    token: str
    capacity: int
    lat: float
    lng: float
    heading_rad: float
    offline: bool = False
    active_orders: int = 0
    seen_offers: set[str] = field(default_factory=set)
    permanently_skipped_offers: set[str] = field(default_factory=set)
    accepted_offers: set[str] = field(default_factory=set)
    in_flight_orders: set[str] = field(default_factory=set)


@dataclass
class RestaurantActor:
    id: str
    token: str
    menu_item_ids: list[str] = field(default_factory=list)


@dataclass
class CustomerActor:
    id: str
    token: str


@dataclass
class ActorPool:
    riders: list[RiderActor]
    restaurants: list[RestaurantActor]
    customers: list[CustomerActor]


async def create_actors(
    client: httpx.AsyncClient,
    cfg: SimulatorConfig,
    metrics: SimulationMetrics,
    rng,
) -> ActorPool:
    """Create isolated evaluation actors via POST /api/eval/actors. Never logs tokens."""
    payload = {
        "riders": cfg.profile.riders,
        "restaurants": cfg.profile.restaurants,
        "customers": cfg.profile.customers,
        "near": {
            "lat": cfg.center_lat,
            "lng": cfg.center_lng,
        },
        "rider_capacity": cfg.profile.rider_capacity,
    }

    resp = await client.post("/api/eval/actors", json=payload)
    if resp.status_code not in (200, 201):
        metrics.record_http_error("/api/eval/actors", resp.status_code)
        raise RuntimeError(f"POST /api/eval/actors failed with HTTP {resp.status_code}")

    body = resp.json()
    for key in ("riders", "restaurants", "customers"):
        if not isinstance(body.get(key), list):
            raise RuntimeError(f"Invalid /api/eval/actors response: missing list '{key}'")

    if len(body["riders"]) != cfg.profile.riders:
        raise RuntimeError(f"Expected {cfg.profile.riders} riders, got {len(body['riders'])}")
    if len(body["restaurants"]) != cfg.profile.restaurants:
        raise RuntimeError(f"Expected {cfg.profile.restaurants} restaurants, got {len(body['restaurants'])}")
    if len(body["customers"]) != cfg.profile.customers:
        raise RuntimeError(f"Expected {cfg.profile.customers} customers, got {len(body['customers'])}")

    import math

    offline_count = int(round(cfg.profile.riders * (cfg.offline_rider_percent / 100.0)))
    riders: list[RiderActor] = []
    for idx, item in enumerate(body["riders"]):
        # Validate exact contract fields without logging token
        if not item.get("id") or not item.get("token") or "capacity" not in item:
            raise RuntimeError("Invalid rider entry in /api/eval/actors response")
        # Spread riders smoothly within ~1.2km of center
        angle = (2.0 * math.pi * idx) / max(1, cfg.profile.riders)
        radius_deg = rng.uniform(0.001, 0.011)
        riders.append(
            RiderActor(
                id=str(item["id"]),
                token=str(item["token"]),
                capacity=int(item["capacity"]),
                lat=cfg.center_lat + radius_deg * math.sin(angle),
                lng=cfg.center_lng + radius_deg * math.cos(angle),
                heading_rad=rng.uniform(0.0, 2.0 * math.pi),
                offline=idx < offline_count,
            )
        )

    restaurants: list[RestaurantActor] = []
    for item in body["restaurants"]:
        if not item.get("id") or not item.get("token"):
            raise RuntimeError("Invalid restaurant entry in /api/eval/actors response")
        restaurants.append(RestaurantActor(id=str(item["id"]), token=str(item["token"])))

    customers: list[CustomerActor] = []
    for item in body["customers"]:
        if not item.get("id") or not item.get("token"):
            raise RuntimeError("Invalid customer entry in /api/eval/actors response")
        customers.append(CustomerActor(id=str(item["id"]), token=str(item["token"])))

    metrics.riders_created = len(riders)
    metrics.restaurants_created = len(restaurants)
    metrics.customers_created = len(customers)

    return ActorPool(riders=riders, restaurants=restaurants, customers=customers)
