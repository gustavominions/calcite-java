# Stock flat dry plain-rail topology

Native `BaseRailBlock.onPlace` lays an ordinary rail through
`RailState.place`: its potential neighbors release nonreciprocal soft
connections, it chooses an axis or corner from the neighbors able to join,
then its two chosen neighbors are made to join back where they can. An
unpowered ambiguous junction's order is northwest, northeast, southwest,
southeast. Native same-type plain flat rail shape edits do not rerun
placement; a superseding nested root shape write suppresses the original
outer publication.

The ordinary stock editor already admits an air-to-plain-rail state edit.
It now has the bounded held flat layout source for that existing operation:
only dry normal rails, flags 2/3, a known 5×5 same-column flat footprint
over rigid ordinary stone, a stone underside, and open air above. This
proved inert shell contains no signal source, powered/activator/detector
rails, slopes, water, block entities or unrelated receivers. It is not a
general placement, power, removal, cart or movement owner. Missing,
unsupported, dynamic and wet states retain the old generic editor behavior
without the new reciprocal shape effects.

The Java projection implements the native reciprocal read order, capacity
test, six flat shapes, input-shape fallback and unpowered corner order,
then visits chosen endpoints in native shape order. In this shell only,
where no other callbacks can mutate the source, the final same-column
blocks commit through one existing physical terrain/light step. If the
root shape was superseded, its inner flags-3 update publishes before any
changed reciprocal endpoints with the native requested state as its
previous state; otherwise the changed endpoints publish first and the
original root flags-2/3 update last. No additional interaction, item use,
power signal, minecart, removal, drop, sound, game-event or scheduled
source is introduced.

## Source and physical proof

`reproduce_stock_plain_rail.py` verifies pinned `world/rails.calx`,
`worldgen/signals.calx`, `worldgen/survive.calx`, and the native
`server/level.calx` superseded-publication guard. It inserts the actual
native RailState read/place/connectTo and BaseRailBlock.onPlace code,
imports the real native power and rigid support predicates, and uses
native Facts with the exact authored four-member rails tag. The optional
third argument verifies that tag in the actual nested official 26.4.1
bundle (SHA-256
`fa33f7e0ee5381b318e70b3a0a96a73ea420c75355ac77e9ae69933491585a99`).
The held local adapter calls the original same-type onPlace body and
records its recursive/superseded publications; it does not claim a full
native Level, signal or cart simulation.

Native compiler d41d6e11. Reference TSV SHA-256:
`3f060d75b9921d151680f3e0821b3471ba2e0712a1761ce13af0b577ba37f666`.
1,536 cases cover six requested flat rail shapes, sixteen cardinal masks,
eight existing loose/retained/saturated reciprocal connection geometries,
two flags, all straight/curve/ambiguous outcomes and exact publication
order. The native adapter checks actual absence of signal and the actual
rigid stone support, and only executes the no-cart/no-slope source.

`StockPlainRailTest` drives 48 real held air-to-plain-rail writes through
the ordinary production `OnlineWorldFactory` and terrain editor,
covering all six initial shapes, all masks, all eight contexts and both
flags. Eighty-four exact previous/state/flags publications match native.
4,800 actual rail/shell cells survive physical cold readback, plus a
100-cell obstruction control that retains the pre-existing center-only
write and no additional reciprocal update. The existing stock RNG, item
roster, pending queues and local effect sink remain unchanged. This is a
scoped ordinary held source proof, not whole rail lifecycle or
whole-server performance/parity.
