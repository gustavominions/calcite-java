# Ordinary initial dummy scoreboard saved ordering

Native sources: `world/scoreboard.calx` (`Scoreboard.fresh/load`,
`pack`, `peek_save/take_save`, `objective_tag`, `score_tag`,
`assemble`), the initial saved bank read in `calcite.calx`,
`server/network.calx`'s `save_level`, and
`server/saving.calx`'s `Save.Data`.

The existing exclusive ordinary local scoreboard owner previously saved
only actual younger score/command mutations. Native fresh has no previous
packed bank and saves its empty payload once. Native loading a positive
plain scoreboard marks it dirty; the first checkpoint compares its saved
order against the live native packed order. This change ports that bounded
initial saved-data cut only. The positive scope is current root, at most
16 exact literal dummy objectives, 16 fake `#` holder keys and 64
nonduplicate scores; optional nonzero int score only. Defaults are
omitted. Native fastutil ascending outer objective and holder packing
reuses the existing exact `ObjectiveSuggestionNames` projection, with
the per-holder objective linked-map order kept. Only stable packed
streams whose cold second projection is equal are admitted; wrapping
collision order outside the verified scope retains its prior owner.

No non-dummy/trigger criterion, actual player name/UUID, display slot,
team, rich component, score format, lock/permission field, unknown
data, duplicate/trailing NBT or old version is admitted. The existing
ordinary no-plugin/no-replay local policy and observed no-peer, managed
and PREGEN roster guards fence the initial-only path. There is no command,
team, player, permission, score live-mutation or packet implementation.

The actual existing `StockScoreboardSave` still owns its logical immutable
snapshot and command equality/stale checks. Initial publication changes
only its exact physical source receipt (empty absence or stable list
order), not its logical snapshot, keys, live state, or indexed view.
Any younger actual mutation retires the initial cut; a later existing
checkpoint still accepts the original logical snapshot and publishes
through its established path. A previously packed cold source does not
write. Nothing is exposed to a new command surface.

For an actual differing physical initial image, verify its unique original
file and parents, force the private stage, append the complete typed
native saved intent if rescue exists, verify the specific held stage
again, and rename; uncertain publication retains the original rescue
guards. Strict identities unavailable: retain the previous behavior.
Generic saved-data handling is unchanged.

## Evidence

* `StockInitialScoreboardSaveTest`: fresh absent file, exact positive
  six objectives/nine scores from four fake holders, stable native
  physical order, original logical snapshot identity, younger actual
  checkpoints both before and after initial cut, four unsupported
  shape refusals, real halted JVM after exact durable intent and
  foreign same-byte stage refusal with cold exact replay.
* `stock_initial_scoreboard_fixture.calx`: actual native
  `SavedFiles.load`, `Scoreboard.fresh/load/peek_save/take_save` and
  pinned `Saving.Save.Data`. Fresh 30 bytes and positive 689 bytes,
  719 decompressed NBT bytes total, exactly identical to Java physical
  files. Native journal keys/ticks and their physical compressed bodies
  match. Both cold native reloads correctly produce no save. Positive
  SHA-256 `40a36dac85c52fa650424bcf75d72ea036a25240f60fe6d756037fd11e7f6464`.
* `OnlineInitialScoreboardTest`: actual ordinary local factory after
  its existing scoreboard command snapshot is constructed. Initial
  positive bank is not written during construction; the real periodic
  cut saves native physical order, retains the original live snapshot
  identity and retires the typed journal with exact cold file/mtime/inode.
* Existing `StockScoreboardOwnerTest` and
  `StockScoreboardHoldersOwnerTest` both passed; the latter includes
  202 exact existing rescue batches. These are regressions of existing
  interfaces, not new command authority.

This bounded initial owner does not establish general scoreboard
command behavior, team or display parity, wider score schemas or
whole-server parity. No speedup is claimed.
