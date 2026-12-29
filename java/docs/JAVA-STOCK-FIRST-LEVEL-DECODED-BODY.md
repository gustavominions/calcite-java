# D2670 ordinary startup decoded column

An ordinary no-rescue reopened stock world already reads current Anvil
NBT for existing persistent FULL ticket demand while the first
`level.dat` saver is outstanding. The exact current lit column's
strict palette, biome, heightmap and light decoding now takes place
there as well, privately, with the same SavedChunkFeed stock decoder.
No packet, holder, POI plan, tick queue, entity or write authority is
issued during this preparation. Only unkeyed ordinary stock registry
inputs without block entities, structures, retrogen, upgrade/blending
data or light/section correction qualify. Unsupported or invalid
inputs keep their original decoder/recovery path.

There are at most 32 private bodies and a conservative 32 MiB
owner-wide decoded charge (64 KiB per column and per section), separate
from the existing 16 MiB raw NBT receipt bound. The actual ticket
reader retains its physical reread, exact raw comparison, current
generator and admission permit checks after the first saver. A changed
or newly canonicalized body is discarded; withdrawn demand does not
consume a receipt. Only then is the packet built, the actual tick
codec used, and the private body passed once to the existing
Full.lightingBody caller. A second call decodes freshly; the mutable
live body is never cached for another owner.

`OnlineFirstLevelDecodedBodyTest` holds the real accepted first saver,
prepares the factory with 25 actual current FULL demand rows, and
captures 20 private bodies (32,768,000 bytes conservative charge).
The ordinary owner consumes 19, rejects one externally replaced raw
record, and uses the normal path for unheld, unlit and budget-excluded
bodies. Withdrawn demand cannot consume a receipt. Packet and live
body comparisons use the ordinary decoder; mutating a transferred
body cannot change a second decode. The physical primary, backup,
ticket file and region records are checked, closing and cold reopening
the world without rewriting the body.

The native fixture
`java/tools/reference/stock_first_level_decoded_body_fixture.calx`
reads three actual physical fixture MCA records with native
`storage.region.stored_in/unpack` and `ChunkData.parse` and verifies
`parse_bytes` has the same native canonical output. The native and
Java source/body receipts compare 294,912 block states, 294,912 biome
values, 294,912 sky/block light bytes, four saved heightmaps per
column, and raw NBT hashes. The three-line reference TSV is
SHA-256 26bc31a184d1efe9f191468bf2d23cbf0078cdcaa0db59a721f06f658e4e73ca.
To reproduce, run the Java test with an empty temporary output
directory as its only argument, compile the fixture against pinned
Calx, and pass that directory to the native fixture executable.

The native D2670 first-saver CPU/read overlap is now supported in
this existing admitted ordinary local owner. Native public Done or
play before durable completion, general sharded/threaded read
handoff, provider/guest/replay/hot worlds, and the new decoded body
lane with a recovery journal are not claimed. No startup wall-time
speedup is claimed without a matched timing run.
