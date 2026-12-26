# HTTP contracts

Target routes below use /api. Enforce bearer identity, role and ownership on business routes. Keep mandatory success bodies at the root. Publish unspecified request formats as project decisions in OpenAPI.

| Method and path | Contract |
|---|---|
| POST /orders | Idempotency-Key required. Equivalent customer/key replay returns existing order. Changed normalized input returns 409 by design. The brief specifies no order input schema. Preserve an evaluator flow without preseeded menu IDs |
| GET /orders/{id} | Authorized order. Mandatory order responses include id, status, total at root |
| POST /orders/{id}/status | Authorized transition only, including paid acceptance |
| POST /riders/{id}/location | Own rider profile, validated coordinates |
| GET /riders/{id}/offers | {"offers":[{"offer_id":"uuid","order_id":"uuid"}]} |
| POST /riders/{id}/offers/{offerId}/accept | Own pending, unexpired offer with capacity |
| GET /orders/{id}/track | Authorized text/event-stream, see M5 |
| POST /payments/webhook | Signature authentication without JWT. See below |
| POST /support/ask | Scope tool lookups to authenticated customer. Ground location and delay answers in order data and classify delays for operations |
| POST /eval/actors | Enable by environment flag on evaluation deployment. Allow bootstrap without pre-existing user tokens. Return usable tokens and profile IDs |

Payment body example

    {"id":"evt_123","type":"payment.succeeded","data":{"order_id":"uuid","amount":450.00}}

X-Signature format is t=<unix seconds>,v1=<hex>. HMAC-SHA256 covers timestamp text, literal dot and unchanged body bytes. Use the evaluator secret from runtime configuration. Check freshness and compare signatures in constant time. Reject forged and replayed events without repeating side effects, including concurrent duplicates. The brief leaves the rejection code open.

Actor request example

    {"riders":100,"restaurants":10,"customers":20,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}

Return root arrays riders, restaurants and customers with requested counts. Each element contains id and token, plus capacity for riders. Customer id identifies a user.

Existing flexible routes use success, message, data and timestamp. Public POST /users/register and /users/login, authenticated GET /restaurants, /restaurants/{id} and /restaurants/{id}/menu. GET /home requires authentication and returns plain text. Frontend GET /api/orders lists are proposed extensions. Publish OpenAPI at /docs.
