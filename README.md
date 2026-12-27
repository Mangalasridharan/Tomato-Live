# Tomato Live

[**Try the live API in Swagger**](https://tomatolive-backend.duckdns.org/docs) · [OpenAPI](https://tomatolive-backend.duckdns.org/v3/api-docs) · [Health](https://tomatolive-backend.duckdns.org/actuator/health)

Tomato Live assigns food deliveries to nearby riders and streams their progress to customers. When a restaurant marks an order ready, a RabbitMQ worker searches Redis GEO. PostgreSQL checks the rider’s remaining capacity before the assignment commits.

**API base** `https://tomatolive-backend.duckdns.org` · [Architecture and data model](ARCHITECTURE.md) · [Request examples](docs/API_EXAMPLES.md)

## Test logins

Create temporary test identities in Swagger with `POST /api/eval/actors`. No shared passwords are needed. Use synthetic data only.

```json
{"riders":1,"restaurants":1,"customers":2,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}
```

Copy a returned token into **Authorize**. Switch tokens as you change roles. Use the restaurant and rider profile IDs from the response. Public registration alone does not provision those profiles. The hook requires `EVALUATION_ENABLED=true`.

1. As a customer, fetch the menu and submit an order with an `Idempotency-Key`. Keep the returned `id` and `total`.
2. Send the [signed mock payment](docs/API_EXAMPLES.md#payment-webhooks) with the exact total. As the restaurant, accept the order and mark it ready.
3. Send rider positions every five seconds, retrieve the offer and accept within 30 seconds. Mark pickup and delivery as that rider.
4. During the trip, use the customer's token to [stream tracking events](docs/API_EXAMPLES.md#real-time-tracking) or ask about an ETA.

## Run locally

Install Docker with Compose v2.24.4 or later. The image builds the Java 25 backend.

```sh
git clone https://github.com/Mangalasridharan/Tomato-Live.git
cd Tomato-Live
cp .env.example .env
```

Edit the root [environment template](.env.example) **in your private copy**. Generate independent random values for `POSTGRES_ADMIN_PASSWORD`, `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_PASSWORD` and `JWT_SECRET`, for example with `openssl rand -hex 32` per value. Set `PAYMENT_WEBHOOK_SECRET` to match your mock sender. Enable evaluation actors locally. Set `GEMINI_API_KEY` and `GEMINI_MODEL` for support or set `AI_SUPPORT_ENABLED=false`.

```sh
docker compose -p tomato-local -f docker-compose.yml -f docker-compose.local-test.yml up -d --build --wait
curl http://127.0.0.1:8088/actuator/health
```

Open [local Swagger UI](http://127.0.0.1:8088/docs). To stop the stack and retain its data, replace `up -d --build --wait` with `down`.

## Feature status

| Area | Verified behavior |
|---|---|
| Authentication | JWT roles and customer ownership checks. Error formats still vary across controllers. |
| Orders and payments | Server pricing, idempotent creation, signed webhooks, replay rejection and paid acceptance |
| Dispatch | Rider presence, asynchronous offers, expiry, capacity checks and race tests |
| Tracking | Customer SSE with status, assignment, location, ETA and completion |
| Support | Gemini tool calls and a deterministic fallback when configured |
| Frontend | Optional work in progress. The public demo uses Swagger. |

## Test evidence

107 targeted Maven tests passed, including 16 integration tests. With Docker, JDK 25 and Maven available, run `mvn test "-Dtest=Dispatch*IntegrationTest"` from `backend/` for the dispatch suite.

Local [simulator](simulator/README.md) results use seed 42, one-second pickup and four-second delivery durations. Assignment latency is measured by the client from READY. Counts at the cutoff exclude work that finished during the drain period.

| Profile | Riders | Restaurants | Customers | Orders | Window | Final Delivered | Window-End Assigned | Assignment P95 (client) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `smoke` | 10 | 2 | 5 | 20 | 30s | 20/20 | 20/20 | ~1.75 s |
| `standard` | 100 | 10 | 20 | 200 | 120s | 200/200 | 192/200 | ~3.68 s |
| `competition` | 100 | 10 | 20 | 300 | 120s | 300/300 | 279/300 | ~5.30 s |
| `hotspot` | 100 | 1 | 20 | 300 | 120s | 300/300 | 284/300 | ~5.90 s |

**Live EC2 rehearsal** · In the 100-rider competition run, 300 orders were created, 297 assigned and 284 delivered by 120 seconds. All 300 eventually arrived. Client-observed READY-to-assignment p95 was 1.88 seconds. Across four profiles, PostgreSQL confirmed 820 deliveries and no duplicate accepted offers or capacity violations. The three larger runs exited with errors after 33 rider request timeouts in total. Their cause remains unresolved.

## AI usage log

| Use | Tool and scope | Verification |
|---|---|---|
| Development | Antigravity assisted with implementation, tests, simulator and documentation. ChatGPT and Codex supported design review, debugging and release checks. | Maven, Testcontainers, local simulation and a live order walkthrough |
| Runtime | Spring AI and Gemini select tools for the authenticated customer. The backend renders facts from order data. | A live unpaid order returned a payment-related answer. Another customer received HTTP 403. |

The runtime tools are `getOrderStatus`, `getPaymentStatus`, `getDispatchStatus`, `getDeliveryEstimate` and `getDelayReason`. See [support examples](docs/API_EXAMPLES.md#ai-customer-support), [API contracts](docs/API_CONTRACTS.md) and [deployment](docs/DEPLOYMENT.md).
