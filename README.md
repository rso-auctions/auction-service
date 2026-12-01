# auction-service

Microservice of the [RSO Auctions](https://github.com/rso-auctions) platform. It runs the auctions: scheduling,
bidding with proxy bids and soft close, hidden reserve prices and live prices for the browser (SSE). Auctions are
stored as events (event sourcing) and read through separate read models (CQRS). It asks catalog-service for item
data over gRPC and exchanges NATS JetStream events with it.

> Status: walking skeleton. The auction list is read from its PostgreSQL read model; event sourcing, bidding, gRPC
> and NATS come next.

## Tech stack

- Java 25, Quarkus 3.40 (LTS)
- PostgreSQL, Liquibase migrations, Hibernate ORM with Panache, MapStruct
- Maven (wrapper included)

## Requirements

- JDK 25
- Docker: in dev and test mode Quarkus Dev Services starts PostgreSQL automatically

## Running locally

```shell
./mvnw quarkus:dev
```

The service starts on <http://localhost:8082/auction> (catalog-service uses 8081, so both can run at once).
Useful endpoints:

| Endpoint | Purpose |
| --- | --- |
| `GET /auction/api/v1/auctions` | All auctions of the tenant: active first, then scheduled, ended, cancelled; soonest end first |
| `/auction/q/health/live` | Liveness probe |
| `/auction/q/health/ready` | Readiness probe |
| `/auction/q/openapi` | OpenAPI document |
| `/auction/q/swagger-ui` | Swagger UI |
| `/auction/q/dev-ui` | Quarkus Dev UI (dev mode only) |

API requests (`/auction/api/...`) must name the tenant in the `X-Tenant-Id` header:

```shell
curl -H 'X-Tenant-Id: avto' http://localhost:8082/auction/api/v1/auctions
```

## Data model

| Table | Content |
| --- | --- |
| `auction_summaries` | Read model of auctions for lists: item, title, status, current price, currency, end time. Projections will fill it from the auction events; it is not the source of truth and can be rebuilt. `last_event_version` is the aggregate version of the last applied event, so a projection skips events it has already applied. |

## Multitenancy

The same model as in [catalog-service](https://github.com/rso-auctions/catalog-service#multitenancy): each tenant
(auction house) has its own PostgreSQL schema, `tenant_<id>`, in the service's database.

- `TenantRequestFilter` reads `X-Tenant-Id` and rejects a missing (`TENANT_MISSING`) or unknown
  (`TENANT_UNKNOWN`) tenant with `400`.
- `SchemaTenantResolver` points Hibernate at the tenant's schema. Without a tenant the query fails; it never falls
  back to a shared schema.
- `TenantScope` sets the tenant for code that does not run in an HTTP request (NATS consumers, gRPC calls, the
  auction scheduler): `tenantScope.call("avto", () -> auctionQueryService.getAll())`.
- `TenantSchemaMigrator` creates every tenant's schema on startup and applies the Liquibase changelog to it, under
  a PostgreSQL advisory lock so several pods can start at once. Quarkus' own `migrate-at-start` only covers the
  default schema, so it is disabled. Raw JDBC must name the schema in table names (`tenant_avto.auction_summaries`).

**Trust model.** The service trusts `X-Tenant-Id`. In the cluster the API gateway must *overwrite* it from the
request host, and only the gateway may reach the pods. A check against the `tenant` claim of the Keycloak token
comes in a later step.

**Adding a tenant** means adding its id to `rso.tenants.ids` and a rolling restart; the schema is created on
startup.

## Tests and build

```shell
./mvnw verify
```

## Configuration

Configuration lives in `src/main/resources/application.properties`. Runtime properties can be overridden
without rebuilding through an environment variable (Quarkus naming: `quarkus.http.port` → `QUARKUS_HTTP_PORT`).
Build-time properties are fixed when the image is built; changing them needs a new build.

| Property | Purpose | Default | Changeable at |
| --- | --- | --- | --- |
| `quarkus.http.port` | HTTP port | `8080` (`8082` in dev mode) | runtime |
| `quarkus.datasource.jdbc.url` | PostgreSQL JDBC URL | none (Dev Services in dev/test) | runtime |
| `quarkus.datasource.username` | Database user | none (Dev Services in dev/test) | runtime |
| `quarkus.datasource.password` | Database password, from a Kubernetes Secret in the cluster | none (Dev Services in dev/test) | runtime |
| `rso.tenants.ids` | Comma-separated tenant ids (`[a-z][a-z0-9_]{0,30}`), env `RSO_TENANTS_IDS` | none in prod, startup fails without it (`avto,tech` in dev/test) | runtime |
| `quarkus.hibernate-orm.multitenant` | Multitenancy strategy | `SCHEMA` | build time |
| `quarkus.http.root-path` | Path prefix of all endpoints, used by the gateway | `/auction` | build time |
| `quarkus.datasource.db-kind` | Database type | `postgresql` | build time |

## Project structure

```
src/main/java/si/fri/rso/auctions/auction
├── api            REST resources and SSE (inbound adapters), OpenAPI specs in api/specs
├── lib/dto        API data transfer objects
├── service        Business logic (interfaces + impl)
├── persistence    Read-model entities and repositories
├── mappers        Entity ↔ DTO mapping
└── tenancy        Tenant resolution, schema per tenant, migrations per tenant
src/main/resources  Configuration; Liquibase migrations in db/changelog
src/main/docker     Dockerfile
src/test            Tests
```

## Branching strategy

- `main`: production; every merge deploys to the AKS cluster.
- `dev`: day-to-day development; merged into `main` at milestones.
