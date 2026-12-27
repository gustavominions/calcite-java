# CAL-3243: marked old neighbor's late decoration

Native source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/worldgen/generator.calx:late_data` carries the old generator's
changed blocks, final heights, queues and marks over the server's
latest compatible partial save. `parked_with` preserves its
below-zero marker until its target stage; `old_chunk_of` in
`src/worldgen/blending.calx` returns none when the save has no
`blending_data`. `scheduler.calx:goes_on_below_zero` tracks the
retained neighbor's own old stage; the `Job.Decorate` job takes
the below-zero restriction from its *center*.

The existing detached ordinary stock Overworld late-border owner
now accepts the exact narrower native no-blending shape: a currently
saved unlit FEATURES/INITIALIZE_LIGHT old body still marked toward
SPAWN/FULL, all 24 physical block/biome/noise-biome palettes, six
heightmaps, typed old times, canonical empty starts/ref maps, valid
native post-processing offsets and zero-delay saved work, no new
structure/entity/POI or historic upgrade metadata. No positive old
structure or blending-area source is admitted.

Only the actual matching structure-disabled noise Overworld
generator can issue an opaque marked late receipt for a requested
fresh center's adjacent saved neighbor (the neighbor's own feature
turn is skipped). The narrow cut accepts a block delta with
unchanged pending ticks/marks; it does not execute pending work.
Consequently valid saved offsets whose *own* processing is not
admitted can be preserved by this owner, while the existing
FULL/promotion guard remains unchanged. The storage owner checks
the actual issued receipt, raw before/after bytes, canonical
metadata, current world settings, exact physical slot, no POI/entity
sidecar (including an external stream or pending POI plan), no
rescue/provider handoff, and the currently permitted fresh request.
A generic late delta cannot impersonate the receipt. The existing
newer FEATURES→INITIALIZE_LIGHT/time-only rebase retains the
server's stage/times and old marker. A changed marker, terrain or
FULL owner wins and forces retry.

## Independent native adjacent-feature witness

The actual native adapter (source `6dcf75e82372b44e2650dee6a5202024a3050121`,
compiler `d41d6e119a66983359184bdde464281da7c4debb`, executable SHA
`7a74ea653b08e45a6477dd72496fd91b462386f1a8f7d64af0d88313cc347cb2`)
runs stock seed-42 fixed-plains `features` shared/final requests:
first decorate (0,0); then decorate (0,0) and (1,-1). Independent
native `carvers` outputs prove the first op leaves (1,-1) exactly
pristine (all 98,304 states, both WG heights, ordered marks, no
ticks/entities/POI). Five additional actual native carver rows
supply the fresh center's initially untouched adjacent terrain.
The next native feature turn changes exactly **39 above-zero block
states** in (0,0), retaining both WG and all four final heightmaps
and all 181 ordered pending marks. No block entities, entities,
ticks or POIs change. The four complete native binary outputs are
captured in `native-marked-late-retrogen.bin.gz`, and reproduction
`java/tools/verify_marked_late_retrogen.py` verifies the original
raw outputs byte-for-byte, not a Java-generated expectation:

| probe | raw bytes | SHA-256 |
| --- | ---: | --- |
| before features | 241,620 | b88fd377029a1a4687481b3f0edd3c1c60c2e81045d3520f707ce43d6f1adb5d |
| after features | 381,068 | 1587034239140513d232e388ea97a6aeb07f90b995afb77e96fee453579eac7d |
| first halo pristine carvers | 172,320 | b93522ec1967567e726949e8a4f81af6d5032486eafcaea5e0ef3113aeb59661 |
| additional pristine carvers | 88,088 | 0329ed4eabe386b3d3d8b270b552563d22dc2c6a2b7c70b380e22ff2ee628b9a |

The actual `MarkedLateRetrogenTest` uses these exact native prior
terrain inputs in independent physical Anvil slots; it authors
only the native-admitted marked, no-blending partial metadata over
the retained (0,0) terrain. Other physically existing dependencies
have actual stock terrain, and their own feature turns are not
replayed. The real Java fresh generator produces one center feature
pass and one opaque marked late delta. That delta and the fresh
center match the independent native dense states (the probe's
all-air-section convention), final heights and ordered marks
exactly. Existing unsupported processing of the native marks
remains **refused** for the old column's own FULL path.

The actual storage owner publishes the center (34,953 Java NBT
bytes) and rebases the late border (24,457 Java NBT bytes) on the
newer server-owned stage/times. Raw physical and cold rereads are
exact, all 223 other FULL slots remain unchanged, the prior marked
neighbor's own stage/pending work survives, and forged generic
receipt, withdrawn demand, stale marker and existing entity/POI
sidecars cannot write. The native executable probes prove the
adjacent plain feature output independently; they are not a native
whole saved-retrogen scheduler or native raw Anvil-byte comparison.
No general old blending area, positive structure/mob handoff,
arbitrary marked pending work mutation, or park-all-neighbor
scheduler claim.
