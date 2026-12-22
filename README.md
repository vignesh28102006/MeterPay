# MeterPay

[![Verify](https://github.com/vignesh28102006/MeterPay/actions/workflows/verify.yml/badge.svg)](https://github.com/vignesh28102006/MeterPay/actions/workflows/verify.yml)

MeterPay turns API usage into invoices and tracks simulated payments in a double-entry journal. It runs as one Spring Boot application with PostgreSQL, a small browser dashboard and two demo organizations.

![MeterPay showing a settled invoice after one decline](docs/dashboard.png)

## Run locally

Install Docker with Compose. Copy `.env.example` to `.env`. Enter two different random alphanumeric passwords of at least 16 characters. Keep the file private.

```sh
docker compose up --build
```

Open [localhost:8080](http://localhost:8080) and use the password from `DEMO_PASSWORD`. The accounts share this demo password. Use only on a trusted local machine with synthetic data.

| Login | Organization | Access |
|---|---|---|
| acme | Acme | Admin |
| viewer | Acme | Read only |
| orbit | Orbit | Admin |

Run `docker compose down` to stop. The database persists across restarts. Keep the same database password when reusing the volume.

## Try the $49 invoice

1. Sign in as **acme** on a fresh database. Record the prefilled 12,000 requests.
2. Starter costs $9 per cycle plus $0.02 per request above 10,000. Check that the estimate is $49.
3. Close the cycle. The journal debits receivables and credits revenue for $49. A new cycle opens immediately.
4. Click **Decline**. The invoice stays open and the decline count increases. Click **Pay** and verify a $49 cash debit and receivables credit.
5. Sign out and try **viewer** to see the same records without write controls. **orbit** has its own invoices and starts on Pro ($29 including 50,000 requests, then $0.01 each).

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

## HTTP API

Use a signed-in session. Read `token` from `GET /api` and return it in the `X-CSRF-TOKEN` header for JSON POST requests. Replace UUID placeholders with fresh UUIDs per logical event or payment attempt. Retain the same ID and inputs when retrying.

| Endpoint | JSON body | Result |
|---|---|---|
| GET /api | — | Open cycle, usage, estimate, latest 30 invoices and postings |
| POST /api/plan | `{"cycle":1,"plan":"PRO"}` | Switch an empty open cycle |
| POST /api/usage | `{"cycle":1,"id":"<uuid>","units":12000}` | Returns accepted=false on replay |
| POST /api/cycles/1/close | `{}` | Returns the same amount in cents on replay |
| POST /api/invoices/1/payments | `{"id":"<uuid>","approved":true}` | Returns the simulated outcome |

Invalid quantities return 400. Conflicting retries, new events for closed cycles and second settlements return 409. A new attempt after a decline needs a fresh ID.

## Development and testing

Use JDK 21, Maven 3.9 and PostgreSQL 17. Set `DB_URL` (JDBC URL), `DB_USER`, `DB_PASSWORD` and `DEMO_PASSWORD` in your shell. Maven does not automatically load the Compose .env file.

- `mvn verify` runs the pricing, access control, login and concurrency tests. Use a disposable test database with schema creation privileges. Each run creates a separate schema.
- `mvn spring-boot:run` starts the app. Flyway applies the schema automatically.
- [GitHub Actions](https://github.com/vignesh28102006/MeterPay/actions) also builds the Docker image and exercises the dashboard in Chrome using [Selenium](tests/demo.py).

## Scope

This portfolio demo uses manual cycle close, fixed accounts, simulated payments and a dashboard that refreshes after actions. A browser click creates a new ID, so check the balance after a network interruption before manually submitting again. No real funds move. See the [delivery plan and next milestones](PLAN.md).

