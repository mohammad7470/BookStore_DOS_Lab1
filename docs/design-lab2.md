# Design Document - Part 2 (Lab 2): Replication, Caching and Consistency

**Project:** Bazar.com - Distributed Bookstore  
**Course:** Distributed and Operating Systems Lab 2  
**University:** An-Najah National University

## 1. Goals

Lab 2 re-architects Bazar.com to handle a higher workload. The catalog has three
new books (ids 5, 6, 7). The Frontend gets an in-memory cache and a load
balancer, and the Catalog and Order services are replicated (two replicas each,
every replica with its own SQLite file). The replicas must stay in sync, and the
cache must never return data that a completed write has changed (strong
consistency). Everything still uses REST over HTTP and Docker Compose.

## 2. Architecture

```text
Client -> Frontend (8080): in-memory cache + round-robin
            |-- reads ------> Catalog 1 (primary, 8081) / Catalog 2 (backup, 8083)
            |-- purchases --> Order 1 (primary, 8082)   / Order 2 (backup, 8084)
Order 1 -> Catalog 1 (check book, update stock)
Catalog 1 <-> Catalog 2, Order 1 <-> Order 2   (primary-backup sync)
Catalog 1 -> Frontend  DELETE /internal/cache/:id   (invalidate)
```

Each replica is the same Docker image as the original service. Its role and the
addresses of the other components come from environment variables
(`REPLICA_ID`, `PRIMARY_URL`, `BACKUP_URL`, `CATALOG_URLS`, `ORDER_URLS`,
`FRONTEND_URL`, `CACHE_ENABLED`), so no address is hard-coded.

## 3. Replication: Primary-Backup (Remote-Write)

The protocol follows the remote-write primary-backup protocol from the
"Replication and Consistency" lecture.

- **Reads** (`info`, `search`) are served locally by any replica.
- **Writes** are coordinated by the primary. A backup that receives a client
  write (catalog stock/price update, or an order purchase) forwards it to the
  primary and returns the primary's answer.
- The **catalog primary** applies the write, reads the final state of the book
  (quantity, price) and sends it to the backup with
  `PUT /internal/replicate/:id?quantity=&price=`. Sending the final values (not
  the change) makes the message safe to repeat.
- The **order primary** performs the purchase as in Lab 1 (check, decrease stock
  on the catalog primary, save the order) and sends the saved order record,
  with its id, to the backup with `PUT /internal/replicate/:orderId`. Both
  order databases therefore hold the same orders with the same ids.
- The primary **waits for the backup's confirmation** before answering. Writes
  on the catalog primary run one at a time (a fair lock), so the backup applies
  them in the same order: both replicas see the same sequence of writes
  (sequential consistency).

**Failure policy.** If the backup does not confirm, the primary undoes its
write (catalog: restores the old quantity and price; order: deletes the order
and asks the catalog to restore the stock) and answers `503`. If the primary is
down, a backup answers `503` to writes but still serves reads. This chooses
consistency over availability for writes (CAP): a write is either on both
replicas or on none.

## 4. Load Balancing

The Frontend keeps two replica lists (`CATALOG_URLS`, `ORDER_URLS`) and uses
per-request **round-robin** with an atomic counter: request 1 to replica 1,
request 2 to replica 2, and so on. Reads go to the catalog replicas; purchases
go to the order replicas (a purchase that reaches the order backup is
forwarded to the primary). Round-robin was chosen because it is simple and the
replicas are identical. There is no failover.

## 5. Cache

The cache is integrated into the Frontend process (`BookCache`), so it is used
through function calls. It stores the catalog's answer to `GET /info/:id`
(id, title, topic, quantity, price) per book id. On a request the Frontend
checks the cache first; on a miss it asks a catalog replica and stores the
answer. Only read requests use the cache; purchases and updates always go to
the backend. `CACHE_ENABLED=false` turns the cache off (for the measurements).
The response header `X-Cache: HIT|MISS` shows where an answer came from.

## 6. Cache Consistency: Server-Push Invalidation

- The **catalog primary** sends `DELETE /internal/cache/:id` to the Frontend
  **before** it writes a book (stock change from a purchase, restock, or price
  update) and waits for the answer. The Frontend removes the book from the
  cache.
- **Race.** A read that missed the cache can be on its way to a replica while a
  write happens; it may come back with the old value after the invalidation and
  put it back into the cache. Two measures prevent this:
  1. Every cache entry has a **version number** that grows on each
     invalidation. A read remembers the version before asking the catalog and
     stores its answer only if the version is unchanged.
  2. The primary sends a **second invalidation after both replicas are
     written** (still holding the write lock). A read that reached the backup
     before the backup was updated is either removed by this second
     invalidation or rejected by the version check.
- If the Frontend cannot be reached, the write goes on: the cache lives inside
  the Frontend process, so a Frontend that is down has no cache.
- `INVALIDATE_ENABLED=false` switches invalidations off; it is used only to
  measure their cost.

## 7. Measurements

`tests/measure-lab2.ps1` measures from the client machine (50 repetitions per
measurement). The results, the table, the graphs and a short explanation are in
[performance-lab2.md](performance-lab2.md). In short: the cache made `info`
about 7 times faster (10.72 ms to 1.47 ms), invalidation adds about 4.4 ms to a
write, and the first read after an invalidation (a miss, 9.11 ms) is about as
slow as a read without the cache.

## 8. Lab 2 Trade-offs and Limitations

- **Consistency vs availability:** writes need both replicas; one failed
  replica blocks writes (reads continue).
- **Latency of writes:** each write waits for the backup and for two
  invalidation calls.
- **No leader election and no failover:** a failed primary stops writes; the
  load balancer does not skip a replica that is down.
- **Lost confirmation:** if the backup writes but its reply is lost, the
  primary undoes its own write and the replicas can differ (same lost-reply
  problem as in Lab 1).
- **Frontend unreachable during a write:** the write is not blocked, so a short
  network problem could leave a stale cache entry.
- **No cache size limit / LRU** (optional in the lab).
- **New replica:** an empty replica does not copy the other replica's data by
  itself; its database file must be copied before the first start.
- All replicas run on one host, so they do not protect against a host failure.

## 9. Possible Improvements and Extensions

- **Leader election.** When the primary is down, the backup could become the
  new primary using the Bully algorithm from the course: replicas send
  heartbeats; if the backup sees no heartbeat from the primary for a few
  seconds it starts an election, takes over writes, and the others update their
  `PRIMARY_URL`. The old primary would rejoin as a backup and copy the data
  first.
- **Failover in the load balancer.** If a request to a replica fails with a
  connection error, the Frontend could retry the same read on the next replica
  and skip a failed replica for a short time.
- **More replicas / quorum.** With more than two replicas, writes could wait
  only for a majority (N_W) and reads could ask N_R replicas with
  N_R + N_W > N, so one failed replica would not block writes.
- **Cache size limit with LRU.** Keep the entries in a `LinkedHashMap` in
  access order and remove the oldest entry when a limit is reached.
- **Recovery of a new replica.** On start-up, a new or empty replica could ask
  the primary for all its rows (a new internal endpoint) before it accepts
  requests, instead of copying the database file by hand.
- **Lost confirmations.** Give each write a request id; the backup remembers
  the ids it applied, so the primary can safely re-send instead of undoing.

## 10. How to Run

```powershell
# Folders for the four databases (once)
New-Item -ItemType Directory -Force data\catalog, data\catalog2, data\order, data\order2

# Build and start the five containers
docker compose up --build -d
docker compose ps

# Client requests (examples)
curl.exe http://localhost:8080/search/distributed%20systems
curl.exe -i http://localhost:8080/info/1        # X-Cache: MISS, then HIT
curl.exe -X POST http://localhost:8080/purchase/1

# Demo client: writes docs\output-lab2.txt and docs\logs-lab2.txt
powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\demo-lab2.ps1

# Measurements: writes docs\measurements-lab2.csv and .txt
powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\measure-lab2.ps1

# Stop
docker compose down
```

Ports: frontend 8080, catalog primary 8081, catalog backup 8083, order primary
8082, order backup 8084. A new replica starts from the seed data only; if the
other replica already has changes, copy its database file before the first
start (for example `Copy-Item data\catalog\catalog.db data\catalog2\catalog.db`
while the containers are stopped).
