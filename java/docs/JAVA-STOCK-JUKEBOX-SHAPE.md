# native detached stock jukebox container topology

The native JukeboxBlock.updateShape recomputes playlist_mode
from the actual block above, for every changed neighboring
direction. Java's detached stock template/tree shape dispatcher
previously had no JukeboxBlock branch and either skipped the
update or refused a strict edge traversal. It now uses the
authenticated stock jukebox_containers block tag, the actual
stock block-entity factory kind, and the ordinary single-chest
requirement, preserving the existing has_record property.

This is a material/block-state topology owner only. It does
not activate a jukebox block entity, change a record, offer
music playback or admit a playlist, container tick, inventory,
live actor or other gameplay owner. The existing ordinary
local saved jukebox path remains unchanged.

`native_stock_jukebox_shape.calx` calls actual native
update_shape with real stock states across the entire official
container tag: normal/trapped chest and all eight copper chest
oxidation/wax types. Each has all three chest halves, all four
facings, dry/waterlogged variants, both current mode and
record flags, and all six directions. Seventeen genuine stock
excluded blocks exercise the negative gate, including other
ordinary container block-entity kinds not in the tag.
The Java test executes the actual detached shape dispatcher,
with 6,168 scalar checks and unchanged RNG.

The independent physical cohort places all 120 dry chest
states, including correctly paired left/right companions,
and eight excluded dry stock blocks at separate signed
sites in an ordinary held region. It invokes the existing
actual template edge-pair owner with the same native
update_shape order. The FULL storage owner then lights,
saves to MCA, closes and reopens its local terrain, compares
all block states and the native waiting DUMMY markers.
The test is a held static stock shape witness, not an
assembled official template that authors a jukebox; the
physical cohort never loads or activates a jukebox block
entity. It is deliberately dry rather than adding fluid
tick or playlist behavior.

Native source Calx `0a957126`, compiler ff3 SHA-256
`310ba01f18f4dd9092e26ff827bc372b4a5d10682a46e3081c5b5549658df47c`.
All 6,168 scalar result words, all 16,384 physical terrain
states, 128 dry edges, both next RNG words, and all 334
ordered waiting DUMMY marker values are exact. Native raw
transcript SHA-256:

`f0f11dbf1fefa1c96e6357ad7d17e67ae05aec5945939fe07d25fceeb70923b9`

The existing unrelated packed-marker compound key order
differs from the native raw encoding, and is not changed
by this shape port. The Java 108,292-byte transcript keeps
its existing marker key order, with pinned SHA-256:

`8cf613c0ad6bc4942f3e77b98083ded2f48fb4088f4db21d14a541ea8ac69034`

The Java actual physical FULL 44,966-byte record closes
and reopens byte-identically with all those terrain states,
pending entity values/order and schedule rows:

`d2c822fd9c6b16bfd1a93f28ba06c5b820c4b6dddb75ebd1ef873c932565fb0b`

Set CALCITE_TEST_FEATURE_FACTS and optionally pass the
native raw transcript to `StockJukeboxShapeTest`. Without the
native input the pinned Java shape/marker and cold hashes
are independently checked.
