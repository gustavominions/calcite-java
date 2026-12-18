# Four bounded stock item components

`ScalarItemStacks` handles `damage`, `repair_cost`, `unbreakable`, and
`enchantment_glint_override`. Item IDs, component IDs, stack/durability
limits, and scalar prototype values come from the pinned official 26.4.1
registry at generation time, not ordinal guesses. The included snapshot
has all 1,686 stock items; it does not include every component value or
claim support for every item patch.

The same typed form supports both lengths on client-sent creative additions
and inline values in server-sent updates. Additions matching the item
prototype and removals of absent fields are elided; updates retain a
component's original patch position, and removals follow additions on the
wire. Creative authorization, per-item stack size, game effects and
throttling remain `CreativeInventory` owner responsibilities. Minecraft's
stock snapshot is not reused for custom IDs.

The decoder has a bounded four-component allowlist and rejects every other
component, including a valid native waxed flag tested as an unsupported
example. It does not translate or retain opaque component bytes. The
additional patch length and shape checks intentionally accept only this
bounded subset. In particular, arbitrary nested, custom, or max-stack-size
patches remain unsupported. No listener or production routing is enabled.

`tools/ScalarItemVectors.java` generates the defaults snapshot and runs
the official serverbound creative and clientbound update codecs. The test
matches 30 packet bodies byte-for-byte and their decoded values, including
unit, booleans, multibyte integers, canonical default elision, removals,
and native ordering. The two out-of-scope native bodies are rejected.
These are not new published sealed oracle cases.
