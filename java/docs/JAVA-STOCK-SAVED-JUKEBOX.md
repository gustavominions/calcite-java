# saved ordinary stock jukebox metadata and control

Source cut: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

This slice ports an existing held and physically saved stock jukebox owner in the vanilla-only, non-replay gate. It reads only named stock song registry **metadata** already in the pinned local server bundle: no actual music or audio data are fetched, produced, or played. It does not insert/eject discs, start playback, admit a playlist, support custom/inline songs, add a player action or expand an ABI.

Native source references:

- `src/worldgen/block_entities.calx`: `JukeboxSong` duration, playback and finished predicates, item song extraction, and load normalization. A loaded elapsed value already at the end is silently removed; a live value reaching that same end remains playing until the next ticker turn. `src/test/item_use.calx` independently covers the stock cat metadata (3700 ticks plus a 20-tick terminal interval) and the saved equality boundary.
- `src/world/block_entity_ticks.calx`: `JUKEBOX_TICKER` posts its periodic visual note at elapsed multiples of 20, increments the clock for active turns, and ends live playback with the stop control, neighbor signal and comparator notification. `src/worldgen/signals.calx` and `src/test/sources.calx` establish weak source power 15 while playing, not strong power. `src/world/analog_output.calx` reads the record's comparator metadata even with no active clock.

The bounded Java admission requires one unique exact saved stock block-entity row, ordinary jukebox state with `has_record=true`, known air above, no playlist cursor, one known stock record/song and a missing or nonnegative long clock. It accepts explicit named stock song component metadata, respects explicit component removal, and otherwise uses the stock item default. Unsupported/duplicate/opaque rows remain preserved rather than interpreted. A live row/state change invalidates the saved owner. No owner is freshly inferred from a manual edit during the current admission.

The production block-entity tick, weak redstone and comparator query all use the same owner. `coldExpired` makes the signal zero immediately on held admission; its physical clock field disappears silently on the first held block-entity turn, not during raw chunk parsing. A successful ordinary clock update is durable before publication. That changes only the private intra-turn update order versus the native in-memory ticker: matching visual/stop effects remain in the same turn, with the same level RNG draw position. A denied physical save publishes no note and consumes no corresponding RNG draw; the normal storage failure fence requires cold reopen rather than speculative in-process retry.

## evidence

Run `java/tools/reference/reproduce-stock-saved-jukebox.sh` with the frozen native checkout, pinned local Calx compiler and authorized local server bundle. The script validates local archive identities, reads stock song JSON metadata only, and compiles the exact extracted native ticker branch and song predicates in a trace-only seam (not a native world replay). `StockSavedJukeboxOwnerTest --reference` evaluates the actual Java ticker action and verified registry metadata on the identical rows. All 161 rows (23 metadata rows + six clock boundary observations per song) are byte-identical, SHA-256 `ad88e2bd914d56c4ba07c4cdbbc1d38c17e53bce6b7102cdbdd6d702e9501ef3`.

`calcite.runtime.StockSavedJukeboxOwnerTest` exercises nine real held Anvil fixtures through the stock block entity ticker, neighbor/comparator owner and physical writes/reopen. It checks:

- elapsed 0, 19, 20 and 21; exact two visual packet bodies, draw bounds/color/position, one refused clock save with no emitted bytes/draw, and a cold resume from physical elapsed 0;
- live elapsed 3719 → 3720 stays powered, the next turn removes the clock and emits one exact level-1011 stop-control packet, subsequently releases a real scheduled lamp and leaves comparator output 2; cold reopen emits no duplicate;
- cold 3720 and 3721 are weak zero and silently remove the clock on their first held turn;
- a stopped explicit named stock component retains comparator metadata; removal, inline compound, malformed named value and playlist-shaped stock rows remain untouched/refused.

This is saved ordinary jukebox timing/metadata/control evidence only, not complete jukebox/song playback, playlist, generic vibration listener, custom ABI, or official-client parity.
