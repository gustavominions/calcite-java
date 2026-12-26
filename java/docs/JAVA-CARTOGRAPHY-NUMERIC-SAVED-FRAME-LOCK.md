# Scoped LOCK: native numeric saved frame icon replacement

Native `MapData.read` decodes frame position, rotation and entity
key through numeric codecs. A repeated frame position replaces
the frame-index row; a repeated decoration entity key separately
replaces its live icon without changing the key's first insertion
order. Native `locked_copy` keeps those current decorations but
copies no frame index whatsoever. The durable locked map thus
has none of the old frame rows and, after a cold reopen, none of
their icons.

The earlier scoped saved-frame LOCK now consumes the same
strict bounded numeric frame projection already used by ordinary
saved-map display, instead of requiring only IntTags and unique
positions/entity keys. This includes valid bounded partial
positions (first three numeric values), mixed file-form lists,
native numeric casts, and saved decoration key replacement.
Only the existing actual cartography result owner retains that
exact copied live projection. It requires the same stock
dimension, nonempty bounded frame rows, at most one canonical
literal saved banner, unchanged runtime projection, no guest
marks and no observed physical frame source/unproved draw.
The strict projection rejects unreadable rows, unknown extra
fields and oversized positions; it does not take the permissive
direct partial-row path. Generic result admission is untouched.
Saved frame entity keys are only icon keys, never actual entity
pairing or lookup authority. Copied frame-icon maps still fail
the physical fixed-frame admission until a real cold reopen.

`StockCartographyTrackingLockOwnerTest` adds three actual FULL
Anvil table cases with seven numeric saved frame rows: byte/long
arrays, fractional and mixed numeric positions, bounded
overlength partial, wrapped/negative numeric saved keys,
duplicate entity key and duplicate block position with a
different entity key. Six live frame icons remain. A passive
source makes and retains one ID even with a full inventory,
then consumes the inputs once on actual take. Native and Java
live holder and ordinary rejoin packets both carry six old
icons; the actual saved new map has no frame index and the
cold reopened player/map packet has no old icons. Existing
physical/nested observed frame sources, dynamic marks,
unreadable/extra/oversized frame rows still refuse. Source
files remain byte-identical.

The native `stock_cartography_numeric_saved_frame_lock_fixture.calx`
round-trips file-form NBT (including a valid partial-position
diagnostic), uses actual `Menu.click`, `MapData.read/locked_copy/pack`,
and live/rejoined/cold packet writer. Native stdout equals the
Java `--native-numeric-frames` output: 24 observations,
297,035 bytes, SHA-256
`4a77efe27c3d9bd1f17899cafdb11d362d4c4840178280122a3f44ae16a27004`.
Ten focused owner/cartography/recovery tests passed; earlier
saved canonical frame, banner order, retained map and variant
positive witnesses remain exact. No live frame owner or
recipient/permission expansion is claimed.
