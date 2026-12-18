# Detached block-entity saved-data slice

The library projects supported saved block-entity values through matching
load/save field codecs and optionally reports the original ordered load
problems. It does not instantiate a live block entity, open an interface,
evaluate a lock, roll loot, execute commands or text events, change a block,
or accept a live packet. The opt-in `block_entity` v2 oracle reproduces all
348 sealed 26.4.1 cases byte-for-byte against pinned Calcite and recorded
Mojang hashes. The same 348 also match a freshly executed original Mojang
harness. This covers the sealed save-projection suite, not all conceivable
saved NBT and not live server compatibility. Shapes outside the implemented
field boundaries explicitly remain unsupported.

Enable the isolated framed probe with
`--experimental-block-entity --vanilla-bundle PATH`. The probe is off even
if a bundle is supplied without the explicit flag. The experimental flag
requires a local 26.4.1 bundle; the bytes must match the pinned checksums.
Named banner patterns and jukebox play durations use the authenticated
registry names and data, not proprietary resources shipped in the port.

## Boundary

- Static saves: jigsaw, structure block, test block, conduit, end gateway,
  creaking heart, potent sulfur, comparator, daylight detector, bell, ender
  chest and end portal.
- Text-bearing saves: sign, hanging sign, banner, skull, enchanting table and
  command block. Text is inert data. Named banner patterns use authenticated
  local registry names when supplied. Inline banner records and unmodeled
  profile properties remain unsupported.
- Typed saves: beehive occupants, moving piston block state and beacon
  effects; sculk listeners, candidate vibration, charge cursor data, and
  test-instance data and error markers. Saves do not execute these systems.
- Media and state: book data and clamped lectern page; jukebox record item and
  valid elapsed-song marker; empty copper statue save; mob and trial spawner
  saved controls and pending data, and vault config, shared and server state.
  No song playback, mob spawn, world edits, rewards or game tests occur.
- Containers and related saves: chest, trapped chest, barrel, hopper, shulker,
  dispenser, dropper, crafter, furnace, blast furnace, smoker, campfire, brewing
  stand, shelf, chiseled bookshelf, brushable block and decorated pot.
  Save projection includes ordered bounded slots, later duplicate slots,
  loot table precedence, item counts and supported stack/template patches,
  bounded lock data (not lock evaluation), timers, furnace recipe counts and
  sherd templates. Tag-based lock names need supplied authenticated registry
  names; unmodeled item components and lock predicate schemas refuse explicitly.
  Global block component maps are decoded and diagnosed after the block's own
  fields but are not emitted in this probe's projected saved data.

Raw tick/timer getters and typed item codecs deliberately use different numeric
conversions. A stack strips effective default component changes; a nested
template preserves them. Default component presence and rarity come from
pinned MIT upstream source, not sampled fixture results. The same export
includes the built-in default association of a record item with its song. Regenerate with:

```sh
python3 tools/generate-saved-item-defaults.py \
  /path/to/pinned-calcite/src/world/item_defaults.calx \
  src/main/resources/calcite/world/saved-item-defaults-26.4.1.tsv
```

No proprietary archive, compiled oracle or fixture responses are distributed.
The 15 earlier additional static/text/typed fixtures matched both executed
references. Six further container fixtures matched pinned Calcite; five also
matched Mojang. In the remaining unsealed fixture both retain the same first
normalized furnace recipe count, but Mojang formats the duplicate key as
`ResourceKey[minecraft:recipe / minecraft:dirt]`; Calcite's diagnostic uses
`minecraft:dirt`. Java preserves Calcite's diagnostic and does not count that
as a Mojang match.
