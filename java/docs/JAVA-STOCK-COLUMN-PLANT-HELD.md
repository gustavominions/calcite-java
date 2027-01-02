# held stock column plant source and vertical ceiling

Pinned Calx: 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

The existing stock selected cactus, sugar cane, bamboo and bamboo
sapling sources now share the actual level's native FULL(true) cache
receipt. The current held source and each real held read must match
their owner. Cactus/cane keep their original native ordered
height/survival reads and level RNG. Bamboo retains the current
direct same-column read order. The receipt is settled before the
first setter, or at the end of an actual quiet read-bearing tick.
Both lower-leaf publications remain before the conditional stage
float on the live level RNG; no speculative worker or RNG reorder
is introduced.

There is one actual behavior correction: where the selected source
is at the maximum valid Y, the vertical upper block necessarily
cannot exist. Native grow_cane/grow_cactus tries the upper setter and
ignores its false result there, advancing or resetting the existing
source age through flags260. Java now does the same only when that
exact build ceiling is known from the real held source and its read
receipt has been accepted. The upper setter is still refused by
the existing editor. No other refusal permits a subsequent age
write. Native bamboo_grows likewise writes its two lower leaves
before the conditional stage float and the necessarily false upper
setter. At that known vertical boundary the existing lower-cell
writer preflights still apply; the upper attempt still cannot place
a block. The old scalar path, unavailable or unsupported inputs,
permission/holder/editor failures at valid Y, and all generic
writer flags and checks are unchanged. This does not generalize
failed plugin guards or other partial setter continuations.

The native stock_column_plant_held.calx executable is a lightweight
source projection. It uses actual native LegacyRandom and ChunkReads,
independent native selected positions/precipitation, the source
height/survival/leaf and draw sequence, and the actual known invalid
vertical boundary; not a full native Level/terrain writer. Earlier
stock-column-plant-native and stock-bamboo-source-native full
source-extracted decision matrices remain independent of this.
Projection SHA-256: `2c429d2f1f914f4dfe7470b0a6630cf362e84e05a801565f8d74164120fd3820`.

StockColumnPlantHeldTest runs 25 actual normal weather-selected
source turns against this projection. 18 changed, 29 ordered
physical writes, 12 flags260 ages (6 at the actual vertical
ceiling), 2 registered flower states, 6 valid new heads, 8 lower
bamboo leaf edits (4 at the ceiling), 27 actual ordered rank33
UNKNOWN receipts and expiry, and 132 physically cold reopened
cells. Every bamboo lower write's actual live random cursor
precedes the conditional stage float; every upper publication
and final source cursor match. An additional real in-height
editor refusal is exercised with a preserved physical orphan
block-entity row at the intended AIR target: no upper or hidden
age write occurs, and the existing row remains after cold reopen.
No terrain acquisition is done by any selected source.

All previous local regressions pass: 1,525 exact native cactus/cane
decisions, 7,879 ordered reads and 1,156 age-transition gates;
54 physical local turns; 8,720 exact native bamboo decisions,
12,666 ordered state reads and 2,634 light reads; and 30 real
physical bamboo turns with 245,760 cold cells. Scoped held
simulation and vertical-boundary correction only, not whole
native server or performance parity.
