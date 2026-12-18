# Performance design notes and primary references

- Use bounded CPU workers for region ticks; apply virtual threads to blocking
  operations, with JFR for pinned carriers and monitor contention.
  [JDK 21 virtual threads](https://docs.oracle.com/en/java/javase/21/core/virtual-threads.html)
  [JFR troubleshooting](https://docs.oracle.com/en/java/javase/21/troubleshoot/troubleshoot-performance-issues-using-jfr.html)
- Measure object allocation, time and pauses separately. JMH targets Java
  kernels, while matched replay is the server-level gate.
  [OpenJDK JMH](https://github.com/openjdk/jmh)
- Preserve explicit buffer ownership and leak detection when using Netty.
  Avoid blocking the event loop; apply backpressure before introducing larger
  queues or extra buffers.
  [Reference counts](https://netty.io/wiki/reference-counted-objects.html)
  [Allocator diagnostics](https://netty.io/wiki/analyzing-memory-allocator-behavior.html)
- Use multiple fresh processes, check warmup behavior in the raw time series,
  and alternate A/B to limit environmental bias.
  [Barrett et al.](https://arxiv.org/abs/1602.00602)
  [Mytkowicz et al.](https://doi.org/10.1145/1508284.1508275)

In acceptance trials, pin code, data-pack and world hashes, CPU quota and
affinity, JVM flags, warm/cold phase, player workload, number of worker threads,
and measurement order. Report tail tick times, throughput, CPU cost, memory/RSS,
and GC allocation/pauses; short runs with no collections do not show zero
allocation. Do not treat an oracle IPC microbenchmark or a status listener as
a full game-server benchmark. See [the measured baseline](JAVA-PERFORMANCE.md).
