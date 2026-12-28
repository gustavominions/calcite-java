# CAL-3208 ordinary mixed oversized spatial recovery

Native ellipog/calcite ce8dc1871f7badda4a3433c6167e6df41f29f5a7 (#1814),
D2678 and cal_3208.newest_left_out. Terrain with a readable earlier
record retains its existing saved body only if the existing LastUpdate
is strictly newer; tied, untimed, missing inline slot or damaged
compressed body uses the readable record. Entities lack that terrain
clock and use their readable older record.

The previously separate ordinary stock entity-only and terrain-only
owners can now compose in one complete unmarked saver. The bounded
mixed cut requires a readable earlier inline record for each omitted
oversized terrain record, ordinary current Anvil dimension namespaces,
an existing physical region (the target terrain slot may be absent),
the same known level identity, no external/orphan files or provider
pins, and the existing typed single stock entity identity guards.
Ordinary readable terrain siblings are not subject to oversized time
preference. Entity-only and previously supported terrain-only scopes,
their original sidecars and their integrity controls remain unchanged.

The original format-2 attempt marker stays unchanged. The existing
oversized-entities witness adds a separate sorted checksummed
mixed-terrain-slots section only for a mixed cut, binding initial
signed raw header time plus exact compressed bytes, or distinct
absent-slot witness with its raw time. On resume, the current or
archived before-image must establish that exact original. A retained
newer slot cannot be substituted by the intended older journal
image, even if that image is readable. An applied fallback can be
recognized by its exact journal bytes only with the exact kept
original. Existing staging/lease/pins and physical raw-body fences
are checked across both owners and around actual region publication.
No omitted entity or retained terrain is a replacement target.
Recovery archives the complete original source and its whole MCA
before-images, retains all earlier source order and normal unchanged
level/neighbor state, and reports oversized dispositions only on
completed native recovery.

Focused JDK21 actual local fixture begins with the real ItemEntityAnvil
owner and three exact journaled stock entity rows, then extends the
same source-format journal with valid earlier and newest oversized
terrain records. Seven physical terrain slots cover newer/equal/older,
one genuinely missing inline slot, untimed, damaged compressed old
body, and a readable latest sibling. Nine physical replacements:
all three entity slots, six terrain slots, retained newer raw/header
unchanged. Private copy and cold actual SavedWorldStart recovery,
three independently halted JVMs at the marked attempt, between
physical entity and terrain publication, and after all region
publication; original journal, mixed witness, MCA, level and neighbors
verified. Three controls change the retained header before resume,
during the before-image callback, and the archived original after
publication; all refuse with the complete journal intact. Existing
pure-entity 5 killed JVMs and 27 controls and pure-terrain full suite
also pass with the same candidate.

Native broad mixed level changes, arbitrary entities, unrelated
damaged header repair, omitted-only terrain in this mixed owner,
separate entity saver history, and global plugin-file rescue
tombstones remain distinct; no full CAL-3208/native provider claim.
