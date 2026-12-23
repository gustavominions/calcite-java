# native horizontal climate cache

Compile the benchmark against each candidate's Java 21 classes. Use the same
JVM, heap, fixed CPU affinity and alternating fresh processes. The measured
workload is ordered quart lookups over 24 chunks with a caller-owned resolver,
not whole terrain generation or server TPS. The digest preserves biome choice
order. The separate ClimateColumnCacheTest checks exact targets and leaf order.
