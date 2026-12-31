# ordinary empty-player wandering trader saved data

Native world.spawners.TraderData, Spawners.wandering_trader,
stock Overworld tick_chunks and Saving.Save.Data are the
actual source. Java previously had historical wandering
trader migrations but no current live saved-data owner.

This port is the **complete peer-free ordinary Overworld
trader clock/data branch**, not trader/llama spawning.
The stock loopback ordinary server without supervised
restart, plugins, external provider, recording/replay
or selected custom data activates the narrow existing
world owner. It permanently retires that owner if a
registered player, pending player session, managed realm
or active PREGEN work is observed. It does not publish
a younger uncertain trader state after losing this
scope. A living-player candidate, selection of a spawn
site, positive trader/llama/entity admission and all
related shared-player draws remain outside this port.

The actual Overworld hook runs after chunk weather/random
work and before resident entity turns, where native
tick_chunks runs the independent custom spawners. A
normal turn and the actual dimension spawn_mobs rule
and spawn_wandering_traders rule are required. The
private minute counter starts at 1200; after 1200 such
turns the saved delay decreases by 1200. At expiry it
resets to 24000 and raises the saved chance by 25, bounded
to 25..75. The native private LegacyRandom bound-100
draw rejects if greater than the old chance; otherwise
the empty living-player branch resets the chance to 25.
It does not draw the level random or draw bound-10.

The independent runtime seed is from the existing
online levelSeeds provider, using the actual native
trader_id (minecraft:wandering_trader), not the terrain
seed or a borrowed level random. Normal fresh native
random_seed folds eight random bytes big-endian; Java's
existing ordinary fresh SecureRandom eight-byte provider
does that same conversion via ByteBuffer.getLong.
Different independently seeded processes are not
expected to have identical fresh entropy. The explicit
native level_random_seed(base,id) witness agrees exactly:
base 47 and trader_id give 7099688400474181973 in both
Calx and StockLevelRandom.dimensionSeed. The native
private minute countdown and private RNG are recreated
on each cold startup, never serialized into the file.

The owned persisted family is the native current
data/minecraft/wandering_trader.dat envelope, bounded
to canonical states reachable from the native minute
cycle (positive delay 1200..24000 in 1200 increments,
chance 25/50/75). Its two int fields are omitted at
defaults exactly as native TraderData.pack does.
Historical/noncanonical/default-explicit, unknown,
malformed, or unsupported physical identity sources
keep the prior untouched behavior; no partial-read
normalization or corruption repair is added. A missing
ordinary source remains absent until the first dirty
minute. Unsupported filesystems lacking the unique
regular file and held directory identity witnesses
also retain the prior path.

The actual periodic/explicit checkpoint and stop
capture this immutable typed bank and run its own
ordinary file write, before the dependent level
metadata receipt. A private same-directory stage is
forced and tied to its actual exact bytes and physical
identity; the original source name (or known absence),
parent identities and exact stage are rechecked before
journal intent and rename. With rescue enabled the
actual StockWorldRescue owner writes a single typed
Save.Data envelope row of the forced source, requiring
a complete durable append. The old source and stage
identity are verified again before the atomic move,
the directory synced, then the moved original stage's
physical identity and exact bytes verified before
checkpointing the dirty state. An uncertain append or
move uses the existing sticky saved-world fence with
the explicit TRADER_DATA part. A substituted stage
name is not deleted or accepted. The original
retirement and cold recovery routes are unchanged.

StockWanderingTraderSaveTest exercises the actual
saved-data owner, absent and due-current files,
non-normal/disabled/partial-minute gates, seed 5
chance elevation to 50 and 75, seed 22 no-player
reset, and fresh cold private countdown restart.
Pinned native java/tools/reference/stock_wandering_trader_data_fixture.calx
uses actual Spawners.traders, fixed seeds, Saving
Save.Data and actual journal/file receipts. Six
complete raw NBT physical and journal envelopes
(291 bytes total) match Java byte for byte, including
the omitted default fields. The native shared level
random tape remains empty. An actual child JVM halt
after the durable journal and before target creation
cold-restores the exact complete bank. An actual
identical-byte substituted private stage inode is
refused, retains the source and foreign stage, and
cold-replays the exact canonical bank. Noncanonical
data and a retired peer-free owner do not write.

OnlineWanderingTraderDataTest drives the real ordinary
OnlineWorldFactory peer-free Overworld with its
actual normal and game-rule gates and independent
seed 22. After 1200 allowed ticks the actual periodic
checkpoint saves the full default reset, after the
next 1200 allowed ticks the dirty minute is saved on
the actual stop, the exact journal retires and the
current saved data opens cold. No player or trader
spawn is admitted by the test. This is actual bounded
typed data parity and durability; it makes no TPS,
complete custom-spawner, player-present or complete
upstream-revision parity claim.
