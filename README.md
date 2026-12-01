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

GitHub Actions ([`ci.yml`](.github/workflows/ci.yml)) runs the same `verify` on every push to `dev` and `main`
and on pull requests into `dev` and `main`; it can also be started by hand.

## Container image

After a green build on `dev` or `main` (a push or a manual run; never on pull requests), CI packs the tested
application into a JVM image and pushes it to GitHub Container Registry, `ghcr.io/rso-auctions/auction-service`:

| Tag | When |
| --- | --- |
| full commit SHA, e.g. `4daf69d…` | every push; immutable, this is what gets deployed |
| `latest` | pushes to `main` only |

The push uses the workflow's own `GITHUB_TOKEN` (`packages: write`), so no personal token is stored.

The cluster pulls the image without an image pull secret, which needs a public package. GHCR creates a new package
as private even for a public repository, so after the first push it is made public once by hand: package page →
Package settings → Change visibility → Public.

Building the image locally:

```shell
./mvnw package
docker build -f src/main/docker/Dockerfile.jvm -t auction-service .
```

## Kubernetes (Helm)

The Helm chart is in [`helm/auction-service`](helm/auction-service). `values.yaml` holds the defaults,
`values-dev.yaml` (local kind cluster) and `values-prod.yaml` (AKS) what differs per environment.

| Resource | Content |
| --- | --- |
| Deployment | the service, with startup, liveness and readiness probes on `/auction/q/health/*`; replicas spread over nodes |
| Service | `ClusterIP` on port 8080; with release name `auction-service` it is reachable in its namespace as `auction-service` |
| ConfigMap | runtime configuration as environment variables (tenants, JDBC URL, user, log levels, JVM heap share) |
| PodDisruptionBudget | only with more than one replica: a node drain takes down at most one replica at a time |

`values.schema.json` validates the values (e.g. tenant ids follow the same rule as in the service), and
`image.tag` is required, so a deployment never falls back to an unknown image.

The database password is not part of the chart: it comes from an existing Secret (`auction-db`, key `password`).
The database itself (the `auction-db` service and Secret) is deployed from the
[`platform`](https://github.com/rso-auctions/platform) repository.

Local deployment to a kind cluster named `rso`:

```shell
kind create cluster --name rso
# database: in the platform repository
helm upgrade --install auction-db helm/postgres -f values/auction-db.yaml --kube-context kind-rso -n rso --create-namespace --wait
# service: here
./mvnw package -DskipTests
docker build -f src/main/docker/Dockerfile.jvm -t ghcr.io/rso-auctions/auction-service:dev .
kind load docker-image ghcr.io/rso-auctions/auction-service:dev --name rso
helm upgrade --install auction-service helm/auction-service -f helm/auction-service/values-dev.yaml \
  --kube-context kind-rso -n rso
```

## Continuous delivery to AKS

Every push to `main` (and a manual run of the CI workflow on `main`) deploys the new image to the AKS cluster
`rso-cluster`, namespace `rso`, after the build and image jobs succeed. The `deploy` job in
[`ci.yml`](.github/workflows/ci.yml):

1. logs in to Azure with GitHub OIDC: the managed identity `github-deployer` trusts tokens of this repository's
   `prod` environment only, so no Azure password or kubeconfig is stored in GitHub;
2. checks that the cluster is running. The cluster is stopped most of the time to save credits; then the job skips
   the deployment with a warning and stays green (GitHub still lists it as a deployment to `prod`). After starting
   the cluster, open that run and use *Re-run jobs → deploy*: it deploys the already built image. A manual run of the
   CI workflow on `main` (Actions → CI → Run workflow) also works, but builds and tests again;
3. fetches the cluster credentials. The identity has the *Azure Kubernetes Service Cluster User Role*, but the
   cluster uses Kubernetes RBAC with local accounts (no Entra ID), so these credentials are a cluster-admin
   certificate: whoever can run this job controls the whole cluster. That is why the `prod` environment accepts only
   the `main` branch (Settings → Environments → prod → Deployment branches);
4. checks that the `auction-db` Secret exists, i.e. that the database from `platform` is installed;
5. runs `helm upgrade --install` with `values-prod.yaml` and `image.tag` set to the commit SHA, waits until the new
   pods are ready and rolls back to the previous release if they are not within 6 minutes.

Deployments never run in parallel: a newer run on `main` waits for the running one instead of cancelling it. If
several runs wait, only the newest is kept, so the latest commit wins.

| Setting | Where |
| --- | --- |
| `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` | organization variables (not secrets: they are identifiers) |
| resource group, cluster, namespace | `env` at the top of `ci.yml` |
| trust between GitHub and Azure | federated credential `auction-service-prod` on `github-deployer`, subject `repo:rso-auctions@346349661/auction-service@1455814303:environment:prod` (GitHub's ID-based form: organization and repository with their numeric ids) |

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

- `main`: production; every merge deploys to the AKS cluster (when it is running, see above).
- `dev`: day-to-day development; merged into `main` at milestones.
