# Java Load Balancer — Performance Analysis

Performance testing of a Java/Spring Boot Layer 7 HTTP load balancer on AWS EC2 using k6. The objective was to measure throughput, latency, reliability and resource utilization, and compare the implementation with Nginx.

## 1. Benchmark overview

| Metric | Result |
|---|---:|
| Recorded runs | 65 |
| Confirmed passes | 64 |
| Unconfirmed runs | 1 |
| Highest tested throughput | 1,500 RPS |
| Retest p99 at 1,500 RPS | 1.140 ms |
| One-hour endurance requests | 2,520,002 |
| Largest observed p99 reduction | 12.1% |

64 runs met the configured k6 thresholds (98.46%). The remaining initial direct-backend run lacks an exit-status record; it is not a confirmed failure. At 1,500 RPS, the system handles approximately 90,000 requests per minute. Maximum capacity was not established.

## 2. Infrastructure and methodology

```mermaid
flowchart TD
    G[Load generator - k6] --> LB[Java LB / Nginx - port 9090]
    LB --> L1[Light 1 - 8080]
    LB --> L2[Light 2 - 8081]
    LB --> H1[Heavy 1 - 8082]
    LB --> H2[Heavy 2 - 8083]
```

Six separate EC2 instances in one availability zone, using private network communication and non-burstable instances (reported setup). Java and Nginx were tested on the same LB host. The benchmark used the lightweight `/hi` endpoint, constant arrival rate, three 60-second runs per rate and 15-second cooldowns. Rates: 100, 250, 500, 1,000 and 1,500 RPS.

| Acceptance criterion | Threshold |
|---|---|
| p99 latency | Below 200 ms |
| HTTP error rate | Below 1% |
| Dropped iterations | Zero |
| Successful checks | Above 99% |

## 3. Direct backend baseline

| Backend | p50 (ms) | p99 (ms) | Errors |
|---|---:|---:|---:|
| Light 1 | 0.511 | 1.072 | 0% |
| Light 2 | 0.484 | 1.088 | 0% |
| Heavy 1 | 0.442 | 1.177 | 0% |
| Heavy 2 | 0.543 | 0.998 | 0% |

All 12 formal baseline runs passed at 100 RPS. The direct backend p99 of roughly 1 ms provides a reference for the initial Java LB p99 of 1.779 ms at the same rate. The difference is an approximate indication of additional end-to-end latency, not an exact measurement of internal LB processing overhead. Both server types served `/hi`; heavy computation was not tested.

| Metric | Meaning |
|---|---|
| RPS | Requests per second |
| p50 | 50% of requests finish within this time |
| p95 | 95% finish within this time |
| p99 | 99% finish within this time |
| Max | Slowest individual request |

## 4. Java Load Balancer vs Nginx

| RPS | Java initial p99 (ms) | Nginx p99 (ms) | Java retest p99 (ms) |
|---:|---:|---:|---:|
| 100 | 1.779 | 1.512 | 1.582 |
| 250 | 1.459 | 1.357 | 1.423 |
| 500 | 1.275 | 1.173 | 1.211 |
| 1,000 | 1.219 | 1.130 | 1.071 |
| 1,500 | 1.251 | 1.148 | 1.140 |

**p99 at 1,500 RPS — lower is better**

```text
Java initial       █████████████████████████ 1.251 ms
Nginx              ███████████████████████ 1.148 ms
Java retest        ███████████████████████ 1.139 ms
```

All 45 benchmark runs passed with zero recorded HTTP errors and dropped iterations. Both proxies sustained the highest tested rate. The Java retest was approximately 0.8% lower in p99 than Nginx at 1,500 RPS, a small difference that does not establish general superiority. Values are medians of three per-run percentiles, not pooled percentiles. Routing and configuration equivalence remains unverified. JVM warm-up, JIT compilation and connection reuse may explain falling latency as load increased, but these causes were not isolated.

## 5. Fault tolerance and slow backend

```mermaid
flowchart TD
    C[Client] --> LB[Load balancer]
    LB --> A[Healthy backend]
    LB -. Intended exclusion .-> B[Failed backend]
    LB --> D[Healthy backend]
    LB --> E[Healthy backend]
```

Intended failover behavior, not an observed routing trace.

| Test | RPS | p99 (ms) | Errors |
|---|---:|---:|---:|
| Normal | 100 | 1.687 | 0% |
| Failure 1 | 100 | 2.642 | 0% |
| Failure 2 | 100 | 1.807 | 0% |
| Failure 3 | 100 | 2.024 | 0% |
| Backend delay | 100 | 1.700 | 0% |

**Fault and delay comparison**

```text
Normal             █████████████████ 1.687 ms
Failure 1          ██████████████████████████ 2.642 ms
Failure 2          ██████████████████ 1.807 ms
Failure 3          ████████████████████ 2.024 ms
Delay              █████████████████ 1.700 ms
```

Worst failure-test p99 increased 56.6%, with no recorded HTTP errors. The intended 500 ms network delay on one backend increased overall p99 by only 0.013 ms (about 0.8%). Traffic avoidance or unsuccessful delay injection are possible explanations. Exact failure duration, retry behavior, circuit-breaker transitions, backend distribution and recovery time remain unverified.

## 6. Queue overload

| Metric | Result |
|---|---:|
| Requests | 270,001 |
| Throughput | 1,500 RPS |
| p99 | 2.237 ms |
| Errors | 0% |

```mermaid
flowchart LR
    R[Incoming request] --> A{Capacity available?}
    A -->|Yes| B[Forward to backend]
    A -->|No| Q{Queue space?}
    Q -->|Yes| W[Wait for capacity]
    W --> B
    Q -->|No| E[HTTP 503]
```

Intended admission-control behavior. The test did not establish queue saturation or rejection behavior.

**Little's Law:** `L = lambda × W`, where L is average concurrency, lambda is requests per second and W is average time in seconds. At 1,500 RPS and an illustrative 1 ms average latency, average concurrency is only 1.5 requests. The configured aggregate backend capacity was 800 concurrent requests, not 800 RPS. Future tests should use slower endpoints, controlled capacity and recorded queue metrics.

## 7. One-hour endurance

| Metric | Result |
|---|---:|
| Duration | 60 minutes |
| Requests | 2,520,002 |
| Actual RPS | 700 |
| Average latency | 0.524 ms |
| p99 latency | 1.149 ms |
| Maximum latency | 19.952 ms |
| Failed requests | 0 |
| Dropped iterations | 0 |

The run passed all configured thresholds. A subsequent idle-state check reported:

```json
{"queueSize": 0, "activeRequests": 0}
```

This demonstrates sustained throughput under the tested workload, but not constant minute-by-minute latency or absence of memory/connection leaks. Immediate post-endurance state was not independently established.

## 8. Optimization and retesting

**p99 reduction relative to initial Java benchmark**

```text
100 RPS            ██████████████████████████ 11.100 %
250 RPS            ██████ 2.500 %
500 RPS            ████████████ 5.000 %
1000 RPS           ████████████████████████████ 12.100 %
1500 RPS           █████████████████████ 8.900 %
```

| Potential optimization | Benefit |
|---|---|
| Reduce unnecessary logging | Less logging and synchronization overhead |
| Pooled HTTP client | Reuse backend TCP connections |
| Virtual threads | Lower cost of blocking I/O concurrency |

The retest improved p99 at every tested rate. The exact changes and individual optimization effects are not established.

## 9. Resource utilization

381 samples from the LB host covering approximately 33 minutes; not the endurance or Nginx sessions.

| Resource | Minimum | Median | Maximum |
|---|---:|---:|---:|
| CPU utilization | 0% | 0.5% | 13.6% |
| RAM used (MiB) | 1,014 | 1,021 | 1,032 |
| TCP sockets | 16 | 116 | 1,337 |
| Established connections | 9 | 11 | 114 |

**Peak observed host utilization**

```text
CPU                ████ 13.600 %
RAM                ████████ 27.100 %
```

CPU and RAM were lightly utilized during sampled periods. TCP sockets include multiple states, such as LISTEN, ESTABLISHED, TIME_WAIT and CLOSE_WAIT. A high socket count alone does not establish a leak. Monitoring was host-wide, not Java-process-specific.

## 10. Reproduce the benchmark

Run on the load generator after deploying the applications and configuring `config.env` with private backend addresses. The commands refer to the original test harness; scripts are not bundled in this standalone README.

```bash
cd ~/lb-testing
source config.env
k6 run -e TARGET="$LIGHT_1" -e RATE=100 -e DURATION=60s --summary-export=baseline.json test.js
./run-tests.sh baseline
./run-tests.sh java
# Switch LB host to Nginx before the next command
./run-tests.sh nginx
# Restore Java LB before fault tests
./run-tests.sh failure 100
./run-tests.sh delay 100
./run-tests.sh queue 1500
./run-tests.sh endurance 700
# Deploy changes and restart Java LB before retesting
./run-tests.sh java
python3 generate-report.py
```

Fault and delay modes require separate backend fault injection; running the load script alone does not create a fault.

## 11. Final scorecard

| Requirement | Outcome |
|---|---|
| Direct baseline and proxy benchmarks | Passed |
| Configured k6 thresholds | 64 confirmed passes; 1 unconfirmed |
| One-hour endurance | Passed |
| Fault tolerance and slow backend handling | Partially verified |
| Queue saturation and draining | Unverified |
| Retest latency improvement | Observed |
| Individual optimization effects | Unverified |
| Memory and connection leak checks | Insufficient evidence |
| Maximum capacity and production readiness | Not established |
| EC2 cleanup | All six instances stopped (reported) |

## 12. Engineering lessons and future work

- Establish a baseline before comparing implementations; use tail latency rather than average alone.
- Distinguish throughput from concurrency and design overload workloads accordingly.
- Record per-backend traffic, queue occupancy, circuit-breaker events and recovery timestamps.
- Monitor every host throughout endurance tests and inspect TCP states.
- Change one optimization at a time and benchmark identical configurations.
- Increase load beyond 1,500 RPS to establish saturation; test realistic heavy workloads and horizontal scaling.

**Conclusion:** The Java load balancer demonstrated comparable latency to Nginx under a lightweight HTTP workload, sustained 1,500 RPS and processed over 2.52 million requests in one hour without recorded HTTP errors. These results do not establish production readiness or maximum capacity.
