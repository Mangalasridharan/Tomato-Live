# Round 2 | Backend Engineering

Developer-supplied logistics for AccioJob India AI Open include the deadline of 27 December 2026, 23:59 IST and a 50/50 live project and approximately 20-minute technical AI walkthrough split. The pasted technical brief does not specify these logistics.

Authority is the competition problem statement supplied in chat on 26 December 2026, summarized here with secrets omitted. Target one city, 50,000 orders/day and nearest available rider assignment within seconds. One modular deployable is acceptable. Frontend optional. The brief leaves cancellation permissions and cutoffs, most request bodies, search radius, timestamp tolerance and replay HTTP status unspecified. Document local decisions in OpenAPI and the README.

| Area | Acceptance criteria |
|---|---|
| M1 | JWT, CUSTOMER/RESTAURANT/RIDER/ADMIN authorization, validated requests, consistent errors, protected provisioning and resource ownership |
| M2 | PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED. Enforce legal cancellation and reject duplicate or illegal transitions. Concurrent equivalent creates yield one order per customer/key |
| M3 | Updates about every 5 seconds. Exclude riders silent for 60 seconds. Indexed proximity, enabled account, availability and spare capacity |
| M4 | READY queues asynchronous nearest eligible selection in radius. Sequential 30-second offers, retry another rider on failure or expiry. Safe late acceptance, duplicate messages and concurrent workers. Exercise 100 riders and 300 orders in two minutes with zero double assignments |
| M5 | Authorized SSE or documented WebSocket with status, assignment, position and ETA. Release disconnected clients |
| M6 | Reject forged and replayed webhooks. Process each event transactionally once. Reject unpaid acceptance. Freshness and amount checks are project safeguards |
| M7 | Customer-scoped tool calls answer location and delay questions using actual order data. Classify delay reasons for operations. Report unknowns honestly |

Required delivery includes exact [evaluation hooks](API_CONTRACTS.md), actors enabled by environment flag on the evaluation deployment, the supplied evaluator webhook secret configured privately, OpenAPI at /docs and a public GitHub repository created after the brief unlocked. Verify repository creation metadata against the unlock time. Document any WebSocket alternative in the README.

## Evaluation

See [weighted scorecard](PROJECT_STATUS.md) for the 100 base points. Engineering covers tests, deployment and documentation. G1 dispatch race integration tests and G2 a script creating 200 orders and 100 moving riders are good to have. Prioritize G1 as evidence for M4. The evaluator independently runs the 300-order scenario.

Bonus is up to +30 for working live features across two orders on one route with one rider, surge-aware assignment and rate limiting. No per-feature split specified.

Prepare to demonstrate double-assignment prevention, late acceptance after timeout and scaling location writes.
