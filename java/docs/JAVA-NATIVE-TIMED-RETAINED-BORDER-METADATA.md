# native timed written-past: retained level and ordinary border geometry

CAL-3247 / #1838, native 0a957126. This separate stock saved-data
slice uses the native strictly-later millisecond test for ordinary
nonempty files. One complete ordinary marked saver must contain
exactly level.dat followed by one and the same already-existing
`dimensions/minecraft/{overworld,the_nether,the_end}/data/minecraft/world_border.dat`
in each batch. A legacy root border, custom realm, mixed metadata,
different dimension across batches or a missing/incomplete pair
is refused. The current primary must already equal the latest
journal level and be strictly later than the mark. The read-only
backup must equal the immediately preceding journal level or
single-pair header-known prior, with exact immutable level
metadata across all cuts. No differing level or backup write.

Native `world.border.Border.pack` emits exactly nine fields:
six doubles (center_x, center_z, damage_per_block, safe_zone,
size, lerp_target), two ints (warning_blocks, warning_time)
and one long (lerp_time). Only current GZIP DataVersion/data
and an exact stock pack round trip are admitted: finite in-range
center and diameters, nonnegative warning and damage values,
stationary target equals size with zero time, and moving
distinct target with positive remaining time. This slice changes
geometry and warnings only; exact damage and safe-zone fields
remain invariant at every journal generation and physical cut.
No calcite:world_settings or other fields, numeric aliases,
default fill, dimension authority, or new simulation tick.

The physical dimension must be declared in current stock
world_gen_settings.dat with its ordinary matching dimension type;
an orphan canonical filename or changed/custom type is not an
owner. The world and dimension Anvil pin fences apply in preflight
and are rechecked immediately before differing bank publication
after the before-image callback, and before/after retirement
(including retained files and resumed cuts). Worldgen settings
are read-only, never written by this owner. The shared exact
level + backup witness is unchanged; a separate sorted
world-borders SHA row binds the original raw border file.
Previous sidecar formats are byte-identical when the family
is absent. All paired metadata's exact resulting file bytes
are also rechecked after the final marked before-image callback
and before/after durability retirement so a later physical drift
cannot be silently archived.

The JDK21 physical fixture uses the three ordinary dimensions
and corresponding actual Anvil bodies. Real StockBorderCommands
and live MultiDimension owners publish center, size, and warnings
through StockClockSave. The first stationary body is 2000 at
(21.25,-36.5), warning blocks14/time160; the next real moving
body is 1850 toward1000, 17 ticks remaining, new center
(-60,71.25), warning4. The non-op path remains refused, packet
publication is dimension-local. All actual grouped pairs bind
exact raw level/border journal bytes. Nine earlier/equal/later
fixtures across all three dimensions, separate single-header
checkpoint and three actual resumed cuts including interrupted
publication and resurfaced original raw bytes with later mtime
verify exact private/cold stock-owner geometry and no new
lerp tick/update on open. Other dimension borders, rules,
weather, clocks, regions and worldgen remain byte-identical;
the clean banks and in-place backup retain their timestamps.

Fifty-two malformed, range, embedded settings, damage/safe-zone,
pair/path, level/backup, orphan/type/pin, unknown/current/kept,
witness and concurrent-drift controls preserve input. These
include a dimension pin or changed bank appearing during or at
the final before-image callback and a pin appearing during a
resumed cut. Source-derived physical Java proof only; no native
binary or power-loss proof, general local settings, mixed
metadata, or complete #1838 recovery claim.
