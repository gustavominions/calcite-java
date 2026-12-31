# native exact random tick bits, reference only

Native `world/chunk.calx::TickBits`, `tick_bits_now`, `rebit` and `scan_random_ticks_by` hold one bit for every cell of a ticking section. A miss reads one 64-bit word and advances the native position LCG, not the state palette. The prior Java stock selector already matched native observable ordering using conservative 64-cell groups, but had no exact per-cell owner.

The new owner is an **explicit comparison lane**, `-Dcalcite.referenceStockTickBits=true`, not enabled by default. The existing default group/scalar selector body is unchanged. With the JVM-final false flag, no exact cache is acquired or maintained by ordinary block edits, section restore, recount or simulation. In the opt-in lane only the measured stock speed50 / at most 128 ticking + fluid flags per section is selected. An actual stock column of at most 64 sections owns its 64-word section masks lazily, indexed by the native x, z, y bit layout. A true bit still rechecks its actual state and flags before invoking the existing callback. Actual block changes update held bits; a palette restoration/recount invalidates them before any reuse. The actual weather cut retains only its own current body cache; retired body, no further exact selection, shutdown or fault release discards the cache. New or copied mutable Java palettes rebuild rather than guessing identity-based native shared-section transfer. Existing conservative regional proposals, their source validation, callback timing and both RNG streams are unchanged. No new tick eligibility, holder admission, game rule, mutation or authority is introduced.

## actual native and physical proof

Current pinned native compiler re-executes the original held/unheld/section-transfer selection witness at the current source: 37,840 stock flags, 80 full traces, 15,149 block/fluid callbacks and both exact RNG streams. SHA-256 remains `136222898129cdd72194b4b6f54f0fde94b1f8dc8f434f52a973dee238d52893`. Both the Java unchanged default and explicit reference selector match this entire digest.

Build `java/tools/native_stock_tick_bits.calx` in the native checkout with the same pinned release compiler. It invokes real native TickBits build, retained mutation (including a newly ticking section and a cleared section), shared transfer, and fresh rebuilding. The fixture tables contain 1,024 words / 65,536 logical cell bits. `StockTickBitsOwnerTest` checks actual physical stock palette words at the four cuts, 35 ordinary already-held block edits with existing flags, existing cache release/rebuild, unchanged physical bytes on read, and cold region reopening. It also verifies the original default cannot acquire a reference cache, then starts the explicit reference child. No gameplay random-tick implementation is invoked by the word proof. Source fixture TSV SHA-256 `ab9d4d2d3dcd2fd0211082c4a47bc3b8ec1c397451fc34105028fe44da15716c`.

## why it is not the default

One initial all-exact A/B and the exact speed50/128-gated follow-up used actual `TicketedStockSimulation.randomTicks` over identical binary-decoded held stock columns, CPU8, JDK21, single active CPU, fresh interleaved JVM order A/B/B/A/A/B, identical callbacks, position/RNG checksums, and five warm measured samples per workload. These are Java-only selector component measurements, with authored hook work, not a claim about elapsed native server, real gameplay or end-to-end TPS. Median of each fork's medians, in milliseconds:

| prototype | workload | wall before → candidate | CPU before → candidate |
| --- | --- | ---: | ---: |
| all exact | sparse, speed3 | 19.365 → 48.700 | 18.203 → 22.358 |
| all exact | dense, speed3 | 39.637 → 39.688 | 13.634 → 17.177 |
| all exact | sparse, speed50 | 42.247 → 22.317 | 40.526 → 11.075 |
| gated | sparse, speed3 | 21.054 → 17.285 | 12.351 → 17.273 |
| gated | dense, speed3 | 11.758 → 45.366 | 11.512 → 20.725 |
| gated | sparse, speed50 | 45.559 → 51.897 | 45.251 → 26.826 |
| gated | 128 flags, speed50 | 44.660 → 34.596 | 44.648 → 16.893 |
| gated | dense, speed50 | 13.737 → 39.160 | 13.097 → 20.063 |

All checksums and callback counts are exact, but even the gated prototype regressed the default-speed/dense CPU workload and wall results vary. The sparse high-speed CPU improvement does not justify default promotion. Raw measurements are in `docs/evidence/stock-tick-bits-ab.tsv`. Final code separates the gated experiment behind a static opt-in and retains a lazily allocated per-chunk reference cache. `StockTickBitsBench` is the scoped comparison harness; the historical measurements were of the prototypes before the final reference-only separation. There is no new final/default performance claim, no further tuning variant, and no general speed or server parity claim.
