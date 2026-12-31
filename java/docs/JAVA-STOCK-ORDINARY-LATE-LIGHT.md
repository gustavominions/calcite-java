# ordinary parked late decoration over a saved light cut

Native `Generator.late_data` (CAL-2884) overlays an already decorated
parked body on the server's latest compatible partial save. The
decorator owns the block changes, heightmaps and pending work; the
latest server save owns the stage, times and complete SavedLight cut.
The saved layers are not the brightness data used by the generating
region. Native takes the **whole** latest saved-layer set when present.

Java supports rebase over an ordinary newer FEATURES/INITIALIZE_LIGHT
save without light. Previously the same existing late delta refused a
compatible server save for the sole reason that opaque light layers
were present. The normal save race is distinct from the prior marked
retrogen light path.

`LateProtoDecoration.overNewest` now recognizes only the existing
already accepted ordinary no-light late delta and an exact canonical
current partial source in the tested pinned dimension bounds. The latest
server-owned light cut must have unique, ordered complete interior
sections and optional light-only border sections, with the original
2,048-byte layer sizes and dimension sky flag. Strip only those layers
from the newest source for the **unchanged** late-source admission test.
Then compare all consumed physical block, biome, height, mark, queue
and metadata fields exactly as before. Rebase the already computed
block changes, heightmaps, marks and scheduled rows onto the latest
section and light image, preserving the latest times/flags/stage and
unrelated unchanged source metadata. The existing physical
publication/CAS and withdrawal checks remain unchanged.

This does not modify `lateWritable`, admit the latest light as a
generation input, authorize new placement, change lighting calculation,
tick another block, promote FULL, alter entity/POI/structure ownership,
load a new region, normalize a malformed source, expand References, or
change the existing marked retrogen fallback. Current canonical
vanilla bounds are -64/384 with sky and 0/256 with their existing
dimension sky flag; the normal End proof uses that dimension's real
configured bounds.

## actual native and physical receipts

`java/tools/native_ordinary_late_light.calx` links and executes the
original native `Generator.late_data`, `RegionChunk.saved` and
`ChunkData.parse_bytes/write_bytes` with the official pinned 26.4.1
registries. The files given to that native owner are the already
accepted Java decorator body and actual newest server source. It
does not rerun the feature pass or claim native generation equivalence
from that input.

* End: `OrdinaryLateLightPhysicalTest` uses the existing stock End pillar
  cohort, inserts the valid newer physical partial save at the actual
  ticket publication seam, and closes/reopens the real MCA. Native
  late_data output: 26,632 raw bytes, SHA-256
  `d484ec35d64c443d6809eff75504d4a661f62dcbc1bdc815a476b01bbc16a318`.
  All 65,536 block states, 65,536 authentic block-biome values, six
  heightmaps, stage/times, empty queues/marks, structures and four
  exact block-light layers (including both borders) agree. The
  original physical source still retains its Java transient
  `noise_biomes`, extension fields and zero light flag, which the
  native serialization does not emit. This comparison is of the
  native-owned data, not raw document identity.
* Overworld: `OrdinaryLateLightRebaseTest` uses the existing dry
  FeatureRegion block edit, mark and block-queue owner, and writes
  current before/latest/rebased documents through the actual Anvil
  file owner. This is the isolated merge and physical cold round trip,
  not a second whole-generation/ticket execution. Native late_data
  output: 15,009 raw bytes, SHA-256
  `b205e7a7f7d89bd7ecd8c08eb4bd16c216468e71c06d9a6bdafabda4b64f9642`.
  All 98,304 block states, 98,304 native block-biome values, six
  heightmaps, exact pending mark and tick, structures, stage/times
  and four saved sky/block light layers agree, with exact Java
  physical cold bytes. Changed terrain, changed foreign source and
  FULL stage refuse; the original lateWritable rejects this opaque
  light as an initial source.

Reproduce native outputs using one capture directory per case. Run
the physical test with its output directory as an optional single
argument, or run without arguments to compare the checked-in gzip
native receipt. Compile the native fixture with pinned compiler
d41d6e11 and invoke it in that directory with
`oracle/jars/server-26.4.1.jar` present; no argument for the End case,
`overworld` for the Overworld case. Its stdout is the raw native
ordinary partial save. Reproduction uses the actual native source,
not an extracted source adapter.

This corrects the existing ordinary storage handoff, not a performance
claim or whole-server parity claim.
