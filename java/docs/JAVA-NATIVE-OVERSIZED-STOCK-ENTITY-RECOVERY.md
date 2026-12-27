# native oversized entity recovery: existing stock item slots

CAL-3208 (#1814), native 0a957126. Native
`src/storage/rescue.calx::kept_as_saved` compares strict
newer saved LastUpdate only for `Target.Chunk`. The
`src/test/cal_3208.calx::newest_left_out` fixture restores
the readable previous entity body even if the physical
entity slot is newer. It is not a terrain-time decision.

The admitted ordinary unmarked case uses one complete
saver with only existing current inline entity slots in
canonical stock dimension entity folders (at most 64
targets/16 physical regions). In this readable-fallback
slice every oversized newest record has a strictly older
readable same-slot journal record;
all selected latest readable records are existing inline
current data. The framed compressed source passes ordinary
record limits, but decompression hits the explicit inflated
quota. An ordinary current encoded entity body has exact
DataVersion, matching Position and one unowned stationary
loose stone item with typed same nonzero UUID, position in
the target chunk, NoGravity, item identity and ordinary
age/count/health/pickup delay. UUIDs cannot repeat across
selected slots. No different current item UUID, motion,
owner, components, rider, custom item/entity, relocation,
missing slot, external/orphan sidecar, other target family,
marked/multiple saver or fallback level is admitted.

The initial current raw encoded body (every selected slot,
including ordinary readable siblings) has an independent
sorted raw SHA-256 witness in oversized-entities.bin, bound
to the attempt marker SHA and exact original journal.
Current input and archived MCA slot identity may not
change. Before any region publication, all pending and
already-published slots are rechecked after the physical
before-image callback along with exact source level and
global/dimension storage pins. The target's current
record is checked again before atomic staged region rename;
all resulting bodies are exact journal bytes. Resume only
admits exact initial raw or exact intended raw with required
kept initial slot evidence. An already-applied or resurfaced
initial body with a later region timestamp cannot turn a
readable entity fallback into a terrain-style newer choice.
Matched slots still receive the ordinary physical durability
reissue with exact kept before-image. Before and after the
durability fence all results are rechecked; the original
oversized-containing journal is kept even if no differing
body remains to publish. The private copy uses the same
initial raw witness, and never writes the source.

Physical fixture creates four existing ordinary stone item
sidecars with actual ItemEntityAnvil and its production
StockWorldRescue.entities callback under an exclusive
offline session.lock, no connected player or plugin.
Three real readable physical owner journal rows precede
two complete valid source-framed inline compressed
oversized fixture records with 33,600,000-byte arrays;
the actual durable prefix remains byte-identical. Existing
current item bodies with later header and higher item age
and count than the fallback are restored byte-for-byte,
independently of terrain. Two entity MCAs, ordinary readable
third slot, untouched same-region neighbor, terrain, current
level and backup, complete original source and raw kept
MCA witnesses are verified by actual ItemEntityAnvil cold
reads. The exact private copy and already-matched variant
also pass. Five separate halted child JVMs cover marked,
first region, all regions, moved journal, and resurfaced
original with later timestamp. Baseline refuses the positive
case on the inflated stream size quota. Twenty-seven
integrity controls include missing/external/orphan/current
item identity and schema, no readable prior with missing
physical current or superseded oversized source,
mixed/marked/multiple saver, missing
level/pins, unknown raw, changed/missing kept image,
witness/log drift, raw/pin drift during callback, and
pending/published cross-region drift.

This proves the bounded ordinary actual-stock source
branch, not full literal native CAL-3208 recovery of
arbitrary entity lists, missing/damaged/external chunks,
different levels, multiple mixed saver files or providers.
Plugin file deletions remain out: the local PluginDataStore
has no native individual-file tombstone journal owner.
The marked timed multiple-journal native #1838 fixture
remains partially implemented and explicitly separate.

A separate later no-readable-prior observation slice is documented
in JAVA-NATIVE-OMITTED-STOCK-ENTITY-RECOVERY.md. It admits only
exact existing read-only current slots, not missing/current
external or arbitrary bodies. The readable replacement behavior and
prior witness format above remain unchanged.
