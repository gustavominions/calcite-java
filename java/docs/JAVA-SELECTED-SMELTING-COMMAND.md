# Selected folders and the detached smelt modifier

Calx `0a957126`: `pack/resources.stacks_every` chooses the winning file,
`registry/load.read_reloadables` preserves full file order (path plus suffix,
then namespace), `world/recipes.cooking_of` loads placeable cooking recipes,
and `world/loot.smelted` selects the *first smelting* recipe accepting the item.
An override from smelting to blasting therefore removes the old smelt result.

The existing named item-modifier command now resolves that table from the
captured world pack when all winning recipe files are admitted cooking records.
It combines the verified 73 stock smelting IDs with at most 256 selected recipe
IDs / 1 MiB total, at most 8 KiB per winning file. Direct stock item/list/tag
inputs, the four cooking serializers, plain stock output stacks, and ordinary
book, cook-time and XP fields are supported. Duplicate keys, invalid counts,
unsupported shapes, changed item tags, filters, and missing lower vanilla are
refused rather than substituting the stock result. No filesystem access during
modifier execution. No change to station ticks, anonymous command modifiers,
plugin recipe registration, ABI, guest calls or live recipe book.

The native fixture takes the pinned bundle plus two prepared pack directories;
the 11 recipe rows for both languages live in `selected-cooking-probe.tsv`.
Its six native results have SHA-256
`a45b12f6ee886904d392634a9f67f2df320e56c6ec9bd971a68dec1d8fc80b8f`.
The Java command test covers the cross-namespace / filename ordering ties,
copy of the winning pack snapshot, the higher pack replacing a lower recipe,
a stock recipe replaced by another serializer, and an unchanged stock result.
An op2 command physically saves six diamonds in a barrel; after reopening
the world the old stack remains and the newly captured recipe saves six
emeralds. Op1 refuses, multiplying versus fixed input counts and stack
clamping stay intact; smelting consumes no random draws. This is not an
implementation of the native plugin recipe registration interface.
