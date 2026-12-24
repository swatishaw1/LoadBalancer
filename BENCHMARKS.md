# Performance benchmarks

Measured on 24 December 2026 using k6 on six AWS EC2 instances. All instances were stopped after testing.

## Environment and methodology

Separate load generator, Java LB/Nginx host and four backend hosts in one availability zone (user-confirmed). Non-burstable instance family reported; exact SKU not recorded here. Private network HTTP traffic used `/hi`, a lightweight endpoint. Benchmarks used constant arrival rate, 60 seconds per run, three repetitions per rate and 15-second cooldowns. Thresholds: p99 < 200 ms, HTTP errors < 1%, zero dropped iterations and checks > 99%.

**65 recorded runs; 64 marked PASS; 1 unconfirmed (missing exit record).**

## Direct backend baseline

| Backend | p50 (ms) | p99 (ms) | Errors (%) |
|---|---:|---:|---:|
| heavy-1 | 0.4419 | 1.1771 | 0 |
| heavy-2 | 0.5429 | 0.9984 | 0 |
| light-1 | 0.5114 | 1.0722 | 0 |
| light-2 | 0.4840 | 1.0883 | 0 |

## Java vs Nginx

![p99 latency](docs/benchmarks/latency-comparison.png)

![Throughput](docs/benchmarks/throughput-comparison.png)

| Target RPS | Java initial p99 (ms) | Nginx p99 (ms) | Java retest p99 (ms) |
|---:|---:|---:|---:|
| 100 | 1.7789 | 1.5117 | 1.5816 |
| 250 | 1.4591 | 1.3569 | 1.4226 |
| 500 | 1.2753 | 1.1731 | 1.2108 |
| 1000 | 1.2187 | 1.1295 | 1.0710 |
| 1500 | 1.2508 | 1.1482 | 1.1395 |

All 45 benchmark runs passed. Both implementations sustained the highest tested rate of 1,500 RPS; maximum capacity was not established. Values are medians of per-run percentiles, not pooled percentiles. Algorithm and configuration equivalence remains unverified.

## Fault and delay tests

![Fault comparison](docs/benchmarks/failure-analysis.png)

| Scenario | p99 (ms) | Errors (%) |
|---|---:|---:|
| Normal | 1.6867 | 0 |
| Failure 1 | 2.6419 | 0 |
| Failure 2 | 1.8069 | 0 |
| Failure 3 | 2.0243 | 0 |
| Delay | 1.6999 | 0 |

Fault injection and recovery timing need corroborating logs. Zero HTTP errors alone does not establish failover behavior.

## Queue and endurance

| Metric | Queue test | One-hour endurance |
|---|---:|---:|
| Requests | 270,001 | 2,520,002 |
| Actual RPS | 1499.99 | 700.00 |
| p99 (ms) | 2.2366 | 1.1493 |
| Errors (%) | 0 | 0 |
| Dropped iterations | 0 | 0 |

The queue test did not establish saturation. A later idle check reported zero queued and active requests; immediate post-endurance state was not recorded.

## Java retest

![Retest improvement](docs/benchmarks/optimization-comparison.png)

The retest improved p99 at every tested rate. Exact changes and individual optimization effects are not established.

## Resource monitoring

381 complete LB host samples, 2026-12-24 17:06:15+00:00 to 2026-12-24 17:39:20+00:00. This does not cover endurance or Nginx.

| Metric | Min | Median | Max |
|---|---:|---:|---:|
| cpu | 0.0 | 0.5 | 13.6 |
| ram | 1014.0 | 1021.0 | 1032.0 |
| tcp | 16.0 | 116.0 | 1337.0 |
| est | 9.0 | 11.0 | 114.0 |

![cpu-utilization](docs/benchmarks/cpu-utilization.png)

![memory-utilization](docs/benchmarks/memory-utilization.png)

![tcp-sockets](docs/benchmarks/tcp-sockets.png)

## Reproduction

Run from the load generator after configuring backend addresses and deploying the appropriate proxy:

```bash
cd ~/lb-testing
./run-tests.sh baseline
./run-tests.sh java
./run-tests.sh nginx
./run-tests.sh failure 100
./run-tests.sh delay 100
./run-tests.sh queue 1500
./run-tests.sh endurance 700
python3 generate-report.py
```

Failure and delay tests require separate fault injection; Nginx requires switching proxies. Scripts are not included in this documentation bundle; copy your existing scripts separately after removing private configuration.

## Evidence and limitations

- [All runs](benchmarks/combined-report.csv) and [median results](benchmarks/median-report.csv).
- No proof of maximum capacity, queue saturation, exact recovery time or absence of leaks.
- Monitoring covers only part of the Java test period and only one host.
- Lightweight HTTP endpoint; no heavy computation benchmark.
- Application logs not included or reviewed in this bundle.
