# Detached rank-batch terrain residency

A mutable terrain body is owned by the batch until the last canonical
decoration pass whose 3x3 neighborhood includes that column. Releases happen
after that pass and after all of its prefix captures. The plan verifies
that each captured column is in its writer's neighborhood. Biome-zoom
queries read retained quart palettes separately, not mutable terrain.
Handoff builds independent runtime palettes, height data and copied
marks/tick/entity/POI snapshots. Later lighting sees the handoffs rather
than the original mutable feature bodies. The rule is conservative even
when a lane has been refused; a skipped pass still retires its unused
columns. This is not enabled in the live server.

The equality check for two retained biome columns also bypasses identical
section references and compares single-valued (zero-bit) sections by their
one ID. Every other section still compares all 64 cell IDs.

## Pilot

Base `cd06c130` plus the detached Overworld rank batch. Seed 42,
x=-3..1/z=-1..3, height -64..319, first-center anchor mode. Same JDK
21.0.13.1, logical CPU 6, 1024 MiB fixed heap, local filesystem, original
assets and inputs. Four cold independent JVMs in retain/release/release/retain
order; each includes same-snapshot generation, lighting, packet/frame,
terrain and sidecar writes and reopens in a private directory. The
measurement control shares the residency schedule and counters but never
removes bodies during decoration and uses the original per-cell quart
comparison. These are medians of two forks per variant.

| Metric | Retained until end | Final-use release |
| --- | ---: | ---: |
| Maximum mutable bodies | 378 | 378 |
| Sum of bodies immediately after each of 190 passes | 71,820 | 42,597 |
| Bodies after final pass, before cleanup | 378 | 0 |
| End-to-end completion | 14.335 s | 14.142 s |
| Process CPU | 14.325 s | 14.135 s |
| First requested center | 7.912 s | 8.244 s |
| Request completion p95 (25 positions within one cohort) | 14.307 s | 14.117 s |
| Main-thread allocation per center | 58.923 MB | 58.685 MB |
| GC collection time | 683.5 ms | 663 ms |
| GC collections | 5 | 5 |

The four completion times were 14.093, 14.071, 14.213, 14.577 s.
The live-body sum decreased by 40.69%; this is a count indexed by pass,
**not** a time-weighted byte measurement or an RSS/high-water mark.
Peak ownership did not decrease because the plan still constructs all
union terrain before decoration. The small timing differences do not
justify claiming a throughput improvement. Anchor generation is unchanged;
the first-ready variation must not be interpreted as a guaranteed gain.

All 25 canonical witness records were compared byte-for-byte across the
four processes. The witness was
`b41fcb8c7e5b5fd184420508bbccf6cc58379c6c8570943097857a60c9b724a5`.
Raw packets, compressed frames, saved entity/POI sidecars, and reloaded
packets matched across forks. Raw terrain NBT differs only by compound
key order between some forks. A separate in-process anchor-vs-standalone
comparison matched **raw** packet, terrain document, entity and POI
sidecar bytes and saved tick queues for all 25 centers. Neither stock
lane refusal nor saved/blended or structured generation was exercised
by this workload. The constructed climate tie fixture independently
checks the fallback guard; singleton, same-reference, mixed-palette and
last-cell inequalities are also tested.

To reproduce the release variant, compile the detached tools and run
`OverworldRankPrefixBatchBench anchor OUTPUT_NEW_DIR ASSET_DIR`; the
`residency` field describes owned mutable terrain only (not the anchor's
standalone cohort or the compact terrain memo, snapshots, final packet
objects, JVM heap usage or process RSS). No TPS, production-admission
throughput, or latency service-level target is inferred.
