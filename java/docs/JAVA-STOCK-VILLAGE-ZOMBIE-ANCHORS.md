# native abandoned village zombie villager anchors

All ten official abandoned-village jigsaw villager templates
(desert, plains, savanna, snowy and taiga; nitwit and unemployed)
now use the detached native loaded-and-finalized body owner,
rather than synthetic position-derived finalization. The
existing ordinary template placement reads the authored
VillagerData (already finalized) and legacy saved body. It
preserves the actual health, motion, on-ground flag, fire,
persistence, empty gossips and conversion defaults.

Native loading calls setBaby(false), materializing the
movement-speed attribute ahead of the fresh follow-range
modifier. The shared decoration random draws follow bonus,
handedness, pickup, baby, possible jockey, doors, armor and
ordinary weapon in native order at zero special difficulty.
A fresh baby's jockey draw is short-circuited exactly;
the unsupported new mount is explicitly refused, never saved
as an unmounted replacement. The ordinary naturally drawn
unenchanted stock sword/spear/shovel uses the existing equipment
codec. The private seeded body random after UUID draws the
reinforcement and knockback resistance modifiers. No additional
living-body admission, mount, conversion, live AI, commerce,
arbitrary equipment or custom template data is introduced.
The existing no-finalization igloo owner remains separate.

`java/tools/native_stock_village_zombies.calx` opens the actual
official server archive and native registries, then executes
the complete three-row palette and actual jigsaw replacement
processor and WorldgenMobs with the stock decoration's normal
zero-local-bonus occasion. Its native reference is Calx
`0a957126` built with compiler ff3 (executable SHA-256
`310ba01f18f4dd9092e26ff827bc372b4a5d10682a46e3081c5b5549658df47c`).
The Java `StockVillageZombieAnchorsTest` executes the same stock
jigsaw elements against nine-column stone terrain, in 32 cases
(eight seeds/signed chunk starts, all four rotations). All
320 whole resident bodies (20 babies, 28 left handed, four
actually generated weapons), all 524,288 center block states,
288 ordered entity lists and both subsequent random streams
match native byte-for-byte. Each palette cuts exactly two air
cells in the stone while its structure-void jigsaw remains
untouched. Complete 2,433,856-byte native transcript SHA-256:

`7c01ed3b01b14f4fe7994830eadf5b29cb1cbb85d3a21bd35c21c12c56a5ecf3`

The same Java generated regions go through existing full
storage preparation and lighting, write 32 FULL terrain
records to actual MCA, close and reopen their raw bytes,
decode every terrain state, and preserve the tick rows.
These 193,888 bytes including lengths have SHA-256:

`80056396155e181fe251a7d9f1c5b14b22cf20aac34ca94a72af33ab18906708`

The independent entity-sidecar owner validates each destination,
writes all 32 actual entity MCA records, closes/reopens and
checks the raw bytes and typed rows. The 334,368 bytes including
lengths have SHA-256:

`2e71719786fdf774ac80d0e390a7e925f96040dab80814d88df56a16d82575b7`

Physical Java cold evidence is a real full terrain and entity
sidecar round trip, not a native MCA file layout claim. The
raw native witness independently proves the authored geometry
and body bytes. Three mismatched source controls consume no
random or entity; an actual source/positive new-mount stream
refuses instead of adding an invalid detached row. Set
CALCITE_TEST_FEATURE_FACTS and CALCITE_TEST_JIGSAW_BUNDLE, pass
the raw native transcript optionally, or use the pinned hashes.
