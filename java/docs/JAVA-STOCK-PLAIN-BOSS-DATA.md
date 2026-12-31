# Ordinary plaintext custom boss saved data

Native sources: `world/boss_bars.calx` (`BossBars.fresh/load/take_save`,
`BossBar.pack`), `chat/component.calx` (plain literal NBT), the
`calcite.calx` saved bank read, `server/network.calx`'s `save_level`,
and `server/saving.calx`'s `Save.Data` / `storage/world.calx`'s
`replace_file`. This ports the ordinary local D606 saved-data lifecycle,
not a live bossbar simulation, command or viewer owner.

The existing exclusive ordinary local stock world may read its exact
`data/minecraft/custom_boss_events.dat`. A missing bank starts dirty and a
loaded empty bank stays clean; each successfully loaded nonempty native
bank is dirty even when there was no gameplay change. Only up to eight
canonical current plaintext rows are admitted, using native resource-ID
hash / string hash traversal and the native optional-field encoding.
Admitted rows have literal string Name; optional nondefault typed value,
max, visible, color, notch form and presentation flags. Those flags are
only saved data here, not applied to any player or environment. The
current envelope is exact, with no duplicate/trailing decoded NBT,
no Players, no compound/style/list name, no unknown fields, no explicit
optional default, no migration, no arbitrary data path, and positive max
and nonnegative value in the stock range. Unsupported sources stay
untouched. This owner never creates a bar, assigns a player, sends a
packet, exposes a command, or grants authority.

The first owned periodic/stop checkpoint publishes the native canonical
envelope. An already-identical named positive-load source can have the
native typed journal intent without an unnecessary private file or
rename. With no rescue journal, exact named no-op remains no-op. For a
changed image, verify the original parents and source identity; force the
private stage, append the complete typed intent with its exact bytes,
re-verify the stage and source, then rename the specifically held inode.
Keep uncertainty sticky, retaining the journal. Existing generic
saved-data logic is unchanged. On filesystems without the existing strict
Unix identity proof, preserve the prior no-owner behavior.

The bank is registered only by the ordinary local no-plugin/no-replay
stock policy and is retired if the existing roster or managed/PREGEN
guards observe another owner. There is no player-facing owner, command
mutation, network packet or active presentation effect.

## Evidence

* `StockPlainBossDataSaveTest`: actual fresh empty file, loaded empty
  clean, eight positive canonical rows from current **uncompressed** NBT
  to gzip, dirty only once per loaded bank, exact positive-load cold
  no-op (same inode, mtime, bytes) with a typed journal cut; four
  unsupported source refusals, retired owner, actual halted JVM after
  durable journal before rename, same-byte foreign stage refusal and
  physical cold recovery/retirement.
* `stock_plain_boss_data_fixture.calx`: actual pinned native
  `SavedFiles.load`, `BossBars.load/take_save`,
  `Saving.Save.Data`. Fresh 30 bytes, first positive 654 bytes and cold
  positive 654 bytes (1,338 decompressed NBT bytes total), byte-for-byte
  equal to the Java physical outputs. Eight rows cover all six nondefault
  colors, four notch forms, three flag fields, literal Unicode, hidden
  and shown defaults. Native journals match their physical compressed
  bodies and named keys/ticks. Native cold clean/reopen explicitly retires
  the prior journal, rather than counting deduplicated same-run records.
  The native positive bank SHA-256 is
  `2230540f8103d422309cb34d9975efe47ab2fecd4a5d169c8c667608958f0cb1`.
* `OnlinePlainBossDataTest`: the real ordinary local online world loads
  the eight rows from its current raw saved-data file, saves by its actual
  periodic path, and retains the exact named inode, mtime and bytes on a
  cold second online run's stop. Existing typed journal retirement is
  proven. No connections or command surfaces are exercised or enabled.

Whole custom-boss gameplay, command mutations, richer components and
viewers are not ported here; neither general server parity nor a speedup
is claimed.
