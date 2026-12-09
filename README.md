# Lagos Rent Platform

[![CI Validation](https://github.com/thebigbenn009/LAGOS_RENT/actions/workflows/ci-pr-validation.yml/badge.svg)](https://github.com/thebigbenn009/LAGOS_RENT/actions/workflows/ci-pr-validation.yml) [![CD Release](https://github.com/thebigbenn009/LAGOS_RENT/actions/workflows/cd-main-release.yml/badge.svg?branch=main)](https://github.com/thebigbenn009/LAGOS_RENT/actions/workflows/cd-main-release.yml)

**[Watch the Live Architecture & Saga Walkthrough (Loom) →](https://www.loom.com/share/06c18231ce5a4400b758d8098a139de1)**

Renting an apartment in Lagos often means dealing with fake or double-rented listings, hidden
agency, legal, and caution fees added at the last minute, and payment disputes when money changes
hands before a unit is actually locked down.

This project is a backend for a rental marketplace built to address those problems through moderated
listings, explicit upfront fee breakdowns, immutable price snapshots on rental applications, and
backend-verified payments. It is a set of nine Spring Boot services that communicate over HTTP and
RabbitMQ.

I chose a microservices architecture here deliberately, to practise distributed-systems patterns on
a concrete domain rather than a toy CRUD app. Those patterns are database isolation, transactional
outbox and inbox messaging, saga orchestration, contract testing, observability, and CI/CD.

**Stack:** Java 21, Spring Boot, Spring Cloud, PostgreSQL, RabbitMQ, Keycloak, OpenTelemetry,
Docker, Kubernetes. Exact versions are pinned in [`pom.xml`](pom.xml).

---

## How it tackles each problem

| Problem                        | What the platform does                                                                                                                                                                                            |
|--------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Fake or double-rented listings | Listings go through an admin moderation workflow, and moderation actions are audited. When a rental starts, `listing-service` takes an atomic reservation lock on the unit so two tenants cannot hold it at once. |
| Hidden fees                    | Every listing carries an explicit fee breakdown. When a tenant applies, `rental-service` stores an immutable snapshot of the exact move-in total.                                                                 |
| Payment disputes               | The unit is locked before a payable is created, and a payment counts as confirmed only after the provider webhook is verified on the backend (HMAC-SHA512 for Paystack).                                          |

### A rental, end to end

This is the flow exercised by [`test-saga-slice.sh`](test-saga-slice.sh):

1. A landlord creates a property and a unit.
2. An admin moderates the listing, and approved listings flow into the search projection.
3. A tenant submits a rental application. `rental-service` asks `listing-service` for the current
   status, fee breakdown, and version, then snapshots the move-in total.
4. `listing-service` places the reservation lock on the unit.
5. `payment-service` creates the payable.
6. The Paystack webhook arrives and is verified, and the payment is confirmed.
7. The unit moves to the rented state.

If payment fails or the reservation expires, compensating actions release the unit again. That path
is implemented but not yet covered by an end-to-end script (see Status below).

---

## Status

| Area                                           | State                       | Notes                                                                                                                                                                                                                |
|------------------------------------------------|-----------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Listing, rental, and payment saga (happy path) | Working                     | Covered end to end by [`test-saga-slice.sh`](test-saga-slice.sh): property and unit creation, moderation, application, reservation lock, payable creation, webhook confirmation, rented state                        |
| Saga compensation (failure and expiry)         | Partial                     | Compensation handlers and unit-release flows are implemented in `rental-service` and `listing-service` with unit tests, but there is no automated end-to-end failure script yet                                      |
| Paystack integration                           | Mock / Sandbox              | Both `MockPaystackPaymentProvider` and `PaystackPaymentProvider` (HMAC-SHA512 webhook verification, Resilience4j circuit breaker, bulkhead, rate limiter) are implemented and switched via `payment.provider.active` |
| Email notifications                            | Mock default / Resend wired | `MockEmailProvider` logs dispatches locally by default. `ResendEmailProvider` is wired behind `notification.provider.active=resend` and `RESEND_API_KEY`                                                             |
| Search projection                              | Working                     | Populated asynchronously from RabbitMQ listing events using a `processed_messages` idempotency table. No rebuild-from-scratch backfill job yet                                                                       |
| Kubernetes deployment                          | In progress                 | Not merged to `main` yet. Namespaces, quotas, `config-server`, and `StatefulSet` manifests for PostgreSQL, RabbitMQ, and Keycloak are being built on a separate branch                                               |

**Known limitations**

- There is no frontend, no real third-party KYC provider, and no scheduled cleanup job for old
  `outbox_events` rows.
- Automated tests are concentrated in `listing-service`, `rental-service`, and `payment-service`.
  The remaining services only have basic `*ApplicationTests` boot checks.
- Local Docker Compose puts all six databases inside one PostgreSQL container. That is convenient
  for development and not a production high-availability setup.

---

## Architecture

```mermaid
flowchart TB
    CLIENT["Clients / API Consumers"] -->|"HTTPS / JWT"| GW["api-gateway (:8080)"]
    GW -->|"OIDC / JWKS"| KC["Keycloak (:8180)"]

    CFG["config-server (:8888)"] -.->|"Centralized Config"| GW
    EUR["discovery-service / Eureka (:8761)"] -.->|"Service Registry"| GW

    GW --> ACC["account-service (:8081)"]
    GW --> LST["listing-service (:8082)"]
    GW --> RNT["rental-service (:8083)"]
    GW --> PAY["payment-service (:8084)"]
    GW --> SRCH["search-service (:8085)"]
    GW --> NOTIF["notification-service (:8086)"]

    RNT -->|"Sync HTTP (Timeout-Guarded)"| LST
    NOTIF -->|"Sync HTTP (Timeout-Guarded)"| ACC

    ACC --- DB1[("account_db")]
    LST --- DB2[("listing_db")]
    RNT --- DB3[("rental_db")]
    PAY --- DB4[("payment_db")]
    SRCH --- DB5[("search_db")]
    NOTIF --- DB6[("notification_db")]

    LST <-->|"Outbox / Commands"| RMQ["RabbitMQ (:5672)"]
    RNT <-->|"Saga Events & Commands"| RMQ
    PAY <-->|"Payment Events"| RMQ
    RMQ -->|"Projections"| SRCH
    RMQ -->|"Idempotent Inbox"| NOTIF

    subgraph OBS["Observability Stack"]
        OTEL["OTel Collector (:4318)"] --> TEMPO["Grafana Tempo (:3200)"]
        PROM["Prometheus (:9090)"]
        PROMTAIL["Promtail"] --> LOKI["Grafana Loki (:3100)"]
        TEMPO --> GRAF["Grafana (:3000)"]
        PROM --> GRAF
        LOKI --> GRAF
    end
```

### Services

| Service                | Port | Database          | What it does                                                     |
|------------------------|------|-------------------|------------------------------------------------------------------|
| `config-server`        | 8888 | none              | Serves configuration from an external repo                       |
| `discovery-service`    | 8761 | none              | Eureka service registry                                          |
| `api-gateway`          | 8080 | none              | Routing, JWT validation, rate limiting. No domain logic          |
| `account-service`      | 8081 | `account_db`      | Profiles, roles, landlord and tenant verification                |
| `listing-service`      | 8082 | `listing_db`      | Properties, units, fee breakdowns, moderation, reservation locks |
| `rental-service`       | 8083 | `rental_db`       | Applications, price snapshots, and the rental-payment saga       |
| `payment-service`      | 8084 | `payment_db`      | Payables, Paystack integration, verified webhooks                |
| `search-service`       | 8085 | `search_db`       | Read model built from listing events                             |
| `notification-service` | 8086 | `notification_db` | Event-driven notifications via a mock or Resend email adapter    |

---

## Design decisions and trade-offs

### One database per service

- **Why:** Keep each service's schema and Flyway migrations independent so no service can couple to
  another's internal tables.
- **Cost:** No cross-service SQL joins. Data needed across boundaries is either fetched over HTTP
  and snapshotted locally (as `rental-service` does for listing fees) or replicated asynchronously
  through events (as `search-service` does).
- **Enforcement:** The `maven-enforcer-plugin` rule in [`pom.xml`](pom.xml) fails the build if one
  service depends on another's code.

### Transactional outbox and idempotent inbox

- **Why:** Avoid dual-write bugs where a database transaction commits (for example, recording a
  payment confirmation or reservation lock) and the RabbitMQ publish fails afterward.
- **Cost:** A polling delay of about 500ms (`@Scheduled(fixedDelay = 500)` in `OutboxPublisher`), an
  `outbox_events` table that grows until cleaned up, and the requirement that consumers stay safe
  under duplicate delivery via `processed_messages`.
- **What I'd check first if events go missing:** Query unpublished rows in the producer's
  `outbox_events` table, check the queues and exchanges in RabbitMQ Management (
  `http://localhost:15672`), and inspect `processed_messages` in the target service's database.

### Rental-payment saga in `rental-service`

- **Why orchestration instead of choreography:** Multi-step state and rollback order live in one
  `RentalSaga` state machine instead of being scattered across three services reacting to each
  other's events.
- **What it coordinates:** Reserving a unit in `listing-service`, creating a payable in
  `payment-service`, and releasing the reservation if payment fails or expires.
- **Cost:** `rental-service` is coupled to every step in the workflow. Adding or reordering a step
  means updating the orchestrator.
- **Hardest bug or edge case so far:** Handling optimistic locking (`@Version`) conflicts on listing
  state transitions, and making payment webhook confirmation idempotent when provider retries
  arrive.

### Synchronous calls from `rental-service` to `listing-service`

- **Why not events only:** Submitting a rental application needs the current listing status, fee
  breakdown, and version immediately, so `rental-service` can reject invalid requests fast and
  snapshot the exact move-in total.
- **Cost:** Availability coupling. If `listing-service` is down, new rental applications fail
  fast with HTTP `503` via Resilience4j timeouts (`1500ms` connect / `2500ms` read), a circuit
  breaker, and a bulkhead in `ListingClient`.

### Search as a separate read model

- **Why:** Keep filtering and browse queries off `listing_db` by projecting published listing data
  into a single denormalized table in `search_db`.
- **Cost:** Eventual consistency. Search results lag behind a listing update by roughly 0.5 to 1
  second locally (outbox poll plus RabbitMQ delivery), and wiping `search_db` currently requires
  replaying events manually because there is no backfill job.

### Keycloak and edge JWT validation

- **Why Keycloak instead of building auth:** It avoids reimplementing OAuth2/OIDC token issuance,
  key rotation, RBAC roles, and service-to-service client credentials (`notification-service` to
  `account-service`).
- **Detail worth knowing:** The gateway validates tokens, and downstream services validate them
  again as resource servers.

---

## Running it locally

**Requirements:** Java 21, Maven 3.9+ (or the included `./mvnw`), Docker with Compose.

### Option A: infrastructure in Docker, services on your machine

```bash
cp .env.example .env
docker compose up -d
./start-all-services.sh
```

This starts PostgreSQL, RabbitMQ, Keycloak, and the observability stack in containers, then builds
and starts the nine services locally.

### Option B: everything in containers

```bash
cp .env.example .env
docker compose --profile apps up -d --build
```

`config-server` mounts a separate configuration repository at `../lagos_rent_config`. Clone [
`lagos_rent_config`](https://github.com/thebigbenn009/lagos_rent_config.git) next to this repo
before running the `apps` profile.

### Local endpoints

| Component           | URL                    |
|---------------------|------------------------|
| API Gateway         | http://localhost:8080  |
| Eureka              | http://localhost:8761  |
| Keycloak            | http://localhost:8180  |
| RabbitMQ Management | http://localhost:15672 |
| Grafana             | http://localhost:3000  |
| Prometheus          | http://localhost:9090  |

Local infrastructure credentials (PostgreSQL, RabbitMQ `lagos_user` / `lagos_rabbit_password`, and
Keycloak/Grafana `admin`) are defined in [`.env.example`](.env.example) and [
`docker-compose.yml`](docker-compose.yml). They are development defaults only, so change them before
exposing any environment beyond your machine. Pre-seeded realm clients and roles are in [
`platform/keycloak/realm-export.json`](platform/keycloak/realm-export.json).

### Trying the API

Import the collection in [`postman/`](postman/README.md) for a guided walkthrough.

---

## Testing

Unit and contract tests run without Docker. Integration tests use Testcontainers and need it.

```bash
mvn test                              # unit and contract tests, JaCoCo report
mvn verify                            # adds Testcontainers integration tests
mvn -pl services/listing-service test # one service only
```

The fast suite includes WireMock HTTP contract tests and JSON Schema contract tests for published
events (NetworkNT). Integration tests run against real PostgreSQL and RabbitMQ containers.

With the local stack running, two scripts exercise whole flows:

```bash
./test-e2e-slice.sh
./test-saga-slice.sh
```

`listing-service`, `rental-service`, and `payment-service` have the deepest automated coverage:
domain unit tests, WireMock HTTP contract and resilience tests, JSON Schema event contract tests,
and Testcontainers integration tests. `account-service`, `search-service`, and `notification-service` only have basic
boot tests right now, and saga failure and compensation paths do not have an automated end-to-end
script yet.

---

## Tooling and CI

- Multi-stage Dockerfiles with a non-root user for all nine services.
- GitHub Actions ([`ci-pr-validation.yml`](.github/workflows/ci-pr-validation.yml)) runs tests only
  for changed services and scans for secrets with Gitleaks. A [`Jenkinsfile`](Jenkinsfile) covers
  the same pipeline.
- Trivy for image vulnerabilities, JaCoCo for coverage, CycloneDX for SBOMs.
- Helper scripts in [`platform/scripts/`](platform/scripts) handle changed-service detection,
  evidence generation, and rollback.
- Traces go to Tempo, metrics to Prometheus, and JSON logs to Loki via Promtail. Grafana dashboards
  are provisioned automatically.

GitHub Actions runs automatically on pull requests and pushes to `main`. The `Jenkinsfile` mirrors
the same build and security stages to practise declarative Jenkins pipelines.

---

## Observability & CI in action

### Distributed trace across API Gateway, `rental-service`, and `listing-service` (Grafana Tempo)

An 18-span OpenTelemetry trace captured on `POST /api/v1/rentals/applications` showing JWT authentication and `traceparent` context propagation from `api-gateway` through `rental-service` to `listing-service`.

![Distributed trace in Grafana Tempo](docs/images/tempo-distributed-trace.png)

### HTTP request metrics across services (Prometheus / Grafana)

Live per-service request rates scraped by Prometheus (`http_server_requests_seconds_count`) during end-to-end verification.

![HTTP request metrics in Grafana](docs/images/grafana-metrics.png)

### Pull request validation pipeline (GitHub Actions)

Automated PR validation running Gitleaks secret scanning, changed-service detection, unit/contract test jobs, and Testcontainers integration/Docker builds.

![GitHub Actions PR validation pipeline](docs/images/github-actions-ci.png)

---

## Repository layout

```text
.
├── .github/workflows/     # CI validation, release, and promotion workflows
├── docker/                # PostgreSQL multi-database initialization scripts
├── docs/
│   ├── architecture/      # Architecture specification and implementation guide
│   └── images/            # Observability and CI pipeline screenshots
├── platform/
│   ├── keycloak/          # Realm export with local OIDC roles and clients
│   ├── observability/     # OTel Collector, Prometheus, Tempo, Loki, Promtail, Grafana configs
│   └── scripts/           # Changed-service detection, evidence generation, rollback
├── postman/               # API collection and walkthrough
├── services/              # The nine Spring Boot services
├── docker-compose.yml     # Local infrastructure, observability, and the apps profile
├── Jenkinsfile            # Declarative CI pipeline
└── pom.xml                # Root Maven POM (Java 21, Enforcer, Surefire/Failsafe, JaCoCo)
```

---

## Further reading

- [Architecture specification](docs/architecture/architecture.md): domain boundaries, saga design,
  security, Kubernetes target state
- [Implementation guide](docs/architecture/implementation-guide.md): build order and completion
  criteria

---

## What I'd do next

- Finish the Kubernetes manifests for all nine application services and merge the Kubernetes branch.
- Add scheduled `outbox_events` cleanup and `search-service` projection backfill jobs.
- Expand unit and integration test coverage across `account-service`, `search-service`, and
  `notification-service`, and add an automated end-to-end saga compensation test script.