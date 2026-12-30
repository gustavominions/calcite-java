# Stock meadow dual noise

The original worldgen/state_providers.calx optional_state DualNoise owner
uses the first slow sample directly when the local variety is one, and reuses
that value at index zero. Java had needlessly evaluated the fast noise and
recomputed the original slow sample, even though the authored meadow variant
does not draw the placement RNG. This ports exactly the native evaluation
order; coordinate arithmetic, float conversion, range, palette and selection
are unchanged. The authenticated minecraft:flower_meadow provider is used
by the actual stock configured minecraft:flower_meadow simple-block feature.

tools/reference/stock_meadow_dual_noise.calx reads both native authoring
objects from the pinned official server bundle, invokes the original
Providers.read/optional_state and Catalog.read_placed/place_placed with
nine held grass/air terrain columns, and records signed wide-coordinate
samples, real planting, upper halves, and next-RNG sentinels. Build in the
pinned native checkout and run from its root (oracle/jars/server-26.4.1.jar).
StockMeadowDualNoiseTest compares the actual Java caller, then writes and
cold-reopens physical MCA FULL terrain. No sealed fixture or default-profile
changes; no whole-server performance or general feature parity claim.

The separate --bench mode samples 65,536 immutable actual stock positions,
eight warm-up and nine measured iterations in each fresh JDK21 process.
CPU7, SerialGC, 256MiB heap, order A/B/B/A/A/B: prior p50 values in ms
10.818/11.049/12.818, candidate 9.717/10.358/10.725; medians 11.049 to
10.358 (-6.25%). The raw state hash and next RNG are exact in all six forks.
This is only a scoped Java-vs-Java provider benchmark, not Calx/TPS.

Native transcript: 3,668 rows, 97,245 bytes, SHA-256
0993341a5660229dc47f8c5c648514859875e1573ca147e6ce738d56062952cc.
2,125 provider samples across all eight actual palette states, 1,536
physical simple-block placements (45 tall upper halves), six next-RNG
column sentinels and one direct-provider RNG sentinel.
