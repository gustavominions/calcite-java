# Production performance pass

Changes and measurements relative to Java `553b8e0`. Each row is a separate
paired workload. These ratios do not multiply and are not full-server TPS.

| Workload | Before | After |
|---|---:|---:|
| Full-height Overworld cold generation through framing and durable reload | 21.121 s | 16.461 s |
| Flat world generation through framing and durable reload | 87.585 ms | 56.696 ms |
| Neighboring carver-mask owner CPU | 0.818 ms | 0.494 ms |
| Whole 35-case lighting sweep | 5.219 s | 4.243 s |
| Durable LZ4 write/reopen owner CPU | 508.4 µs | 378.1 µs |
| Solid/mixed terrain handoff, 24 sections | 2.032 ms | 1.589 ms with the disk builder |
| Busy scheduled-tick batch | 9.44 ms | 6.83 ms |

The second palette change separately reduced the measured handoff from 1.681
to 1.368 ms relative to the primitive builder. The LZ4 path allocated 35.9%
fewer bytes per chunk; STORED allocated 24.5% fewer with no measurable wall-time
gain. DEFLATE and GZIP are unchanged. Minecraft gameplay RNG core throughput
is not measured by the carver-mask result.

The light storage patch also separates the vanilla inconsistency flag from
pending owner publication. The two native layer witnesses now pass; pending
writes still wake the owner. The original Nether/End fixture used a stone-rule
oracle. The test now matches that rule for the golden, while independently
checking the public generator's material and geometry.

The Overworld pipeline uses two alternating cold JVM processes per variant;
flat uses two processes per variant, each with three warmup and five measured
rounds for two centers. Fresh packet, Anvil and reloaded packet outcomes were
verified (compound-key order is normalized only for the cross-process fixture).
No auth, persistence barriers, server limits or compression protocols were
relaxed.

Independent matched three-way checks still leave work: six surface probes
took 522 ms Java, 64 ms native Calcite and 443 ms Vanilla; a distinct series
of nine adjacent carving chunks took 299 ms Java, 29 ms native and 199 ms
Vanilla, with identical output. These are adapter workloads on the same
game version and hardware, not comparable here to full-pipeline times.
