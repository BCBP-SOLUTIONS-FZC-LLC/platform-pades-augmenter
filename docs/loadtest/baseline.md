# Local load-test baseline (LLD 15.5, AUG-OQ-5) — NOT the DEV sizing run

Scope: one laptop, the service image run like a pod (`--read-only`, `--cpus 2`, `--memory 3g`, `-Xmx2g`),
live generator PKI on loopback (near-zero OCSP/CRL/TSA latency), closed-loop workers, 30 s per level.
It is **not** a rate test at 2x Tender's planned peak: that rate is unknown and DEV is not deployed.
Defaults under test: `AUGMENTER_MAX_CONCURRENT=8`, queue wait 200 ms, request deadline 2500 ms.
Reproduce: `loadtest/run.sh` (see header). 0.5 MB levels 1-2 were re-run after the host slept mid-run.

| Size | Workers | rps | p50 s | p95 s | p99 s | 200 | 503 | Heap max MB | CPU max % |
|---|---|---|---|---|---|---|---|---|---|
| 0.5 MB | 1 | 14.1 | 0.062 | 0.124 | 0.161 | 424 | 0 | 366 | 190 |
| 0.5 MB | 2 | 21.1 | 0.068 | 0.167 | 0.488 | 633 | 0 | 346 | 220 |
| 0.5 MB | 4 | 17.3 | 0.196 | 0.514 | 0.942 | 520 | 0 | 400 | 232 |
| 0.5 MB | 8 | 27.9 | 0.284 | 0.389 | 1.207 | 841 | 0 | 541 | 201 |
| 0.5 MB | 16 | 28.3 | 0.416 | 0.621 | 0.794 | 857 | 408 | 588 | 212 |
| 5 MB | 1 | 2.1 | 0.466 | 0.564 | 0.615 | 63 | 0 | 156 | 145 |
| 5 MB | 2 | 3.8 | 0.532 | 0.650 | 0.759 | 114 | 0 | 319 | 206 |
| 5 MB | 4 | 4.4 | 0.891 | 1.080 | 1.101 | 135 | 0 | 383 | 209 |
| 5 MB | 8 | 4.3 | 1.791 | 2.493 | 2.585 | 132 | 1 | 761 | 207 |
| 5 MB | 16 | 2.3 | 2.161 | 2.797 | 8.201 | 70 | 578 (+54 conn. errors) | 670 | 259 |
| 20 MB | 1 | 0.62 | 1.529 | 2.025 | 2.025 | 19 | 0 | 869 | 126 |
| 20 MB | 2 | 1.33 | 1.456 | 1.794 | 1.844 | 40 | 0 | 951 | 201 |
| 20 MB | 4 | 0.08 | 2.699 | 2.706 | 2.706 | 3 | 40 | 926 | 225 |
| 20 MB | 8 | 0 | - | - | - | 0 | 47 | 1826 | 236 |
| 20 MB | 16 | 0 | - | - | - | 0 | 34 (+111 conn. errors) | 2025 | 225 (GC pauses 10.3 s) |

Reading:
- The 2-CPU limit is the bottleneck: CPU sits at about 200% from 2 workers up. More workers only add latency.
- Throughput saturates at about 28 rps (0.5 MB), 4.4 rps (5 MB), 1.3 rps (20 MB).
- 503 at 20 MB with 4 workers are the 2500 ms request deadline (`internal`), not the gate: each request needs
  about 1.5 s of CPU, so 4 in parallel on 2 CPUs pass the deadline.
- At 20 MB with 8-16 workers heap reaches the 2 GB cap (10 s of GC pauses) and the service stops serving. A pod
  must not see that many concurrent 20 MB bodies.
- Error-level log lines: 0 in every run. Bodies were never logged.

Proposal for Platform to apply (partly applied since: 4 slots and 20 MiB are now the service defaults and the chart's values; the CPU and memory requests below are not; to be confirmed in DEV with Tender's real rate and real PKI latency):
- Start at `AUGMENTER_MAX_CONCURRENT=4` (not 8). Four fills 2 CPUs; 8 only grows queueing and heap.
- Resources per pod: requests 2 CPU / 2 Gi, limits 2 CPU / 3 Gi, `-Xmx2g` unchanged.
- Scale out by replicas (HPA on CPU), not by raising concurrency. Expect about 4 rps per pod for 5 MB documents.
- Re-run this harness in DEV with real PKI latency at 2x Tender's planned peak, and re-check p95/p99 against the caller's 3 s budget.
