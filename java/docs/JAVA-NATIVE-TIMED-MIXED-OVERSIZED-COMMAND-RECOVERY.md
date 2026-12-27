# native timed written-past: mixed oversized terrain and stock command storage

CAL-3247 / CAL-3267 (#1838), native 0a957126. The preceding
standalone timed newest-oversized terrain slice now admits
exactly one additional already-owned ordinary saved target:
`data/minecraft/command_storage.dat`. It uses the existing
current GZIP DataVersion/data/contents validator, canonical
entry paths and compound rows, exact raw before-image/SHA
and strict file mtime > marker milliseconds. The terrain
continues to use the native signed slot-second >= marker,
strictly newer LastUpdate fallback retention, and distinct
oversized suppression predicate. No other namespace, player
file, other saved data, new/missing file, provider, external
terrain or generic path is admitted in this mixed slice.
The existing older homogeneous and readable mixed scopes
are not changed. A separate UUID-primary mixed oversized
slice admits player-only plus terrain, never command+player,
and strengthens its cross-file fences.

The combined source has one complete ordinary saver and
its exact journal, original command body, raw terrain slots,
original MCA before-images and independently checksummed
command-storage, terrain and oversized-newer sidecar sections.
The initial retained order and oversized suppression subset
remain exact through interruption: an earlier body resurfacing
with a later file/slot timestamp is not a newer save receipt.
No new file allocation, execution of a saved command,
interpretation of unknown data or relaxed ownership.

Before the only differing command file is published, after
its before-image hook, all existing inline terrain endpoints
must still match the prepared raw slot images and world/
dimension Anvil pins, and the command file must still match
its exact current before-image. At each subsequent region
publication after the hook the command body's exact selected
after-image and all world/dimension pins are rechecked.
Before/after final durable region sync (including the final
before-image hook), the expected command and inline terrain
bodies and pins must still match. An uncertain partial cut
retains the exact original journal and existing witnesses,
never retires or silently overwrites an unexpected body.

The JDK21 fixture warms an existing ordinary minecraft
command file and untouched sibling using the actual
StockCommandStorage owner. Two real command writes
(entry/path=10 then removal) and six actual
StockChunkStorage.save readable terrain writes produce the
eight real, durably journaled frames in their production order.
The Java live owner intentionally refuses oversized producing
bodies, so the fixture appends one valid native format-2
whole frame with four current compressed oversized records
to the exact closed source prefix (33,600,000-byte valid NBT
array per body); the original eight-frame prefix is checked
byte-for-byte. It does not change the live producer or claim
native binary execution. Two MCA regions, header-newer
suppression, LastUpdate-kept omission, two readable fallbacks
restored, two ordinary siblings, exact retained signed header
timestamps, untouched neighbor and level.

Three command earlier/equal/later mtime cuts exercise private
copy and actual cold owner state (including retained entry or
its removal and the unchanged sibling). Four killed JVM
cuts include actual command publication before region,
first durable MCA before the second, journal moved before
archive, and exact original command/terrain resurfacing under
later timestamp. All seven original raw witnesses, original
command body/MCA and complete oversized-containing journal
are exact. Eighteen integrity controls include unsupported
namespace/other file classes, missing/bad/extra command schema,
unknown or damaged kept/current bodies, changed witness and
command/terrain/pin drift during the first file callback,
later region callback or last before-image callback.
This is bounded source-derived physical Java proof, not a
native runtime or power-loss simulation, and not full #1838.
