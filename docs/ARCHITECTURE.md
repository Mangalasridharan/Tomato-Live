# Target architecture

One Spring Boot modular monolith with MVC, Security, JPA and background consumers. Java 21 target. See PROJECT_STATUS for actual availability. Optional Next.js App Router client with TypeScript, Tailwind and shadcn/ui. Docker Compose on Linux behind HTTPS reverse proxy. Route SSE without buffering.

PostgreSQL owns users, unique one-to-one restaurant and rider profiles, menu, orders and historical item prices, offers, assignments, capacity and payment events. Use Flyway migrations and validate mappings. Resolve profiles from authenticated users. Derive catalogue prices on the server.

Redis GEO indexes rider positions. Store latest coordinates and a separate 60-second presence key per rider. Filter stale GEO members and check database eligibility in batches by distance. Continue searching past ineligible candidates.

READY → durable RabbitMQ dispatch → sequential offer → delayed expiry → next eligible rider. Acknowledge after commit, tolerate redelivery, bound retries and dead-letter persistent failures. Never sleep in a worker. See DECISIONS for invariants.

Publish committed state and live coordinates to authorized SSE subscribers. Clean up on completion, timeout and error. Spring AI tools read the same scoped state for support. Keep model output outside authorization decisions.
