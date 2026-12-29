# complete stock predicate registry

Native `0a957126` loads three stock entries in the non-synchronized
`minecraft:predicate` reloadable registry (D1766's RELOADABLE part).
The actual Java block loot reader previously kept raw JSON and recompiled
a named predicate for each reference. In stock data alone the two tool
predicates occur 215 times across block loot resources (163 silk-touch and
52 shears references), before nested table reuse.

The verified stock loot reader now freezes all three exact typed codec
rows, checks the native registry's fixed digest, and gives the existing
table compiler three shared immutable pure plans: the fast-cooking
block-state set, the explicit shears item, and the normal enchantments
component's silk-touch level of at least one. The fast-cooking predicate
uses the same typed codec as the verified station provider source. The
existing synthetic/inline/selected predicates keep their old generic
paths and gates. Stock plans only supply already admitted explicit stock
holders; no new registry ID, provider, custom predicate, context read,
guest/player admission, command or plugin authority is lent.

The independent native fixture in `docs/evidence` loads the actual
pinned JAR via `registry/load::load_registries`. It exports only lengths,
names, hashes and the tiny decision witness (no raw Mojang resources):

- Three exact rows, 89/70/146 unnamed NBT bytes.
- Native `write_registry` record: 421 bytes, CRC32 4166847218,
  SHA-256 `73ecc6e4a41baf704c5626622de7d4377fc75addc8a4e2c47f6eff06bbd083d1`.
- Actual native `Loot.item_holds` across all 1,686 stock item IDs,
  3,372 decision bytes SHA-256
  `462e43b528d11340100b0dfadaf75f52f4380e60608cc726a23268ddae664db1`,
  plus 14 patched/empty decisions including stored enchantments, removed
  enchantments, enchanted shears and multiple normal enchantments.
- Actual native `state_holds` across all 37,840 stock states,
  SHA-256 `8777e9b4fa76a0a9c57b6da5b9a4a82c1d74afe65dc050ee5f5070fea6cc2918`.

Java's actual detached, physical cold and warm loot readers match every
row and decision; the bound random-sequence owner retains the same
immutable plan object. A mutable-return and unknown-name control preserve
the fixed source. Five existing block-table families × seven actual tool
controls × sixteen seeds (560 rolls per acquisition) give the same
outputs and next random words. Existing native loot context/composite and
physical support/drop tests exercise the real owner, including cold
Anvil re-admission. No whole-boot or whole-server performance claim is
made; this removes repeated stock predicate compilation while closing the
complete three-entry reloadable registry's typed source.
