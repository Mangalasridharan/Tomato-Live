from __future__ import annotations

import hashlib
import hmac
import json
import time
import uuid
import httpx

from config import SimulatorConfig
from metrics import OrderRecord, SimulationMetrics, utc_now_iso


def sign_webhook(raw_body: bytes, secret: str, timestamp: int | None = None) -> str:
    """Compute exact Tomato Live X-Signature header: t=<epochSeconds>,v1=<hexHmacSha256>."""
    ts = str(timestamp if timestamp is not None else int(time.time()))
    signed_payload = ts.encode("utf-8") + b"." + raw_body
    digest = hmac.new(secret.encode("utf-8"), signed_payload, hashlib.sha256).hexdigest()
    return f"t={ts},v1={digest}"


async def send_payment_webhook(
    client: httpx.AsyncClient,
    cfg: SimulatorConfig,
    order: OrderRecord,
    metrics: SimulationMetrics,
) -> bool:
    """Send official nested payment.succeeded webhook using exact raw JSON bytes."""
    event_id = f"evt_sim_{uuid.uuid4().hex}"
    payload_obj = {
        "id": event_id,
        "type": "payment.succeeded",
        "data": {
            "order_id": order.order_id,
            "amount": order.total,
        },
    }
    raw_body = json.dumps(payload_obj, separators=(",", ":")).encode("utf-8")
    signature = sign_webhook(raw_body, cfg.webhook_secret)

    start = time.monotonic()
    try:
        resp = await client.post(
            "/api/payments/webhook",
            content=raw_body,
            headers={
                "Content-Type": "application/json",
                "X-Signature": signature,
            },
        )
    except httpx.TimeoutException:
        metrics.timeout_count += 1
        metrics.record_http_error("/api/payments/webhook", 0)
        return False
    except httpx.HTTPError:
        metrics.record_http_error("/api/payments/webhook", 0)
        return False

    elapsed_ms = (time.monotonic() - start) * 1000.0
    if resp.status_code in (200, 201):
        order.paid_at_mono = time.monotonic()
        order.paid_at_utc = utc_now_iso()
        metrics.payment_latencies_ms.append(elapsed_ms)
        metrics.payments_successful += 1
        return True

    metrics.record_http_error("/api/payments/webhook", resp.status_code)
    return False
