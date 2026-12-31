# Linux HTTP measurements

[Run 52972864674](https://github.com/dimrishashank/Custom-Multithreaded-HTTP-Web-Server/actions/runs/52972864674) used commit `728c9f9`. The [saved report](../benchmarks/linux_ab_results.txt) identifies ApacheBench 2.3, Ubuntu, OpenJDK 21 and loopback. Each row below represents a separate run. The workflow also warmed the static route with 500 requests, excluded from these totals.

| Case | Requests | Clients | Seconds | req/s | Mean ms | p50 | p95 | p99 | Max ms | Body bytes |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Static GET | 10000 | 250 | 0.581 | 17210.93 | 14.526 | 10 | 25 | 148 | 310 | 2878 |
| Info v2 | 10000 | 250 | 0.464 | 21567.81 | 11.591 | 10 | 23 | 46 | 68 | 314 |
| Echo POST | 10000 | 250 | 0.449 | 22254.57 | 11.234 | 9 | 19 | 42 | 48 | 187 |
| Cache off | 5000 | 100 | 0.693 | 7219.91 | 13.851 | 6 | 53 | 128 | 176 | 1089 |
| Cache on | 5000 | 100 | 0.473 | 10568.93 | 9.462 | 7 | 21 | 55 | 209 | 1089 |

40,000 completed across five tests. Zero failed requests and no non-2xx responses reported.

Cache changes using the displayed figures, relative to cache off
- Time per request decreased by 31.69%.
- Throughput increased by 46.39%.
- p95 decreased by 60.38%.

A negative change reverses the direction indicated. These HTTP counters cannot establish network packet loss.

## What the comparison establishes

- The cache test requested gzip on both sides. Each returned 1,089 body bytes per request. At 100 concurrent clients the first ApacheBench time-per-request value fell from 13.851 to 9.462 ms. The relative change is (13.851 − 9.462) ÷ 13.851. This comparison changes caching with gzip accepted. It does not isolate compression.
- Tail behaviour varied. The median rose from 6 to 7 ms and the slowest response rose from 176 to 209 ms even though p95 fell. Compare multiple runs with equal warm-up and alternating order before drawing a general conclusion.
- The info request used `GET /api/info`, header `X-API-Version: 2` and keep-alive. At a target concurrency of 250 the test lasted approximately 0.464 seconds. The Windows version of that test reported 19,522.67 requests/s. The fastest Linux row here was `POST /api/echo`. These short rates are specific to each route and environment.
- Client concurrency is a load-generator setting. Measure peak open sockets separately. The three Java server modes also differ in connection reuse and route mix, so those figures cannot isolate a threading benefit.

## Verify an existing report

From the project root run `python tools/check_linux_ab.py`. Pass an alternative path to validate a new five-case CI report. The program checks workload sizes, failure counters, status exceptions when present, body sizes, timings and percentiles. It exits with an error on missing, repeated or inconsistent cases. It does not launch traffic. The [ApacheBench field definitions](https://httpd.apache.org/docs/2.4/programs/ab.html#output) explain why the first time per request differs from the time averaged across concurrent requests.

## Prove overlap on a running local server

Start this project's Java server on port 8080. In a second terminal run `python tools/check_open_sockets.py`. The script uses the loopback interface only. It requests JSON health information twice over each of 260 connections. The second pass starts after all first-pass responses, and reconnection is disabled. A socket counted on the second pass was usable on both sides of that boundary. Use the returned count as a lower bound in that new test. Save the server version, machine, settings and output with the test date.

The count measures overlapping TCP connections, independently of the number of requests executing at the same instant. Idle timeouts, overload policies or a client-side limit can reduce this result.

## Source checks

Reviewed [revision eea6f86f83](https://github.com/dimrishashank/Custom-Multithreaded-HTTP-Web-Server/commit/eea6f86f836d5cd1344abd2178299c14987c23da) on 2026-12-31 14:32 UTC.

Five ApacheBench cases passed the report checks for completion counts, errors, routes, body lengths, throughput and latency. Their results appear above. This check reads the existing artifact. No new server load was generated.
