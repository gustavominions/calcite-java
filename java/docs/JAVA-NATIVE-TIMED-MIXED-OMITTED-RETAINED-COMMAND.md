# native timed written-past: mixed omitted terrain and retained command file

CAL-3247 / CAL-3267 (#1838), native 0a957126. The preceding
exact terrain mixture of oversized no-fallback read-only,
oversized readable-prior and ordinary inline readable
current slots can now contain exactly one already-owned
saved file, `data/minecraft/command_storage.dat`, with no
other namespace or saved target. It must have its existing
canonical current GZIP DataVersion/data/contents shape and
be readable, nonempty, exact bytes equal to the last journal
record, and have a file mtime strictly greater than the
native marker's modification milliseconds. Earlier/equal
file timestamps, a distinct (even otherwise well-formed)
later body, absent/new path, other file family, mixed player,
metadata or provider remain outside this slice. A separate
UUID-primary retained-only sibling admits only that family,
never command+player, and shares the exact time/body fences.
No differing
command file can be published by this source scope, and
there is no command execution or new namespace authority.

The native ordinary-file retained test uses milliseconds,
while the separate native terrain signed second/header and
LastUpdate dispositions remain unchanged. The initial
retained order includes the command file as kept. A distinct
sorted readonly-command-storage SHA witness combines its
exact FileTime instant (eight big-endian epoch seconds,
four big-endian nanoseconds) with the original raw bytes.
Even a same-millisecond timestamp drift on that retained
file refuses. The original raw observed file copy and its
current source instant must match this composite; the copy
itself is only byte evidence, not a new saved timestamp
receipt. Source journal latest and current required
retained choice are revalidated. Previous witness formats
remain byte-exact when this family is absent.

The file is not a replacement or durability-reissue target:
no rename, write, force or timestamp change to the actual
existing command file. Its exact current body and native
mtime/instant are checked after each region before-image
hook, after each region publication, in final before-image
callbacks and through retirement. The observed exact raw
archive copy is checked again before moving the original
complete journal; if lost, it may be copied again only
from the unchanged exact witnessed current file. Changed
observed copy refuses. The prior no-fallback terrain
read-only header/raw witness, shared MCA stage checks,
standalone observed-only MCA, global/dimension pins,
level identity and exact readable before-images all remain.
Private recovery copies the exact FileTime onto this one
specific destination file because the ordinary file copier
does not preserve source attributes. This is destination
metadata only, never a timestamp operation on the source.

Physical JDK21 proof uses the actual existing minecraft
StockCommandStorage owner, two real command saves
(entry/path=10 then 20, sibling untouched) and five actual
StockChunkStorage.save readable terrain writes. All seven
production saver frames and raw latest command/terrain
receipts are preserved exactly before appending one valid
native-format frame of six inline compressed current stock
NBT bodies with 33,600,000-byte arrays (live oversized
producer remains refused). Three no-fallback read-only
and three oversized-readable-prior keys, two ordinary
siblings across three MCA files. Native source kept
command + terrain order, separate omitted/header source
subset, nine exact initial witnesses, zero command writes
and three terrain replacements. Private and actual cold
owner state remains entry20 plus unchanged sibling; exact
command raw bytes, nanosecond instant and original file
identity unchanged in place. Standalone observed MCA bytes,
mtime and inode, read-only slot raw/header, untouched
level/neighbor, exact original observed/kept copies and
source journal are preserved.

Five actual stopped JVMs cover first shared region
publication before next, both replacement regions before
the command copy, moved journal, resurfaced original
readable terrain under a later header, and a lost command
archive copy safely recreated from exact unchanged current.
Eighteen integrity controls cover earlier/equal mtime,
older/unknown later raw body, missing/extra/foreign/mixed
saved files, retained raw/different and same-millisecond
instant drift, damaged observed command witness, first/
second/final region or command callback drift and read-only
omitted header drift. Former negative no-fallback+saved-file
controls now use a not-strictly-later file, which still
refuses; the new physical positive fixture covers only this
specific already-later exact current stock file. Source-derived
physical Java proof, not native runtime/power-loss proof or
full #1838/command authority.
