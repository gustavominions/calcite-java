# local interactive menus

The local ticketed host can offer a one-use `LocalStockMenu` through
`PreparedCohortService.AfterTick`. Name the admitted player's UUID and current
selector-entry number. The player must be loaded, alive, out of spectator mode,
not waiting for a teleport, and have no other screen, cursor or personal grid.
No new login or network command opens one. Recording and guest calls are not enabled.

This ports part of Calx #1781 at `0a957126`: generic rows or a hopper, little-endian
per-slot put/take masks, ordinary primary/secondary pickup, shift-click and hotbar
swap. The actual player inventory and cursor remain authoritative. The local store
owns the top, never the player. It receives immutable before/after snapshots and
must accept the whole replacement or leave its original untouched. Only then are
player writes and packets published. On refusal the client receives the original
inventory. Unrecognized gestures, old revisions and unowned views cannot move
stock. A healthy close returns only the cursor through the normal inventory/save
path. Normal block inventories keep their block entity as their backing.

`LocalStockMenuTcpTest` drives these paths using an encrypted stock connection,
a store refusal, replayed revision, independent top file and cold player data.
The two files are **not** a cross-store crash transaction. The Java caller supplies
its own backing. This does not implement guest handles/ABI, native tracking events,
live editing/retitling, offhand swaps, drag/drop/clone, plugin reload, or arbitrary
component negotiation. The full native revision is not complete.
