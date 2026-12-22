# MeterPay delivery plan · December 22–27, 2026

Goal: a runnable portfolio release with simulated USD payments. Each date is a target. Track evidence in the repository and CI.

| Target | Work | Exit check |
|---|---|---|
| Tue 22 | Repository, scope, database and CI | Empty PostgreSQL instance migrates automatically |
| Wed 23 | Organization accounts, roles, subscriptions and metering | Tenant boundaries and conflicting retries tested |
| Thu 24 | Tiered pricing, invoice snapshots and accounting | Concurrent close returns one invoice and balanced postings |
| Fri 25 | Payment simulator and dashboard | Decline, retry and settle from a browser |
| Sat 26 | Integration tests, Docker Compose, documentation | Clean checkout builds on Java 21 with PostgreSQL |
| Sun 27 | Release review | Verify CI, record limitations and tag passing build |

## Design

One Spring application owns a PostgreSQL database. The authenticated account determines the organization. A subscription serializes its own writes. Usage IDs are unique per organization. Closing an explicitly numbered cycle snapshots the plan and advances the open cycle. A payment attempt has its own retry key. The dashboard reads from the same API as other clients.

## Beyond the demo

1. Replace configured demo users with organization onboarding, OIDC and persistent membership. Add authorization tests before opening registration.
2. Automate monthly UTC cutoffs, handle late usage, support prorated changes and issue corrective credit notes.
3. Add reconciliation jobs, immutable audit exports, tracing, load tests and query plans. Measure throughput and p95 with a documented workload before making resume claims.
4. Evaluate push updates and caching against measured read load. Keep real payment credentials and funds out of this project.

## First release review

The [verification run](https://github.com/vignesh28102006/MeterPay/actions/runs/51100210416) passed the Java/PostgreSQL suite and the Chrome demo on Docker Compose. The SQL implementation uses Spring JDBC for explicit locking. The dashboard uses plain JavaScript. Version 1 supports a base fee with one overage rate per plan. Additional volume tiers, separate account credentials and automatic billing remain follow-up work.

## Version 2 release review

The [integration run](https://github.com/vignesh28102006/MeterPay/actions/runs/51101987785) passed seven Java tests, a React build, a two-browser billing flow and a Redis key check. The release adds separate credentials, read-only JWT reporting, automatic UTC month close, prorated plan changes, Redis caching, WebSocket updates and a reproducible [benchmark](docs/portfolio.md). Deployment is file-only by request.

Future work includes external identity federation, persistent membership administration, credit notes, multi-instance event delivery and longer load tests.
