# native exact random tick bits, reference only

Native `world/chunk.calx::TickBits`, `tick_bits_now`, `rebit` and `scan_random_ticks_by` hold one bit for every cell of a ticking section. A miss reads one 64-bit word and advances the native position LCG, not the state palette. The prior Java stock selector already matched native observable ordering using conservative 64-cell groups, but had no exact per-cell owner.

The new owner is an **explicit comparison lane**, `-Dcalcite.referenceStockTickBits=true`, not enabled by default. The existing default group/scalar selector body is unchanged. With the JVM-final false flag, no exact cache is acquired or maintained by ordinary block edits, section restore, recount or simulation. The initial opt-in experimentally selected only stock speed50 / at most 128 ticking + fluid flags per section; the later source lifecycle below supersedes that gate in the explicit reference lane only. An actual stock column of at most 64 sections owns its 64-word section masks lazily, indexed by the native x, z, y bit layout. A true bit still rechecks its actual state and flags before invoking the existing callback. Actual block changes update held bits; a palette restoration/recount invalidates them before any reuse. The actual weather cut retains only its own current body cache; retired body, no further exact selection, shutdown or fault release discards the cache. New or copied mutable Java palettes rebuild rather than guessing identity-based native shared-section transfer. Existing conservative regional proposals, their source validation, callback timing and both RNG streams are unchanged. No new tick eligibility, holder admission, game rule, mutation or authority is introduced.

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

All checksums and callback counts are exact, but even the gated prototype regressed the default-speed/dense CPU workload and wall results vary. The sparse high-speed CPU improvement does not justify default promotion. Raw measurements are in `docs/evidence/stock-tick-bits-ab.tsv`. The initial implementation separated that gated experiment behind a static opt-in and retained a lazily allocated per-chunk reference cache. `StockTickBitsBench` is the scoped comparison harness; the historical measurements were of the prototypes before the final reference-only separation. There is no new final/default performance claim, no further tuning variant, and no general speed or server parity claim.


## Ordinary live chunk grant owner

The explicit reference lane now ports native `Level.block_ticking_chunks_shared`,
`give_live_bits`, `let_go_bits`, `Chunk.wants_tick_bits`, `tick_bits_now`
and live `rebit` allocation/retention. There are at most 64 chunk grants per
level weather turn, at any positive random-tick speed on the supported actual
stock body. A grant gives all missing active sections at once; existing
exact sections survive, and an already-held chunk adds its first newly
ticking section immediately during an ordinary block edit. Clearing the
section retains its zero bits until a rebuild or release, as native. A
missing section after palette restoration/recount uses the original
conservative selector until the owner has a grant left. A non-ticking
speed-zero turn retains the bits of its still-selected bodies, releases
withdrawn ones, and does not grant new ones. FULL-publication stamps and the
actual body identify a retained grant; replacement or withdrawal never
inherits the old cache. The static default stays off. This is a source
reference lane, not a recommendation to enable its previously unmeasured
all-speed behavior.

The restored Calx compiler executed `java/tools/native-witnesses/weather_tick_bits_room_witness.calx`
against the actual native Chunk implementation. The six rows exercise the
scalar Level grant rule with native Chunk operations: 64/32768 bytes,
70/35840, new section 70/36352, cleared section 70/36352, withdrawn
69/35328, regranted 70/35840. `StockTickBitsRoomTest` reproduces them.
Its physical fixture additionally holds 70 actual Anvil ticking columns:
64 first grants, six next grants, an actual callback activating a second
section, physical clear, and a normal player leaving nine positions.
A speed-zero turn releases only those nine. Their real re-FULL admits
fresh grants; shutdown releases all. The physical edited document also
matches a cold read, with no held bits deserialized. Both selectors
emit exactly the same callback, level/position RNG and physical digest
`5d9a4cefcbcd35d8daca75caadc852756ea0ccc8fdaa5d1e52bac77f4d132731`.
The previous 80 native ordered traces, 15,149 callbacks, 1,024 native
bit words, 35 held edits, and regional 70 callback / 335 range rows still
pass the explicit reference lane.

Native worker-specific shared-section transfer and its 20-wave cooldown
are **not** this ordinary live owner. Those belong to the distinct mutable
terrain loan / worker path. Likewise per-center regional fork/undo/redo
cannot substitute for the current scalar caller: the native dispatch
initializes an independent RNG from the wave seed and center key, uses the
high 32 bits for position draws, then commits or discards local operations
and resumes a deferred hit with its full local RNG and position cursor.
Java's existing callbacks instead commit immediately and advance the shared
level stream; independently forking those callbacks would change observable
state. No fork, trial writes, border mail, worker cooldown, timing claim
or whole #1785 claim is made by this budget owner.
