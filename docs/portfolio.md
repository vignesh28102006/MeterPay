# MeterPay engineering notes

## Resume bullets

- Built a multi-tenant usage billing simulator with Java 21, Spring Boot, PostgreSQL and React, including monthly invoicing, prorated allowances and a double-entry journal.
- Measured 898 authenticated usage writes/s at 15.07 ms p95 in an eight-client local benchmark. Replayed 1,000 events without increasing billed usage.
- Tested concurrent invoice generation, cross-tenant access and failed payments with JUnit, then verified WebSocket updates between two Chrome sessions in GitHub Actions.

## Reproduce the experiment

Build the UI and start the application against a disposable PostgreSQL database. In the same environment, set DEMO_PASSWORD and run `node tests/benchmark.mjs` with Node 22. SERVER_PORT defaults to 8080. The script only connects to loopback and adds 1,100 units. Do not run against a shared demo.

The [recorded run](benchmark.json) used Windows, a Core i7-12700H with 20 logical processors, JDK 21, PostgreSQL 17 and Node 22.14.0. The Java process, database and client shared one machine. Redis was disabled. Eight concurrent request loops shared one authenticated Acme session and posted unique one-unit events. There were 100 warm-up writes, 1,000 measured writes, then 1,000 retries using the original IDs. The script checks every response and the final usage delta.

Latency includes HTTP round trips and JSON parsing. Throughput divides completed requests by wall time. Percentiles use nearest rank. Login, warm-up and final verification are excluded. This short single run does not establish sustained capacity, public network latency or a speedup from Redis.

## Interview walkthrough

1. Show a viewer session beside the administrator session. Record 12,000 requests and explain how a committed revision causes a fresh read.
2. Close the cycle. Trace the row lock and unique invoice key. A close retry addresses the original cycle, so it cannot close the new one.
3. Simulate a decline and then settle. Compare the two journal postings and explain the partial unique index.
4. Discuss the trade-off. One hot tenant serializes reads and writes. Measure lock wait time before considering sharded usage counters. Sessions, WebSocket notifications and signing keys are local to one instance.
