# stock flat ring seed and generator floor

The native `Generator.structure_state` sets `StructureState.ring_seed`
to zero for an explicit flat generator. `StructureState.seed` remains
the world's seed: the random-spread cells, reducers, exclusions and
actual structure member/piece construction are independent owners.
Normal noise generators continue drawing concentric rings from their
world seed. This is a correctness change, not an optimization.

`FreshFlatDecoration` now selects the distinct ring seed in the existing
stock `StructurePlacements` owner. No eligibility, placement, reference,
custom data, provider or admission gate is widened. Ordinary noise and
fixed-biome non-flat constructors still use the world seed in both roles.

The same actual native flat start exposed a second source difference:
`StructureWorld.gen_min_y()` returns `FLAT_GEN_MIN_Y=0`, independently of
the saved world's bottom (-64 for the ordinary Overworld). Java previously
bound `StructureStarts.generatorBottom()` to that level bottom instead.
The native flat start used the same sea level (-63), start geometry and
piece RNG, but all 192 first seed-42 piece boxes had Y bounds 64 blocks
above the former Java boxes. The stock flat `StructureStarts` constructor
now uses the generator floor only for this accessor, matching the native
`move_below_sea` source. The actual level bounds, base column, existing
vertical-provider bounds, and all normal noise constructors remain
unchanged. Broader flat vertical-provider context and placement are not
claimed as newly proven by this receipt.

## native and cold physical receipt

`java/tools/native_flat_ring_seed.calx` runs the original native
`Worker.new`, `ring_searches`, each `Job.Ring`, actual first
`starts_one`, and the native village `potential_chunk` using the stock
26.4.1 registries and authored placement data. The settings explicitly
select strongholds and villages in a plains flat world with one bedrock,
two dirt and one grass layer; all those layers remain after adjustment.
World seeds 42 and -43 produce the same complete ordered ring lists,
but distinct actual world-seeded piece trees and random spreads.

The native receipt contains 38,048 raw bytes, SHA-256
`b2d751f4eff987048baaf8a10a3f3a9f1b20af7a65986a5ef69a1a187c109333`.
`NativeFlatRingSeedTest` observes the actual Java
`FreshFlatDecoration.withStructures` construction and its existing
structure owner. All 256 ring positions, 10 signed-coordinate village
world-seeded decisions and 352 complete native stronghold piece NBT
compounds agree. The ordinary non-flat fixed-biome control retains its
world-seeded rings. Each native start is saved into a real current
STRUCTURE_STARTS region slot and compared after a fresh read-only open,
with unchanged Java physical bytes and exactly equal native NBT. The
old ring owner fails the first seed's ordered ring receipt; the ring-only
candidate reproduced all first 192 piece fields and horizontal boxes
but differed in their vertical positions. No active structure placement
or whole flat terrain parity is claimed.

Run `NativeFlatRingSeedTest` with `CALCITE_TEST_PLAY_ASSETS` pointing to
the pinned stock asset directory. Rebuild the native receipt with the
pinned d41d6e11 compiler from the native source tree, with
`oracle/jars/server-26.4.1.jar` present; stdout is the raw binary fixture.
