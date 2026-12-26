# Engineering decisions

Agreed design unless marked proposed. Implementation evidence lives in PROJECT_STATUS.

- Keep one deployable backend. Use DTOs and preserve evaluator JSON exactly. Catalogue and UI are optional.
- BCrypt passwords and HS256 with a random runtime key of at least 256 bits. Public signup must never grant privileged roles. Treat actor provisioning as an isolated evaluation feature.
- Store customer/key uniqueness and a normalized request hash. After an insert collision roll back before rereading in a fresh transaction, or use PostgreSQL conflict handling. Compare hashes before replay. Deduplicate payment events in the same transaction as payment updates.
- PostgreSQL decides assignment. Use a consistent lock order, recheck expiry after waiting, validate order and offer ownership/state, conditionally increment capacity and assign in one transaction. Release once on applicable terminal transitions. Derive remaining slots. Enforce one pending offer per order and bounded active counts in the database.
- Proposed reliability measure: persist a dispatch outbox entry in the READY transaction and retry publication with broker confirms. This closes the crash window between commit and publish. Redelivery still requires idempotent consumers.

- 26 December 2026. Run PostgreSQL alongside the backend on EC2 to remove the RDS networking dependency before submission. Use a private Compose service, a persistent named volume and an off-host backup. A single host is a shared failure point.
