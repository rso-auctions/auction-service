# auction-service

Microservice of the [RSO Auctions](https://github.com/rso-auctions) platform. It runs the auctions: scheduling,
bidding with proxy bids and soft close, hidden reserve prices and live prices for the browser (SSE). Auctions are
stored as events (event sourcing) and read through separate read models (CQRS). It asks catalog-service for item
data over gRPC and exchanges NATS JetStream events with it.

> Status: sellers put approved items up for auction (catalog-service confirms the item over gRPC, with a circuit
> breaker, retries and a fallback), bidders bid with proxy bids. Every change is an event in the log, relayed to NATS.
> Auctions start and end on their own, catalog-service learns whether the item was sold, and prices are pushed to
> browsers live.

## Tech stack

- Java 25, Quarkus 3.40 (LTS)
- PostgreSQL, Liquibase migrations, Hibernate ORM with Panache, MapStruct
- gRPC client with SmallRye Stork (client-side load balancing) and SmallRye Fault Tolerance
- Maven (wrapper included)

## Requirements

- JDK 25
- Docker: in dev and test mode Quarkus Dev Services starts PostgreSQL automatically
- A GitHub token in `GITHUB_TOKEN` for the `contracts` artifact from GitHub Packages, which requires one even for
  public packages. With the GitHub CLI (once: `gh auth refresh -h github.com -s read:packages`):

  ```shell
  export GITHUB_TOKEN=$(gh auth token)
  ```

  `.mvn/maven.config` makes Maven use [`.mvn/settings.xml`](.mvn/settings.xml) instead of `~/.m2/settings.xml`, and
  a remote repository filter (`.mvn/rrf`) asks GitHub Packages only for `si.fri.rso.auctions` artifacts.

## Running locally

```shell
./mvnw quarkus:dev
```

The service starts on <http://localhost:8082/auction> (catalog-service uses 8081, so both can run at once).
Useful endpoints:

| Endpoint | Purpose |
| --- | --- |
| `GET /auction/api/v1/auctions` | The tenant's auctions, a page at a time ([Auctions](#auctions)) |
| `/auction/q/health/live` | Liveness probe |
| `/auction/q/health/ready` | Readiness probe |
| `/auction/q/openapi` | OpenAPI document |
| `/auction/q/swagger-ui` | Swagger UI |
| `/auction/q/dev-ui` | Quarkus Dev UI (dev mode only) |

API requests (`/auction/api/...`) must name the tenant in the `X-Tenant-Id` header:

```shell
curl -H 'X-Tenant-Id: avto' http://localhost:8082/auction/api/v1/auctions
```

## Auctions

| Method and path | Who | What |
| --- | --- | --- |
| `GET /auction/api/v1/auctions` | anyone | one page of the tenant's auctions: active first, then scheduled (soonest end first), then ended and cancelled (latest end first). Optional `status`, `itemId`, `page` (from 0) and `size` (default 20, at most 100). Answer: `{"items": […], "page", "size", "totalCount", "totalPages", "hasNext"}` |
| `GET /auction/api/v1/auctions/{id}` | anyone | one auction; `404 AUCTION_NOT_FOUND` for another tenant's or an unknown id |
| `GET /auction/api/v1/rules` | anyone | the tenant's rules in force (durations, scheduling on or off, bid increments, version; [Configuration](#configuration)) |
| `POST /auction/api/v1/auctions` | role `seller` | put an approved item up for auction; `201` with `Location` |
| `POST /auction/api/v1/auctions/{id}/bids` | role `bidder` | bid: `{"maxAmount": 2500.00}`; the answer says whether the bidder leads now ([Bidding](#bidding)) |
| `GET /auction/api/v1/auctions/{id}/bids` | anyone | the latest 100 bids, newest first; bidders appear as numbers |
| `GET /auction/api/v1/live/auctions/{id}` | anyone | the auction, then again after every visible change, as Server-Sent Events ([Live prices](#live-prices-sse)) |
| `GET /auction/api/v1/my-bids?auctionId=…` | role `bidder` | auctions the signed-in user has bid on, with their own hidden maximum and whether they lead; `auctionId` is optional |
| `POST /auction/api/v1/admin/projections/rebuild` | role `tenant-admin` | rebuild the tenant's read models by replaying its events ([Data model](#data-model)) |

```json
{ "itemId": "…", "startingPrice": 1500.00, "reservePrice": 2000.00, "startsAt": "2026-12-20T18:00:00Z", "endsAt": "2026-12-27T18:00:00Z" }
```

`reservePrice` (hidden minimum, not below the starting price) and `startsAt` are optional: without `startsAt`, or
with a start up to 5 minutes in the past, the auction starts at once (`ACTIVE`), otherwise it is `SCHEDULED`. The
start may lie at most 30 days ahead, the auction lasts 1 hour to 14 days (`rso.auctions.*`; per tenant and without a
restart in the rules file, see [Configuration](#configuration)). Prices have at most two
decimals and are at least 1.00, in the platform's one currency (`EUR`).

**Scheduling, step by step** (`AuctionCommandServiceImpl`):

1. The token is checked (role `seller`, tenant claim = `X-Tenant-Id`), then the request body, whether the tenant's
   rules allow scheduling now (`409 SCHEDULING_DISABLED` otherwise) and the times against those rules. A request that
   cannot succeed never reaches catalog-service.
2. `CatalogClient` asks catalog-service for the item over gRPC (see below). The item must belong to the signed-in
   seller (`403 NOT_ITEM_OWNER`) and be approved (`409 ITEM_NOT_APPROVED`; already `IN_AUCTION`:
   `409 ITEM_ALREADY_IN_AUCTION`). An unknown item is `404 ITEM_NOT_FOUND`. If catalog-service cannot answer (down,
   too slow, circuit breaker open), the answer is `503 CATALOG_UNAVAILABLE` with `Retry-After: 10`, and nothing is
   written.
3. Only then a transaction of its own (the remote call never holds a database connection) writes three rows: the
   event `AuctionScheduled` (version 1 of the auction's stream, with a snapshot of the item), the item in
   `open_auctions`, and the auction in the read model `auction_summaries`.

Nothing is reserved in catalog-service: the contract's `GetItemForAuction` only reads. Two requests for the same
item close together both see it approved; the primary key of `open_auctions` lets exactly one of them write, the
other gets `409 ITEM_ALREADY_IN_AUCTION` (a test sends two at once). catalog-service marks the item
`IN_AUCTION` when it receives the `AuctionScheduled` event over NATS ([Events](#events-nats)), usually within a
second.

Error responses have the body `{"code": "…", "message": "…"}` with the same codes as catalog-service where the
meaning is the same (`VALIDATION_FAILED`, `MALFORMED_REQUEST`, `TENANT_*`, `NOT_FOUND`).

## Bidding

Bidding is by proxy, as on eBay: the bidder names the most they would pay, and the price rises only as far as needed
to lead. The rules are in one class without a database or clock,
[`Auction`](src/main/java/si/fri/rso/auctions/auction/domain/Auction.java):

| Rule | Example (step 10 from 1000 up) |
| --- | --- |
| The first bid leads at the starting price. | start 1500, Ana bids up to 1800 → price 1500, Ana leads |
| A lower maximum only raises the price, one step above it (never above the leader's maximum). | Bor bids up to 1700 → price 1710, Ana leads |
| A higher maximum takes the lead, one step above the lower one. | Bor bids up to 2500 → price 1810, Bor leads |
| Equal maximums: the earlier bid keeps the lead, at that price. | |
| A maximum that reaches the hidden reserve lifts the price to it. | reserve 2000 → price 2000 instead of 1810, reserve `MET` |
| The leader may raise their own maximum. The price stays, and nobody else can see it: it is not in the history, not counted and does not extend the auction. Only a raise that reaches the reserve lifts the price to it and is a visible bid. | |
| Soft close: a visible bid in the last 2 minutes moves the end to 2 minutes after it (`softClose`). | |
| Bids are accepted from `startsAt` until `endsAt` by the clock, whatever the status in the read model says. Sellers cannot bid on their own auctions. | |

The increment table and the soft close are the tenant's rules at the moment of the bid ([Configuration](#configuration)),
so a change applies to the next bid, also in auctions that are already running.

**Event sourcing.** Nothing stores "the current state" of an auction for the write side.
[`BiddingServiceImpl`](src/main/java/si/fri/rso/auctions/auction/service/impl/BiddingServiceImpl.java) does for each
bid, in one transaction:

1. rebuild the `Auction` from its latest snapshot and the events after it ([Data model](#data-model));
2. let it decide: it refuses the bid or returns the event `BidPlaced`, with the *outcome* (price, leader, end), not
   only the bid. Reading old events therefore never applies today's increment table to yesterday's bids;
3. append the event as the next version of the stream;
4. apply it to the read models ([`AuctionProjection`](src/main/java/si/fri/rso/auctions/auction/projections/AuctionProjection.java)),
   so the bidder sees their bid on the next read.

**Two bids at the same moment** both read version *n* and both try to write *n + 1*. The unique
`(stream_id, version)` lets one through; the other starts again on the new state (optimistic concurrency), at most
`rso.auctions.bid-attempts` times (5, with a short random pause). So no bid is ever judged against a price that is no
longer current, and no lock is held while deciding.

| Refused | Answer |
| --- | --- |
| below the lowest bid accepted now (`minimumNextBid` of the auction), or not above one's own maximum | `409 BID_TOO_LOW`, the message names the amount |
| before the start or after the end | `409 AUCTION_NOT_ACTIVE` |
| the seller's own auction | `403 OWN_AUCTION` |
| other bids got in first every time | `409 BID_CONFLICT`; nothing was written, try again |

**What stays hidden.** A maximum that is still in play is shown only to its bidder (`my-bids`). The public history
shows bidders as numbers (1 for the first bidder of the auction) and, for a bid that took the lead, the price instead
of the maximum. The reserve is shown only as `NONE`, `NOT_MET` or `MET`. Maximums and the reserve price also never
leave the service in events ([Events](#events-nats)).

## Live prices (SSE)

`GET /auction/api/v1/live/auctions/{id}` stays open and sends an event `auction` (the same JSON as
`GET /auctions/{id}`) at once and after every visible change: price, number of bids, end, status. Server-Sent Events
fit because the traffic goes one way; bids are normal `POST` requests. A browser's `EventSource` reads it and
reconnects on its own after a lost connection; after an error answer (e.g. `503`) it gives up, so the web app opens a
new one.

```mermaid
sequenceDiagram
    participant B as Browser (watches on replica 2)
    participant R1 as Replica 1
    participant N as NATS
    participant R2 as Replica 2
    B->>R2: GET /live/auctions/{id}
    R2-->>B: event: auction (now)
    Note over R1: someone bids here, BidPlaced is stored
    R1->>N: BidPlaced (relay, within 1 s)
    N->>R2: BidPlaced
    R2->>R2: read the auction once
    R2-->>B: event: auction (new price)
```

[`LiveAuctions`](src/main/java/si/fri/rso/auctions/auction/live/LiveAuctions.java):

- **Every replica gets every event**: a plain NATS subscription per replica, not a shared durable consumer. It exists
  only while the replica runs.
- **The event only says which auction changed** (header `Rso-Auction-Id`). Watchers get the public view from the read
  model, read once per event however many of them there are.
- **Nothing leaks.** An unchanged view is not sent again, so nobody can see that the leader raised their own maximum.
- **A missed event is made up for.** Watched auctions are read again every 10 s (`rso.live.refresh-interval`), so
  without NATS the price is up to 10 s late instead of stuck.
- **Slow clients** get the latest state, not all in between. A comment every 15 s (`rso.live.heartbeat`) keeps the
  connection alive and reveals clients that are gone.
- The path is separate (`/live`) because the gateway ends normal requests after 15 s; this one has no limit.
- On a rolling update a replica waits up to `quarkus.shutdown.timeout` (10 s), then closes its streams, and browsers
  reconnect to another replica.

## Start and end of auctions

[`AuctionLifecycle`](src/main/java/si/fri/rso/auctions/auction/lifecycle/AuctionLifecycle.java) runs every second
(`rso.auctions.lifecycle-interval`), for every tenant:

1. it reads from `open_auctions` which auctions are due (`due_at`: the start, then the planned end);
2. per auction, in a transaction of its own, it locks the row (`for update skip locked`: another replica skips it and
   takes other auctions), rebuilds the `Auction` from its events and asks *it* whether the time has come;
3. it appends `AuctionStarted` or `AuctionEnded`, updates the read models, and removes an unsold auction from
   `open_auctions`, so its item can be auctioned again. The row of a sold item stays, without `due_at`: the item
   cannot be sold twice, even if NATS is down and catalog-service still thinks it is approved
   (`409 ITEM_NOT_APPROVED`).

`due_at` is only a hint for finding the auction. A late bid that extends the auction does not touch it: the lifecycle
looks, sees that the end has moved, and comes back at the new end. Bids do not depend on the lifecycle either: they
follow the clock, so if it runs late, nobody can bid after the end, and the result does not change. A bid and the end
written at the same moment compete for the next version of the stream like two bids do.

| Outcome in `AuctionEnded` (and `outcome` in the API) | When | catalog-service |
| --- | --- | --- |
| `SOLD`, with `winnerId` and `finalPrice` | there is a leader and the reserve (if any) is met | item `SOLD` |
| `RESERVE_NOT_MET` | bids, but none reached the reserve | item `APPROVED` again |
| `NO_BIDS` | nobody bid | item `APPROVED` again |

An auction that fails (logged as an error) does not hold up the others and is tried again in the next run. Cancelling
an auction is not implemented; the status `CANCELLED` is reserved for it.

## catalog-service client (gRPC)

`CatalogClient` calls `rso.auctions.catalog.v1.CatalogService.GetItemForAuction` (contract in
[contracts](https://github.com/rso-auctions/contracts/blob/main/src/main/proto/rso/auctions/catalog/v1/catalog_service.proto)):
owner, title, category, status and thumbnail of an item, checked when an auction is scheduled. The stubs are
generated from the `.proto` files in the `contracts` dependency. Every call carries the current tenant in the
`x-tenant-id` metadata header, so it must run inside a request or `TenantScope`. The call blocks (blocking stub,
waits between retries), so it must run on a worker thread, never on a Vert.x event loop.

**Load balancing.** gRPC keeps one long-lived HTTP/2 connection; through the normal Kubernetes Service every call
would go to the pod that connection happens to reach. The client therefore uses SmallRye Stork: it looks up the
headless Service `catalog-service-headless` in DNS (one A record per ready catalog pod), connects to every pod and
sends the calls to them in turn (round robin).

- The name must be fully qualified (`catalog-service-headless.rso.svc.cluster.local`): Stork's DNS client sends it
  to the DNS server as written and ignores the search domains in the pod's `resolv.conf`. The Helm chart builds it
  from `config.catalog.grpcService`, the release namespace and `config.catalog.clusterDomain`.
- The pod list is looked up again when a connection to a pod closes (the answer is cached for 10 s), not on a timer.
  A rolling update of catalog-service closes the old connections, so the client follows. After a scale-out, the new
  pods are found because catalog-service closes every connection after at most 60 s (`max-connection-age` on its
  gRPC server), which makes the client look up the list again.

**Fault tolerance** (SmallRye Fault Tolerance), from the inside out:

| Mechanism | Setting | Why |
| --- | --- | --- |
| Deadline | 1 s per attempt (`rso.catalog.grpc.deadline`), sent to catalog-service | a slow answer must not hold a request thread; the server stops working on a call nobody waits for |
| Circuit breaker `catalog` | opens when at least half of the last 10 attempts failed; after 10 s, 2 successful trial calls close it | a sick catalog-service gets no load, and callers fail at once instead of waiting |
| Retry | 2 more attempts, 100 ms apart (±50 ms jitter), only for failures that may pass (`UNAVAILABLE`, deadline, `INTERNAL`, ...); no new attempt after 3 s | the call only reads, so repeating it is safe; a missing item is an answer and is not retried. A call takes at most about 3 s plus one deadline |
| Fallback | every temporary failure of catalog-service (the retried statuses, including an open breaker) becomes `CatalogUnavailableException`, with the original failure as its cause | there is no safe substitute for current item data, so the fallback fails fast with one clear error (`503 CATALOG_UNAVAILABLE` for the user) instead of a default value |

A missing item (`NOT_FOUND`) becomes `CatalogItemNotFoundException`. `INVALID_ARGUMENT` and other statuses that
mean this service sent a wrong call become `IllegalStateException`. Neither is retried, and the breaker counts both
as successes: catalog-service answered.
Statuses added to the contract later map to `CatalogItemStatus.UNKNOWN`, which is never accepted for an auction.

The settings of the annotations can be changed without rebuilding through MicroProfile config, e.g.
`si.fri.rso.auctions.auction.clients.catalog.CatalogClient/getItemForAuction/CircuitBreaker/delay=30000`.

In dev mode the client calls catalog-service in dev mode on `localhost:9000`. The tests run a fake catalog-service
(`FakeCatalogGrpcService`) in the test application's own gRPC server; the production application has no gRPC
server.

## Events (NATS)

Every stored event is published to NATS JetStream, stream `AUCTIONS`, subject `auction.<tenant>.<type>`; catalog-service
consumes `AuctionScheduled` (the item goes `IN_AUCTION`) and `AuctionEnded` (`SOLD`, or `APPROVED` again).

**Transactional outbox: the event log is the outbox.** An event is written in the same transaction as the change it
describes, so it is never lost and never published for a change that was rolled back. Publishing waits neither for
NATS nor in the user's request:
[`EventRelay`](src/main/java/si/fri/rso/auctions/auction/messaging/EventRelay.java) runs every second
(`rso.events.relay-interval`) and, per tenant, in one transaction:

1. takes the tenant's relay lock (`pg_try_advisory_xact_lock`, held until the transaction ends): one replica at a
   time publishes a tenant's events, oldest first, so the events of one auction never overtake each other; the other
   replica skips that tenant until the next tick;
2. reads the oldest events without `published_at` (at most `rso.events.batch-size`, 20);
3. publishes each one and waits for JetStream's acknowledgement, with the event id as `Nats-Msg-Id`;
4. sets `published_at` for those acknowledged; at the first failure it stops, and the rest waits for the next tick.
   A failing tenant does not hold up the others.

It looks for events without `published_at` rather than "after the last published position", because `position` is
insert order, not commit order: an event committed late with a smaller position would be skipped.

| Situation | What happens |
| --- | --- |
| NATS down or slow, also when the service starts | the service starts and serves its API (the connection opens in the background), the request still succeeds (`201`), the event waits in the log, a warning is logged at once and, from the second minute on, every minute; when NATS is back, the next tick publishes it (Docker Compose: published within a second, catalog updated after its consumer pulled again) |
| crash after the publish, before `published_at` | the event is published again: JetStream drops a repeat with the same `Nats-Msg-Id` within its duplicate window (2 min), and consumers are idempotent for a later one |
| events of two tenants | separate transactions per tenant, in each tenant's schema; one tenant's failure does not stop the others |
| stream deleted | after the next failure the relay creates it again |

**The stream belongs to auction-service** ([`AuctionStream`](src/main/java/si/fri/rso/auctions/auction/messaging/AuctionStream.java)):
the relay creates it, or brings its configuration up to date, before it first publishes. Subjects `auction.>`, file
storage, at most 7 days and 512 MiB with the oldest messages dropped first (the platform's rule: every stream is
bounded, at most 1 GiB), one replica (one NATS server). The log in the database stays the source of truth; the stream
only has to cover the time a consumer may be down. The premium copy publishes to the same stream under
`auction.premium.…`.

Messages carry the event as JSON and the headers `Rso-Tenant`, `Rso-Event-Type`, `Rso-Schema-Version`, `Rso-Auction-Id`. The relay
leaves out the secret fields of the stored event, the reserve price and the bidders' maximums: no consumer needs them,
and NATS has no authentication yet (platform README), so any pod could read them.

Tests: [`EventRelayTest`](src/test/java/si/fri/rso/auctions/auction/messaging/EventRelayTest.java), against a real
NATS with JetStream (Testcontainers): one message per event, with the tenant in the subject; a repeat after a
"crash" is stored once; events of every tenant; no secret amounts in the messages. The scheduler is off in tests, which call the relay directly.

## Metrics

`GET /auction/q/metrics` answers in the Prometheus format. Prometheus reads it from every replica inside the cluster;
the gateway blocks `/q/` paths from outside. Dashboards and the setup are in
[`platform`](https://github.com/rso-auctions/platform#monitoring).

Besides what Quarkus measures itself (`http_server_requests_seconds` per path, JVM, connection pool), the service
counts its own work ([`AuctionMetrics`](src/main/java/si/fri/rso/auctions/auction/metrics/AuctionMetrics.java),
[`StateMetrics`](src/main/java/si/fri/rso/auctions/auction/metrics/StateMetrics.java)), always per `tenant`:

| Metric | Meaning |
| --- | --- |
| `auction_bids_total` | answered bids by `outcome`: `accepted`, `too_low`, `not_active`, `own_auction`, `conflict` (lost in every attempt), `other` |
| `auction_bid_conflicts_total` | attempts that found their version of the stream already taken; more than one is possible per bid |
| `auction_replay_seconds`, `auction_replay_events` | time and number of events needed to rebuild the auction before a bid, on top of its snapshot |
| `auction_active` | running auctions |
| `auction_events_unpublished` | events in the outbox that NATS has not confirmed; staying above 0 means that publishing does not work |
| `auction_live_streams` | open live price streams of this replica (no `tenant`) |

`auction_active` and `auction_events_unpublished` are read from the database every 15 s by every replica, so take
their `max`, not their `sum`. No tag holds an auction or user id: each value of a tag is a time series of its own.
Percentiles come from histogram buckets ([`HistogramConfig`](src/main/java/si/fri/rso/auctions/auction/metrics/HistogramConfig.java)),
which can be added up over the replicas.

## Logging

Outside dev mode and tests every log line is a JSON object on the console, collected into Loki
([`platform`](https://github.com/rso-auctions/platform#logs-and-alerts)). Its `mdc` holds what
[`LogContext`](src/main/java/si/fri/rso/auctions/auction/logging/LogContext.java) knows about the current work:

- `tenant`, set wherever the current tenant is set, also outside requests;
- `requestId`, the gateway's `X-Request-Id`. A request without a valid one gets a new id. It is also in the answer.

The id goes on to catalog-service in the gRPC metadata `x-request-id`, so one id finds the request in both services.
Alerts look for the text of three lines: the open circuit breaker (`CatalogClient`), events that cannot be published
(`EventRelay`, once that has lasted 2 minutes) and `OutOfMemoryError` from the JVM. Change the rule in `platform`
together with the line.

## Data model

| Table | Content |
| --- | --- |
| `auction_events` | The source of truth (event sourcing): an append-only log, one stream per auction (`stream_id` = auction id), versions 1, 2, … without gaps. Unique `(stream_id, version)`, so two writers of one auction conflict instead of both appending. `type` and `schema_version` say how to read the JSON `payload`; `event_id` lets consumers process each event once; `position` orders the events in insert order, not commit order, so the relay to NATS (the log is also the outbox) marks what it has published (`published_at`) instead of remembering only the last position. Events: `AuctionScheduled`, `AuctionStarted`, `BidPlaced`, `AuctionEnded`. |
| `auction_snapshots` | The state of an auction after some version, so that a bid does not read a long stream from its start. Only a shortcut: rows may be deleted at any time. |
| `open_auctions` | Items with a scheduled or running auction (primary key `item_id`): the rule "one open auction per item" on the write side, independent of any read model. `due_at` says when `AuctionLifecycle` looks at the auction next. The row goes when the auction ends without a sale; a sold item's row stays. |
| `auction_summaries` | Read model of auctions: item, title, status, price, number of bids, reserve state, start and end, outcome, and who leads (not shown to others). `last_event_version` is the version of the last applied event, so an event is never applied twice. |
| `auction_bids` | Read model: the public bid history, without maximums still in play or bidder ids. |
| `auction_bidders` | Read model: each bidder's number, maximum and last bid per auction, for `my-bids`. |

The write side reads only `auction_events`, `auction_snapshots` and `open_auctions`, the query side only the three read models (CQRS).
`AuctionProjection` is the only code that writes the read models, in the transaction that appends the event, and it
uses nothing but the event.

**Snapshots.** [`AuctionStore`](src/main/java/si/fri/rso/auctions/auction/persistence/AuctionStore.java) saves the
auction's state after every 50 events (`rso.events.snapshot-interval`), in the transaction that appends the event.
Reading an auction starts at the snapshot and applies the events after it. Without snapshots every bid read the whole
stream, and an auction with about 5500 bids filled the heap (measured with the load test of the
[`platform`](https://github.com/rso-auctions/platform#load-test) repository). A change of what an event does to the
auction (`Auction.apply`) or of the saved fields must raise `AuctionSnapshot.SCHEMA_VERSION`: older snapshots are then
ignored and replaced. One that cannot be read is ignored as well, with a warning in the log.

**Replay.** The read models can be deleted and built again from the log at any time: `POST
/auction/api/v1/admin/projections/rebuild` (role `tenant-admin`) does that for one tenant
([`ProjectionRebuilder`](src/main/java/si/fri/rso/auctions/auction/projections/ProjectionRebuilder.java)). It also
deletes the snapshots. It is needed after a mistake in the projection or in the data, or when a read model gets a new
column whose value is in old events. It answers how many events it replayed.

- One transaction: readers see the old read models until the new ones are complete, and a replay that fails changes
  nothing.
- It locks the tenant's `auction_events` against writing, not against reading. Bids and new auctions of that tenant
  wait until it is over. `AuctionLifecycle` and the relay to NATS go through the tenants one after another, so starts,
  ends and published events of the others can be late by as much too.
- It has 60 s, like the bids waiting for it. That is far more than this project's logs need; a much longer log would
  need a rebuild into new tables that are swapped at the end.
- A replay only writes read models. It publishes no events and applies no rules again: the outcome of each bid is in
  its event.

## Multitenancy

The same model as in [catalog-service](https://github.com/rso-auctions/catalog-service#multitenancy): each tenant
(auction house) has its own PostgreSQL schema, `tenant_<id>`, in the service's database.

- `TenantRequestFilter` reads `X-Tenant-Id` and rejects a missing (`TENANT_MISSING`) or unknown
  (`TENANT_UNKNOWN`) tenant with `400`.
- `SchemaTenantResolver` points Hibernate at the tenant's schema. Without a tenant the query fails; it never falls
  back to a shared schema.
- `TenantScope` sets the tenant for code that does not run in an HTTP request (NATS consumers, gRPC calls, the
  auction scheduler): `tenantScope.call("avto", () -> auctionQueryService.get(id))`.
- `TenantSchemaMigrator` creates every tenant's schema on startup and applies the Liquibase changelog to it, under
  a PostgreSQL advisory lock so several pods can start at once. Quarkus' own `migrate-at-start` only covers the
  default schema, so it is disabled. Raw JDBC must name the schema in table names (`tenant_avto.auction_summaries`).

**Trust model.** The service trusts `X-Tenant-Id`. In the cluster the API gateway *overwrites* it from the request
host, and only the gateway may reach the pods. A signed-in user must also belong to the tenant: see
[Security](#security).

**Adding a tenant** means adding its id to `rso.tenants.ids` and a rolling restart; the schema is created on
startup.

## Security

The same rules and code as in [catalog-service](https://github.com/rso-auctions/catalog-service#security): access
tokens from Keycloak (realm `rso-auctions`, client `auction-web`, audience `rso-api`), checked locally (signature,
expiry with 10 s tolerance, issuer, audience; never introspection), realm roles from `realm_access.roles`.

| Rule | Where | Answer |
| --- | --- | --- |
| Reading auctions is public, without a token or with a valid one | no annotation | `401` for an invalid or expired token, also here |
| Scheduling needs the role `seller`, bidding and `my-bids` the role `bidder`, rebuilding the read models `tenant-admin` | `@RolesAllowed` | `401` without a valid token, `403` without the role |
| A signed-in user acts only in their own tenant: the token's `tenant` claim must equal `X-Tenant-Id` | `TenantClaimFilter` | `403 TENANT_MISMATCH` |

Keycloak's address: `QUARKUS_OIDC_AUTH_SERVER_URL` (Helm `config.oidc.authServerUrl`), and where Keycloak has no
fixed public address (kind) the expected issuer `config.oidc.issuer` (`QUARKUS_OIDC_TOKEN_ISSUER`); dev mode uses the
Keycloak of Docker Compose on `localhost:8180`. Tests sign their own tokens (`support/TestTokenKeys`,
`support/TestTokens`, a key pair per test run); `SecurityTest` covers the rules against test-only endpoints. The
OpenAPI document declares the bearer scheme on the operations that need it.

## Tests and build

```shell
./mvnw verify
```

GitHub Actions ([`ci.yml`](.github/workflows/ci.yml)) runs the same `verify` on every push to `dev` and `main`
and on pull requests into `dev` and `main`; it can also be started by hand. It reads the `contracts` artifact with
the workflow's own `GITHUB_TOKEN` (`packages: read`).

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
`values-tenant-premium.yaml` goes on top of either for the premium tenant's own copy (below).

| Resource | Content |
| --- | --- |
| Deployment | the service, with startup, liveness and readiness probes on `/auction/q/health/*`; replicas spread over nodes |
| Service | `ClusterIP` on port 8080; with release name `auction-service` it is reachable in its namespace as `auction-service` |
| ConfigMap | runtime configuration as environment variables (tenants, JDBC URL, user, NATS URL, catalog-service gRPC host and port, log levels, JVM heap share) |
| ConfigMap `-rules` | the rules file (`rules` in the values), mounted as a directory: changes without a restart ([Configuration](#configuration)) |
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

**Premium tenant.** The tenant `premium` gets its own copy of the service in the namespace `tenant-premium`, with
its own database there (silo), while the other tenants share the copy in `rso` (pool). The same chart, with
[`values-tenant-premium.yaml`](helm/auction-service/values-tenant-premium.yaml) on top: only the tenant `premium`, one
replica, Keycloak by its full name in `rso`. The namespace itself (quota, limits, network policy) and the gateway
route come from the [`platform`](https://github.com/rso-auctions/platform#premium-tenant) repository:

```shell
helm upgrade --install auction-service helm/auction-service -f helm/auction-service/values-dev.yaml \
  -f helm/auction-service/values-tenant-premium.yaml --kube-context kind-rso -n tenant-premium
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
6. does the same for the premium tenant's copy in the namespace `tenant-premium` (with `values-tenant-premium.yaml`
   on top), if that namespace has its `auction-db` Secret; otherwise it skips it with a notice.

Deployments never run in parallel: a newer run on `main` waits for the running one instead of cancelling it. If
several runs wait, only the newest is kept, so the latest commit wins.

| Setting | Where |
| --- | --- |
| `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` | organization variables (not secrets: they are identifiers) |
| resource group, cluster, namespace | `env` at the top of `ci.yml` |
| trust between GitHub and Azure | federated credential `auction-service-prod` on `github-deployer`, subject `repo:rso-auctions@346349661/auction-service@1455814303:environment:prod` (GitHub's ID-based form: organization and repository with their numeric ids) |

## Configuration

Where a value comes from, later sources overriding earlier ones:

| Source | Where | Takes effect |
| --- | --- | --- |
| `application.properties` | in the image (`src/main/resources`) | new build |
| profile (`%dev.`, `%test.`) | the same file, only in `quarkus:dev` and in tests | new build |
| environment variables (Quarkus naming: `quarkus.http.port` → `QUARKUS_HTTP_PORT`) | in the cluster the main ConfigMap (`envFrom`) and the Secret of the database password, set by Helm | restart; the pod template carries a checksum of the ConfigMap, so `helm upgrade` rolls the pods |
| rules file (`rso.rules.path`) | in the cluster the ConfigMap `auction-service-rules`, mounted as a directory | **without a restart**, within about 1–1.5 minutes (below) |

Build-time properties are fixed when the image is built; changing them needs a new build.

**Rules that change while the service runs.** Some decisions should be changeable by an operator at once and per
tenant: how long auctions may last, whether sellers may schedule auctions at all (a feature flag, e.g. to pause a
tenant), the bid increment table, the soft close, and how much the application logs. They are in a YAML file that
[`RulesRegistry`](src/main/java/si/fri/rso/auctions/auction/rules/RulesRegistry.java) reads at startup and then
every `rso.rules.refresh` (10 s):

```yaml
logLevel: DEBUG              # level of si.fri.rso: ERROR, WARN, INFO or DEBUG
defaults:                    # every tenant
  maxDuration: 14d
  softClose: 2m              # a bid in the last 2 minutes moves the end to 2 minutes after it; 0s: off
  bidIncrements: [{from: 0, step: 1}, {from: 100, step: 5}, {from: 1000, step: 10}]
tenants:
  tech:                      # only this tenant, on top of defaults
    maxDuration: 7d
    scheduling: false        # no new auctions for now: 409 SCHEDULING_DISABLED
```

- Every key is optional; what is missing keeps the value of `application.properties` (`rso.auctions.*`).
- `logLevel` sets the category `si.fri.rso`; a sub-category with a level of its own in the configuration keeps it.
- Paused scheduling answers `409 SCHEDULING_DISABLED`, not 503: it is a deliberate state of the tenant, not a
  failure, so clients and gateways should not retry it and alerts should not count it as an outage.
- A changed file is loaded as a whole and logged (`Rules <version> loaded`, the version is the start of its
  SHA-256). A file that cannot be parsed, has an unknown, repeated or empty key or an unknown tenant, or makes no sense (a minimum longer than
  the maximum, increments out of order) is refused and logged, and the last good rules stay in force; a service
  never stops because of a bad edit, at startup neither. A file with only comments, or no file, means no overrides.
- `GET /auction/api/v1/rules` (public, per tenant) shows the rules in force with their version, so a client or an
  operator can see when a change has arrived.
- In the cluster the file is `rules` in [`values.yaml`](helm/auction-service/values.yaml), rendered into the
  ConfigMap `auction-service-rules` and mounted as a directory: kubelet then replaces the file in the running pod
  (it would not with a `subPath` mount), within about a minute; with the 10 s poll about 1–1.5 minutes. That ConfigMap is not part of the pod's checksum,
  so `helm upgrade` with new `rules`, or `kubectl edit configmap auction-service-rules`, changes the rules
  without a rollout. The service polls the file instead of watching it, because Kubernetes swaps a symlink, which
  file watchers often miss.
- In Docker Compose the file is `compose/auction-rules/rules.yaml` in the platform repository.

| Property | Purpose | Default | Changeable at |
| --- | --- | --- | --- |
| `quarkus.http.port` | HTTP port | `8080` (`8082` in dev mode) | runtime |
| `quarkus.datasource.jdbc.url` | PostgreSQL JDBC URL | none (Dev Services in dev/test) | runtime |
| `quarkus.datasource.username` | Database user | none (Dev Services in dev/test) | runtime |
| `quarkus.datasource.password` | Database password, from a Kubernetes Secret in the cluster | none (Dev Services in dev/test) | runtime |
| `rso.tenants.ids` | Comma-separated tenant ids (`[a-z]([a-z0-9_]{0,29}[a-z0-9])?`: lower-case letters, digits and `_`, not at the end), env `RSO_TENANTS_IDS` | none in prod, startup fails without it (`avto,tech` in dev/test) | runtime |
| `quarkus.stork.catalog-service.service-discovery.hostname` | Fully qualified DNS name of the catalog pods (headless Service) | `catalog-service-headless.rso.svc.cluster.local` | runtime |
| `quarkus.stork.catalog-service.service-discovery.port` | gRPC port of the catalog pods | `9000` | runtime |
| `rso.catalog.grpc.deadline` | Deadline of one catalog call attempt | `1s` (`300ms` in tests) | runtime |
| `quarkus.oidc.auth-server-url` | Keycloak realm URL, env `QUARKUS_OIDC_AUTH_SERVER_URL` | none in prod (`http://localhost:8180/auth/realms/rso-auctions` in dev) | runtime |
| `quarkus.oidc.token.issuer` | Expected token issuer when it differs from Keycloak's own announcement | as announced by Keycloak | runtime |
| `rso.auctions.currency` | Currency of all prices | `EUR` | runtime |
| `rso.auctions.min-duration`, `rso.auctions.max-duration` | Shortest and longest auction | `1h`, `14d` | runtime; per tenant in the rules file, without a restart |
| `rso.auctions.max-start-delay` | How far ahead an auction may start | `30d` | runtime; per tenant in the rules file, without a restart |
| `rso.auctions.soft-close` | A bid this close to the end moves the end to this long after the bid; `0s` turns it off | `2m` | runtime; per tenant in the rules file (`softClose`), without a restart |
| `rso.auctions.scheduling-enabled` | Feature flag: sellers may schedule auctions | `true` | runtime; per tenant in the rules file (`scheduling`), without a restart |
| `rso.auctions.bid-increments` | Bid increment table, `from:step` in ascending order | `0:1,100:5,1000:10,10000:50` | runtime; in the rules file, without a restart |
| `rso.auctions.bid-attempts` | How often a bid is tried again when another one on the same auction was written first | `5` | runtime |
| `rso.auctions.lifecycle-interval` | How often `AuctionLifecycle` looks for auctions to start or end | `1s` | runtime |
| `rso.live.refresh-interval` | How often watched auctions are read again in case an event was missed | `10s` | runtime |
| `rso.live.heartbeat` | How often an open stream gets a comment that keeps it alive | `15s` | runtime |
| `rso.rules.path` | The rules file | none (only the values here); `/deployments/config/rules/rules.yaml` in the cluster and Compose | runtime |
| `rso.rules.refresh` | How often the rules file is checked | `10s` | runtime |
| `quarkus.log.category."si.fri.rso".level` | Log level of the application's own code | `INFO` (`DEBUG` in values-dev) | runtime; `logLevel` in the rules file, without a restart |
| `quarkus.hibernate-orm.multitenant` | Multitenancy strategy | `SCHEMA` | build time |
| `rso.nats.url` | NATS server, env `RSO_NATS_URL` | `nats://localhost:4222` (`nats://nats:4222` in the cluster, the full name `nats.rso.svc.cluster.local` from the premium namespace) | runtime |
| `rso.events.snapshot-interval` | Events after which an auction's state is saved ([Data model](#data-model)) | `50` | runtime |
| `rso.events.replay-batch` | Events held in memory at a time while read models are rebuilt | `500` | runtime |
| `rso.events.relay-interval` | How often EventRelay looks for unpublished events | `1s` | runtime |
| `rso.events.batch-size` | Events per transaction of the relay (20 × 2 s publish timeout stays inside the 60 s transaction timeout) | `20` | runtime |
| `quarkus.http.root-path` | Path prefix of all endpoints, used by the gateway | `/auction` | build time |
| `quarkus.datasource.db-kind` | Database type | `postgresql` | build time |

## Project structure

```
src/main/java/si/fri/rso/auctions/auction
├── api            REST resources and SSE (inbound adapters), OpenAPI specs in api/specs
├── clients        Clients of other services (outbound adapters): clients/catalog, gRPC
├── lifecycle      Starts and ends auctions on time
├── metrics        The service's own Prometheus metrics
├── logging        Tenant and request id for every log line
├── lib/dto        API data transfer objects
├── domain         The auction and its bidding rules (aggregate), without any framework
├── events         Auction events (what is stored in auction_events)
├── exceptions     Domain exceptions; exceptions/mappers turns them into error responses
├── security       Roles, the signed-in user, the tenant-claim check
├── service        Business logic (interfaces + impl): commands and queries
├── persistence    Event log, open auctions, read models: entities and repositories
├── projections    Events → read models
├── live           Live prices: watched auctions, events from NATS
├── mappers        Entity ↔ DTO mapping
├── messaging      NATS JetStream: the stream AUCTIONS and the outbox relay
├── rules          Auction rules, feature flags and log level from the rules file, reloaded without a restart
└── tenancy        Tenant resolution, schema per tenant, migrations per tenant
src/main/resources  Configuration; Liquibase migrations in db/changelog
src/main/docker     Dockerfile
src/test            Tests
```

## Branching strategy

- `main`: production; every merge deploys to the AKS cluster (when it is running, see above).
- `dev`: day-to-day development; merged into `main` at milestones.
