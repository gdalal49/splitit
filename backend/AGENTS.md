# Backend instructions

Follow the [repository instructions](../AGENTS.md). Read [Business Rules](../docs/BUSINESS_RULES.md), [Architecture](../docs/ARCHITECTURE.md) and the affected [Database](../docs/DATABASE.md), [API](../docs/API.md), [Security](../docs/SECURITY.md) and [Testing](../docs/TESTING.md) sections.

- Use Java 21, Spring Boot and the Maven Wrapper. Package by feature. Use constructor injection, explicit service transactions and record DTOs where helpful. Keep entities internal to persistence and web responses mapped from application results.
- Keep financial calculations pure Java. Store minor units exactly, use BigDecimal for rates and exact operations, and apply the approved deterministic rounding. Preserve original and confirmed conversion amounts. Derive balance views from source rows. Test financial invariants before implementing.
- Use JPA for ordinary persistence, JdbcClient for select aggregations and Flyway for migrations. Keep Hibernate schema generation and Open Session in View disabled. Use real PostgreSQL integration tests for queries, constraints and transactions.
- Coordinate expense, settlement, lifecycle and mode writes through the approved database locking protocol. Use optimistic expense versions, transactional idempotency records and atomic confirmation. Write necessary audit and outbox facts in the same transaction.
- Enforce resource and actor authorization in backend services. Validate context and participant IDs and protect guest token and former-member boundaries. Keep private fields and secrets out of operational logs, Problems and outbox payloads where unnecessary.
- Keep OpenAPI aligned with API changes, regenerate the TypeScript client as needed, and cover MockMvc, ArchUnit and Testcontainers checks. Follow approved design choices before adding dependencies or committing schema details.
