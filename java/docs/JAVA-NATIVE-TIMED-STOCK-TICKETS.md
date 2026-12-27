# native timed written-past recovery: existing stock dimension ticket files

CAL-3247 / #1838 at native 0a957126. Native
`storage.rescue.older_than_world` compares nonempty ordinary
file modified milliseconds strictly greater than timed mark
modified milliseconds. Native `world.tickets.saved_id` names
`chunk_tickets` in a dimension's saved data. `TicketStorage.pack`
writes persistent active and then deactivated rows, in their
iteration order; each packed row has canonical type, int level,
int[2] position, and a long ticks_left only when nonzero. Empty
ticket data omits the default tickets field.

This recovery slice admits only the exact existing current
GZIP file in the three ordinary stock dimensions:
`dimensions/minecraft/{overworld,the_nether,the_end}/data/minecraft/chunk_tickets.dat`.
Its canonical current DataVersion/data is empty or has precisely
the stock list: minecraft:portal level 30, bounded in-world chunk
coordinates and omitted zero or positive long counter <=300;
minecraft:forced level 31 only with no counter. At most 256
different anchors, no duplicate same-kind/position, extra fields,
partial/numeric/alias/custom types or foreign dimensions. The
existing portal owner can retain forced rows but cannot mutate
them. Accordingly the exact ordered forced subset must match
every accepted journal cut and the current physical body, even
for a retained file. No added, removed or changed forced anchor
can pass this validator. It never activates or creates a ticket,
changes chunk demand, grants a terrain read or adds a new
path/provider authority.

Existing Anvil world pin checks remain. The same exact dimension
storage pin refusal is now applied to each timed stock ticket
file, including an already newer retained file and a resumed
attempt, even in a file-only journal without region records.
Unknown dimensions, external storage providers and missing
current files remain refused. A sorted independent chunk-tickets
SHA section extends timed-past.bin; earlier formats unchanged
when absent. The existing immutable marker/level/lease and
original raw before-image, current original versus exact intended
journal image, durable publication and retirement rules still
apply.

The physical JDK21 fixture opens the real stock dimension storage
in Overworld, Nether and End and uses the actual portal ticket
graph and StockTicketSave. In each existing canonical file, a
real loaded center portal ages from 1 to 0 (omitted field) and
then expires; additional portals at their native 300 timeout
remain pending while not FULL, and the existing forced row is
unchanged. Two actual map-free ticket checkpoints per dimension
produce six independent synced exact file records. The fixture
captures the actual journal cut before orderly shutdown, verifies
its preserved prefix and simulates interruption at that cut.
Earlier/equal/later actual file mtimes, private/cold stock ticket
decoding with no ticket activation, resurfaced raw original at
later mtime and real interrupted first publication all preserve
the exact before-images, journal/witness, level and physical
regions. A separate actual last-portal expiry fixture writes an
empty canonical data compound, still a nonempty physical file,
with exact complete private/cold recovery. Twenty-eight
malformed, duplicate, changed forced row, positional bounds,
foreign path, empty/missing file, global/dimension provider pin,
unknown-current, kept-before-image and witness refusals preserve
the physical input and journal. Source-derived physical stock
Java proof, not a native binary or power-loss claim.
