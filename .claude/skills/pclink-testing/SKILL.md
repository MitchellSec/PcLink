---
name: pclink-testing
description: Testing strategy for PC Link across backend, Windows, Android, streaming and website. Use when adding tests or verifying a feature before marking it done.
---
# Testing
| Layer | Tools |
|---|---|
| Backend | JUnit 5, Mockito, Spring MockMvc, WebSocket client tests, Testcontainers PostgreSQL (skipped without Docker) |
| Windows | xUnit, FluentAssertions-free plain asserts, fakes for OS APIs |
| Android | JUnit4, MockK, Turbine, coroutines-test, Compose UI test, Robolectric where needed |
| Website | Vitest + Testing Library |
- Hardware/real-network tests live in docs/tutorials/manual-test-plan.md and are logged with date, device and result.
- Never write a test that asserts on fabricated hardware numbers.
## Validation
Record each run (command + pass/fail counts) in PROGRESS.md.
