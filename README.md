# Bazar.com — Distributed Bookstore

**Distributed and Operating Systems — Lab 1 and Lab 2**

> **Lab 2 (Replication, Caching and Consistency)** is described in the section
> [Lab 2](#lab-2--replication-caching-and-consistency) right below. The Lab 1
> documentation follows it and still applies: Lab 2 extends the same code.

## Lab 2 — Replication, Caching and Consistency

### What is new in Lab 2

- **Three new books** (ids 5, 6, 7): *How to finish Project 3 on time*, *Why theory classes are so hard.*, *Spring in the Pioneer Valley*.
- **Replication:** two replicas of the Catalog and two replicas of the Order service, each with its own SQLite database, kept in sync with a **primary-backup (remote-write)** protocol.
- **Load balancing:** the Frontend sends each request to the next replica (**round-robin**).
- **In-memory cache** inside the Frontend for book lookups (`GET /info/:id`).
- **Cache consistency:** the primary Catalog sends an **invalidate request** to the Frontend **before** every write (server push).

All components still talk to each other with REST over HTTP and run in Docker containers.

### Architecture

```text
                          Client
                            |
                            v
               Frontend (port 8080): cache + round-robin
                 |                               |
        +--------+--------+             +--------+--------+
        v                 v             v                 v
   Catalog 1  <---->  Catalog 2     Order 1  <---->   Order 2
   primary 8081      backup 8083    primary 8082     backup 8084
        |                 |             |                 |
   data/catalog     data/catalog2   data/order       data/order2

   Catalog 1 --(DELETE /internal/cache/:id)--> Frontend   (invalidate)
   Order 1 / Order 2 --> Catalog 1                         (stock updates)
```

### How to run

```powershell
# 1. Folders for the four databases (once)
New-Item -ItemType Directory -Force data\catalog, data\catalog2, data\order, data\order2

# 2. Build and start the 5 containers
docker compose up --build -d
docker compose ps

# 3. Demo client (writes docs\output-lab2.txt and docs\logs-lab2.txt)
powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\demo-lab2.ps1

# 4. Measurements (writes docs\measurements-lab2.csv and .txt)
powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\measure-lab2.ps1

# 5. Stop
docker compose down
```

Note: a new replica starts from the seed data only. If the other replica of the
same service already has changes, copy its database file before the first start
(for example `Copy-Item data\catalog\catalog.db data\catalog2\catalog.db` while
the containers are stopped).

### Services and ports

| Service   | Host port | Role                        | Database folder |
| --------- | --------- | --------------------------- | --------------- |
| frontend  | 8080      | cache + load balancer       | (none)          |
| catalog   | 8081      | catalog primary             | data/catalog    |
| catalog2  | 8083      | catalog backup              | data/catalog2   |
| order     | 8082      | order primary               | data/order      |
| order2    | 8084      | order backup                | data/order2     |

### Environment variables (compose.yaml)

| Variable | Set on | Meaning |
| --- | --- | --- |
| `REPLICA_ID` | catalog and order replicas | Replica number in the log tag, e.g. `[Catalog-2]` |
| `BACKUP_URL` | catalog, order (primaries) | Where the primary sends every write and waits for confirmation |
| `PRIMARY_URL` | catalog2, order2 (backups) | Where the backup forwards client writes |
| `CATALOG_URL` | order, order2 | Address of the primary catalog |
| `CATALOG_URLS`, `ORDER_URLS` | frontend | Comma-separated replica lists for round-robin |
| `CACHE_ENABLED` | frontend | `true` (default) / `false`: turns the cache on or off |
| `FRONTEND_URL` | catalog (primary) | Where invalidate requests are sent |
| `INVALIDATE_ENABLED` | catalog (primary) | `true` (default); `false` only to measure the cost of invalidation |

`CACHE_ENABLED` and `INVALIDATE_ENABLED` can be changed from the shell, e.g.
`$env:CACHE_ENABLED="false"; docker compose up -d frontend`. The measurement
script does this by itself.

### New REST endpoints (internal, between components)

| Service | Method | Endpoint | Purpose |
| --- | --- | --- | --- |
| Catalog | PUT | `/internal/replicate/:id?quantity=&price=` | Primary sends the final state of a book to the backup |
| Order | PUT | `/internal/replicate/:orderId` (JSON body) | Primary sends a saved order to the backup |
| Frontend | DELETE | `/internal/cache/:id` | Primary catalog removes a book from the cache |

The client endpoints are the same as in Lab 1. `GET /info/:id` on the Frontend
also returns the header `X-Cache: HIT` or `X-Cache: MISS`.

### Design summary and trade-offs

- **Primary-backup replication.** Reads are served locally by any replica. Writes go to the primary (a backup forwards them), which writes locally, sends the final state to the backup and waits for its confirmation. Writes on the primary run one at a time (a lock), so both replicas apply them in the same order. *Gain:* both databases always hold the same data. *Cost:* every write waits for a second replica.
- **Failure policy.** If the backup does not confirm, the primary undoes its write and answers `503`. If the primary is down, writes answer `503` but reads still work. *Gain:* strong consistency. *Cost:* writes are not available while a replica is down.
- **Round-robin load balancing** in the Frontend. *Gain:* simple, equal load. *Cost:* no failover; a request sent to a replica that is down fails.
- **Cache inside the Frontend process** (function calls, no extra service). Only book lookups are cached; purchases and updates always go to the backend.
- **Server-push invalidation.** The primary catalog calls `DELETE /internal/cache/:id` on the Frontend **before** writing a book, and once more **after** both replicas are written. Each cache entry has a version number that grows on every invalidation; a read that missed the cache stores its answer only if no invalidation happened while it was waiting for the catalog. Together this prevents an old value from being put back into the cache during a write. *Cost:* two extra REST calls per write.

### Known limitations

- No leader election: if a primary fails, writes stop until it is restarted.
- No failover in the load balancer.
- A lost confirmation from the backup (the backup wrote, but the reply was lost) can leave the two replicas different (the same lost-reply problem as in Lab 1).
- If the Frontend cannot be reached, the catalog writes anyway (a Frontend that is down has no cache); a short network problem could therefore leave a stale entry.
- The cache has no size limit and no replacement policy (optional in the lab).
- A new or empty replica does not copy the data of the other replica by itself.
- All containers run on one machine.

### Lab 2 files

- `frontend/.../BookCache.java`, `frontend/.../RoundRobin.java`: cache and load balancing.
- `catalog/.../Replicator.java`, `catalog/.../CacheInvalidator.java`: catalog replication and invalidation.
- `order/.../Replicator.java`: order replication.
- `tests/demo-lab2.ps1`, `tests/measure-lab2.ps1`: demo client and measurements.
- [`docs/design-lab2.md`](docs/design-lab2.md): design document of Lab 2 (design, trade-offs, improvements, how to run).
- [`docs/performance-lab2.md`](docs/performance-lab2.md): measurement results with table, graphs and explanation.
- `docs/output-lab2.txt`, `docs/logs-lab2.txt`, `docs/measurements-lab2.csv`: outputs and raw results.

---

# Lab 1 documentation

## 1. Project Overview

Bazar.com is a distributed online bookstore developed as part of the Distributed and Operating Systems laboratory at An-Najah National University.

The system manages four books and provides three main client operations:

- **Search:** Find books by topic.
- **Info:** Retrieve details about a specific book.
- **Purchase:** Buy a book and update its available stock.

The main objective is to explore microservices, HTTP communication, concurrency, persistent storage, fault handling, and containerized deployment.

The application consists of three independent Java microservices that communicate through HTTP REST APIs.

All three services have been implemented, integrated, and deployed in separate Linux Docker containers using Docker Compose.

The system has also been tested for basic functionality, persistent storage, concurrent purchases, service failures, and simulated order database failures.

## 2. System Architecture

The application follows a two-tier microservices architecture consisting of a client-facing Frontend Service and two backend services.

```text
                    Client
                       |
                       v
               Frontend Service
                   Port 8080
                       |
                +------+------+
                |             |
                v             v
        Catalog Service   Order Service
           Port 8081        Port 8082
                ^             |
                |             |
                +-------------+
```

The Frontend Service acts as the entry point for client requests, while Catalog and Order operate as independent backend services.

The Order Service communicates directly with the Catalog Service when processing purchases.

Each service runs inside its own Linux Docker container and communicates with other services through a shared Docker network.

### Frontend Service

- Acts as the main entry point for client requests.
- Routes search and information requests to Catalog.
- Forwards purchase requests to Order.
- Returns backend HTTP responses to clients.
- Uses configurable backend service addresses.
- Does not access databases directly.
- **Status:** Implemented, containerized, and tested.

### Catalog Service

- Maintains book information, prices, topics, and stock quantities.
- Supports querying and updating catalog entries.
- Uses conditional SQL updates to prevent negative stock quantities.
- Stores catalog data persistently using SQLite.
- Exposes REST endpoints for book queries and inventory updates.
- **Status:** Implemented, containerized, and tested.

### Order Service

- Processes book purchase requests.
- Communicates with Catalog through HTTP.
- Checks book availability and requests stock reduction.
- Saves successful purchases to its own SQLite database.
- Implements a compensation mechanism for order database write failures.
- Uses configurable service addresses and database paths.
- **Status:** Implemented, containerized, and tested.

## 3. Technology Stack

| Technology      | Purpose                                       |
| --------------- | --------------------------------------------- |
| Java 21         | Main implementation language                  |
| Spark Java      | Lightweight HTTP framework                    |
| Apache Maven    | Dependency management and project builds      |
| Java HttpClient | HTTP communication between services           |
| REST API        | Service communication interfaces              |
| Gson / JSON     | JSON processing and data exchange             |
| SQLite / JDBC   | Persistent database storage                   |
| Docker          | Running services in isolated Linux containers |
| Docker Compose  | Multi-container deployment and networking     |
| PowerShell      | API, concurrency, and failure testing         |
| Git & GitHub    | Version control and collaboration             |

## 4. Design Decisions

**Independent Maven Projects**

Each microservice has its own source code, dependencies, build configuration, and Dockerfile.

This provides separation of concerns and allows services to be built and deployed independently.

**Lightweight Web Framework**

Spark Java was selected to implement simple REST endpoints without requiring a full-featured web application framework.

**REST Communication**

Services communicate using HTTP requests and JSON responses instead of directly accessing each other's classes or databases.

**Service-Owned Data**

Catalog owns inventory data, while Order owns purchase records.

Each backend service maintains a separate SQLite database.

The Frontend Service does not maintain a database.

**Layered Code Organization**

HTTP routing, business logic, database operations, and inter-service communication are separated into dedicated Java classes.

This improves maintainability and simplifies testing.

**Frontend Request Forwarding**

Frontend receives client requests and forwards them to the appropriate backend service.

It does not directly implement inventory updates or purchase processing.

**Configurable Service Addresses**

Service addresses are configured using environment variables.

This allows the same Java code to run locally on Windows and inside Docker without modifying hardcoded network addresses.

For example, Order connects to Catalog through:

`http://catalog:8081`

when running under Docker Compose.

**Containerized Deployment**

Each service is built using a multi-stage Dockerfile.

The first stage uses Maven and Java 21 to build the application and collect its dependencies.

The second stage uses a Java runtime image to execute the compiled application.

Docker Compose manages the three containers, their environment variables, networking, and persistent database mounts.

**Persistent Storage**

SQLite database files are stored outside the containers using Docker bind mounts.

This preserves inventory and order records when containers are stopped, removed, or recreated.

**Concurrency Control**

Catalog uses a conditional SQL update to prevent stock quantities from becoming negative during concurrent purchase requests.

**Compensating Transaction**

If Catalog successfully decreases stock but Order encounters a SQL exception while saving the purchase, Order attempts to restore the deducted stock.

This improves failure handling but does not guarantee complete distributed transaction atomicity.

## 5. REST API Operations

### Frontend Service — Port 8080

The Frontend Service exposes the three client-facing operations.

| Method | Endpoint         | Description                           |
| ------ | ---------------- | ------------------------------------- |
| GET    | `/info/:id`      | Retrieve book details through Catalog |
| GET    | `/search/:topic` | Search for books through Catalog      |
| POST   | `/purchase/:id`  | Forward purchase requests to Order    |

### Catalog Service — Port 8081

| Method | Endpoint                         | Description           |
| ------ | -------------------------------- | --------------------- |
| GET    | `/info/:id`                      | Retrieve book details |
| GET    | `/search/:topic`                 | Search by topic       |
| PUT    | `/update/price/:id?price=value`  | Update book price     |
| PUT    | `/update/stock/:id?change=value` | Modify stock quantity |

### Order Service — Port 8082

| Method | Endpoint        | Description             |
| ------ | --------------- | ----------------------- |
| POST   | `/purchase/:id` | Process a book purchase |

### Purchase Workflow

The purchase operation follows these steps:

1. The client sends a purchase request to Frontend.
2. Frontend forwards the request to Order.
3. Order requests book information from Catalog.
4. Order checks whether the book exists and has available stock.
5. Order requests an atomic stock reduction from Catalog.
6. If the stock reduction succeeds, Order saves the purchase in SQLite.
7. Order returns the purchase result through Frontend.

If saving the order fails with a SQL exception after a successful stock reduction, Order attempts to restore the deducted quantity through Catalog.

HTTP status codes indicate successful operations, invalid requests, unavailable resources, insufficient stock, and service failures.

## 6. Repository Structure

```text
BookStore_DOS_Lab1/
├── catalog/                      Catalog service (2 replicas: catalog, catalog2)
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/                      App, CatalogRepository, Replicator, CacheInvalidator, ...
│
├── order/                        Order service (2 replicas: order, order2)
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/                      App, OrderService, Replicator, ...
│
├── frontend/                     Frontend (cache + round-robin)
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/                      App, BookCache, RoundRobin, CatalogClient, OrderClient
│
├── data/                         SQLite files (not in Git)
│   ├── catalog/   catalog2/
│   └── order/     order2/
│
├── tests/
│   ├── concurrency-test.ps1
│   ├── failure-test.ps1
│   ├── demo-lab1.ps1
│   ├── demo-lab2.ps1
│   └── measure-lab2.ps1
│
├── docs/
│   ├── design.md                 design document (Lab 1)
│   ├── design-lab2.md            design document (Lab 2)
│   ├── performance-lab2.md       measurement results, table and graphs
│   ├── img/                      graphs
│   ├── output-lab1.txt, logs-lab1.txt
│   ├── output-lab2.txt, logs-lab2.txt
│   └── measurements-lab2.csv, measurements-lab2.txt
│
├── DOS_Project_P1_Project.pdf    report, part 1
├── DOS_Project_P2_Project.pdf    report, part 2
├── compose.yaml
├── .gitignore
└── README.md
```

**Note:** The `data/` directory contains local SQLite database files and is excluded from Git.

Database files and Maven build outputs are not committed to the repository.

The Dockerfiles and `compose.yaml` contain the configuration required to build and deploy the application.

## 7. Development Roadmap

### Project Setup

- [x] Initialize GitHub repository.
- [x] Configure Java 21 and Apache Maven.
- [x] Create three independent Maven projects.
- [x] Select the system architecture and technologies.

### Catalog Service

- [x] Implement Book model.
- [x] Configure SQLite and create the books table.
- [x] Seed the initial four books.
- [x] Implement database queries and updates.
- [x] Implement REST endpoints using Spark Java.
- [x] Implement conditional stock updates.
- [x] Perform manual API testing.

### Order Service

- [x] Establish HTTP communication with Catalog.
- [x] Parse JSON responses.
- [x] Implement book availability checks.
- [x] Implement stock reduction requests.
- [x] Create a separate Order SQLite database.
- [x] Implement persistent order logging.
- [x] Implement the purchase REST endpoint.
- [x] Perform manual purchase testing.
- [x] Add a compensation mechanism for SQL failures during order recording.
- [x] Test compensation using simulated database failure.

### Frontend Service

- [x] Implement HTTP forwarding to Catalog.
- [x] Implement HTTP forwarding to Order.
- [x] Implement the Info endpoint.
- [x] Implement the Search endpoint.
- [x] Implement the Purchase endpoint.
- [x] Complete local integration testing.

### Docker Deployment

- [x] Create Dockerfiles for all three services.
- [x] Use multi-stage Docker builds.
- [x] Configure service URLs using environment variables.
- [x] Configure SQLite database paths for containers.
- [x] Create a shared Docker network.
- [x] Connect the services through container names.
- [x] Configure database bind mounts.
- [x] Create the Docker Compose configuration.
- [x] Deploy all three services in separate Linux containers.
- [x] Verify communication between containers.
- [x] Test the complete purchase workflow through Docker.

### Testing and Reliability

- [x] Test book information retrieval and searching.
- [x] Test price and inventory updates.
- [x] Test successful purchases and order logging.
- [x] Test end-to-end communication through Frontend.
- [x] Verify database persistence after container recreation.
- [x] Create a reusable PowerShell concurrency test.
- [x] Test concurrent purchase requests.
- [x] Create a reusable service failure test.
- [x] Test Catalog unavailability and recovery.
- [x] Implement basic compensation for failed order recording.
- [x] Test compensation using simulated SQL failure.

## 8. Current Status

**Current Phase: Core Implementation, Docker Deployment, and Functional Testing Completed**

All three microservices have been implemented and deployed successfully using Docker Compose.

The application runs in three independent Linux containers:

- Frontend on port `8080`.
- Catalog on port `8081`.
- Order on port `8082`.

The services communicate through a shared Docker network using service names rather than localhost addresses.

The Catalog and Order databases are stored persistently on the host machine through bind mounts.

The system supports client requests through Frontend, including book information retrieval, searching, and purchasing.

The purchase workflow has been tested across all three services.

Concurrency testing was performed to verify that competing purchase requests cannot reduce inventory below zero.

Service failure testing was performed by stopping Catalog and observing the resulting request failures, followed by restoring the service.

A compensation mechanism was also implemented and tested using a simulated SQL failure during order recording.

The core implementation and deployment are complete. Remaining work mainly involves final documentation review, repository updates, and submission preparation.

The system still has known limitations related to distributed transaction consistency, ambiguous network failures, and duplicate purchase requests.

## 9. Running and Testing

### Requirements

For Docker deployment:

- Docker Desktop or Docker Engine
- Docker Compose
- Internet access for downloading required images and Maven dependencies during the initial build

For local development without Docker:

- Java 21
- Apache Maven

For running the provided test scripts:

- Windows PowerShell
- Access to the running HTTP services

### Step 1 — Prepare Database Directories

From the project root, create the directories if they do not exist:

```powershell
New-Item -ItemType Directory -Force data\catalog
New-Item -ItemType Directory -Force data\order
```

SQLite database files are initialized automatically when the backend services start.

### Step 2 — Start the Application Using Docker Compose

Ensure Docker Desktop is running.

Open PowerShell in the project root and execute:

```powershell
docker compose up --build -d
```

Docker Compose builds the three service images, creates the required network, mounts the database directories, and starts all three containers.

### Step 3 — Verify Container Status

```powershell
docker compose ps
```

The three services should appear with a running status.

To inspect application logs:

```powershell
docker compose logs catalog
docker compose logs order
docker compose logs frontend
```

Container startup does not necessarily mean the HTTP service is immediately ready, so allow startup to complete before sending requests.

### Step 4 — Test Frontend Info

Retrieve information about book 1:

```powershell
curl.exe -i http://localhost:8080/info/1
```

Retrieve information about book 2:

```powershell
curl.exe -i http://localhost:8080/info/2
```

Test a nonexistent book:

```powershell
curl.exe -i http://localhost:8080/info/99
```

An unknown book should return a not-found response.

### Step 5 — Test Frontend Search

Search for distributed systems books:

```powershell
curl.exe -i "http://localhost:8080/search/distributed%20systems"
```

Search for undergraduate school books:

```powershell
curl.exe -i "http://localhost:8080/search/undergraduate%20school"
```

Search for an unknown topic:

```powershell
curl.exe -i "http://localhost:8080/search/databases"
```

An unknown topic should return an empty JSON array.

### Step 6 — Test Frontend Purchase

First, check the current book information:

```powershell
curl.exe http://localhost:8080/info/1
```

Then send a purchase request:

```powershell
curl.exe -i -X POST http://localhost:8080/purchase/1
```

If the book is available, the expected result is an HTTP `200 OK` response with a purchase confirmation message.

A successful purchase decreases the book stock by one and records the order in SQLite.

**Important:** Each successful POST request performs a real purchase in the test database and modifies persistent data.

### Step 7 — Verify Purchase Results

Check the stock again:

```powershell
curl.exe http://localhost:8080/info/1
```

Open the Order database located at:

`data/order/orders.db`

Using SQLite Viewer, execute:

```sql
SELECT * FROM orders;
```

A successful purchase should produce a new order record.

### Step 8 — Test Data Persistence

Stop and remove the Compose-managed containers:

```powershell
docker compose down
```

Start the application again:

```powershell
docker compose up -d
```

Check the inventory and order database records.

The previous data should remain unchanged because SQLite database files are stored outside the containers using bind mounts.

### Step 9 — Concurrency Testing

The project includes a reusable PowerShell script:

`tests/concurrency-test.ps1`

The script allows the user to configure:

- Book ID
- Number of purchase requests
- Initial stock quantity

For example, the script can send 10 concurrent purchase requests while only 3 copies are available.

The expected successful outcome, assuming all requests reach the services without unrelated errors, is:

| HTTP Status  | Expected Count |
| ------------ | -------------: |
| 200 OK       |              3 |
| 409 Conflict |              7 |

The remaining stock should be zero, and only three successful purchase records should be added.

Run the script from the project root:

```powershell
.\tests\concurrency-test.ps1
```

If PowerShell execution policy prevents the script from running, use:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\concurrency-test.ps1
```

**Note:** This script adjusts inventory and generates real purchase records in the test databases.

### Step 10 — Service Failure Testing

The project includes:

`tests/failure-test.ps1`

This script tests the behavior of the application when Catalog becomes unavailable.

It performs the following operations:

1. Checks normal service operation.
2. Stops the Catalog container.
3. Sends information and purchase requests through Frontend.
4. Observes the resulting HTTP failures.
5. Restarts Catalog.
6. Checks whether the application becomes available again.
7. Compares the inventory before and after the failed operation.

Run the script:

```powershell
.\tests\failure-test.ps1
```

The expected behavior is that dependent requests fail while Catalog is unavailable, and normal operation resumes after the service is restored.

**Lab 2 note:** with the replicas and the cache, `docker compose stop catalog` stops only the catalog primary. The info request in the script still succeeds, because the book was read in step 1 and is in the frontend cache (a read that misses the cache succeeds when round-robin picks `catalog2` and fails when it picks the stopped primary, since there is no failover). Purchases fail because every write needs the catalog primary.

### Step 11 — Compensation Testing

The Order Service includes an optional environment variable:

`SIMULATE_ORDER_DB_FAILURE`

When set to `"true"`, Order simulates a SQL exception during purchase recording, after Catalog has successfully reduced stock.

Order then attempts to restore the deducted quantity through Catalog.

To enable the test, configure the Order service in `compose.yaml`:

```yaml
environment:
  CATALOG_URL: http://catalog:8081
  ORDER_DB_URL: jdbc:sqlite:/data/orders.db
  SIMULATE_ORDER_DB_FAILURE: "true"
```

Recreate the Order service:

```powershell
docker compose up -d --build order
```

Then send a purchase request and inspect the response, inventory, and Order logs:

```powershell
curl.exe -i -X POST http://localhost:8080/purchase/1
```

```powershell
docker compose logs --tail 30 order
```

If compensation succeeds, the stock returns to its original value and no purchase record is saved for the simulated failure.

After testing, disable the simulation:

```yaml
SIMULATE_ORDER_DB_FAILURE: "false"
```

Or remove the environment variable entirely.

Apply the configuration:

```powershell
docker compose up -d order
```

The normal project configuration should always have failure simulation disabled.

### Step 12 — Stop the Application

To stop and remove the application containers and Compose network:

```powershell
docker compose down
```

The database files remain stored on the host machine.

To restart the existing application:

```powershell
docker compose up -d
```

To rebuild the application after source code changes:

```powershell
docker compose up --build -d
```

### Optional — Running Without Docker

Each service can also run locally using Maven.

Start Catalog first from its directory:

```powershell
mvn clean compile exec:java "-Dexec.mainClass=com.bookstore.App"
```

Then start Order from its directory using the same command.

Finally, start Frontend from its directory.

The local default ports are:

- Catalog: `8081`
- Order: `8082`
- Frontend: `8080`

The local applications use their default service URLs and SQLite paths when Docker environment variables are not provided.

Do not run the local Maven services and Docker containers on the same published ports simultaneously.

### Testing Notes and Known Limitations

- All three services have been tested locally and through Docker.
- SQLite data persists across container recreation when the same host directories are mounted.
- Conditional inventory updates prevent negative stock under competing purchase requests.
- The compensation mechanism attempts to restore inventory when order recording throws an SQL exception.
- Compensation can fail if Catalog is unavailable or another communication error occurs.
- The application does not implement a distributed atomic transaction across both databases.
- Duplicate client requests may produce duplicate purchases because idempotency keys are not implemented.
- A network timeout after an inventory update can leave the outcome uncertain.
- The failure simulation validates a specific recovery path, not every possible distributed failure.
- The application is intended as a laboratory implementation rather than a production-ready e-commerce system.

## 10. Documentation

See [System Design Document](docs/design.md) for detailed information about the architecture, service responsibilities, REST APIs, database design, Docker deployment, concurrency control, compensation mechanism, test scenarios, and known limitations.

For Lab 2, see the [Lab 2 Design Document](docs/design-lab2.md) and the [Lab 2 Performance Results](docs/performance-lab2.md).

The `tests/` directory contains reusable PowerShell scripts for concurrency and service failure testing, the demo clients of both labs, and the Lab 2 measurement script.
