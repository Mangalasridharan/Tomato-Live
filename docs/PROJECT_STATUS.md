# Tomato Live | Initial audit

Updated 27 December 2026, 11:34 IST. Official brief reconciled against initial audit of e661a28 including untracked work. Deadline 27 December, 23:59 IST. **Release verification pending.**

Current milestone is live release verification. Base checklist **85.94%**. Mandatory M1–M7 **88.10%** (3700 over 42 checks). Verified **31/48 base checks**, **0/7 whole groups**, **10/10 routes exercised live** on earlier builds. Weighted readiness **87.92/100** is a local estimate.

~~~text
Mandatory M1–M7        [██████████████████░░] 88.10%
Weighted readiness     [██████████████████░░] 87.92%
Authentication         [██████████░░░░░░░░░░] 50.00%
Orders                 [███████████████████░] 95.83%
Rider location         [██████████████████░░] 87.50%
Dispatch               [███████████████████░] 95.83%
Tracking               [███████████████████░] 95.83%
Payments               [███████████████████░] 95.83%
AI support             [███████████████████░] 95.83%
Engineering            [██████████████░░░░░░] 70.83%
Deployment evidence    [████████████████████] 100.00%
~~~

## Scoring ledger

Six equally weighted checks per row. N = NOT_STARTED (0), P = IN_PROGRESS (25), I = IMPLEMENTED (50), T = TESTED (75), V = VERIFIED (100). P requires relevant partial logic or a concrete invariant. T requires a passing targeted test, V requires independent acceptance evidence. Row status reflects the least complete stage reached across the whole scope, with partial rows in progress. Overall averages all checks. Weighted points multiply each row mean by its maximum before rounding. Actors count under engineering. Verification applies only to exercised behavior. Deployment evidence measures completed checks, not full compliance.

| Category | Points / max | Status | Checks and blocking gaps |
|---|---:|---|---|
| M1 API and auth | 5.000 / 10 | IN_PROGRESS | I BCrypt login and JWT filter, T role checks, P blank input checks, P controller errors, P ADMIN blocked but public profile provisioning incomplete, V public /docs and generated spec |
| M2 Orders | 14.375 / 15 | TESTED | V creation and pricing, V scoped retrieval, V transitions, T cancellation, V scoped replay, V concurrent equivalent requests |
| M3 Location | 8.750 / 10 | TESTED | V location write, T coordinate validation, V GEO lookup, T presence expiry, T account filtering (unit), V capacity filtering |
| M4 Dispatch | 19.167 / 20 | TESTED | V READY worker wiring, V nearest selection, T offer listing and timestamps, V expiry and retry, V acceptance and capacity, V duplicate and late handling. Assignment latency remains a release risk |
| M5 Tracking | 14.375 / 15 | TESTED | V protection, V status, V assignment, V position, V ETA, T cleanup |
| M6 Payments | 9.583 / 10 | TESTED | V signature, V freshness, V amount, V duplicate handling, T atomic update, V paid gate |
| M7 Support | 9.583 / 10 | TESTED | V ask route, V Gemini tool calls on EC2, V customer isolation, V status, V payment delay explanation, T broader operational classification |
| Engineering | 7.083 / 10 | IN_PROGRESS | V actors, T targeted unit tests, P public repository confirmed, unlock time pending, V live HTTPS service, T Compose environment with synthetic credentials, I deployment runbook |

G1 dispatch integration tests TESTED locally. G2 moving-rider simulator TESTED with reporting gaps below. Recommended, excluded as standalone mandatory checks. Bonus **0/+30** across live batching, surge and rate limiting. See [requirements](REQUIREMENTS.md). GitHub reports public visibility and creation on 24 December 2026 at 21:09:02 IST. Compare with the official unlock timestamp.

## Evidence and limitations

- 27 December 11:34 IST. Local retest supersedes the earlier delivery and offer concentration results. 107 targeted tests passed including 16 integration tests, zero skips. Seed 42, separate areas on one isolated Compose stack, compressed trips. Independent timer matched all simulator snapshots. All 820 delivered, eight replay checks passed, zero HTTP errors, eight SQL violation counts zero, peak active deliveries and peak overlapping offers each two, zero PostgreSQL deadlocks. EC2 checkout 71da01c, five services running, local changes absent from checkout.

| Run | Created / READY / assigned / delivered at cutoff | Final delivered | DB READY to assignment p95 |
|---|---|---|---|
| Smoke 845cca4b (30 s) | 20 / 20 / 20 / 16 | 20/20 | 1.76 s |
| Competition 2bdaed97 (120 s) | 298 / 287 / 279 / 264 | 300/300 | 5.33 s |
| Hotspot 62f51190 (120 s) | 299 / 290 / 284 / 263 | 300/300 | 5.93 s |
| Standard c77da5ca (120 s) | 199 / 197 / 192 / 180 | 200/200 | 3.73 s |

- 27 December 11:18 IST. Local Maven 103 targeted tests passed including 12 dispatch integration tests, zero skips. Local Compose, seed 42, sequential profiles in separate geographic areas, common infrastructure, compressed delivery times. Independent client timer from first order, 120 seconds except smoke at 30. Database p95 covers assigned orders only. AWS unchanged.

| Run | Created / READY / assigned / delivered at cutoff | Final delivered | DB READY to assignment p95 |
|---|---|---|---|
| Smoke 4f98c647 | 20 / 20 / 19 / 16 | 20/20 | 1.82 s |
| Competition 7e3712f2 | 298 / 291 / 252 / 234 | 300/300 | 65.30 s |
| Hotspot f7a3d8c8 | 297 / 292 / 86 / 80 | 152/300 | 129.76 s |
| Standard 5bf20c49 | 200 / 195 / 193 / 179 | 199/200 | 3.55 s |

- All eight SQL violation counts zero. Peak concurrent assignments reconstructed from timestamps was two. Final DB totals 671 delivered, one picked up, 148 READY. First offer creation p95 under 1.1 seconds for every profile. Estimated peak overlapping offers per rider reached 10 in competition and 85 in hotspot. Only 17 riders accepted hotspot orders. Simulator returned success on all runs despite incomplete work and a delivery 500.
- 27 December 10:53 IST. Local Maven 101 targeted tests passed including ten PostgreSQL 17, Redis 7 and RabbitMQ integration tests. Ten passed again in isolation. Zero skips. Four listener threads created five offers each. Twenty distinct orders all targeted one rider. No proof of sustained assignment throughput. AWS unchanged.
- 27 December 10:41 IST. EC2 checkout 71da01c, Gemini 3.5 Flash-Lite. Public health, docs and spec 200. One synthetic unpaid order, all five owner questions 200 with expected tools, no fallback and null ETA fields. Payment pending accurately explained. Cross-customer 403. Order cancelled successfully. Synthetic actors remain.
- 27 December 10:18 IST. 91 targeted tests passed. Fresh local Compose, real Gemini and signed mock payment. Five AI responses, correct tools, zero fallbacks, other customer 403. Both ETA fields null before restaurant acceptance and READY without rider, populated at ACCEPTED (1524 seconds). Health, Swagger and spec 200. Supersedes previous support ETA finding. Production unchanged.
- 27 December 10:14 IST. 90 targeted tests passed. Isolated Compose and real Gemini, two fresh PLACED orders. Both whereabouts questions selected getOrderStatus. ETA and delay selected matching tools. Four owner calls succeeded without fallback, other customer 403. Health and both docs routes 200. Separate no-key and AI-disabled backend containers each reported UP. ETA field inconsistency remains. AWS unchanged.
- 23:17 IST. 85 targeted tests passed. Fresh local Compose startup, health, docs and spec passed. Seven owner calls used Gemini across two PLACED orders, with all five tools observed. Both cross-customer requests returned 403. Both Where is my order? prompts routed to DELIVERY_ESTIMATE with ETA only. Explicit status and delay prompts correctly surfaced pending payment. Production unchanged. Guard startup without a key remains unverified here.
- 23:05 IST. Direct Gemini 3.5 Flash-Lite API preflight with synthetic data returned HTTP 200 twice, selected getOrderStatus and returned ORDER_STATUS after a PLACED result. Spring AI and live endpoint integration remain untested. No score change.
- 22:40 IST live run. Four actor batches (one script stopped after menu), five orders, three delivered, one cancelled, one assigned READY. Concurrent create 201/200 same ID, total 450, changed payload 409. Other customer read, tracking and support 403. Unpaid acceptance 409. Invalid and stale signatures 401, wrong amount 400, valid 200, replay 409. Offer observed in 1.5 client seconds. Concurrent acceptance 200/409. SSE assignment, position, ETA 400 to 345 to 298 to 259 to 0 and terminal close. First timer misleading, DB recorded acceptance at 22.71 seconds. Server-timed retry expired at 30.06, late 409, next accepted. Full nearer rider skipped, delivered riders returned to zero. Two support responses used fallback. Direct provider probe returned insufficient_quota and credit_balance_exhausted. No competition-scale proof.
- 22:31 IST. EC2 Compose output shows all five running with only Caddy ports published. Independent public HTTPS checks at tomatolive-backend.duckdns.org returned health 200 UP, Swagger UI 200, OpenAPI 200 with all ten mandatory methods and paths, and anonymous GET order 401. No production data created.
- 22:18 IST. Anonymous GitHub main and local HEAD matched 381f029. Fresh local clone passed Compose config validation with example settings. Deployment files committed. Eight modified and 39 untracked frontend files excluded from this commit.
- 22:13 IST local retest supersedes previous Docker blockers. 84 targeted tests passed. Fresh five-service build and normal Compose startup passed with HTTP override. Health, docs and spec 200, unauthenticated orders 401, one synthetic actor per role. Three users and successful V1 persisted after database and backend restart. Confirmed application role lacks superuser, createdb, createrole and replication. Restored backup readable as app after role correction. Temporary services stopped. No EC2 changes.
- 26 December evening. 84 targeted tests passed. Isolated Docker build and both Compose validations passed. Empty PostgreSQL 17 migrated to V1, production Hibernate validation succeeded. Redis and RabbitMQ healthy. Production Caddy config validated offline. Backend probe failed because curl is absent. Separate loopback Caddy returned 200 for health, docs and spec. One actor of each type created. Three users and one migration persisted after database and backend restart. No public HTTPS or full container lifecycle test.
- 21:50 IST. Developer reported an RDS TCP timeout and selected PostgreSQL in Docker on EC2. RDS is outside the deployment path. Review unused RDS charges separately. No application deployment verified.
- 20:05 IST supersedes 19:54. All 84 targeted tests passed. Fresh isolated server with unmodified Maven test classpath returned 200 for /docs after redirect, assets, config and /v3/api-docs. Confirmed all ten methods and paths, typed order creation and replay, offers, actors, JSON payment input, both mandatory headers, SSE media type and bearer overrides. Owner 200, other customer 403, invalid JWT and anonymous protected calls 401, signed webhook 200. No browser interaction or public HTTPS verification.
- 19:54 IST. 84 targeted Maven tests passed. Isolated HTTP checks passed for UI assets, owner 200, other customer 403, invalid JWT 401, anonymous protected routes 401, signed webhook 200. Stock test classpath returned 500 twice for /v3/api-docs. Removing only swagger-annotations 2.2.31 in a temporary process restored 200, all ten methods and paths, required headers, SSE media type and bearer scheme. No project dependency changes. Public deployment untested.
- 19:44 IST M7 retest supersedes 17:06. Maven 81 passed, zero failures, errors or skips. Isolated HTTP with local provider stub and real PostgreSQL, Redis and RabbitMQ. Valid ORDER_STATUS intent returned PLACED and PAYMENT_PENDING. Fabricated delivery after tool use, missing tool and unavailable provider triggered fallback. Anonymous 401, other customer and rider 403, blank question 400 with zero provider calls. Missing timestamps now classify UNKNOWN in unit tests. Live OpenAI and end-to-end delay responses remain unverified.
- 17:06 IST M7. 77 targeted tests passed. Isolated HTTP test with local provider stub and dummy key. Anonymous 401, other customer and rider 403, blank question 400, zero provider requests for those cases. Spring AI sent getOrderStatus result PLACED back to stub. False delivered answer accepted with aiGenerated=true. No-tool and unavailable-provider paths returned 200 and aiGenerated=false. No live OpenAI calls.

- 16:46 IST M5 retest supersedes terminal privacy and EOF failures below. 66 targeted tests passed. Isolated HTTP run with two subscribers, accelerated heartbeat and presence checks. Other customer and rider 403, anonymous 401. Both saw status, assignment, pickup ETA, movement, offline and recovery. Delivery and cancellation sent completion and clean EOF. Both terminal reconnects returned null rider, including after a new post-delivery ping. Zero delivery subscribers and zero rider links at cleanup. No saturation or simultaneous subscribe/transition stress test.

- 16:37 IST M5. 63 targeted tests passed. Temporary HTTP SSE test with two owner streams, isolated PostgreSQL, Redis and RabbitMQ. Anonymous 401, unrelated customer and rider 403. Snapshot, heartbeat, status, assignment, movement, ETA 509 to 255 seconds, forced presence expiry cleared ETA and recovery yielded 25 seconds. Accelerated heartbeat and presence polling. Terminal events arrived and delivered subscriber count fell to zero, but streams failed with IOException. Diagnostic rerun confirmed Spring Security denied committed responses. Reopening a delivered order exposed a new post-delivery coordinate.

- 16:25 IST supersedes last-slot finding. 51 targeted tests passed. Three isolated HTTP trials with repository settings, PostgreSQL V1–V3, Redis and RabbitMQ. Each last-slot race gave one 200, one 409, two assignments at capacity two and one SEARCHING order. Each same-offer and delivery race returned one 200 and nineteen 409s. Capacity fell from two to one. Expired acceptance 409. Two-second outbox delay retained generation 2. Seven-second test offers. External harness only. Temporary services stopped.

- 16:19 IST M4-B supersedes generation issue. 50 targeted tests passed. Isolated PostgreSQL V1–V3, Redis and RabbitMQ with seven-second offers. Two-second publisher delay retained successor generation. HTTP checkout through delivery without manual assignment. Same-offer race 1 success and 19 conflicts. Expired acceptance 409. Two orders competing for final slot stayed within capacity but yielded 200/401 twice with optimistic lock failure observed. Process-only spring.jpa.open-in-view=false yielded 200/409 and SEARCHING once. Temporary services stopped. No competition-scale load test yet.

- 16:05 IST supersedes earlier startup, GEO, authentication and retry results. Local .env connection checks passed for Redis and RabbitMQ. 44 targeted tests passed. Isolated PostgreSQL 18 with V1/V2, Redis 7 and RabbitMQ 4 using repository configuration. Ten duplicate service calls left one retry. Real queue selected nearest rider. Five-second test expiry rotated offers with capacity unchanged. Offers 200/403/401. One eligible result requested and returned past 1,100 stale entries. Delaying the published_at update by two seconds left only the original published event, no retry and READY/SEARCHING. Temporary services stopped.

- 15:44 IST M4-A. All 40 targeted unit tests passed. Default Spring startup failed on missing RabbitTemplate. External harness supplied Rabbit beans and applied manual migration to isolated PostgreSQL 18 with temporary Redis 7 and RabbitMQ 4. READY produced a published event and a no-rider retry. Ten concurrent service calls on the same event increased outstanding retries from one to eleven. With riders present, ten concurrent calls left one nearest pending offer, capacity untouched. GET returned required keys, wrong rider and anonymous both 403. Five-second test expiry switched riders and cleared prior list. Stale GEO regression persists. No default live flow, broker outage, restart recovery or 300-order test verified.

- 15:26 IST supersedes prior lifecycle findings. 29 targeted unit tests passed. Temporary Redis 7 and PostgreSQL 18 HTTP run. Three rider pings 200, wrong customer and rider 403, invalid latitude 400. Repeated full-capacity ping refreshed shortened TTL to 60, three GEO members, index TTL -1. Ordered distances 108.6, 326.3, 435.5 m. Full rider filtered, 50 m radius empty. Accelerated presence expiry left three members and two eligible. Injecting 1,000 closer stale members returned zero. Unrelated terminal transition now 403, late payment 409 with CANCELLED/PENDING. All temporary services stopped.

- 15:08 IST supersedes payment and lifecycle gaps below. 16 targeted Maven tests passed. Temporary PostgreSQL HTTP run with nested webhook, one 200 and nine 409s each for payment, acceptance and delivery. One event, PLACED/PAID. Unpaid acceptance 409, mismatch 400, stale and modified payloads 401. READY and pickup succeeded after appropriate steps. Rider assignment injected directly in isolated DB. Delivery timestamps present and active count zero. Customer cancellation succeeded. Dispatch remains untested.

- 14:56 IST isolated PostgreSQL retest supersedes both order findings. Address length 256 and overflowing quantities now return 400, no overflow row. Order race again one 201 and fifteen 200s. Temporary Spring instance received payment settings from backend/.env via process environment. Official signed JSON returned 400, zero events. Missing signature, changed bytes and stale timestamp returned 401. Flat DTO only: mismatch 400, ten concurrent requests yielded one 200 and nine 409s, one event, PLACED/PAID, replay 409.

- 14:47 IST order retest supersedes initial order gaps. Temporary HTTP harness, isolated PostgreSQL 18, offline compilation passed. Actor menu discovery 200, POST 201, GET 200. Same root ID, total 630 and PLACED/PENDING/NOT_STARTED. DB and purchased lines both 630.00. Full JSON differed outside checked fields. Owner restaurant allowed, unrelated customer/restaurant and unassigned rider denied. Reordered replay 200 same ID, changed body 409, missing key 400, second customer 201. Sixteen parallel equivalent calls produced one 201, fifteen 200s, one ID, one row and two lines. Zero quantity and wrong restaurant item 400. No committed regression tests.

- 14:37 IST actor review supersedes initial database limitations for this endpoint. Offline test-compile passed. Temporary HTTP harness and isolated PostgreSQL 18 on loopback, stopped after testing. Enabled POST returned 200 with 100 riders at capacity two, 10 restaurants and 20 customers. All IDs matched JWT user claims via database lookups. One bearer per role passed GET /api/restaurants. Repeat produced 260 total users. Negative rider count, invalid latitude and zero capacity returned 400. Forced rider insert failure rolled back user creation. Disabled POST returned 403 with zero users. No committed endpoint tests or downstream order/location verification.

- Registration follow-up: offline Maven test-compile passed. No targeted registration test. Developer reports local PostgreSQL fixtures already exist. Contents unverified. Skip additional local seeding.

- Backend Maven offline test-compile passed incrementally on JDK 25. Offline test passed 1/1, only BackendApplicationTests.java:7–11 contextLoads. Used a dummy datasource, generated temporary key, explicit dialect, disabled JDBC metadata access, SQL initialization and DDL. No real database, endpoint, race, throughput or external-service verification. Docker Desktop Linux engine pipe unavailable. No isolated test profile or Testcontainers suite found.
- Eight JPA models, five enums and seven repositories. Restaurant and rider user links are unique. OrderItem snapshots quantity and price. Order.java:13–35,104–125 and PaymentEvent.java:31–38 declare useful constraints. Repository lookups exist. No order item repository or observed purchase write path. Annotations do not establish live DDL. No Flyway scripts or repeatable development seed found.
- Frontend IN_PROGRESS. TypeScript no-emit passed. npm run lint failed with 13 errors and one warning, including effect state updates at frontend/app/customer/orders/[id]/page.tsx:54 and components/providers/theme-provider.tsx:59. Fix effects before UI release. No browser or production build verification. Auth/session, restaurant DTO normalization, menu, local cart, checkout key reuse, order pages and restaurant screens exist. Checkout sends quantities and IDs. Order APIs absent. No rider or live tracking UI. Mock flag documented, no mock switch observed in API clients.
- Deployment checks exercised 4/4. EC2 host, isolated Compose startup, public HTTPS and live evaluator flow tested. M7 fell back on both calls.

## Review findings

27 December 11:19 IST. Public HTTPS GETs to /actuator/health, /docs and /v3/api-docs returned 200. All ten required paths appeared in the spec. No live load or deployed revision check in this probe.

Java paths relative to backend/src/main/java/com/tomato_live/backend. F denotes frontend. References to empty controllers identify missing implementations. Confirmed unless labeled risk.

| Severity | Evidence | Impact and simplest correction | Blocks submission |
|---|---|---|---|
| Resolved locally | services/OrderService.java:260–275, services/DispatchService.java:222–244 | Rider locked before ownership read on delivery. Pending offers included in capacity. Delivery races passed and all orders completed | Retest on EC2 |
| MEDIUM risk | services/DispatchService.java:211–244 | Different distance rankings can lock riders in opposing orders. Lock one candidate per transaction or skip locked rows. Timestamp offers after acquiring locks so waits do not shorten the 30-second window | No deadlocks observed |
| Resolved locally | simulator/main.py:71–149, simulator/riders.py:175–202 | Independent timer and task failure handling added. Temporary capacity skips are reconsidered | No |
| Resolved | DispatchConcurrencyIntegrationTest.java:55–119, DispatchOfferConcurrencyIntegrationTest.java:42–44,444–506, DispatchWorkerIntegrationTest.java:40–99 | Futures awaited, PostgreSQL lock wait across expiry exercised, duplicate broker messages and DLQ checked | No |
| Resolved | services/OrderSupportDataService.java:164–186, services/OrderSupportTools.java:102–104 | Support ETA fields and answers agree across pending, paid, accepted and waiting-for-rider states in local HTTP testing | No |
| MEDIUM | controllers/EvaluationController.java:32–34, controllers/UserController.java:45–47 | Actor validation uses a different error body. Standardize malformed JSON, service and security errors while preserving root success JSON | M1 gap, no actor success blocker |
| HIGH | services/UserService.java:33–51, config/SecurityConfig.java:36–38 | ADMIN now rejected before save. Public rider and restaurant signup creates only a user. Require owned profiles before operations and provision them transactionally | Yes for operational access |
| MEDIUM | backend/src/test/java/com/tomato_live/backend/services/DispatchOfferServiceTest.java:232–276 | Mocked repositories and synchronized(globalLock) serialize the calls. Add independent PostgreSQL transactions with a start barrier and no shared monitor to catch stale reads | No, G1 evidence gap |
| MEDIUM risk | services/TrackingService.java:85–141 | Registration precedes snapshot enqueue. Concurrent updates may reach a new subscriber first. Buffer until the snapshot is queued and reconcile revisions | No observed failure |
| MEDIUM | config/OpenApiConfigTest.java:33–93 (test sources) | Annotation tests missed the previous generator failure. Add an isolated HTTP regression test for spec generation and required schemas | No |
| LOW | controllers/TrackingController.java:38–40 | SSE events are named without payload examples. Document representative event data | No |

| MEDIUM risk | services/TrackingEmitterRegistry.java:98–111,265–275 | Full stripes can reject initial snapshots. Close rejected streams and test slow clients | No observed failure |
| MEDIUM | services/SupportFallbackService.java:72,104 and services/DelayClassificationService.java:109 | Assignment alone cannot establish movement toward pickup. Say the rider is assigned and pickup is pending. Test a stationary rider | Correct before M7 sign-off |
| MEDIUM risk | services/SupportService.java:132–164 | Executor and tool calls are bounded. Verify worker recovery under stalled provider requests and configure transport timeouts if needed | Before load |

| Resolved | backend/Dockerfile:16–19, docker-compose.yml:9–12,110 | curl available, backend healthy, Caddy started automatically and application connections use a non-superuser | No |
| Resolved | docs/DEPLOYMENT.md:108–116 | Original restore denied app table access. Tested database ownership and pg_restore role fix, updated recovery instructions | No |

| HIGH risk | models/DispatchOffer.java:26–30, models/Rider.java:41–54 | Distinct attempt numbers can both be pending. Version fields alone cannot enforce capacity bounds. Add partial unique pending index, count checks and atomic acceptance per DECISIONS. Race expiry against acceptance | Yes before dispatch |
| LOW | HomeController.java:8–13, config/SecurityConfig.java:37–38 | Old health disclosure removed. GET /home requires authentication. Choose a safe probe for deployment | No |
| HIGH | F/lib/api/client.ts:181–195, F/lib/api/orders.ts:29–48 | Client rejects successful root order JSON. Parse these routes separately and test a mandatory response fixture | No, UI only |
| HIGH | F/app/restaurant/page.tsx:81, F/app/restaurant/menu/page.tsx:27 | First listed restaurant may belong to someone else. Resolve authenticated profile server-side and scope every order query. No actual cross-account order read demonstrated | UI only, backend isolation mandatory |
| MEDIUM risk | services/UserService.java:33–46, models/User.java:38–39 | Concurrent signup can pass both prechecks and expose an untranslated uniqueness error. Translate that specific constraint to 409 after rollback. Standardize malformed input and security errors | No standalone block |
| MEDIUM | services/RestaurantService.java:32–50 | Direct detail/menu access skips the active filter applied to listings. Use active-only lookups for customer browsing and test inactive IDs | No |
| MEDIUM | backend/pom.xml:30, config/SecurityConfig.java:48, security/JwtService.java:28–46 | Java 25 diverges from agreed 21, browser origin is localhost-only and JWT algorithm is inferred. Align build and runtime, configure deployed origin if cross-origin, pin and test HS256 | Conditional on environment |

## Next three actions

1. Review and commit the tested backend, deployment settings, tests and simulator. Confirm repository creation followed brief unlock.
2. Deploy the tested revision and verify public docs, evaluator hooks, order lifecycle, tracking and Gemini with isolated fixtures.
3. Run a controlled EC2 rehearsal with isolated data, observe the 120-second cutoff and check SQL invariants before submission.

Remaining work includes fresh-clone setup and walkthrough rehearsal. Defer catalogue polish, optional dashboards and bonuses.
