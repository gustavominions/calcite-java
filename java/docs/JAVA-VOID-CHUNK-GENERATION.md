# Stock flat Void chunk saves

`VoidChunkGeneration.saveNew` generates one chunk of the pinned 26.4.1 flat
Void preset, with its single air layer, no structures or lakes, and the
registered Void platform. It writes the result as an unlit
`minecraft:features` Anvil protochunk. Pass the existing verified feature and
surface exports and an exclusively owned writable `AnvilRegionFile` for that
world. Existing slots aren't overwritten.

The original scheduler orders decoration of overlapping regions by color
rank. The Void platform writes only the decoration's center chunk, so
neighboring jobs cannot change its output. The authenticated saved-chunk
path still rejects these protochunks.

`finishParked` reads all nine freshly parked Void chunks around a requested
center. It checks their exact bytes before accepting them, initializes the
nine columns, and runs block light and skylight for the center through the
existing engine. The center goes to a separate empty Anvil slot as a full,
lit chunk and can be opened by `SavedChunkFeed`. The input region files are
read-only. This is not a generic relighter, a procedural scheduler, or a
server hook: it only finishes these fresh Void protochunks.

`VoidChunkGenerationTest` reopens 11 saved chunks across four Anvil regions
for each of two seeds (22 chunks total). Their uncompressed NBT matches the original
`Generator.decorated` → `parked_data` → `write_bytes` output, including every part of the platform and an empty chunk beyond it.
The test also checks that request order doesn't affect the resulting platform,
that existing slots aren't changed, and that a features-stage chunk is not
streamed as a full chunk. Run with `CALCITE_TEST_FEATURE_FACTS` and
`CALCITE_TEST_SURFACE_ASSETS` set to the same local assets as in the
[placed-feature tests](JAVA-PLACED-FEATURES.md).

To regenerate the reference hashes, place `java/tools/native/void_chunk.calx`
at `src/void_chunk.calx` in the pinned original checkout
(`2246d8100a78d9ab7784a3907e5d95fb0e051c80`), build that target in release
mode with the pinned Calx compiler, and run the result where
`oracle/jars/server-26.4.1.jar` points to the verified local bundle. The
native helper writes only hashes to stdout.

`VoidChunkFinalizationTest` writes and reopens a staged 3×3, finishes the
center, reopens its Anvil save and encodes and decodes its chunk-with-light
packet. The uncompressed NBT matches the original across 10 cases on two
seeds: the origin, a platform edge and corner, an empty chunk lit beside the
platform, and a distant empty chunk. Missing or edited inputs and occupied
output slots are rejected.

For these hashes, copy `java/tools/native/void_lit.calx` to
`src/void_lit.calx` instead. The original generator deserializes its parked
chunks, finishes the center, initializes the saved 3×3 through the native
`LightService`, and saves the center with `saved_bytes`. The hashes are of
the uncompressed NBT payload.

## Reopening a bounded Void save

Before creating `level.dat`, call `writeNewWorldSettings` on an exclusive
new world folder. It writes the stock Void Overworld settings with the
generator's seed, structures and bonus chest off, and the normal Nether and
End settings. It publishes only a complete new file and does not replace
existing metadata. The folder's filesystem must support hard links.

Write the initialized spawn metadata with the existing `LevelDatFile`.
Park and finish the desired Overworld cohort, targeting
`dimensions/minecraft/overworld/region` for the finished chunks. The ordinary
`SavedWorldStart` reads this save on restart. Its spawn preload still needs
every column in its usual radius to be FULL and lit; it does not generate
missing terrain or supply the ungenerated Nether and End.

`VoidWorldRestartTest` pre-generates 81 FULL chunks around the platform
and opens the world in two separate JVMs. Both go through ordinary saved spawn
placement and decode the same chunk packet. The save files are unchanged;
only the ordinary `session.lock` may be created. The level and generator sidecar
also match `java/tools/native/void_world.calx` byte for byte after gzip
decompression (the gzip streams themselves differ). For regeneration,
compile the helper at `src/void_world.calx` with the pinned native checkout,
then run it in a disposable directory with the same local server bundle.

## Owner-requested missing Void frontier

An explicitly locked, noneditable `SavedWorldStart` can open a
`VoidChunkFrontier` on its owner thread. The lease checks the exact stock
Void generator settings and seed. The caller issues a full-chunk request,
stages it, and commits only if the demand still belongs to the holder.
Canceling or replacing the request discards the staged result without writing
anything. Existing valid FULL columns are returned as existing, not rewritten.
A damaged region or record, orphan stream, partial or edited neighbor, or
entity/POI sidecar for the new center is not treated as absent.

The target must adjoin at least one existing canonical FULL Void column.
Only its 3×3 is used: present neighbors must retain their canonical blocks
and biome palettes, missing ones contribute detached canonical terrain, and
none of them are written. The owner rechecks the original slots and sidecars
before committing exactly one previously unused Anvil slot; an uncertain
write fences the lease. The result is about storage, not a grant to send the
chunk, advance its ticks, or enter gameplay. The existing packet reader
continues to read chunks only; the launcher and gameplay owners do not
request frontier generation.

`VoidChunkFrontierTest` saves the cross-region column (-1, 0) beside
(0, 0) and matches the native NBT and reopened chunk packet digests.
It also checks cancel/reissue, changed slots, edited neighbors,
bad records, and orphaned streams. The native `void_lit` witness sees
nine initialized columns and no lit center on canceled demand, then only
the center lights when requested again. It distinguishes a newly lit
packet from one constructed after reopening its stored chunk, because the
empty-light masks available to the live engine aren't saved in Anvil.

### Opt-in ticket and sender composition

`TicketedVoidFrontier` composes a single chosen frontier with an explicit
`ChunkDistanceManager`. After settling the graph, the owner stages and
commits only a current level-33-or-better demand. The holder serial alone
is not enough: a pending holder can return with the same serial. A separate
epoch changes when its published hold crosses back into FULL range, so a
lost demand discards both uncommitted work and delayed readback. If the
first demand already committed, the next demand reopens its existing
save instead of republishing it.

Commit is not admission. The owner accepts a reopened saved packet only
for the same FULL hold and independently attaches the eight FULL neighbors
from their saved data. Level 32 plus those nine current bodies queues a
saved-light answer. Another outside-tick boundary rechecks the same
ticking demand and neighborhood before announcing readiness to
`PlayerChunkView`. A demotion from 32 to 33 can invalidate this answer
without invalidating the durable FULL load. Losing the original save
lease invalidates pending readbacks and cached packets even if the ticket
is unchanged; a new lock on the same folder doesn't revive them.
`ready()` only reads the
already admitted snapshot, never stages world generation or opens files.
There is no entity attachment, dynamic light service, edit/clock
integration, or change to the listener or its defaults.

`TicketedVoidFrontierTest` uses real distance tickets, the locked Anvil
writer, saved readback and the batch sender. It tests stale work even
when the holder serial is reused, a stale neighbor load, an interrupted
ticking hold, refusal to consume a second pass at the same boundary, and
the exact native **reopened** packet as the only column in the batch. It
also closes the lease with a still-current ticket and confirms no cached
packet or delayed readback can escape after closure.
