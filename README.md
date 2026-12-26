![MeterPay cover with a two-column billing ledger.](.github/assets/project-cover.jpg)

# MeterPay

[![Verify](https://github.com/vignesh28102006/MeterPay/actions/workflows/verify.yml/badge.svg)](https://github.com/vignesh28102006/MeterPay/actions/workflows/verify.yml)

MeterPay turns API usage into invoices and tracks simulated payments in a double-entry journal. It runs as one Spring Boot application with PostgreSQL, a React and TypeScript dashboard and two demo organizations.

![MeterPay showing a settled invoice after one decline](docs/dashboard.png)

## Run locally

Install Docker with Compose. Copy `.env.example` to `.env`. Enter four different random alphanumeric passwords of at least 16 characters. Keep the file private.

```sh
docker compose up --build
```

Open [localhost:8080](http://localhost:8080) and use the matching password below. Use only on a trusted local machine with synthetic data.

| Login | Organization | Access |
|---|---|---|
| acme (DEMO_PASSWORD) | Acme | Admin |
| viewer (VIEWER_PASSWORD) | Acme | Read only |
| orbit (ORBIT_PASSWORD) | Orbit | Admin |

Run `docker compose down` to stop. The database persists across restarts. Keep the same database password when reusing the volume.

## Try the $49 invoice

1. Sign in as **acme** on a fresh database. Record the prefilled 12,000 requests.
2. Starter costs $9 per cycle plus $0.02 per request above 10,000. Check that the estimate is $49.
3. Close the cycle. The journal debits receivables and credits revenue for $49. A new cycle opens immediately.
4. Click **Decline**. The invoice stays open and the decline count increases. Click **Pay** and verify a $49 cash debit and receivables credit.
5. Sign out and try **viewer** to see the same records without write controls. **orbit** has its own invoices and starts on Pro ($29 including 50,000 requests, then $0.01 each).

## Billing policy

The scheduler checks every minute for expired periods. On access the service also closes missed periods under the tenant lock. Months start at midnight UTC. The application uses receipt time and rejects new usage for closed cycles. Manual close is a demo shortcut that invoices the full estimate and opens a fresh cycle through the next UTC boundary.

Each plan segment contributes its share of the cycle's base fee and included units by elapsed time. The active plan is projected to the end of the cycle. Round the combined base to the nearest cent, half up, and round included units down. The final plan sets the overage rate for the entire cycle. Half a month on each plan gives a $19 base and 30,000 included requests. If Pro is last, request 30,001 brings the total to $19.01.

## How writes stay consistent

```mermaid
flowchart LR
    Browser --> Security[Spring Security]
    Security --> API[Billing API]
    API --> Lock[Lock tenant subscription]
    Lock --> Usage[Usage events]
    Lock --> Invoice[Invoice snapshot]
    Lock --> Payment[Payment attempts]
    Invoice --> Journal[Journal]
    Payment --> Journal
```

Each API call runs in a PostgreSQL transaction. The server resolves the tenant from the signed-in username. Requests for one tenant lock the same subscription row before reading usage or modifying financial state. Other tenants use separate rows. This makes the close boundary explicit, at the cost of serializing busy accounts and dashboard reads.

The price calculation uses integer USD cents. Each posting stores one amount with a debit and credit account. A trigger rejects updates and deletes through ordinary SQL. A partial unique index prevents multiple approved attempts per invoice. Database administrators retain control of the database.

### Live reads

Redis caches the open usage sum for two minutes under a tenant and revision key. Writes advance the revision in the same transaction. A cache failure falls back to SQL. Invoice creation always reads PostgreSQL. After commit, WebSocket clients in the affected organization receive a refresh signal. The browser fetches a new authenticated snapshot and also refreshes once a minute.

## HTTP API

Use a signed-in session. Read `token` from `GET /api` and return it in the `X-CSRF-TOKEN` header for JSON POST requests. Replace UUID placeholders with fresh UUIDs per logical event or payment attempt. Retain the same ID and inputs when retrying.

| Endpoint | JSON body | Result |
|---|---|---|
| GET /api | — | Open cycle, usage, estimate, latest 30 invoices and postings |
| POST /api/plan | `{"cycle":1,"plan":"PRO"}` | Change plan and prorate the open cycle |
| POST /api/usage | `{"cycle":1,"id":"<uuid>","units":12000}` | Returns accepted=false on replay |
| POST /api/cycles/1/close | `{}` | Returns the same amount in cents on replay |
| POST /api/invoices/1/payments | `{"id":"<uuid>","approved":true}` | Returns the simulated outcome |

Invalid quantities return 400. Conflicting retries, new events for closed cycles and second settlements return 409. A new attempt after a decline needs a fresh ID.

### Reporting tokens

With a signed-in session, POST to `/reports/token` with the CSRF header. Send the returned `access_token` as a Bearer token to `GET /api/report`. Spring Security's OAuth2 resource server checks the JWT signature, issuer, expiry and report scope. Tokens last ten minutes plus validator clock tolerance. They do not authorize writes. The app issues its own tokens and uses per-process keys. Restarting invalidates them. External OAuth login is outside this demo.

## Development and testing

Use Node 22, JDK 21, Maven 3.9 and PostgreSQL 17. Set `DB_URL` (JDBC URL), `DB_USER`, `DB_PASSWORD` `DEMO_PASSWORD`, `VIEWER_PASSWORD` and `ORBIT_PASSWORD` in your shell. Maven does not automatically load the Compose .env file.

- Run `npm ci --prefix ui` and `npm run build --prefix ui` before running Maven. Docker builds the frontend automatically.
- `mvn verify` runs the pricing, access control, login and concurrency tests. Use a disposable test database with schema creation privileges. Each run creates a separate schema.
- `mvn spring-boot:run` starts the app. Flyway applies the schema automatically.
- [GitHub Actions](https://github.com/vignesh28102006/MeterPay/actions) also builds the Docker image and exercises the dashboard in Chrome using [Selenium](tests/demo.py).

## Performance

A local test with eight concurrent clients measured **898 new writes/s at 15.07 ms p95**. Replaying 1,000 IDs added zero units. See [method and limitations](docs/portfolio.md), [raw measurements](docs/benchmark.json) and the [benchmark script](tests/benchmark.mjs).

## Scope and deployment

This is a single-instance portfolio project with configured demo users, in-memory sessions and simulated USD payments. It does not move money. Each button click creates a fresh ID. Check the balance before resubmitting after a connection failure. The [optional host configuration](deploy/README.md) is provided for future use. No cloud resources were created.

See the [release plan](PLAN.md) and [automated verification](https://github.com/vignesh28102006/MeterPay/actions).
