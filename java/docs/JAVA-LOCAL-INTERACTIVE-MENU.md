# local interactive menus

The local ticketed host can offer a one-use `LocalStockMenu` through
`PreparedCohortService.AfterTick`. Name the admitted player's UUID and current
selector-entry number. The player must be loaded, alive, out of spectator mode,
not waiting for a teleport, and have no other screen, cursor or personal grid.
No new login or network command opens one. Recording and guest calls are not enabled.

This ports part of Calx #1781 at `0a957126`: generic rows or a hopper, little-endian
per-slot put/take masks, ordinary primary/secondary pickup, shift-click, hotbar
and offhand swap, double-click collection, drag distribution and creative clone. The actual
player inventory and cursor remain authoritative. The local store
owns the top, never the player. It receives immutable before/after snapshots and
must accept the whole replacement or leave its original untouched. Only then are
player writes and packets published. On refusal the client receives the original
inventory. Unrecognized gestures, old revisions and unowned views cannot move
stock. A healthy close returns only the cursor through the normal inventory/save
path. Normal block inventories keep their block entity as their backing.

`LocalStockMenuTcpTest` drives these paths using an encrypted stock connection,
a store refusal, replayed revision, independent top file and cold player data.
Local menu observers receive OPENED, CLICK (complete committed visible slots and
cursor), CLOSED (plugin-owned final top), or REJECTED. Each click has a monotonic
view revision independent of the wire state. A local observer can queue exactly
one edit or close against that revision; stale, conflicting and closed-view
requests are refused and queued edits are applied by the ordinary owner tick.
For generic rows an edit can also supply a new literal title; the same window ID
is reopened with the new title, followed by the new authoritative content and
revision. Hoppers refuse retitling. A trusted host can bind the menu to
`PluginHost.localOwner(id)`, which checks the loaded SPI incarnation rather than
its manifest name. Unload revokes the menu and same-ID reload cannot revive it.
A retired owner receives no further callbacks; normal player close returns the cursor.
This path is forwarded by `PluginCohortCallbacks` without new guest capabilities.
The two files are **not** a cross-store crash transaction. The Java caller supplies
its own backing. This does not implement guest handles/ABI, native guest tracking events,
world-directed menu drops, unrestricted plugin reload/configuration, or arbitrary
component negotiation. The existing world item owner publishes a drop immediately;
it cannot atomically compose with the plugin store CAS, so that gesture remains refused. The full native revision is not complete.
