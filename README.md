<p align="center">
  <img src="assets/graphics/hero-banner.svg" alt="Custom Multithreaded HTTP Web Server — Shashank Dimri" width="100%"/>
</p>

<p align="center">
  <a href="https://github.com/dimrishashank/Custom-Multithreaded-HTTP-Web-Server/actions/workflows/ci.yml"><img src="https://github.com/dimrishashank/Custom-Multithreaded-HTTP-Web-Server/actions/workflows/ci.yml/badge.svg" alt="CI Status"/></a>
  <a href="https://www.java.com/"><img src="https://img.shields.io/badge/Java-17%2B%20(Tested%20JDK%2023)-ED8B00?style=flat&logo=openjdk&logoColor=white" alt="Java 17+"/></a>
  <img src="https://img.shields.io/badge/Transport-Raw_TCP%2FIP_Sockets-0284C7?style=flat" alt="Raw TCP/IP Sockets"/>
  <img src="https://img.shields.io/badge/Protocol-HTTP%2F1.1_(RFC_9110%2F9112)-10B981?style=flat" alt="HTTP/1.1"/>
  <img src="https://img.shields.io/badge/Dependencies-Zero_External_Libraries-8B5CF6?style=flat" alt="Zero Dependencies"/>
  <a href="https://github.com/dimrishashank"><img src="https://img.shields.io/badge/GitHub-dimrishashank-181717?style=flat&logo=github" alt="GitHub"/></a>
</p>

---

<!-- measurement-notes-v2 -->
> **[Linux benchmark details and log checker](docs/linux-measurements.md)**
> The Linux info endpoint completed 10,000 requests at 21,567.81 requests/s in a short loopback test. The Windows result for this endpoint was 19,522.67 requests/s. ApacheBench reports HTTP request failures. Packet loss requires a separate measurement.
<!-- /measurement-notes-v2 -->

## 📌 Overview

**Custom Multithreaded HTTP Web Server** is a high-concurrency HTTP/1.1 web server engineered from scratch in **Core Java** (zero external frameworks or servlet containers) using `java.net.ServerSocket` over TCP.

Designed with clean systems-architecture boundaries, the project implements:
- **Bounded Thread-Pool Concurrency (`ThreadPoolExecutor`)** with pre-warmed workers, explicit TCP listen backlog (`1024`), `TCP_NODELAY`, and HTTP `503` backpressure guards—plus upgraded `SingleThreaded` and `ThreadPerRequest` architectural comparison baselines.
- **HTTP/1.1 Request Parsing** for `GET`, `POST`, `HEAD`, and `OPTIONS`—supporting persistent `Keep-Alive` framing, `Content-Length` and `Transfer-Encoding: chunked` payloads, `application/x-www-form-urlencoded` decoding, and request-smuggling rejection.
- **Dynamic Header Routing (`DynamicHeaderRouter`)** ranking route handlers by path specificity and HTTP header predicates (`Accept` content negotiation, `X-API-Version` versioning, `X-Route-Profile` validation, and automatic `405 Allow` generation).
- **Optimized Static File Delivery (`StaticFileCache`)** using lock-free concurrent reads, pre-compressed GZIP payloads, weak `ETag` conditional validation (`304 Not Modified`), and canonical path traversal protection (`403 Forbidden`).

---

## 🏗️ System Architecture

<p align="center">
  <img src="assets/graphics/architecture-diagram.svg" alt="Custom Multithreaded HTTP Web Server Architecture" width="100%"/>
</p>

### Core Architectural Layers

1. **TCP/IP Acceptor & Elastic Bounded Worker Pool (`com.shashank.httpserver.server`)**
   - `ThreadPoolHttpServer` decouples socket acceptance from request execution: the acceptor thread binds `ServerSocket` with `SO_REUSEADDR` and `backlog=1024`, accepts incoming sockets, and dispatches `SocketTask` items through a lock-free `ScalingThreadPoolExecutor` + `ScalingTaskQueue` (`256` pre-warmed core workers scaling up to `512` before queuing up to `2048` tasks).
   - If both the worker pool and bounded queue saturate, a custom `RejectedExecutionHandler` returns a clean HTTP `503 Service Unavailable` with `Retry-After: 1` instead of dropping connections silently.
   - `ConnectionHandler` configures `TCP_NODELAY` and `SO_TIMEOUT`, serving multiple sequential HTTP/1.1 requests over persistent `Keep-Alive` connections while shedding keep-alive gracefully under full-pool saturation.

2. **HTTP/1.1 Parser & Writer (`com.shashank.httpserver.http`)**
   - `HttpRequestParser` parses raw socket byte streams directly via `BufferedInputStream` (avoiding character-reader over-buffering across binary body boundaries).
   - Enforces HTTP/1.1 `Host` header validation, rejects ambiguous `Content-Length` + `Transfer-Encoding` combinations (`400 Bad Request`), enforces max header/body budgets (`431` / `413`), decodes `Transfer-Encoding: chunked`, and validates UTF-8 percent-encoded URLs.
   - `HttpResponseWriter` batches headers and small bodies into minimal socket writes and suppresses response bodies for `HEAD`, `204`, and `304` per RFC 9110.

3. **Dynamic Header Router (`com.shashank.httpserver.routing`)**
   - Evaluates registered routes using method, exact/parameterized path matching (`/api/items/{id}`), and `HeaderRule` predicate specificity scoring.
   - Automatically handles `OPTIONS` discovery and returns `405 Method Not Allowed` with accurate `Allow` headers when a path exists for another HTTP method.

4. **Static Asset Cache & Security (`com.shashank.httpserver.staticfiles`)**
   - `StaticFileHandler` canonicalizes filesystem paths via `Path.toRealPath()` to block directory traversal (`..` / encoded `%2e%2e` -> `403 Forbidden`).
   - `StaticFileCache` caches raw and pre-gzipped assets in a `ConcurrentHashMap` with modification-timestamp invalidation, serving `304 Not Modified` on matching `If-None-Match` ETags and exposing `X-Cache: HIT | MISS | BYPASS`.

5. **Concurrency Comparison Baselines (`com.shashank.httpserver.baselines`)**
   - `SingleThreadedHttpServer`: Sequential accept-and-handle loop illustrating head-of-line blocking under concurrency.
   - `ThreadPerRequestHttpServer`: Unbounded `new Thread(...)` per socket illustrating thread creation overhead vs. pooling.

---

## 🔌 Implemented Endpoints & Dynamic Header Rules

| Method | Path | Header Rule / Behavior | Response |
|---|---|---|---|
| `GET` | `/` | `Accept: application/json` or `X-Response-Format: json` | `200 OK` JSON service descriptor (`Vary: Accept, X-Response-Format`) |
| `GET` | `/` | Default browser (`text/html`) | Serves cached `public/index.html` dashboard |
| `GET` | `/api/health` | — | `200 OK` JSON server health, mode, uptime, active connections |
| `GET` | `/api/metrics` | — | `200 OK` JSON telemetry (connections, latency, cache hits/misses, pool stats) |
| `GET` | `/api/routes` | — | `200 OK` JSON dump of registered routes and header rules |
| `GET` | `/api/info` | Default (`v1`) vs `X-API-Version: 2` | `200 OK` dynamically routed `v1` or extended `v2` architecture payload |
| `POST` | `/api/echo` | `Content-Length` or `Transfer-Encoding: chunked` | `200 OK` JSON echo of query params, form params, and body |
| `POST` | `/api/submissions` | Default vs `X-Route-Profile: strict` (enforces JSON + non-empty body) | `201 Created` + `Location: /api/items/{id}` (or `415`/`400` in strict mode) |
| `GET` | `/api/items/{id}` | `Accept: text/html` vs `application/json` | `200 OK` HTML or JSON item view |
| `GET`/`HEAD` | `/*` | Static asset fallback (`If-None-Match`, `Accept-Encoding: gzip`) | `200 OK` / `304 Not Modified` / `403 Forbidden` / `404 Not Found` |

---

## 📊 Verification & Benchmark Results

The Windows tests and Java benchmarks were executed locally against the compiled server (`JDK 23.0.1`, Windows loopback `127.0.0.1`) using the zero-dependency suites in [`tests/`](tests/com/shashank/httpserver/HttpServerTestSuite.java) and [`benchmarks/`](benchmarks/com/shashank/httpserver/LoadBenchmark.java):

### 1. Automated Protocol & Concurrency Test Suite (`10/10` Passed)
- `testStaticDeliveryAndCache` — MIME types (`html`, `css`, `json`) and `X-Cache: MISS` -> `HIT`
- `testConditionalAndGzip` — Pre-compressed GZIP verification & `ETag` / `If-None-Match` `304`
- `testHeadAndOptions` — Header-only `HEAD` framing & `OPTIONS` `Allow` discovery
- `testDynamicHeaderRouting` — `Accept` negotiation and `X-API-Version: 2` route ranking
- `testPostAndSubmissions` — Query/form decoding, strict header rule (`415`), `201 Created`, parameterized `GET /api/items/{id}`
- `testChunkedTransferEncoding` — Raw socket `Transfer-Encoding: chunked` POST reassembly
- `testSecurityAndRfcValidation` — Traversal (`403`), missing `Host` (`400`), `HTTP/1.0`, `405`, `505`, smuggling (`400`), `413`
- `testPersistentKeepAliveReuse` — Multi-request HTTP/1.1 Keep-Alive connection reuse
- `testSimultaneousBurst260Connections` — 260 client tasks released together with 0 rejections
- `testBaselineModes` — `SingleThreadedHttpServer` and `ThreadPerRequestHttpServer` verification

### 2. Apache Benchmark (`ab 2.3`) Verification

Executed locally with `.\scripts\apache-benchmark.ps1` (`ApacheBench 2.3` on **Windows loopback `127.0.0.1`**) and continuously re-executed on **Linux (`ubuntu-latest`)** via [GitHub Actions CI](.github/workflows/ci.yml) (downloadable `linux-ab-results` artifact on every run):

| Apache Benchmark Scenario | Workload | Reported request failures | Throughput | Latency (`mean` / `p50` / `p95`) |
|---|---|---|---|---|
| **Static Cached `GET /index.html`** | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | `4,366.39 req/s` | `57.26 ms` / `55 ms` / `66 ms` |
| **Dynamic Header `GET /api/info`** (`X-API-Version: 2`) | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | **`19,522.67 req/s`** *(in-memory JSON, loopback)* | `12.81 ms` / `12 ms` / `14 ms` |
| **`POST /api/echo` (`application/json`)** | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | `19,134.03 req/s` | `13.07 ms` / `11 ms` / `14 ms` |
| **Static GZIP Cache (`--cache=false` vs `true`)** | `5,000` reqs, `c=100`, `Accept-Encoding: gzip` | **`0` failed** | `3,258.18` -> `3,969.00 req/s` | `30.69 ms` -> `25.20 ms` (**`-17.91%` mean**, **`-21.62%` p95**) |

#### Verified Linux (`ubuntu-latest`) Apache Benchmark Results ([`benchmarks/linux_ab_results.txt`](benchmarks/linux_ab_results.txt), Run [`52972864674`](https://github.com/dimrishashank/Custom-Multithreaded-HTTP-Web-Server/actions/runs/52972864674))

| Linux `ab 2.3` Scenario (`Linux 7.0`, OpenJDK 21, `127.0.0.1`) | Workload | Reported request failures | Throughput | Latency (`mean` / `p50` / `p95`) |
|---|---|---|---|---|
| **Static Cached `GET /index.html`** | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | **`17,210.93 req/s`** | `14.53 ms` / `10 ms` / `25 ms` |
| **Dynamic Header `GET /api/info`** (`X-API-Version: 2`) | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | **`21,567.81 req/s`** | `11.59 ms` / `10 ms` / `23 ms` |
| **`POST /api/echo` (`application/json`)** | `10,000` reqs, `c=250`, Keep-Alive | **`0` failed (`10,000/10,000`)** | **`22,254.57 req/s`** | `11.23 ms` / `9 ms` / `19 ms` |
| **Static GZIP Cache (`--cache=false` vs `true`)** | `5,000` reqs, `c=100`, `Accept-Encoding: gzip` | **`0` failed** | `7,219.91` -> **`10,568.93 req/s`** | `13.851 ms` -> **`9.462 ms`** (**`-31.69%` mean**, **`-60.4%` p95**) |

#### GZIP Response Payload Savings (Exact Byte Compression)

| Static Asset | Raw Bytes | GZIP Bytes | Payload Reduction |
|---|---:|---:|---:|
| `public/index.html` | `2,878 B` | `1,089 B` | **`62.2%`** |
| `public/styles.css` | `2,615 B` | `957 B` | **`63.4%`** |
| `public/app.js` | `1,675 B` | `601 B` | **`64.1%`** |
| `public/data/sample.json` | `532 B` | `369 B` | **`30.6%`** |
| **Combined Static Bundle** | **`7,700 B`** | **`3,016 B`** | **`60.83%`** |

> **Benchmark Transparency Note:** The Windows result of `19,522.67 req/s` specifically measures the lightweight in-memory JSON route `GET /api/info` (`X-API-Version: 2`) over persistent connections on loopback (`127.0.0.1`), not disk-backed or cross-WAN traffic. Repository timeline: core server originally developed locally during Oct–Dec 2025, then refactored, test-verified, and published to GitHub in Dec 2026 (`Dockerfile`, Postman collection, and GZIP byte breakdown added Dec 31, 2026).

### 3. Pure-Java Load & Concurrency Benchmarks (`LoadBenchmark`)

| Benchmark Scenario | Workload | Success Rate & Drops | Throughput | Latency |
|---|---|---|---|---|
| **Simultaneous Socket Burst** | `300` client tasks (`GET /index.html`) | **300/300 (100.00%)**, `0` reported failures, `0` rejected | `2,071.2 req/s` | `avg 44.45 ms`, `p95 55.47 ms` |
| **Mixed GET/POST, short run** | `10,500` requests (`c=300`, mixed static, `X-API-Version: 2`, `POST /api/echo`) | **10,500/10,500 (100.00%)**, `0` reported failures, `0` rejected | `5,893.4 req/s` | `p50 0.75 ms`, `avg 47.37 ms` |
| **Static Cache Optimization** (`c=64`, `3,840` reqs) | Uncached Disk I/O vs. In-Memory Cache | `100%` success | `3,418.5` -> `4,430.0 req/s` | `avg 18.39 ms` -> `14.33 ms` (**`-22.09%` avg**, **`-27.13%` p95**) |

#### Architecture Comparison (`1,536` HTTP requests, `c=64`)

| Server Mode | Avg Latency | p95 Latency | Throughput |
|---|---|---|---|
| `singlethreaded` | `36.900 ms` | `42.342 ms` | `1,698.6 req/s` |
| `multithreaded` (thread-per-request) | `5.663 ms` | `18.516 ms` | `10,107.3 req/s` |
| **`threadpool` (Primary Engine)** | **`5.729 ms`** (`-84.5%` vs single-threaded) | **`19.234 ms`** | **`10,013.6 req/s`** |

---

## 🚀 Getting Started

### Prerequisites
- **Java Development Kit (JDK) 17 or higher** (no external Maven/Gradle dependencies required)

### Build & Run (PowerShell / Windows)

```powershell
# Compile src, tests, and benchmarks
.\scripts\build.ps1

# Start the primary ThreadPool HTTP Server on port 8080
.\scripts\run.ps1 -Mode threadpool -Port 8080 -Cache true

# Run the automated protocol & concurrency test suite
.\scripts\test.ps1

# Run the full multi-scenario Java load & latency benchmark suite
.\scripts\benchmark.ps1

# Run Apache Benchmark (ab.exe) 10,000-request suites
.\scripts\apache-benchmark.ps1
```

### Build & Run (Linux / macOS / WSL)

```bash
mkdir -p out
javac --release 17 -d out $(find src tests benchmarks -name "*.java")

# Start server
java -cp out com.shashank.httpserver.Main --mode=threadpool --port=8080 --cache=true

# Run tests & benchmarks
java -cp out com.shashank.httpserver.HttpServerTestSuite
java -cp out com.shashank.httpserver.LoadBenchmark

# Optional: Run Apache Benchmark (requires apache2-utils / httpd)
bash scripts/apache-benchmark.sh 8080 10000 250
```

### Run with Docker

```bash
docker build -t custom-http-server .
docker run --rm -p 8080:8080 custom-http-server
```

### Postman Collection

Import [`postman/http_server.postman_collection.json`](postman/http_server.postman_collection.json) to test content negotiation, `X-API-Version: 2`, GZIP static delivery, `POST /api/echo`, strict `415`/`201` validation, and `OPTIONS` discovery.

### Quick Verification with `curl`

```bash
# Static HTML dashboard (browser negotiation)
curl -i http://localhost:8080/

# Dynamic header routing: JSON on "/" and v2 API info
curl -i -H "Accept: application/json" http://localhost:8080/
curl -i -H "X-API-Version: 2" http://localhost:8080/api/info

# POST request with JSON body + strict profile routing
curl -i -X POST -H "Content-Type: application/json" -H "X-Route-Profile: strict" \
  -d '{"service":"http-core","status":"healthy"}' http://localhost:8080/api/submissions
```

---

## 📁 Project Structure

```text
Custom-Multithreaded-HTTP-Web-Server/
├── assets/graphics/                 # Hero banner & architecture SVG diagrams
├── public/                          # Interactive web dashboard & static test assets
├── scripts/                         # PowerShell & Apache Benchmark (ab) scripts
├── src/com/shashank/httpserver/
│   ├── Main.java                    # CLI entrypoint & server factory
│   ├── config/                      # ServerConfig CLI/builder configuration
│   ├── http/                        # HttpMethod, HttpStatus, HttpRequestParser, HttpResponseWriter
│   ├── routing/                     # DynamicHeaderRouter, HeaderRule, DefaultRoutes, JsonUtil
│   ├── staticfiles/                 # StaticFileHandler, StaticFileCache, CachedAsset, MimeTypes
│   ├── metrics/                     # Lock-free ServerMetrics telemetry
│   ├── server/                      # ThreadPoolHttpServer & ConnectionHandler
│   └── baselines/                   # SingleThreadedHttpServer & ThreadPerRequestHttpServer
├── tests/com/shashank/httpserver/   # Pure-Java RFC, routing, security & burst test suite
└── benchmarks/com/shashank/httpserver/ # Pure-Java high-concurrency load benchmark harness
```

---

## 👨‍💻 Author

**Shashank Dimri** — *Software Engineer | Backend Systems & Machine Learning*
- **GitHub:** [github.com/dimrishashank](https://github.com/dimrishashank)
- **LinkedIn:** [linkedin.com/in/shashank-dimri](https://linkedin.com/in/shashank-dimri)
- **Email:** [shashanklucky190@gmail.com](mailto:shashanklucky190@gmail.com)
